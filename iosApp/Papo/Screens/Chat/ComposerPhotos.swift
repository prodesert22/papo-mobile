import ImageIO
import Shared
import UIKit
import UniformTypeIdentifiers

/// Deixa em pé, e sem metadados, a foto que vai ser enviada, como o `PhotoNormalizer` do Android: o servidor gera a miniatura sem
/// olhar a orientação do EXIF, então uma foto de retrato gravada deitada (pixels de paisagem mais a orientação 6) apareceria de
/// lado. A foto é redesenhada em memória (nada vai para o disco) e recodificada em JPEG, que não leva nenhum metadado: nem a
/// orientação nem a localização. Uma foto que já está em pé segue como veio (o envio comum tira a localização dela).
enum UprightPhoto {
    /// A qualidade do JPEG regravado: a mesma do Android, alta o bastante para não se notar a segunda compressão.
    static let quality: CGFloat = 0.92

    /// Mais pixels que isto (50 megapixels, 200 MB decodificados) a foto segue como veio, como no Android.
    static let maxPixels = 50_000_000

    /// A orientação do EXIF (1 a 8) que manda girar os pixels para a foto ficar em pé; 1 quando não há, não é legível ou está
    /// fora de 1 a 8. Lê só o cabeçalho, sem decodificar a imagem.
    static func orientation(of data: Data) -> Int {
        guard let source = CGImageSourceCreateWithData(data as CFData, nil),
              let properties = CGImageSourceCopyPropertiesAtIndex(source, 0, nil) as? [CFString: Any],
              let value = properties[kCGImagePropertyOrientation] as? Int,
              (1...8).contains(value) else { return 1 }
        return value
    }

    /// Este JPEG precisa ser regravado em pé? É a regra comum (`needsUpright`): orientação de 2 a 8 e até 20 MB.
    static func needsRewrite(jpeg data: Data) -> Bool {
        UprightPhotoKt.needsUpright(
            mimeType: "image/jpeg",
            orientation: Int32(orientation(of: data)),
            size: KotlinLong(value: Int64(data.count))
        )
    }

    /// O JPEG de [data] com a orientação aplicada aos pixels e sem metadados; nil se não abre ou tem pixels demais.
    static func rewrite(_ data: Data) -> Data? {
        guard let source = CGImageSourceCreateWithData(data as CFData, nil),
              let properties = CGImageSourceCopyPropertiesAtIndex(source, 0, nil) as? [CFString: Any],
              let width = properties[kCGImagePropertyPixelWidth] as? Int,
              let height = properties[kCGImagePropertyPixelHeight] as? Int,
              width > 0, height > 0, width * height <= maxPixels,
              let image = UIImage(data: data) else { return nil }
        return encode(image, quality: quality)
    }

    /// [image] redesenhada em pé (o `draw` aplica a orientação dela aos pixels), no tamanho dela em pixels e sem metadados, em JPEG.
    static func encode(_ image: UIImage, quality: CGFloat) -> Data? {
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        format.opaque = true
        // A faixa padrão (sRGB de 8 bits): a automática daria quatro bytes a mais por pixel nos aparelhos de tela ampla.
        format.preferredRange = .standard
        let upright = UIGraphicsImageRenderer(size: image.size, format: format).image { _ in image.draw(at: .zero) }
        return upright.jpegData(compressionQuality: quality)
    }

    /// O JPEG em pé que vai no lugar de [data] (do tipo [type]), ou nil quando a foto segue como veio: uma foto HEIC ou HEIF do
    /// iPhone vira JPEG, o formato que todos os clientes Papo mostram, e um JPEG girado é regravado. Outros formatos não mudam.
    static func upright(_ data: Data, type: UTType) -> Data? {
        if type.conforms(to: .heic) || type.conforms(to: .heif) { return rewrite(data) }
        if type.conforms(to: .jpeg), needsRewrite(jpeg: data) { return rewrite(data) }
        return nil
    }
}
