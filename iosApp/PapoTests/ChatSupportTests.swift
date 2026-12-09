import ImageIO
import UIKit
import UniformTypeIdentifiers
import XCTest

@testable import Papo

/// As peças da conversa que não dependem de tela: o endereço que leva um link ao aviso, os arquivos temporários do compartilhar,
/// e os quadros de uma imagem animada.
final class ChatSupportTests: XCTestCase {
    // MARK: Links

    func testAConfirmationAddressCarriesTheWholeDestination() throws {
        let destination = "https://exemplo.test/a b?x=1&y=2#frag"
        let url = try XCTUnwrap(MessageLinks.confirmURL(for: destination))
        XCTAssertEqual("papo-confirm", url.scheme)
        XCTAssertFalse(MessageLinks.allowed(url))
        XCTAssertEqual(destination, MessageLinks.destination(of: url))
    }

    func testAnOrdinaryAddressIsNotAConfirmation() throws {
        XCTAssertNil(MessageLinks.destination(of: try XCTUnwrap(URL(string: "https://exemplo.test/"))))
    }

    func testOnlyWebAddressesOpenFromAMessage() throws {
        XCTAssertTrue(MessageLinks.allowed(try XCTUnwrap(URL(string: "http://exemplo.test"))))
        XCTAssertTrue(MessageLinks.allowed(try XCTUnwrap(URL(string: "HTTPS://exemplo.test"))))
        XCTAssertFalse(MessageLinks.allowed(try XCTUnwrap(URL(string: "tel:+5511999999999"))))
        XCTAssertFalse(MessageLinks.allowed(try XCTUnwrap(URL(string: "javascript:alert(1)"))))
    }

    // MARK: Arquivos temporários

    func testSweepKeepsASharedFolderThatASheetStillHoldsAndRemovesTheRest() throws {
        let folder = TemporaryMedia.shareFolder()
        let leftover = try XCTUnwrap(TemporaryMedia.write(Data([1, 2, 3]), extension: "bin"))
        // Uma pasta de compartilhamento que ninguém segura mais (o app morreu antes de fechar a folha).
        let dead = folder.deletingLastPathComponent().appendingPathComponent("share-sobra", isDirectory: true)
        try FileManager.default.createDirectory(at: dead, withIntermediateDirectories: true)

        TemporaryMedia.sweep()
        XCTAssertTrue(FileManager.default.fileExists(atPath: folder.path))
        XCTAssertFalse(FileManager.default.fileExists(atPath: leftover.path))
        XCTAssertFalse(FileManager.default.fileExists(atPath: dead.path))

        TemporaryMedia.releaseShare(folder)
        XCTAssertFalse(FileManager.default.fileExists(atPath: folder.path))
    }

    func testASharedFileKeepsOnlyTheNameAndLeavesWhenTheSheetCloses() throws {
        let file = try XCTUnwrap(SharedFile.write(Data([9, 8, 7]), name: "../../etc/relatório final.pdf"))
        XCTAssertEqual("relatório final.pdf", file.url.lastPathComponent)
        XCTAssertEqual(Data([9, 8, 7]), try Data(contentsOf: file.url))
        XCTAssertTrue(file.url.path.contains("/papo-media/share-"))

        file.remove()
        XCTAssertFalse(FileManager.default.fileExists(atPath: file.url.path))
        XCTAssertFalse(FileManager.default.fileExists(atPath: file.url.deletingLastPathComponent().path))
    }

    func testAnUnusableNameBecomesAGenericOne() throws {
        let dots = try XCTUnwrap(SharedFile.write(Data([1]), name: ".."))
        XCTAssertEqual("arquivo", dots.url.lastPathComponent)
        dots.remove()
        let empty = try XCTUnwrap(SharedFile.write(Data([1]), name: ""))
        XCTAssertEqual("arquivo", empty.url.lastPathComponent)
        empty.remove()
    }

    // MARK: Quadros

    func testAnAnimationKeepsEachFrameWithItsDelayAndLoopsByTheClock() throws {
        let data = Self.gif(frames: 2, delay: 0.5)
        let frames = try XCTUnwrap(AnimatedImages.frames(data, maxPixelSize: 8))
        XCTAssertTrue(frames.isAnimated)
        XCTAssertEqual(2, frames.images.count)
        XCTAssertEqual(1.0, frames.duration, accuracy: 0.001)

        let first = try XCTUnwrap(frames.frame(at: Date(timeIntervalSinceReferenceDate: 0.25)))
        let second = try XCTUnwrap(frames.frame(at: Date(timeIntervalSinceReferenceDate: 0.75)))
        let again = try XCTUnwrap(frames.frame(at: Date(timeIntervalSinceReferenceDate: 1.25)))
        XCTAssertTrue(first === frames.images[0])
        XCTAssertTrue(second === frames.images[1])
        XCTAssertTrue(again === first)
    }

    func testAStillImageHasOneFrameAndNeverMoves() throws {
        let frames = try XCTUnwrap(AnimatedImages.frames(Self.gif(frames: 1, delay: 0.5), maxPixelSize: 8))
        XCTAssertFalse(frames.isAnimated)
        XCTAssertEqual(1, frames.images.count)
        XCTAssertTrue(frames.frame(at: Date(timeIntervalSinceReferenceDate: 123.4)) === frames.images[0])
    }

    func testTheListImageOfAnAnimationAnimatesAndABrokenFileDoesNot() throws {
        let animated = try XCTUnwrap(AnimatedImages.decode(Self.gif(frames: 3, delay: 0.1), maxPixelSize: 8))
        XCTAssertNotNil(animated.images)
        XCTAssertNil(AnimatedImages.decode(Data([0, 1, 2, 3])))
        XCTAssertNil(AnimatedImages.frames(Data([0, 1, 2, 3]), maxPixelSize: 8))
    }

    /// Um GIF de [frames] quadros de 8 × 8 pontos, cada um num tom de cinza, com [delay] segundos entre eles.
    private static func gif(frames: Int, delay: Double) -> Data {
        let data = NSMutableData()
        let destination = CGImageDestinationCreateWithData(data, UTType.gif.identifier as CFString, frames, nil)!
        for index in 0..<frames {
            let renderer = UIGraphicsImageRenderer(size: CGSize(width: 8, height: 8))
            let image = renderer.image { context in
                UIColor(white: CGFloat(index) / CGFloat(max(frames - 1, 1)), alpha: 1).setFill()
                context.fill(CGRect(x: 0, y: 0, width: 8, height: 8))
            }
            let properties = [kCGImagePropertyGIFDictionary: [kCGImagePropertyGIFDelayTime: delay]] as CFDictionary
            CGImageDestinationAddImage(destination, image.cgImage!, properties)
        }
        CGImageDestinationFinalize(destination)
        return data as Data
    }
}
