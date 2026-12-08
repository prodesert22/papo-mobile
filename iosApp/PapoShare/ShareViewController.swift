import UIKit

/// A extensão "Compartilhar com o Papo": recebe texto, links, imagens, vídeos e arquivos da folha de compartilhamento do sistema,
/// os deixa numa pasta do App Group (`ShareCollector`) e abre o app em `papo-share://<id>`, que o lê (`ShareInbox`). A escolha da
/// conversa e o envio acontecem no app, pelo mesmo código do Android: a extensão não sabe de conta, servidor, cookie nem chave.
///
/// Abrir o app a partir de uma extensão não é API pública: o sistema só deixa em algumas extensões, e aqui se usa o `UIApplication`
/// que a cadeia de responders alcança. Se não abrir, o pedido espera no App Group por alguns minutos (`ShareLimits.lifetime`) e o
/// app o pega quando for aberto de novo; a tela avisa a pessoa.
final class ShareViewController: UIViewController {
    private let spinner = UIActivityIndicatorView(style: .large)
    private let label = UILabel()
    private let button = UIButton(type: .system)

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .systemBackground
        label.textAlignment = .center
        label.numberOfLines = 0
        label.font = .preferredFont(forTextStyle: .body)
        label.adjustsFontForContentSizeCategory = true
        button.addTarget(self, action: #selector(finish), for: .touchUpInside)
        button.titleLabel?.font = .preferredFont(forTextStyle: .headline)

        let stack = UIStackView(arrangedSubviews: [spinner, label, button])
        stack.axis = .vertical
        stack.alignment = .center
        stack.spacing = 16
        stack.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(stack)
        NSLayoutConstraint.activate([
            stack.centerXAnchor.constraint(equalTo: view.centerXAnchor),
            stack.centerYAnchor.constraint(equalTo: view.centerYAnchor),
            stack.leadingAnchor.constraint(greaterThanOrEqualTo: view.layoutMarginsGuide.leadingAnchor),
            stack.trailingAnchor.constraint(lessThanOrEqualTo: view.layoutMarginsGuide.trailingAnchor),
        ])

        show(working: true, message: text("ios_share_preparing"))
        let items = (extensionContext?.inputItems as? [NSExtensionItem]) ?? []
        Task { [weak self] in
            let id = await ShareCollector.collect(items)
            await MainActor.run { self?.prepared(id) }
        }
    }

    /// O pedido está na pasta (ou não deu): abre o app, e só então termina a extensão.
    private func prepared(_ id: String?) {
        guard let id, let url = ShareFolders.url(for: id) else {
            show(working: false, message: text("ios_share_failed"))
            return
        }
        openApp(url) { [weak self] opened in
            guard let self else { return }
            if opened {
                self.finish()
            } else {
                self.show(working: false, message: self.text("ios_share_open_papo"))
            }
        }
    }

    /// Abre o app pela cadeia de responders: o `UIApplication` não é acessível diretamente numa extensão.
    private func openApp(_ url: URL, completion: @escaping (Bool) -> Void) {
        var responder: UIResponder? = self
        while let current = responder {
            // `UIApplication.open` não está disponível para extensões no compilador; o mesmo método é chamado pelo seletor.
            let selector = NSSelectorFromString("openURL:options:completionHandler:")
            if current is UIApplication, current.responds(to: selector), let method = current.method(for: selector) {
                typealias Open = @convention(c) (AnyObject, Selector, URL, NSDictionary, ((Bool) -> Void)?) -> Void
                let open = unsafeBitCast(method, to: Open.self)
                open(current, selector, url, NSDictionary(), completion)
                return
            }
            responder = current.next
        }
        completion(false)
    }

    private func show(working: Bool, message: String) {
        label.text = message
        if working {
            spinner.startAnimating()
        } else {
            spinner.stopAnimating()
        }
        button.setTitle(text("action_close"), for: .normal)
        button.isHidden = false
    }

    /// Fecha a extensão. Com o pedido ainda sendo preparado, é desistir dele; a pasta incompleta é apagada pelo app (ela não tem
    /// manifesto) quando passa do prazo.
    @objc private func finish() {
        extensionContext?.completeRequest(returningItems: nil)
    }

    private func text(_ key: String) -> String {
        NSLocalizedString(key, comment: "")
    }
}
