import Combine
import PhotosUI
import Shared
import SwiftUI
import UIKit

/// O texto de uma chave do strings.xml que o Kotlin devolve (falhas, áreas); nil sem chave.
func adminText(_ key: String?) -> String? {
    guard let key, !key.isEmpty else { return nil }
    return L(key)
}

/// A cor ARGB que o Kotlin devolve (a de um cargo ou uma amostra) como `Color`.
func adminColor(_ argb: Int32) -> Color {
    let bits = UInt32(bitPattern: argb)
    return Color(
        .sRGB,
        red: Double((bits >> 16) & 0xFF) / 255,
        green: Double((bits >> 8) & 0xFF) / 255,
        blue: Double(bits & 0xFF) / 255,
        opacity: 1
    )
}

/// O texto de uma imagem recusada (o código vem do Kotlin). O emoji tem limites próprios: só a animação e a imagem pesada
/// têm texto dele, como no Android.
func adminRefusalText(_ code: String, emoji: Bool = false) -> String {
    switch code {
    case "source_too_large": return L("profile_edit_refused_source_too_large")
    case "animation_too_large": return emoji ? L("admin_emojis_refused_animation") : L("profile_edit_refused_animation")
    case "still_too_heavy": return emoji ? L("admin_emojis_refused_too_heavy") : L("profile_edit_refused_too_heavy")
    case "unreadable": return L("profile_edit_refused_unreadable")
    default: return L("profile_edit_refused_not_an_image")
    }
}

/// A tela de uma área: o handle do Kotlin (fechado ao sair, regra 7) e a última "foto" do que a tela mostra, que o Kotlin
/// refaz a cada passo do ViewModel. O handle nasce uma vez, dentro do `StateObject`.
@MainActor
final class AdminModel<Handle: ScreenHandle, Screen: AnyObject>: ObservableObject {
    let handle: Handle
    let data: FlowStream<Screen?>
    private var watching: AnyCancellable?

    init(make: () -> Handle, screen: (Handle) -> Kotlinx_coroutines_coreFlow) {
        let made = make()
        handle = made
        data = FlowStream(screen(made), initial: nil) { $0 as? Screen }
        watching = data.objectWillChange.sink { [weak self] _ in self?.objectWillChange.send() }
    }

    deinit {
        handle.close()
    }
}

/// Uma área pede que a administração não feche (um Salvar com vários pedidos no ar): sair no meio deixaria o servidor pela metade.
/// A área o informa por `.preference(key:value:)` e o `AdminView` desliga o botão de fechar e o deslize da folha.
struct AdminCloseLockKey: PreferenceKey {
    static let defaultValue = false

    static func reduce(value: inout Bool, nextValue: () -> Bool) {
        value = value || nextValue()
    }
}

/// O aviso de por que a última mudança não valeu, com a opção de fechá-lo (o `AdminFailureNotice` do Android).
struct AdminFailureNotice: View {
    let text: String
    let onDismiss: () -> Void

    var body: some View {
        HStack(alignment: .top, spacing: 8) {
            Text(text)
                .font(.subheadline)
                .foregroundStyle(Brand.error)
                .frame(maxWidth: .infinity, alignment: .leading)
            Button(action: onDismiss) { Image(systemName: "xmark") }
                .buttonStyle(.borderless)
                .accessibilityLabel(L("action_close"))
        }
    }
}

/// Uma leitura que falhou, com "Tentar de novo". Nada é repetido sozinho (o servidor pode estar limitando a taxa).
struct AdminRetryRow: View {
    let text: String
    let onRetry: () -> Void

    var body: some View {
        HStack {
            Text(text).font(.subheadline).foregroundStyle(Brand.muted).frame(maxWidth: .infinity, alignment: .leading)
            Button(L("action_retry"), action: onRetry).buttonStyle(.borderless)
        }
    }
}

/// Uma imagem do Kotlin (bytes já prontos) num quadro; sem imagem, a inicial do nome.
struct AdminPicture: View {
    let data: Data?
    let name: String
    var size: CGFloat = 40
    var round = true

    var body: some View {
        ZStack {
            Rectangle().fill(Brand.surfaceVariant)
            if let data, let image = UIImage(data: data) {
                Image(uiImage: image).resizable().scaledToFill()
            } else {
                Text(String(name.prefix(1)).uppercased())
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(Brand.muted)
            }
        }
        .frame(width: size, height: size)
        .clipShape(RoundedRectangle(cornerRadius: round ? size / 2 : size / 5))
        .accessibilityHidden(true)
    }
}

/// A imagem de um emoji do servidor, do cache cifrado da conta.
struct AdminEmojiImage: View {
    let session: AccountSession
    let id: String
    var size: CGFloat = 36
    @State private var image: UIImage?

    var body: some View {
        Group {
            if let image {
                Image(uiImage: image).resizable().scaledToFit()
            } else {
                Color.clear
            }
        }
        .frame(width: size, height: size)
        .accessibilityHidden(true)
        .task(id: id) {
            guard let data = try? await IosMedia.shared.emoji(session: session, id: id) else { return }
            image = UIImage(data: data)
        }
    }
}

/// O avatar de um webhook: o que o cache tem logo e, depois, a resposta do servidor (a primeira de cada sessão). [version]
/// muda quando este aparelho troca ou tira o avatar, e a imagem é pedida de novo.
struct AdminWebhookAvatar: View {
    let session: AccountSession
    let webhookId: String?
    let name: String
    var version: Int32 = 0
    var size: CGFloat = 40
    @State private var data: Data?

    var body: some View {
        AdminPicture(data: data, name: name, size: size)
            .task(id: "\(webhookId ?? "")/\(version)") {
                data = nil
                guard let id = webhookId else { return }
                data = try? await AdminMedia.shared.cachedWebhookAvatar(session: session, webhookId: id)
                data = try? await AdminMedia.shared.webhookAvatar(session: session, webhookId: id)
            }
    }
}

/// Escolher uma imagem da fototeca: ela vai ao Kotlin como `OutgoingFile` em memória (nada vai para o disco, regra 8), que a
/// recorta ao centro e a reduz pelo `ImageReducer`.
struct AdminImagePicker: View {
    let title: String
    let enabled: Bool
    let onPick: (OutgoingFile) -> Void
    @State private var item: PhotosPickerItem?

    var body: some View {
        PhotosPicker(selection: $item, matching: .images) { Text(title) }
            .disabled(!enabled)
            .onChange(of: item) { _, picked in
                guard let picked else { return }
                // Libera a escolha para a mesma imagem poder ser escolhida de novo depois.
                item = nil
                load(picked)
            }
    }

    private func load(_ picked: PhotosPickerItem) {
        Task {
            guard let data = try? await picked.loadTransferable(type: Data.self) else { return }
            let mime = picked.supportedContentTypes.first?.preferredMIMEType ?? "image/jpeg"
            onPick(OutgoingFiles.shared.fromData(data: data, name: "image", mimeType: mime))
        }
    }
}

/// Segredos que a administração mostra (o link de redefinição de senha, o token do webhook) vão para a área de transferência só
/// deste aparelho, sem Handoff nem Área de Transferência Universal, e saem dela sozinhos em dois minutos.
enum AdminClipboard {
    static func copySecret(_ text: String) {
        UIPasteboard.general.setItems(
            [[UIPasteboard.typeAutomatic: text]],
            options: [.localOnly: true, .expirationDate: Date().addingTimeInterval(120)]
        )
    }
}

/// Um valor secreto de um [AdminSecretSheet]: o rótulo, o texto e os dois estados do botão de copiar.
struct AdminSecretField {
    let label: String
    let value: String
    let copyTitle: String
    let copiedTitle: String
}

/// Mostra um segredo de uso único (o link de redefinição de senha ou o token de um webhook novo): o texto, "Copiar" e "Fechar".
/// O texto não é selecionável de propósito, para a cópia passar sempre por [AdminClipboard]. [locked] impede fechar por um
/// deslize, para um toque sem querer não perder o único lugar onde o token aparece.
struct AdminSecretSheet: View {
    let title: String
    let message: String
    let fields: [AdminSecretField]
    let footnote: String?
    let locked: Bool
    let onClose: () -> Void
    @State private var copied: Set<String> = []

    var body: some View {
        NavigationStack {
            Form {
                Section { Text(message) }
                ForEach(fields, id: \.label) { field in
                    Section(field.label) {
                        Text(field.value).font(.system(.footnote, design: .monospaced))
                        Button(copied.contains(field.label) ? field.copiedTitle : field.copyTitle) {
                            AdminClipboard.copySecret(field.value)
                            copied.insert(field.label)
                        }
                    }
                }
                if let footnote {
                    Section { Text(footnote).font(.footnote).foregroundStyle(Brand.muted) }
                }
            }
            .navigationTitle(title)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) { Button(L("action_close"), action: onClose) }
            }
        }
        .interactiveDismissDisabled(locked)
    }
}
