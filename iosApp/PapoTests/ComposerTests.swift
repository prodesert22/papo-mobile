import ImageIO
import Shared
import SwiftUI
import UIKit
import UniformTypeIdentifiers
import XCTest

@testable import Papo

/// O que o compositor decide em Swift: a foto girada que fica em pé e sem localização, a miniatura do anexo, os limites do
/// vídeo da câmera e as cores do ponto de presença.
final class ComposerTests: XCTestCase {
    /// Um JPEG de [width] x [height] pixels, vermelho, com a orientação e, se pedido, a localização no EXIF.
    private func jpeg(width: Int, height: Int, orientation: Int, gps: Bool) throws -> Data {
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        let image = UIGraphicsImageRenderer(size: CGSize(width: width, height: height), format: format).image { context in
            UIColor.red.setFill()
            context.fill(CGRect(x: 0, y: 0, width: width, height: height))
        }
        let cgImage = try XCTUnwrap(image.cgImage)
        let data = NSMutableData()
        let destination = try XCTUnwrap(CGImageDestinationCreateWithData(data, UTType.jpeg.identifier as CFString, 1, nil))
        var properties: [CFString: Any] = [kCGImagePropertyOrientation: orientation]
        if gps {
            properties[kCGImagePropertyGPSDictionary] = [
                kCGImagePropertyGPSLatitude: 10.5,
                kCGImagePropertyGPSLatitudeRef: "N",
                kCGImagePropertyGPSLongitude: 20.5,
                kCGImagePropertyGPSLongitudeRef: "E",
            ] as [CFString: Any]
        }
        CGImageDestinationAddImage(destination, cgImage, properties as CFDictionary)
        XCTAssertTrue(CGImageDestinationFinalize(destination))
        return data as Data
    }

    private func properties(of data: Data) throws -> [CFString: Any] {
        let source = try XCTUnwrap(CGImageSourceCreateWithData(data as CFData, nil))
        return try XCTUnwrap(CGImageSourceCopyPropertiesAtIndex(source, 0, nil) as? [CFString: Any])
    }

    // MARK: - Foto em pé

    func testOrientationIsReadFromTheExif() throws {
        XCTAssertEqual(UprightPhoto.orientation(of: try jpeg(width: 40, height: 20, orientation: 6, gps: false)), 6)
        XCTAssertEqual(UprightPhoto.orientation(of: try jpeg(width: 40, height: 20, orientation: 1, gps: false)), 1)
    }

    func testOrientationIsOneWhenTheDataIsNotAnImage() {
        XCTAssertEqual(UprightPhoto.orientation(of: Data([1, 2, 3])), 1)
        XCTAssertEqual(UprightPhoto.orientation(of: Data()), 1)
    }

    func testOnlyRotatedJpegNeedsRewriting() throws {
        XCTAssertTrue(UprightPhoto.needsRewrite(jpeg: try jpeg(width: 40, height: 20, orientation: 6, gps: false)))
        XCTAssertTrue(UprightPhoto.needsRewrite(jpeg: try jpeg(width: 40, height: 20, orientation: 3, gps: false)))
        XCTAssertFalse(UprightPhoto.needsRewrite(jpeg: try jpeg(width: 40, height: 20, orientation: 1, gps: false)))
        XCTAssertFalse(UprightPhoto.needsRewrite(jpeg: Data([1, 2, 3])))
    }

    func testRewriteAppliesTheOrientationToThePixelsAndDropsTheLocation() throws {
        let rotated = try jpeg(width: 40, height: 20, orientation: 6, gps: true)
        let before = try properties(of: rotated)
        XCTAssertNotNil(before[kCGImagePropertyGPSDictionary], "a foto de teste precisa trazer a localização")

        let fixed = try XCTUnwrap(UprightPhoto.rewrite(rotated))
        let after = try properties(of: fixed)
        // 40 x 20 com a orientação 6 é uma foto de retrato: 20 de largura e 40 de altura.
        XCTAssertEqual(after[kCGImagePropertyPixelWidth] as? Int, 20)
        XCTAssertEqual(after[kCGImagePropertyPixelHeight] as? Int, 40)
        XCTAssertEqual((after[kCGImagePropertyOrientation] as? Int) ?? 1, 1)
        XCTAssertNil(after[kCGImagePropertyGPSDictionary])
        XCTAssertFalse(UprightPhoto.needsRewrite(jpeg: fixed))
    }

    func testRewriteFailsForDataThatIsNotAnImage() {
        XCTAssertNil(UprightPhoto.rewrite(Data([0, 1, 2, 3])))
    }

    func testUprightRewritesRotatedJpegAndLeavesTheRestAsTheyCame() throws {
        let rotated = try jpeg(width: 40, height: 20, orientation: 6, gps: false)
        let upright = try jpeg(width: 40, height: 20, orientation: 1, gps: false)
        XCTAssertNotNil(UprightPhoto.upright(rotated, type: .jpeg))
        XCTAssertNil(UprightPhoto.upright(upright, type: .jpeg))
        XCTAssertNil(UprightPhoto.upright(rotated, type: .png))
        XCTAssertNil(UprightPhoto.upright(Data([1, 2, 3]), type: .gif))
    }

    func testPhotoPickedFromTheLibraryBecomesAnUprightJpegFile() throws {
        let rotated = try jpeg(width: 40, height: 20, orientation: 6, gps: true)
        let file = PickedFile.outgoing(data: rotated, type: .jpeg, index: 2)
        XCTAssertEqual(file.name, "foto-2.jpg")
        XCTAssertEqual(file.mimeType, "image/jpeg")
    }

    // MARK: - Miniatura

    func testThumbnailIsReducedAndUprightByTheExifOrientation() throws {
        let rotated = try jpeg(width: 400, height: 200, orientation: 6, gps: false)
        let thumbnail = try XCTUnwrap(AttachmentPreviews.thumbnail(of: rotated, maxPixel: 100))
        XCTAssertLessThanOrEqual(max(thumbnail.size.width, thumbnail.size.height), 100)
        XCTAssertGreaterThan(thumbnail.size.height, thumbnail.size.width)
    }

    func testThumbnailIsNilForDataThatIsNotAnImage() {
        XCTAssertNil(AttachmentPreviews.thumbnail(of: Data([1, 2, 3]), maxPixel: 100))
    }

    // MARK: - Câmera

    func testCameraLimitsAreTheAndroidOnes() {
        XCTAssertEqual(CameraPicker.maxVideoSeconds, 150)
        XCTAssertEqual(CameraPicker.maxVideoBytes, 100 * 1024 * 1024)
    }

    func testFileSizeIsReadWithoutOpeningTheFile() throws {
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("composer-\(UUID().uuidString).bin")
        try Data(count: 10).write(to: url)
        defer { try? FileManager.default.removeItem(at: url) }
        XCTAssertEqual(CameraPicker.fileSize(of: url), 10)
        XCTAssertNil(CameraPicker.fileSize(of: url.appendingPathExtension("missing")))
    }

    // MARK: - Presença

    func testPresenceLookFollowsTheStatusesTheServerSends() {
        XCTAssertEqual(PresenceLook(status: "online"), .online)
        XCTAssertEqual(PresenceLook(status: "away"), .away)
        XCTAssertEqual(PresenceLook(status: "busy"), .busy)
        XCTAssertEqual(PresenceLook(status: "offline"), .offline)
    }

    func testPresenceLookTreatsAnythingElseAsOffline() {
        XCTAssertEqual(PresenceLook(status: nil), .offline)
        XCTAssertEqual(PresenceLook(status: ""), .offline)
        // Valores que o servidor nunca manda e que o ponto antigo esperava.
        XCTAssertEqual(PresenceLook(status: "idle"), .offline)
        XCTAssertEqual(PresenceLook(status: "dnd"), .offline)
    }

    func testPresenceDotColorsMatchAndroid() {
        XCTAssertEqual(PresenceDot.color(.online), PresenceDot.onlineColor)
        XCTAssertEqual(PresenceDot.color(.away), Brand.accent)
        XCTAssertEqual(PresenceDot.color(.busy), Brand.error)
    }

    func testOfflineHasNoDotUnlessAskedFor() {
        XCTAssertNil(PresenceDot.color(.offline))
        XCTAssertEqual(PresenceDot.color(.offline, showOffline: true), PresenceDot.offlineColor)
        // Os outros estados não mudam com o pedido.
        XCTAssertEqual(PresenceDot.color(.online, showOffline: true), PresenceDot.onlineColor)
    }
}
