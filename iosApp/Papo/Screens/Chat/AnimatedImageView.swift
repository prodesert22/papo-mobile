import ImageIO
import Shared
import SwiftUI
import UIKit

/// Uma imagem que pode ser animada (GIF, APNG, WebP): os quadros saem do ImageIO e o UIImageView os toca em laço. Uma
/// imagem parada mostra o único quadro. Os bytes vêm do cache cifrado, já na memória.
struct AnimatedImageView: UIViewRepresentable {
    let image: UIImage

    func makeUIView(context: Context) -> UIImageView {
        let view = UIImageView()
        view.contentMode = .scaleAspectFill
        view.clipsToBounds = true
        view.setContentCompressionResistancePriority(.defaultLow, for: .horizontal)
        view.setContentCompressionResistancePriority(.defaultLow, for: .vertical)
        return view
    }

    func updateUIView(_ view: UIImageView, context: Context) {
        if view.image !== image { view.image = image }
        if image.images != nil, !view.isAnimating { view.startAnimating() }
    }
}

enum AnimatedImages {
    /// Quadros de sobra viram parada: uma animação muito longa não ocupa a memória do chat inteiro.
    private static let maxFrames = 300

    /// A imagem de [data], animada quando tem mais de um quadro; null se não abre.
    static func decode(_ data: Data, maxPixelSize: CGFloat = 720) -> UIImage? {
        guard let source = CGImageSourceCreateWithData(data as CFData, nil) else { return nil }
        let count = CGImageSourceGetCount(source)
        let options: [CFString: Any] = [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            kCGImageSourceCreateThumbnailWithTransform: true,
            kCGImageSourceThumbnailMaxPixelSize: maxPixelSize,
        ]
        guard count > 1, count <= maxFrames else {
            return CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary).map(UIImage.init(cgImage:))
        }
        var frames: [UIImage] = []
        var duration: Double = 0
        for index in 0..<count {
            guard let frame = CGImageSourceCreateThumbnailAtIndex(source, index, options as CFDictionary) else { continue }
            frames.append(UIImage(cgImage: frame))
            duration += frameDelay(source, index)
        }
        guard !frames.isEmpty else { return nil }
        return UIImage.animatedImage(with: frames, duration: max(duration, 0.1))
    }

    /// O tempo do quadro em segundos, de GIF, PNG (APNG) ou WebP; 0,1 s quando não diz ou diz menos que isso, como os navegadores.
    private static func frameDelay(_ source: CGImageSource, _ index: Int) -> Double {
        guard let properties = CGImageSourceCopyPropertiesAtIndex(source, index, nil) as? [CFString: Any] else { return 0.1 }
        let dictionaries: [(CFString, CFString, CFString)] = [
            (kCGImagePropertyGIFDictionary, kCGImagePropertyGIFUnclampedDelayTime, kCGImagePropertyGIFDelayTime),
            (kCGImagePropertyPNGDictionary, kCGImagePropertyAPNGUnclampedDelayTime, kCGImagePropertyAPNGDelayTime),
            (kCGImagePropertyWebPDictionary, kCGImagePropertyWebPUnclampedDelayTime, kCGImagePropertyWebPDelayTime),
        ]
        for (dictionary, unclamped, clamped) in dictionaries {
            if let values = properties[dictionary] as? [CFString: Any] {
                let delay = (values[unclamped] as? Double) ?? (values[clamped] as? Double) ?? 0
                return delay < 0.02 ? 0.1 : delay
            }
        }
        return 0.1
    }
}
