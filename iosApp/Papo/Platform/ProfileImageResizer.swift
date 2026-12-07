import Foundation
import ImageIO
import Shared
import UIKit
import UniformTypeIdentifiers

/// A redução das imagens do perfil (avatar e banner) para o `IosImageReducer` do Kotlin, em memória e fora da thread
/// principal. Lê o tamanho já na orientação do EXIF, recorta a região pedida, reduz ao tamanho do tipo e recodifica em JPEG,
/// o que deixa para trás todos os metadados (a localização inclusive). Uma animação não se recorta: segue como veio se está
/// dentro dos limites do servidor e é recusada se não está.
final class ProfileImageResizer: NSObject, ImageResizer {
    private let queue = DispatchQueue(label: "chat.papo.mobile.resizer", qos: .userInitiated)

    func inspect(data: Data, completion: @escaping (SourceImageInfo?) -> Void) {
        queue.async { completion(Self.info(of: data)) }
    }

    func reduce(data: Data, kind: ProfileImageKind, crop: CropRequest?, completion: @escaping (ResizeResult) -> Void) {
        queue.async { completion(Self.reduce(data, kind: kind, crop: crop)) }
    }

    // MARK: - Leitura

    private static func info(of data: Data) -> SourceImageInfo? {
        guard let source = CGImageSourceCreateWithData(data as CFData, nil), CGImageSourceGetCount(source) > 0,
              let properties = CGImageSourceCopyPropertiesAtIndex(source, 0, nil) as? [CFString: Any],
              var width = properties[kCGImagePropertyPixelWidth] as? Int,
              var height = properties[kCGImagePropertyPixelHeight] as? Int else { return nil }
        // As orientações 5 a 8 do EXIF giram a imagem de lado: largura e altura trocam.
        if let orientation = properties[kCGImagePropertyOrientation] as? UInt32, orientation >= 5 {
            swap(&width, &height)
        }
        return SourceImageInfo(width: Int32(width), height: Int32(height), animated: CGImageSourceGetCount(source) > 1)
    }

    // MARK: - Redução

    private static func reduce(_ data: Data, kind: ProfileImageKind, crop: CropRequest?) -> ResizeResult {
        guard let source = CGImageSourceCreateWithData(data as CFData, nil), let info = info(of: data) else {
            return refused(ImageRefusal.notanimage)
        }
        let maxBytes = Int(kind.maxBytes)
        if info.animated {
            let fits = data.count <= maxBytes && max(Int(info.width), Int(info.height)) <= Int(kind.maxSide)
            guard fits else { return refused(ImageRefusal.animationtoolarge) }
            let type = (CGImageSourceGetType(source) as String?).flatMap { UTType($0) }
            return ResizeResult(
                data: data,
                mimeType: type?.preferredMIMEType ?? "image/gif",
                width: info.width,
                height: info.height,
                animated: true,
                refusal: nil
            )
        }
        guard let image = UIImage(data: data), let oriented = upright(image) else { return refused(ImageRefusal.notanimage) }
        let turned = rotate(oriented, quarterTurns: Int(crop?.quarterTurns ?? 0))
        guard let region = cropped(turned, crop: crop) else { return refused(ImageRefusal.notanimage) }

        // Reduz até o tamanho do tipo, sem aumentar uma imagem menor.
        let scale = min(1, CGFloat(kind.outWidth) / CGFloat(region.width), CGFloat(kind.outHeight) / CGFloat(region.height))
        let size = CGSize(width: max(1, (CGFloat(region.width) * scale).rounded()), height: max(1, (CGFloat(region.height) * scale).rounded()))
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        format.opaque = true
        let resized = UIGraphicsImageRenderer(size: size, format: format).image { _ in
            UIImage(cgImage: region).draw(in: CGRect(origin: .zero, size: size))
        }
        for quality in stride(from: 0.9, through: 0.5, by: -0.1) {
            if let jpeg = resized.jpegData(compressionQuality: quality), jpeg.count <= maxBytes {
                return ResizeResult(
                    data: jpeg,
                    mimeType: "image/jpeg",
                    width: Int32(size.width),
                    height: Int32(size.height),
                    animated: false,
                    refusal: nil
                )
            }
        }
        return refused(ImageRefusal.stilltooheavy)
    }

    /// A imagem desenhada na orientação certa, sem depender do EXIF dela.
    private static func upright(_ image: UIImage) -> CGImage? {
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        let size = CGSize(width: image.size.width * image.scale, height: image.size.height * image.scale)
        return UIGraphicsImageRenderer(size: size, format: format).image { _ in
            image.draw(in: CGRect(origin: .zero, size: size))
        }.cgImage
    }

    /// [quarterTurns] voltas de 90 graus no sentido horário, como o `CropRequest` descreve.
    private static func rotate(_ image: CGImage, quarterTurns: Int) -> CGImage {
        let turns = ((quarterTurns % 4) + 4) % 4
        guard turns != 0 else { return image }
        let sideways = turns % 2 == 1
        let size = CGSize(
            width: sideways ? CGFloat(image.height) : CGFloat(image.width),
            height: sideways ? CGFloat(image.width) : CGFloat(image.height)
        )
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        let rotated = UIGraphicsImageRenderer(size: size, format: format).image { context in
            let cg = context.cgContext
            cg.translateBy(x: size.width / 2, y: size.height / 2)
            cg.rotate(by: CGFloat(turns) * .pi / 2)
            cg.scaleBy(x: 1, y: -1)
            cg.draw(image, in: CGRect(x: -CGFloat(image.width) / 2, y: -CGFloat(image.height) / 2, width: CGFloat(image.width), height: CGFloat(image.height)))
        }
        return rotated.cgImage ?? image
    }

    /// A região de [crop] (de 0 a 1); sem recorte, a imagem inteira.
    private static func cropped(_ image: CGImage, crop: CropRequest?) -> CGImage? {
        guard let crop else { return image }
        let width = CGFloat(image.width)
        let height = CGFloat(image.height)
        let rect = CGRect(
            x: CGFloat(crop.left) * width,
            y: CGFloat(crop.top) * height,
            width: CGFloat(crop.width) * width,
            height: CGFloat(crop.height) * height
        ).integral.intersection(CGRect(x: 0, y: 0, width: width, height: height))
        guard rect.width >= 1, rect.height >= 1 else { return nil }
        return image.cropping(to: rect)
    }

    private static func refused(_ reason: ImageRefusal) -> ResizeResult {
        ResizeResult(data: nil, mimeType: "", width: 0, height: 0, animated: false, refusal: reason)
    }
}
