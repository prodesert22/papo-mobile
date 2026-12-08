import Shared
import SwiftUI
import WebKit

/// O player do YouTube dentro da mensagem, como o do Android: só carrega depois do toque no ▶, a página é a constante do app
/// (um iframe do `embed`), sem ponte de script nem acesso a arquivos, e qualquer navegação para fora do player abre o vídeo
/// no YouTube. O `WKWebsiteDataStore.nonPersistent()` deixa cookies, armazenamento e cache só na memória; a página some
/// quando o player sai da tela e quando o app bloqueia (a tela inteira é trocada pela de bloqueio).
struct YouTubePlayer: UIViewRepresentable {
    let videoId: String

    func makeCoordinator() -> Coordinator { Coordinator(videoId: videoId) }

    func makeUIView(context: Context) -> WKWebView {
        let configuration = WKWebViewConfiguration()
        configuration.websiteDataStore = .nonPersistent()
        configuration.allowsInlineMediaPlayback = true
        configuration.mediaTypesRequiringUserActionForPlayback = []
        configuration.allowsPictureInPictureMediaPlayback = true
        let view = WKWebView(frame: .zero, configuration: configuration)
        view.navigationDelegate = context.coordinator
        view.scrollView.isScrollEnabled = false
        view.isOpaque = false
        view.backgroundColor = .black
        let bundleId = Bundle.main.bundleIdentifier ?? "chat.papo.mobile"
        if let page = IosYouTube.shared.page(videoId: videoId, fullscreenButton: true),
           let base = URL(string: IosYouTube.shared.baseUrl(bundleId: bundleId)) {
            context.coordinator.base = base
            view.loadHTMLString(page, baseURL: base)
        }
        return view
    }

    func updateUIView(_ view: WKWebView, context: Context) {}

    static func dismantleUIView(_ view: WKWebView, coordinator: Coordinator) {
        view.stopLoading()
        view.navigationDelegate = nil
        view.loadHTMLString("", baseURL: nil)
    }

    final class Coordinator: NSObject, WKNavigationDelegate {
        let videoId: String
        var base: URL?
        private var loaded = false

        init(videoId: String) {
            self.videoId = videoId
        }

        func webView(
            _ webView: WKWebView,
            decidePolicyFor action: WKNavigationAction,
            decisionHandler: @escaping (WKNavigationActionPolicy) -> Void
        ) {
            let url = action.request.url?.absoluteString ?? ""
            let mainFrame = action.targetFrame?.isMainFrame ?? true
            // A primeira carga do quadro principal é a página do app; depois dela, sair do player abre o YouTube.
            if mainFrame && !loaded && action.request.url == base {
                loaded = true
                decisionHandler(.allow)
                return
            }
            switch IosYouTube.shared.navigation(url: url, isMainFrame: mainFrame) {
            case 0:
                decisionHandler(.allow)
            case 2:
                decisionHandler(.cancel)
                if let watch = IosYouTube.shared.watchUrl(videoId: videoId), let target = URL(string: watch) {
                    UIApplication.shared.open(target)
                }
            default:
                decisionHandler(.cancel)
            }
        }
    }
}
