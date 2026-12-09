import AVFoundation
import ImageIO
import Shared
import SwiftUI
import UIKit

/// As prévias dos anexos pendentes: a miniatura de uma foto ou de um vídeo, lida do próprio arquivo (só em memória, regra 8).
enum AttachmentPreviews {
    /// O maior vídeo que se lê inteiro para tirar o quadro da miniatura (o MP4 pode ter o índice no fim do arquivo, e o
    /// AVFoundation precisa dele). Um vídeo maior fica com o ícone, em vez de uma segunda cópia grande na memória.
    static let maxVideoBytes = 64 * 1024 * 1024

    /// A miniatura de [file] com o lado maior de até [maxPixel] pixels, ou nil (arquivo que não abre, formato que o sistema não
    /// decodifica, vídeo grande demais): o cartão fica com o ícone do tipo.
    static func image(for file: OutgoingFile, maxPixel: Int) async -> UIImage? {
        guard !file.unavailable else { return nil }
        let isVideo = file.mimeType.lowercased().hasPrefix("video/")
        let limit = isVideo ? maxVideoBytes : Int(PendingPreviewKt.PREVIEW_MAX_BYTES)
        guard let data = try? await ComposerPreviews.shared.bytes(file: file, maxBytes: Int32(clamping: limit)) else { return nil }
        let name = file.name
        let mime = file.mimeType
        return await Task.detached(priority: .utility) { () async -> UIImage? in
            if isVideo { return await AttachmentPreviews.poster(of: data, name: name, mimeType: mime, maxPixel: maxPixel) }
            return AttachmentPreviews.thumbnail(of: data, maxPixel: maxPixel)
        }.value
    }

    /// A imagem de [data] reduzida para [maxPixel], já em pé pela orientação do EXIF. O ImageIO lê só o que precisa.
    static func thumbnail(of data: Data, maxPixel: Int) -> UIImage? {
        let sourceOptions: [CFString: Any] = [kCGImageSourceShouldCache: false]
        guard let source = CGImageSourceCreateWithData(data as CFData, sourceOptions as CFDictionary) else { return nil }
        let options: [CFString: Any] = [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            kCGImageSourceCreateThumbnailWithTransform: true,
            kCGImageSourceShouldCacheImmediately: true,
            kCGImageSourceThumbnailMaxPixelSize: maxPixel,
        ]
        return CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary).map(UIImage.init(cgImage:))
    }

    /// O primeiro quadro do vídeo de [data], lido da memória (o `MemoryAsset` serve os bytes ao AVFoundation sem arquivo).
    static func poster(of data: Data, name: String, mimeType: String, maxPixel: Int) async -> UIImage? {
        let memory = MemoryAsset(data: data, fileName: name, mimeType: mimeType)
        let generator = AVAssetImageGenerator(asset: memory.asset)
        generator.appliesPreferredTrackTransform = true
        generator.maximumSize = CGSize(width: maxPixel, height: maxPixel)
        // O quadro-chave mais perto basta, e é o mais barato de decodificar.
        generator.requestedTimeToleranceBefore = .positiveInfinity
        generator.requestedTimeToleranceAfter = .positiveInfinity
        defer { withExtendedLifetime(memory) {} }
        guard let result = try? await generator.image(at: .zero) else { return nil }
        return UIImage(cgImage: result.image)
    }
}

/// Os anexos escolhidos e ainda não enviados, numa fileira que rola, como a bandeja do Android: miniatura de 72 pt para foto e
/// vídeo (com o selo GIF, o olho do spoiler, o ✕ e, no vídeo, o tamanho e a compressão) e nome com tamanho para o resto.
struct AttachmentTray: View {
    let vm: ChatViewModel
    let state: ChatUiState

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            CompressAllMenu(vm: vm, state: state)
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(alignment: .top, spacing: 8) {
                    // A chave é o arquivo como foi escolhido: o vídeo comprimido continua no cartão do original.
                    ForEach(state.files, id: \.source) { file in
                        let spoiler = state.spoilerFiles.contains(file)
                        if file.isVisualMedia() && !file.unavailable {
                            PreviewCard(vm: vm, state: state, file: file, spoiler: spoiler)
                        } else {
                            FileCard(vm: vm, file: file, spoiler: spoiler)
                        }
                    }
                }
            }
        }
    }
}

/// O fundo do que fica por cima de uma miniatura, que pode ter qualquer cor.
private let previewScrim = Color.black.opacity(0.55)

/// Foto ou vídeo: a miniatura com o selo, o olho e o ✕ por cima e, quando a foto traz a localização, o aviso ao lado.
private struct PreviewCard: View {
    let vm: ChatViewModel
    let state: ChatUiState
    let file: OutgoingFile
    let spoiler: Bool

    @Environment(\.displayScale) private var displayScale
    @State private var image: UIImage?
    @State private var hasLocation = false

    private static let side: CGFloat = 72

    private var isVideo: Bool { file.mimeType.lowercased().hasPrefix("video/") }

    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            HStack(spacing: 0) {
                picture
                if hasLocation { locationNotice }
            }
            .frame(height: Self.side)
            .background(Brand.surfaceVariant)
            .clipShape(RoundedRectangle(cornerRadius: 12))
            if let key = IosOutgoingVideos.shared.failureKey(state: state, file: file) {
                Text(L(key)).font(.caption2).foregroundStyle(Brand.error).frame(width: Self.side, alignment: .leading)
            }
        }
        // Do original: o vídeo comprimido tem a mesma miniatura, e a leitura não se repete a cada compressão.
        .task(id: file.source) {
            let pixels = Int(Self.side * max(displayScale, 1))
            if let loaded = await AttachmentPreviews.image(for: file.source, maxPixel: pixels) { image = loaded }
        }
        .task(id: file.source) {
            hasLocation = (try? await IosMediaRules.shared.carriesLocation(file: file))?.boolValue ?? false
        }
    }

    private var picture: some View {
        ZStack {
            if let image {
                Image(uiImage: image).resizable().scaledToFill().frame(width: Self.side, height: Self.side).clipped()
            } else {
                Image(systemName: isVideo ? "video.fill" : "photo").font(.title3).foregroundStyle(Brand.muted)
            }
            if spoiler {
                previewScrim
                Text(L("attach_spoiler_badge")).font(.caption2.weight(.bold)).foregroundStyle(.white)
                    .padding(.horizontal, 4).padding(.vertical, 1).background(previewScrim, in: RoundedRectangle(cornerRadius: 4))
            }
        }
        .frame(width: Self.side, height: Self.side)
        .overlay(alignment: .bottomLeading) {
            if file.isGif() {
                Text(L("attach_badge_gif")).font(.caption2.weight(.bold)).foregroundStyle(.white)
                    .padding(.horizontal, 4).padding(.vertical, 1).background(previewScrim, in: RoundedRectangle(cornerRadius: 4))
                    .padding(4)
            }
        }
        .overlay(alignment: .bottomTrailing) {
            if IosOutgoingVideos.shared.compressible(file: file) {
                VideoCompression(vm: vm, state: state, file: file)
                    .padding(.horizontal, 5).padding(.vertical, 2)
                    .background(previewScrim, in: Capsule())
                    .foregroundStyle(.white)
                    .tint(.white)
                    .padding(3)
            }
        }
        .overlay(alignment: .topLeading) {
            RoundOverlayButton(
                systemName: spoiler ? "eye.slash.fill" : "eye",
                label: spoiler ? L("attach_spoiler_unmark") : L("attach_spoiler_mark"),
                on: spoiler
            ) { vm.toggleSpoiler(file: file) }
            .padding(4)
        }
        .overlay(alignment: .topTrailing) {
            RoundOverlayButton(systemName: "xmark", label: L("ios_attach_remove"), on: false) { vm.removeFile(file: file) }
                .padding(4)
        }
    }

    /// O aviso de que a foto traz a localização, ao lado da miniatura (ela sai do arquivo no envio).
    private var locationNotice: some View {
        VStack(alignment: .leading, spacing: 2) {
            Image(systemName: "location.slash.fill").font(.caption).foregroundStyle(Brand.error)
            Text(L("attach_location_removed")).font(.caption2).lineLimit(3)
        }
        .frame(width: 112, alignment: .leading)
        .padding(.horizontal, 8)
    }
}

/// O olho e o ✕ de uma miniatura: fundo escuro e ícone branco valem sobre qualquer foto, nos dois temas. Ligado, o olho fica na
/// cor de destaque do tema, que se vê sobre qualquer foto.
private struct RoundOverlayButton: View {
    let systemName: String
    let label: String
    let on: Bool
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Image(systemName: systemName)
                .font(.system(size: 13, weight: .semibold))
                .foregroundStyle(on ? Brand.onAccent : Color.white)
                .frame(width: 28, height: 28)
                .background(on ? Brand.accent : previewScrim, in: Circle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(label)
    }
}

/// Qualquer outro arquivo, ou o que o provedor já perdeu: o nome, o tamanho (ou o aviso de que ficou indisponível) e o ✕.
private struct FileCard: View {
    let vm: ChatViewModel
    let file: OutgoingFile
    let spoiler: Bool

    var body: some View {
        HStack(spacing: 6) {
            VStack(alignment: .leading, spacing: 1) {
                Text(file.name).font(.footnote.weight(.medium)).lineLimit(1).truncationMode(.middle)
                if file.unavailable {
                    Text(L("attach_unavailable")).font(.caption2).foregroundStyle(Brand.error)
                } else if spoiler {
                    Text(L("attach_spoiler_badge")).font(.caption2.weight(.bold)).foregroundStyle(Brand.accent)
                } else if let size = file.size?.int64Value {
                    Text(ByteCountFormatter.string(fromByteCount: size, countStyle: .file)).font(.caption2).foregroundStyle(Brand.muted)
                }
            }
            .frame(width: 140, alignment: .leading)
            // Um arquivo que o provedor perdeu não vai: marcá-lo não serve.
            if !file.unavailable {
                Button { vm.toggleSpoiler(file: file) } label: {
                    Image(systemName: spoiler ? "eye.slash.fill" : "eye").foregroundStyle(spoiler ? Brand.accent : Brand.muted)
                }
                .buttonStyle(.plain)
                .accessibilityLabel(spoiler ? L("attach_spoiler_unmark") : L("attach_spoiler_mark"))
            }
            Button { vm.removeFile(file: file) } label: { Image(systemName: "xmark.circle.fill").foregroundStyle(Brand.muted) }
                .buttonStyle(.plain)
                .accessibilityLabel(L("ios_attach_remove"))
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 8)
        .background(spoiler ? Brand.accent.opacity(0.2) : Brand.surfaceVariant, in: RoundedRectangle(cornerRadius: 10))
    }
}

/// "Comprimir todos" quando mais de um vídeo pode diminuir, como no Android: o tamanho vale para cada vídeo.
private struct CompressAllMenu: View {
    let vm: ChatViewModel
    let state: ChatUiState

    var body: some View {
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
}

/// O tamanho de um vídeo e o que se faz com ele: o progresso da compressão com o botão de parar, ou o menu para comprimir ou
/// voltar ao original.
private struct VideoCompression: View {
    let vm: ChatViewModel
    let state: ChatUiState
    let file: OutgoingFile

    var body: some View {
        let progress = Int(IosOutgoingVideos.shared.progress(state: state, file: file))
        if progress >= 0 || progress == -2 {
            HStack(spacing: 4) {
                Text(progress == -2 ? L("attach_compress_waiting") : L("attach_compress_running", progress))
                    .font(.caption2)
                    .monospacedDigit()
                    .lineLimit(1)
                    .minimumScaleFactor(0.6)
                Button { vm.cancelCompression(file: file) } label: { Image(systemName: "stop.circle").font(.caption2) }
                    .buttonStyle(.plain)
                    .accessibilityLabel(L("attach_compress_cancel"))
            }
        } else {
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
                HStack(spacing: 3) {
                    Text(sizeText(file.size?.int64Value ?? 0)).font(.caption2).monospacedDigit().lineLimit(1)
                    Image(systemName: "arrow.down.right.and.arrow.up.left").font(.caption2)
                }
            }
            .accessibilityLabel(L("attach_compress"))
        }
    }

    private func sizeText(_ bytes: Int64) -> String {
        ByteCountFormatter.string(fromByteCount: bytes, countStyle: .file)
    }
}
