import AVFoundation
import Foundation
import UniformTypeIdentifiers

/// Um vídeo ou áudio que o AVPlayer lê da memória: os bytes vêm já decifrados do cache da conta e não vão para o disco em
/// claro (AGENTS.md, regra 8). O AVPlayer pede trechos pelo esquema `papo-memoria://`, e este carregador os entrega.
final class MemoryAsset: NSObject, AVAssetResourceLoaderDelegate {
    let asset: AVURLAsset
    private let data: Data
    private let contentType: String
    private let queue = DispatchQueue(label: "chat.papo.mobile.memory-asset")

    init(data: Data, fileName: String, mimeType: String) {
        self.data = data
        let ext = (fileName as NSString).pathExtension
        let type = UTType(mimeType: mimeType) ?? UTType(filenameExtension: ext) ?? .movie
        contentType = type.identifier
        // A extensão ajuda o AVFoundation a reconhecer o contêiner; o caminho não aponta para arquivo nenhum.
        let suffix = type.preferredFilenameExtension ?? (ext.isEmpty ? "mp4" : ext)
        asset = AVURLAsset(url: URL(string: "papo-memoria://midia/\(UUID().uuidString).\(suffix)")!)
        super.init()
        asset.resourceLoader.setDelegate(self, queue: queue)
    }

    func resourceLoader(
        _ resourceLoader: AVAssetResourceLoader,
        shouldWaitForLoadingOfRequestedResource loadingRequest: AVAssetResourceLoadingRequest
    ) -> Bool {
        if let information = loadingRequest.contentInformationRequest {
            information.contentType = contentType
            information.contentLength = Int64(data.count)
            information.isByteRangeAccessSupported = true
        }
        if let request = loadingRequest.dataRequest {
            let start = Int(request.requestedOffset)
            let wanted = request.requestsAllDataToEndOfResource ? data.count - start : request.requestedLength
            let end = min(data.count, start + max(0, wanted))
            if start < end {
                request.respond(with: data.subdata(in: start..<end))
            }
        }
        loadingRequest.finishLoading()
        return true
    }
}
