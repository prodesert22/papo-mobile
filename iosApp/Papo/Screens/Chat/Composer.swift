import PhotosUI
import Shared
import SwiftUI
import UniformTypeIdentifiers

/// O compositor: o texto vai para o rascunho do `ChatViewModel`; os arquivos escolhidos são lidos para a memória e entram
/// pelas mesmas regras de limite do Android.
struct Composer: View {
    @ObservedObject var screen: ChatScreenModel
    let state: ChatUiState
    let canAttach: Bool
    let placeholder: String
    let users: [String: User]
    let emojiNames: [String: String]

    @State private var photos: [PhotosPickerItem] = []
    @State private var choosingEmoji = false
    @State private var choosingPhotos = false
    @State private var choosingFiles = false
    @FocusState private var focused: Bool

    private var vm: ChatViewModel { screen.viewModel }

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            if let voice = screen.voice {
                VoiceBar(voice: voice, owner: vm.voiceOwner) { vm.sendVoice() }
            }
            if let editing = state.editing {
                banner(L("chat_editing"), detail: editing.content)
            } else if let reply = state.replyTo {
                let name = reply.authorId.flatMap { users[$0]?.displayName } ?? L("chat_unknown_user")
                banner(L("chat_replying_to", name), detail: reply.content)
            }
            if let problem = state.attachProblem {
                Text(problemText(problem))
                    .font(.footnote)
                    .foregroundStyle(Brand.error)
                    .onTapGesture { vm.dismissAttachProblem() }
            }
            if !state.files.isEmpty {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack {
                        ForEach(Array(state.files.enumerated()), id: \.offset) { _, file in
                            HStack(spacing: 4) {
                                Image(systemName: "paperclip")
                                Text(file.name).lineLimit(1)
                                Button { vm.removeFile(file: file) } label: { Image(systemName: "xmark.circle.fill") }
                            }
                            .font(.footnote)
                            .padding(.horizontal, 8)
                            .padding(.vertical, 4)
                            .background(Brand.surfaceVariant, in: Capsule())
                        }
                    }
                }
            }
            HStack(alignment: .bottom, spacing: 8) {
                if canAttach && state.editing == nil {
                    Menu {
                        Button { choosingPhotos = true } label: { Label(L("attach_photo_video"), systemImage: "photo") }
                        Button { choosingFiles = true } label: { Label(L("attach_file"), systemImage: "doc") }
                    } label: {
                        Image(systemName: "plus.circle.fill").font(.title2)
                    }
                    .accessibilityLabel(L("chat_attach"))
                    .accessibilityIdentifier("chat.attach")
                }
                TextField(placeholder, text: Binding(get: { screen.draft }, set: { text in
                    screen.draft = text
                    screen.typed(text)
                }), axis: .vertical)
                    .lineLimit(1...6)
                    .focused($focused)
                    .padding(.horizontal, 12)
                    .padding(.vertical, 8)
                    .background(Brand.surfaceVariant, in: RoundedRectangle(cornerRadius: 18))
                    .accessibilityIdentifier("chat.composer")
                Button { choosingEmoji = true } label: {
                    Image(systemName: "face.smiling").font(.title2)
                }
                .accessibilityLabel(L("chat_emoji"))
                .accessibilityIdentifier("chat.emoji")
                if let voice = screen.voice, state.editing == nil, state.files.isEmpty,
                   screen.draft.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                    MicButton(voice: voice, owner: vm.voiceOwner)
                }
                Button(action: send) {
                    if state.savingEdit {
                        ProgressView()
                    } else {
                        Image(systemName: state.editing != nil ? "checkmark.circle.fill" : "arrow.up.circle.fill").font(.title2)
                    }
                }
                .disabled(!canSend)
                .accessibilityLabel(L("chat_send"))
                .accessibilityIdentifier("chat.send")
            }
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 8)
        .background(.bar)
        .photosPicker(isPresented: $choosingPhotos, selection: $photos, maxSelectionCount: Int(OutgoingRulesKt.MAX_ATTACHMENTS), matching: .any(of: [.images, .videos]))
        .onChange(of: photos) { _, items in
            guard !items.isEmpty else { return }
            photos = []
            Task { await addPhotos(items) }
        }
        .sheet(isPresented: $choosingEmoji) {
            EmojiPicker(emojiNames: emojiNames, emojis: screen.emojiImages, onPick: { choice in
                insert(choice)
                choosingEmoji = false
            }, onClose: { choosingEmoji = false })
        }
        .fileImporter(isPresented: $choosingFiles, allowedContentTypes: [.item], allowsMultipleSelection: true) { result in
            if case let .success(urls) = result { addFiles(urls) }
        }
    }

    private var canSend: Bool {
        let hasText = !screen.draft.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        return !state.savingEdit && (hasText || !state.files.isEmpty) && state.filesReady
    }

    /// Põe o emoji no fim do rascunho (o campo do SwiftUI não informa o cursor): o Unicode, ou `:nome:` do servidor, que
    /// todos os clientes Papo mostram como a imagem.
    private func insert(_ choice: EmojiChoice) {
        let piece: String
        switch choice {
        case let .unicode(char): piece = char
        case let .server(_, name): piece = ":\(name):"
        }
        let current = screen.draft
        let separator = current.isEmpty || current.hasSuffix(" ") ? "" : " "
        let text = current + separator + piece
        screen.draft = text
        screen.typed(text)
    }

    private func send() {
        vm.submit()
        screen.syncDraft()
    }

    private func banner(_ title: String, detail: String) -> some View {
        HStack {
            VStack(alignment: .leading, spacing: 2) {
                Text(title).font(.caption.weight(.semibold)).foregroundStyle(Brand.accent)
                Text(detail).font(.caption).foregroundStyle(Brand.muted).lineLimit(1)
            }
            Spacer()
            Button {
                vm.cancelContext()
                screen.syncDraft()
            } label: { Image(systemName: "xmark") }
                .accessibilityLabel(L("action_cancel"))
        }
    }

    private func problemText(_ problem: AttachmentProblem) -> String {
        switch problem {
        case let large as AttachmentProblemFileTooLarge:
            return L("attach_problem_file_too_large", large.name, "\(OutgoingRulesKt.MAX_ATTACHMENT_MB)")
        case is AttachmentProblemTotalTooLarge:
            return L("attach_problem_total_too_large", "\(OutgoingRulesKt.MAX_ATTACHMENTS_TOTAL_MB)")
        default:
            return L("attach_problem_too_many", "\(OutgoingRulesKt.MAX_ATTACHMENTS)")
        }
    }

    // MARK: - Arquivos escolhidos

    private func addPhotos(_ items: [PhotosPickerItem]) async {
        var files: [OutgoingFile] = []
        for (index, item) in items.enumerated() {
            guard let data = try? await item.loadTransferable(type: Data.self) else { continue }
            let type = item.supportedContentTypes.first ?? .data
            files.append(PickedFile.outgoing(data: data, type: type, index: index + 1))
        }
        if !files.isEmpty { vm.addFiles(picked: files) }
    }

    private func addFiles(_ urls: [URL]) {
        var files: [OutgoingFile] = []
        for url in urls {
            let scoped = url.startAccessingSecurityScopedResource()
            defer { if scoped { url.stopAccessingSecurityScopedResource() } }
            guard let data = try? Data(contentsOf: url) else { continue }
            let type = UTType(filenameExtension: url.pathExtension) ?? .data
            files.append(OutgoingFiles.shared.fromData(
                data: data,
                name: url.lastPathComponent,
                mimeType: type.preferredMIMEType ?? "application/octet-stream"
            ))
        }
        if !files.isEmpty { vm.addFiles(picked: files) }
    }
}

enum PickedFile {
    /// Uma foto ou um vídeo da galeria. A foto HEIC do iPhone vira JPEG, o formato que todos os clientes Papo mostram; ao ser
    /// redesenhada ela também deixa para trás os metadados, a localização incluída.
    static func outgoing(data: Data, type: UTType, index: Int) -> OutgoingFile {
        if type.conforms(to: .heic) || type.conforms(to: .heif), let image = UIImage(data: data), let jpeg = image.jpegData(compressionQuality: 0.9) {
            return OutgoingFiles.shared.fromData(data: jpeg, name: "foto-\(index).jpg", mimeType: "image/jpeg")
        }
        let ext = type.preferredFilenameExtension ?? "bin"
        let base = type.conforms(to: .movie) ? "video" : (type.conforms(to: .image) ? "foto" : "arquivo")
        return OutgoingFiles.shared.fromData(
            data: data,
            name: "\(base)-\(index).\(ext)",
            mimeType: type.preferredMIMEType ?? "application/octet-stream"
        )
    }
}

/// O botão de gravar áudio: só com a gravação parada (com uma em curso ou em revisão, a barra de voz tem os controles).
private struct MicButton: View {
    let voice: VoiceRecording
    let owner: String
    @StateObject private var state: FlowValue<VoiceRecordingState?>

    init(voice: VoiceRecording, owner: String) {
        self.voice = voice
        self.owner = owner
        _state = StateObject(wrappedValue: FlowValue(voice.state) { $0 as? VoiceRecordingState })
    }

    var body: some View {
        if state.value is VoiceRecordingStateIdle || state.value == nil {
            Button { voice.start(owner: owner) } label: {
                Image(systemName: "mic.circle.fill").font(.title2)
            }
            .accessibilityLabel(L("attach_voice"))
            .accessibilityIdentifier("chat.voice")
        }
    }
}
