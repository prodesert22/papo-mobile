import ImageIO
import PhotosUI
import Shared
import SwiftUI
import UIKit

/// A foto escolhida para o fundo das conversas, reduzida em memória (nada vai para o disco em claro, regra 8): o lado maior fica
/// com no máximo `maxPixel` pixels, na orientação certa, e a imagem sai em JPEG sem metadados (a localização inclusive).
enum BackdropImage {
    static func reduce(_ data: Data, maxPixel: Int) -> Data? {
        guard maxPixel > 0,
              let source = CGImageSourceCreateWithData(data as CFData, nil), CGImageSourceGetCount(source) > 0,
              let properties = CGImageSourceCopyPropertiesAtIndex(source, 0, nil) as? [CFString: Any],
              let width = properties[kCGImagePropertyPixelWidth] as? Int,
              let height = properties[kCGImagePropertyPixelHeight] as? Int, width > 0, height > 0 else { return nil }
        // A miniatura do ImageIO pode ampliar uma imagem pequena: o teto nunca passa do tamanho que ela já tem.
        let limit = min(maxPixel, max(width, height))
        let options: [CFString: Any] = [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            kCGImageSourceCreateThumbnailWithTransform: true,
            kCGImageSourceShouldCacheImmediately: true,
            kCGImageSourceThumbnailMaxPixelSize: limit,
        ]
        guard let image = CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary) else { return nil }
        return UIImage(cgImage: image).jpegData(compressionQuality: 0.85)
    }
}

/// O fundo de uma conversa: a imagem da conta ou, sem ela, a do app, recortada para cobrir a área, com a cor de fundo do tema por
/// cima na proporção do escurecimento (no escuro ela escurece a foto, no claro a clareia, e o texto fica legível), como o
/// `ChatBackdrop` do Android. Sem imagem não desenha nada e vale o fundo do tema. Não recebe toque e o leitor de tela o ignora.
///
/// Uso, atrás das mensagens: `.background { ChatBackdrop(graph: graph, session: session) }`. A imagem decodificada só existe
/// enquanto a view está na tela; os bytes guardados continuam cifrados na loja.
struct ChatBackdrop: View {
    @StateObject private var model: BackdropModel

    init(graph: AppGraph, session: AccountSession) {
        _model = StateObject(wrappedValue: BackdropModel(graph: graph, session: session))
    }

    var body: some View {
        BackdropLayer(image: model.image, dim: model.dim)
    }
}

/// A imagem e o escurecimento, já prontos para desenhar.
struct BackdropLayer: View {
    let image: UIImage?
    let dim: Double

    var body: some View {
        if let image {
            Color.clear
                .overlay { Image(uiImage: image).resizable().scaledToFill() }
                .clipped()
                .overlay { Brand.background.opacity(dim) }
                .allowsHitTesting(false)
                .accessibilityHidden(true)
        }
    }
}

@MainActor
final class BackdropModel: ObservableObject {
    @Published private(set) var image: UIImage?
    @Published private(set) var dim: Double = 0
    /// A chave da imagem que está decodificada: só muda quando a imagem muda, não o escurecimento.
    private var key: String?
    private var subscription: FlowSubscription?

    init(graph: AppGraph, session: AccountSession) {
        subscription = Flows.shared.watch(flow: IosBackdrop.shared.resolved(graph: graph, session: session)) { [weak self] value in
            MainActor.assumeIsolated { self?.apply(value as? Backdrop) }
        }
    }

    deinit {
        subscription?.close()
    }

    private func apply(_ backdrop: Backdrop?) {
        guard let backdrop else {
            key = nil
            image = nil
            dim = 0
            return
        }
        dim = Double(backdrop.dim)
        if backdrop.key != key {
            key = backdrop.key
            image = UIImage(data: Bytes.shared.toData(bytes: backdrop.image))
        }
    }
}

/// O fundo das conversas, para a tela de aparência: escolher uma foto da galeria (reduzida em memória e guardada cifrada pela
/// `ChatBackgroundStore`), trocar, tirar e quanto a cor do tema a cobre, com a prévia logo acima, como a `ChatBackgroundSection`
/// do Android. [store] é o do app inteiro ou o de uma conta; [hint] explica a quem vale.
struct ChatBackgroundSection: View {
    let store: ChatBackgroundStore
    let hint: String
    @StateObject private var background: FlowValue<ChatBackground?>
    @State private var item: PhotosPickerItem?
    @State private var preview: UIImage?
    @State private var busy = false
    @State private var failed = false

    init(store: ChatBackgroundStore, hint: String) {
        self.store = store
        self.hint = hint
        _background = StateObject(wrappedValue: FlowValue(store.state) { $0 as? ChatBackground })
    }

    var body: some View {
        let current = background.value
        Section {
            if let current {
                ZStack {
                    BackdropLayer(image: preview, dim: Double(current.dim))
                    Text(L("chat_background")).font(.body).foregroundStyle(.primary)
                }
                .frame(maxWidth: .infinity)
                .frame(height: 160)
                .background(Brand.background)
                .clipShape(RoundedRectangle(cornerRadius: 12))
                .listRowInsets(EdgeInsets(top: 8, leading: 16, bottom: 8, trailing: 16))
                VStack(alignment: .leading, spacing: 4) {
                    Text(L("chat_background_dim")).font(.subheadline.weight(.semibold))
                    Slider(
                        value: Binding(get: { Double(current.dim) }, set: { store.setDim(dim: Float($0), save: false) }),
                        in: 0...Double(IosBackdrop.shared.maxDim()),
                        onEditingChanged: { editing in
                            // A gravação regrava a imagem inteira: só ao soltar o controle.
                            if !editing { store.saveDim() }
                        }
                    )
                    .accessibilityIdentifier("backdrop.dim")
                }
            }
            if failed {
                Text(L("chat_background_failed")).font(.footnote).foregroundStyle(Brand.error)
            }
            HStack {
                PhotosPicker(selection: $item, matching: .images) {
                    Text(current == nil ? L("chat_background_choose") : L("chat_background_replace"))
                }
                .disabled(busy)
                .accessibilityIdentifier("backdrop.pick")
                if busy {
                    Spacer()
                    ProgressView()
                }
            }
            .onChange(of: item) { _, picked in
                guard let picked else { return }
                Task { await choose(picked) }
            }
            // A prévia decodifica de novo só quando a imagem muda, não o escurecimento.
            .task(id: current?.version) {
                preview = current.flatMap { UIImage(data: Bytes.shared.toData(bytes: $0.image)) }
            }
            if current != nil {
                Button(L("chat_background_remove"), role: .destructive) { store.setImage(image: nil) }
                    .disabled(busy)
            }
        } header: {
            Text(L("chat_background"))
        } footer: {
            Text(hint)
        }
    }

    @MainActor
    private func choose(_ picked: PhotosPickerItem) async {
        busy = true
        failed = false
        defer {
            busy = false
            item = nil
        }
        // O arquivo vai para a memória, com o mesmo teto do Android; maior que isso não se reduz.
        guard let data = try? await picked.loadTransferable(type: Data.self),
              data.count <= Int(IosBackdrop.shared.maxSourceBytes()) else {
            failed = true
            return
        }
        let side = Int(IosBackdrop.shared.maxPx())
        let reduced = await Task.detached(priority: .userInitiated) { BackdropImage.reduce(data, maxPixel: side) }.value
        guard let reduced else {
            failed = true
            return
        }
        store.setImage(image: Bytes.shared.fromData(data: reduced))
    }
}
