import ImageIO
import SwiftUI
import UIKit
import XCTest

@testable import Papo

/// As peças de Swift dos ajustes que têm lógica sem tela: a redução da foto do fundo das conversas e as cores ARGB do Kotlin.
final class SettingsSupportTests: XCTestCase {
    /// Uma imagem lisa de [width] x [height] pontos, em JPEG.
    private func jpeg(width: Int, height: Int) throws -> Data {
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        let image = UIGraphicsImageRenderer(size: CGSize(width: width, height: height), format: format).image { context in
            UIColor.systemTeal.setFill()
            context.fill(CGRect(x: 0, y: 0, width: width, height: height))
        }
        return try XCTUnwrap(image.jpegData(compressionQuality: 0.9))
    }

    private func size(of data: Data) throws -> (width: Int, height: Int) {
        let source = try XCTUnwrap(CGImageSourceCreateWithData(data as CFData, nil))
        let properties = try XCTUnwrap(CGImageSourceCopyPropertiesAtIndex(source, 0, nil) as? [CFString: Any])
        return (
            try XCTUnwrap(properties[kCGImagePropertyPixelWidth] as? Int),
            try XCTUnwrap(properties[kCGImagePropertyPixelHeight] as? Int)
        )
    }

    func testBackdropIsReducedToTheLimitOnItsLongSide() throws {
        let reduced = try XCTUnwrap(BackdropImage.reduce(try jpeg(width: 3000, height: 1000), maxPixel: 1440))
        let dimensions = try size(of: reduced)
        XCTAssertEqual(dimensions.width, 1440)
        // A proporção se mantém (3:1), com a folga de um pixel do arredondamento.
        XCTAssertEqual(Double(dimensions.height), 480, accuracy: 1)
    }

    func testTallBackdropIsLimitedByItsHeight() throws {
        let reduced = try XCTUnwrap(BackdropImage.reduce(try jpeg(width: 1000, height: 4000), maxPixel: 1440))
        let dimensions = try size(of: reduced)
        XCTAssertEqual(dimensions.height, 1440)
        XCTAssertEqual(Double(dimensions.width), 360, accuracy: 1)
    }

    func testSmallBackdropIsNotEnlarged() throws {
        let reduced = try XCTUnwrap(BackdropImage.reduce(try jpeg(width: 200, height: 100), maxPixel: 1440))
        let dimensions = try size(of: reduced)
        XCTAssertEqual(dimensions.width, 200)
        XCTAssertEqual(dimensions.height, 100)
    }

    func testBackdropComesOutAsJpegWithoutMetadata() throws {
        let reduced = try XCTUnwrap(BackdropImage.reduce(try jpeg(width: 400, height: 400), maxPixel: 200))
        let source = try XCTUnwrap(CGImageSourceCreateWithData(reduced as CFData, nil))
        XCTAssertEqual(CGImageSourceGetType(source) as String?, "public.jpeg")
        let properties = try XCTUnwrap(CGImageSourceCopyPropertiesAtIndex(source, 0, nil) as? [CFString: Any])
        // Nada de localização: o JPEG recodificado não leva o bloco GPS.
        XCTAssertNil(properties[kCGImagePropertyGPSDictionary])
    }

    func testWhatIsNotAnImageIsRefused() {
        XCTAssertNil(BackdropImage.reduce(Data("não sou uma imagem".utf8), maxPixel: 1440))
        XCTAssertNil(BackdropImage.reduce(Data(), maxPixel: 1440))
    }

    func testNoPixelLimitIsRefused() throws {
        XCTAssertNil(BackdropImage.reduce(try jpeg(width: 100, height: 100), maxPixel: 0))
    }

    func testArgbColorKeepsItsTransparency() {
        var red: CGFloat = 0
        var green: CGFloat = 0
        var blue: CGFloat = 0
        var alpha: CGFloat = 0
        // 0x2EFFB238: o dourado do destaque de menção, a 18% (o `highlight` do tema escuro).
        UIColor(argb: 0x2EFF_B238).getRed(&red, green: &green, blue: &blue, alpha: &alpha)
        XCTAssertEqual(red, 1, accuracy: 0.01)
        XCTAssertEqual(green, 0xB2 / 255, accuracy: 0.01)
        XCTAssertEqual(blue, 0x38 / 255, accuracy: 0.01)
        XCTAssertEqual(alpha, 0x2E / 255, accuracy: 0.01)
    }

    func testRgbColorIsOpaque() {
        var alpha: CGFloat = 0
        UIColor(rgb: 0x0F4C5C).getRed(nil, green: nil, blue: nil, alpha: &alpha)
        XCTAssertEqual(alpha, 1, accuracy: 0.001)
    }
}
