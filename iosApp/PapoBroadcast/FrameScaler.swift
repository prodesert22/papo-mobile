import CoreGraphics
import CoreImage
import CoreVideo

/// Reduz os quadros da tela para o tamanho que se transmite (no máximo [maxSide] no lado maior), em BGRA. A extensão tem uns
/// 50 MB de memória: um só buffer de saída é reaproveitado a cada quadro, e o `CIContext` (na GPU, no aparelho) faz a conversão do
/// formato de vídeo do ReplayKit para BGRA junto com a redução.
final class FrameScaler {
    private let maxSide: CGFloat
    private let context = CIContext(options: [.cacheIntermediates: false])
    private let colorSpace = CGColorSpace(name: CGColorSpace.sRGB)
    private var output: CVPixelBuffer?

    init(maxSide: Int) {
        self.maxSide = CGFloat(maxSide)
    }

    /// O quadro reduzido, no buffer reaproveitado (válido até a próxima chamada); nil se não foi possível.
    func scaled(_ source: CVPixelBuffer) -> CVPixelBuffer? {
        let width = CVPixelBufferGetWidth(source)
        let height = CVPixelBufferGetHeight(source)
        guard width > 0, height > 0 else { return nil }
        let factor = min(1, maxSide / CGFloat(max(width, height)))
        let targetWidth = Self.even(CGFloat(width) * factor)
        let targetHeight = Self.even(CGFloat(height) * factor)
        guard let target = buffer(width: targetWidth, height: targetHeight) else { return nil }

        var image = CIImage(cvPixelBuffer: source)
        let scaleX = CGFloat(targetWidth) / CGFloat(width)
        let scaleY = CGFloat(targetHeight) / CGFloat(height)
        if scaleX != 1 || scaleY != 1 {
            // Lanczos: o texto da tela fica legível depois de reduzido pela metade, o que a redução simples não deixa.
            if let filter = CIFilter(name: "CILanczosScaleTransform") {
                filter.setValue(image, forKey: kCIInputImageKey)
                filter.setValue(Double(scaleY), forKey: kCIInputScaleKey)
                filter.setValue(Double(scaleX / scaleY), forKey: kCIInputAspectRatioKey)
                image = filter.outputImage ?? image.transformed(by: CGAffineTransform(scaleX: scaleX, y: scaleY))
            } else {
                image = image.transformed(by: CGAffineTransform(scaleX: scaleX, y: scaleY))
            }
        }
        context.render(image, to: target, bounds: CGRect(x: 0, y: 0, width: targetWidth, height: targetHeight), colorSpace: colorSpace)
        return target
    }

    /// Largura e altura pares, no mínimo 2: os codificadores de vídeo do outro lado esperam isso.
    private static func even(_ value: CGFloat) -> Int {
        max(2, Int(value.rounded()) & ~1)
    }

    private func buffer(width: Int, height: Int) -> CVPixelBuffer? {
        if let output, CVPixelBufferGetWidth(output) == width, CVPixelBufferGetHeight(output) == height { return output }
        var created: CVPixelBuffer?
        let attributes: [String: Any] = [kCVPixelBufferIOSurfacePropertiesKey as String: [String: Any]()]
        let status = CVPixelBufferCreate(kCFAllocatorDefault, width, height, kCVPixelFormatType_32BGRA, attributes as CFDictionary, &created)
        guard status == kCVReturnSuccess else { return nil }
        output = created
        return created
    }
}
