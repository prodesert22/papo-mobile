import PhotosUI
import Shared
import SwiftUI
import UniformTypeIdentifiers

/// O compositor: o texto e o cursor vão para o rascunho do `ChatViewModel`; as sugestões de `@` e `:`, a barra de
/// formatação e os limites dos anexos são as regras do Android (`ChatAssist`, `OutgoingRules`).
struct Composer: View {
    @ObservedObject var screen: ChatScreenModel
    let state: ChatUiState
    let canAttach: Bool
    let placeholder: String
    let users: [String: User]
    let emojiNames: [String: String]
    let messages: [Message]
    let everyoneAllowed: Bool

    @State private var photos: [PhotosPickerItem] = []
    @State private var choosingEmoji = false
    @State private var choosingPhotos = false
    @State private var choosingFiles = false
    @State private var writingEmbed = false
    @State private var takingPhoto = false

    private var vm: ChatViewModel { screen.viewModel }

    var body: some View {
        let suggestions = ChatAssist.shared.suggestions(
            session: screen.session,
            viewModel: vm,
            messages: messages,
            everyoneAllowed: everyoneAllowed
        )
        VStack(alignment: .leading, spacing: 6) {
            if let voice = screen.voice {
                VoiceBar(voice: voice, owner: vm.voiceOwner) { vm.sendVoice() }
            }
            if !suggestions.isEmpty {
                SuggestionList(
                    session: screen.session,
                    suggestions: suggestions,
                    emojis: screen.emojiImages,
                    onUser: { user in screen.apply(ChatAssist.shared.pickMention(viewModel: vm, user: user)) },
                    onEmoji: { emoji in screen.apply(ChatAssist.shared.pickEmoji(viewModel: vm, suggestion: emoji)) }
                )
            }
            if let editing = state.editing {
                banner(L("chat_editing"), detail: editing.content)
            } else if let reply = state.replyTo {
                let name = reply.externalAuthor?.name ?? reply.authorId.flatMap { users[$0]?.displayName } ?? L("chat_unknown_user")
                banner(L("chat_replying_to", name), detail: reply.content)
            }
            if let problem = state.attachProblem {
                Text(problemText(problem))
                    .font(.footnote)
                    .foregroundStyle(Brand.error)
                    .onTapGesture { vm.dismissAttachProblem() }
            }
            if !state.files.isEmpty {
                files
            }
            HStack(alignment: .bottom, spacing: 8) {
                if canAttach && state.editing == nil {
                    Menu {
                        if CameraPicker.available {
                            Button { takingPhoto = true } label: { Label(L("attach_camera"), systemImage: "camera") }
                        }
                        Button { choosingPhotos = true } label: { Label(L("attach_photo_video"), systemImage: "photo") }
                        Button { choosingFiles = true } label: { Label(L("attach_file"), systemImage: "doc") }
                        Button { writingEmbed = true } label: { Label(L("attach_embed"), systemImage: "rectangle.and.text.magnifyingglass") }
                    } label: {
                        Image(systemName: "plus.circle.fill").font(.title2)
                    }
                    .accessibilityLabel(L("chat_attach"))
                    .accessibilityIdentifier("chat.attach")
                }
                ComposerTextView(
                    text: screen.draft,
                    selection: screen.selection,
                    placeholder: placeholder,
                    onEdit: { text, range, previous, composing in
                        screen.typed(text, selection: range, previous: previous, composing: composing)
                    },
                    onSelection: { screen.selected($0) },
                    onSubmit: { if canSend { send() } },
                    onPasteImages: canAttach && state.editing == nil ? addPasted : nil
                )
                .background(Brand.surfaceVariant, in: RoundedRectangle(cornerRadius: 18))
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
            // Com um trecho selecionado, a barra de formatação aparece logo abaixo do campo, como no Android: acima dele fica o
            // menu de edição do sistema, que a cobriria.
            if screen.selection.length > 0 && !state.savingEdit {
                FormatBar(screen: screen)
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
            ExpressionPicker(
                emojiNames: emojiNames,
                emojis: screen.emojiImages,
                canSendLinks: state.editing == nil,
                onEmoji: { choice in
                    insert(choice)
                    choosingEmoji = false
                },
                onLink: { link in
                    if vm.sendLink(link: link) { choosingEmoji = false }
                },
                onClose: { choosingEmoji = false }
            )
        }
        .fullScreenCover(isPresented: $takingPhoto) {
            CameraPicker(onPhoto: { jpeg in
                takingPhoto = false
                vm.addFiles(picked: [OutgoingFiles.shared.fromData(data: jpeg, name: "foto-camera.jpg", mimeType: "image/jpeg")])
            }, onVideo: { movie in
                takingPhoto = false
                vm.addFiles(picked: [IosOutgoingVideos.shared.video(
                    data: movie,
                    name: "video-camera.mov",
                    mimeType: "video/quicktime",
                    transcoder: Transcoders.shared
                )])
            }, onCancel: { takingPhoto = false })
            .ignoresSafeArea()
        }
        .sheet(isPresented: $writingEmbed) {
            EmbedEditorView(screen: screen) { writingEmbed = false }
        }
        .fileImporter(isPresented: $choosingFiles, allowedContentTypes: [.item], allowsMultipleSelection: true) { result in
            if case let .success(urls) = result { addFiles(urls) }
        }
    }

    /// Os anexos escolhidos, cada um com a marca de spoiler e o botão de tirar.
    private var files: some View {
        VStack(alignment: .leading, spacing: 4) {
            compressAll
            fileChips
        }
    }

    /// "Comprimir todos" quando mais de um vídeo pode diminuir, como no Android: o tamanho vale para cada vídeo.
    @ViewBuilder
    private var compressAll: some View {
        let videos = state.files.filter { IosOutgoingVideos.shared.compressible(file: $0) && !IosOutgoingVideos.shared.compressed(file: $0) }
        if videos.count > 1 {
            Menu {
                Section(L("attach_compress_all_title")) {
                    ForEach(IosOutgoingVideos.shared.targets(), id: \.self) { target in
                        Button(L("attach_compress_option", Int(IosOutgoingVideos.shared.megabytes(target: target)))) {
                            vm.compressVideos(files: videos, target: target)
                        }
                    }
                }
                Text(L("attach_compress_all_note"))
            } label: {
                Label(L("attach_compress_all"), systemImage: "arrow.down.right.and.arrow.up.left").font(.footnote)
            }
        }
    }

    /// O estado da compressão de um vídeo, ou o menu para comprimir ou voltar ao original.
    @ViewBuilder
    private func compression(_ file: OutgoingFile) -> some View {
        if IosOutgoingVideos.shared.compressible(file: file) {
            let progress = Int(IosOutgoingVideos.shared.progress(state: state, file: file))
            if progress >= 0 || progress == -2 {
                HStack(spacing: 4) {
                    Text(progress == -2 ? L("attach_compress_waiting") : L("attach_compress_running", progress))
                        .font(.caption2)
                        .monospacedDigit()
                    Button { vm.cancelCompression(file: file) } label: { Image(systemName: "stop.circle") }
                        .accessibilityLabel(L("attach_compress_cancel"))
                }
            } else {
                if let key = IosOutgoingVideos.shared.failureKey(state: state, file: file) {
                    Text(L(key)).font(.caption2).foregroundStyle(Brand.error)
                }
                Menu {
                    if IosOutgoingVideos.shared.compressed(file: file) {
                        Button(L("attach_compress_restore", sizeText(IosOutgoingVideos.shared.originalSize(file: file)))) {
                            vm.restoreOriginal(file: file)
                        }
                    }
                    Section(L("attach_compress_title")) {
                        ForEach(IosOutgoingVideos.shared.targets(), id: \.self) { target in
                            let mb = Int(IosOutgoingVideos.shared.megabytes(target: target))
                            if IosOutgoingVideos.shared.shrinks(file: file, target: target) {
                                Button(L("attach_compress_option", mb)) { vm.compressVideos(files: [file], target: target) }
                            } else {
                                Text("\(L("attach_compress_option", mb)) · \(L("attach_compress_smaller"))")
                            }
                        }
                    }
                } label: {
                    Image(systemName: "arrow.down.right.and.arrow.up.left.circle")
                }
                .accessibilityLabel(L("attach_compress"))
            }
        }
    }

    private func sizeText(_ bytes: Int64) -> String {
        ByteCountFormatter.string(fromByteCount: bytes, countStyle: .file)
    }

    private var fileChips: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack {
                ForEach(Array(state.files.enumerated()), id: \.offset) { _, file in
                    let spoiler = state.spoilerFiles.contains(file)
                    HStack(spacing: 6) {
                        Image(systemName: "paperclip")
                        Text(file.name).lineLimit(1)
                        LocationNotice(file: file)
                        compression(file)
                        if spoiler {
                            Text(L("attach_spoiler_badge")).font(.caption2.weight(.semibold)).foregroundStyle(Brand.accent)
                        }
                        Button { vm.toggleSpoiler(file: file) } label: {
                            Image(systemName: spoiler ? "eye.slash.fill" : "eye.slash")
                        }
                        .accessibilityLabel(spoiler ? L("attach_spoiler_unmark") : L("attach_spoiler_mark"))
                        Button { vm.removeFile(file: file) } label: { Image(systemName: "xmark.circle.fill") }
                            .accessibilityLabel(L("ios_attach_remove"))
                    }
                    .font(.footnote)
                    .padding(.horizontal, 8)
                    .padding(.vertical, 4)
                    .background(Brand.surfaceVariant, in: Capsule())
                }
            }
        }
    }

    private var canSend: Bool {
        let hasText = !screen.draft.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        return !state.savingEdit && (hasText || !state.files.isEmpty) && state.filesReady
    }

    /// Põe o emoji no cursor: o Unicode, ou `:nome:` do servidor, que todos os clientes Papo mostram como a imagem.
    private func insert(_ choice: EmojiChoice) {
        let piece: String
        switch choice {
        case let .unicode(char): piece = char
        case let .server(_, name): piece = ":\(name):"
        }
        screen.apply(ChatAssist.shared.insert(viewModel: vm, text: piece))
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

    private func addPasted(_ pasted: [(Data, UTType)]) {
        let files = pasted.enumerated().map { index, item in
            PickedFile.outgoing(data: item.0, type: item.1, index: index + 1)
        }
        if !files.isEmpty { vm.addFiles(picked: files) }
    }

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
        // Um vídeo pode ser comprimido antes do envio, como no Android.
        if type.conforms(to: .movie) {
            return IosOutgoingVideos.shared.video(
                data: data,
                name: "\(base)-\(index).\(ext)",
                mimeType: type.preferredMIMEType ?? "video/mp4",
                transcoder: Transcoders.shared
            )
        }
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

/// As sugestões no cursor: pessoas (com o `@everyone` na frente, quando cabe) ou emojis.
private struct SuggestionList: View {
    let session: AccountSession
    let suggestions: ComposerSuggestions
    @ObservedObject var emojis: EmojiImages
    let onUser: (User?) -> Void
    let onEmoji: (EmojiSuggestion) -> Void

    var body: some View {
        if !suggestions.emojis.isEmpty {
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 6) {
                    ForEach(Array(suggestions.emojis.enumerated()), id: \.offset) { _, emoji in
                        Button { onEmoji(emoji) } label: {
                            HStack(spacing: 4) {
                                if let unicode = emoji.unicode {
                                    Text(unicode.char_)
                                } else if let server = emoji.server, let image = emojis.image(server.id) {
                                    Image(uiImage: image).resizable().scaledToFit().frame(width: 20, height: 20)
                                }
                                Text(":\(emoji.label):").font(.footnote).foregroundStyle(Brand.muted)
                            }
                            .padding(.horizontal, 8)
                            .padding(.vertical, 4)
                            .background(Brand.surfaceVariant, in: Capsule())
                        }
                        .buttonStyle(.plain)
                        .accessibilityIdentifier("suggestion.emoji")
                    }
                }
            }
        } else {
            ScrollView {
                VStack(alignment: .leading, spacing: 0) {
                    if suggestions.everyone {
                        Button { onUser(nil) } label: {
                            HStack {
                                Image(systemName: "person.3.fill").frame(width: 28)
                                Text("@everyone").font(.subheadline.weight(.semibold))
                                Text(L("mention_everyone_hint")).font(.caption).foregroundStyle(Brand.muted)
                                Spacer()
                            }
                            .padding(.vertical, 6)
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                    }
                    ForEach(suggestions.users, id: \.id) { user in
                        Button { onUser(user) } label: {
                            HStack(spacing: 8) {
                                Avatar(session: session, user: user, name: user.displayName, size: 28)
                                    .overlay(alignment: .bottomTrailing) { PresenceDot(session: session, userId: user.id) }
                                Text(user.displayName).font(.subheadline.weight(.semibold)).lineLimit(1)
                                Text("@\(user.username)").font(.caption).foregroundStyle(Brand.muted).lineLimit(1)
                                Spacer()
                            }
                            .padding(.vertical, 4)
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                        .accessibilityIdentifier("suggestion.user")
                    }
                }
            }
            .frame(maxHeight: 200)
            .fixedSize(horizontal: false, vertical: true)
        }
    }
}

/// A barra de formatação do trecho selecionado: as mesmas marcas do Android (`MarkdownFormat`), cada uma liga ou desliga.
private struct FormatBar: View {
    @ObservedObject var screen: ChatScreenModel

    var body: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 4) {
                ForEach(Array(ChatAssist.shared.formats().enumerated()), id: \.offset) { _, format in
                    let on = ChatAssist.shared.isFormatted(viewModel: screen.viewModel, format: format)
                    Button {
                        screen.apply(ChatAssist.shared.toggle(viewModel: screen.viewModel, format: format))
                    } label: {
                        Image(systemName: Self.icon(format))
                            .frame(width: 34, height: 30)
                            .background(on ? Brand.accent.opacity(0.25) : Color.clear, in: RoundedRectangle(cornerRadius: 6))
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(Self.label(format))
                    .accessibilityAddTraits(on ? .isSelected : [])
                }
            }
        }
    }

    static func icon(_ format: MarkdownFormat) -> String {
        switch format {
        case MarkdownFormat.spoiler: return "eye.slash"
        case MarkdownFormat.bold: return "bold"
        case MarkdownFormat.italic: return "italic"
        case MarkdownFormat.strike: return "strikethrough"
        case MarkdownFormat.code: return "chevron.left.forwardslash.chevron.right"
        case MarkdownFormat.codeblock: return "curlybraces"
        case MarkdownFormat.quote: return "text.quote"
        case MarkdownFormat.link: return "link"
        case MarkdownFormat.bullets: return "list.bullet"
        default: return "list.number"
        }
    }

    static func label(_ format: MarkdownFormat) -> String {
        switch format {
        case MarkdownFormat.spoiler: return L("format_spoiler")
        case MarkdownFormat.bold: return L("format_bold")
        case MarkdownFormat.italic: return L("format_italic")
        case MarkdownFormat.strike: return L("format_strike")
        case MarkdownFormat.code: return L("format_code")
        case MarkdownFormat.codeblock: return L("format_code_block")
        case MarkdownFormat.quote: return L("format_quote")
        case MarkdownFormat.link: return L("format_link")
        case MarkdownFormat.bullets: return L("format_bullets")
        default: return L("format_numbers")
        }
    }
}

/// O ponto de presença no canto do avatar: verde conectado, amarelo ausente, vermelho não perturbe; nada desconectado.
struct PresenceDot: View {
    let session: AccountSession
    let userId: String
    var size: CGFloat = 10

    var body: some View {
        if let status = ChatAssist.shared.status(session: session, userId: userId), status != "offline" {
            Circle()
                .fill(Self.color(status))
                .frame(width: size, height: size)
                .overlay(Circle().stroke(Brand.background, lineWidth: 2))
                .accessibilityHidden(true)
        }
    }

    static func color(_ status: String) -> Color {
        switch status {
        case "idle": return .yellow
        case "dnd": return .red
        default: return .green
        }
    }
}

/// O compressor de vídeo do app (um só, como o codificador do aparelho).
enum Transcoders {
    static let shared = AVVideoTranscoder()
}
