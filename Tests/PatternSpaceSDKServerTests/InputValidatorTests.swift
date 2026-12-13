// Tests/PatternSpaceSDKServerTests/InputValidatorTests.swift
import Testing
import Foundation
@testable import PatternSpaceSDKServer
import PatternSpaceSDKCore

@Suite struct InputValidatorTests {
    @Test func validColorPasses() {
        #expect(throws: Never.self) {
            try InputValidator.validateColor(r: 0.5, g: 0.0, b: 1.0)
        }
    }
    @Test func colorAboveOneRejected() {
        #expect(throws: PSDispatchError.self) {
            try InputValidator.validateColor(r: 1.1, g: 0, b: 0)
        }
    }
    @Test func colorBelowZeroRejected() {
        #expect(throws: PSDispatchError.self) {
            try InputValidator.validateColor(r: 0, g: -0.1, b: 0)
        }
    }
    @Test func nanColorRejected() {
        #expect(throws: PSDispatchError.self) {
            try InputValidator.validateColor(r: Double.nan, g: 0, b: 0)
        }
    }
    @Test func infinityColorRejected() {
        #expect(throws: PSDispatchError.self) {
            try InputValidator.validateColor(r: Double.infinity, g: 0, b: 0)
        }
    }
    @Test func validBitDepthPasses() {
        for depth in [8, 10, 12, 16] {
            #expect(throws: Never.self) { try InputValidator.validateBitDepth(depth) }
        }
    }
    @Test func invalidBitDepthRejected() {
        #expect(throws: PSDispatchError.self) {
            try InputValidator.validateBitDepth(11)
        }
    }
    @Test func validNormalizedRectanglePasses() {
        #expect(throws: Never.self) {
            try InputValidator.validateRectangle(x: 0.25, y: 0.25, width: 0.5, height: 0.5)
        }
    }
    @Test func normalizedRectangleWidthZeroRejected() {
        #expect(throws: PSDispatchError.self) {
            try InputValidator.validateRectangle(x: 0, y: 0, width: 0, height: 0.5)
        }
    }
    @Test func normalizedRectangleOutOfBoundsRejected() {
        #expect(throws: PSDispatchError.self) {
            try InputValidator.validateRectangle(x: 0.75, y: 0, width: 0.5, height: 0.5)
        }
    }
    @Test func normalizedRectangleNaNRejected() {
        #expect(throws: PSDispatchError.self) {
            try InputValidator.validateRectangle(x: Double.nan, y: 0, width: 0.5, height: 0.5)
        }
    }
    @Test func displayColorSizeUsesCalMANAreaPercentage() throws {
        let rect = try InputValidator.rectangleForCenteredPatch(sizePercent: 10)
        #expect(abs(rect.x - 0.341886) < 0.0001)
        #expect(abs(rect.y - 0.341886) < 0.0001)
        #expect(abs(rect.width - 0.316227) < 0.0001)
        #expect(abs(rect.height - 0.316227) < 0.0001)
    }
    @Test func displayColorSizeDefaultsToFullScreenWhenMissing() throws {
        let rect = try InputValidator.rectangleForCenteredPatch(sizePercent: nil)
        #expect(rect == NormalizedRectangle(x: 0, y: 0, width: 1, height: 1))
    }
    @Test func displayColorSizeAboveHundredRejected() {
        #expect(throws: PSDispatchError.self) {
            _ = try InputValidator.rectangleForCenteredPatch(sizePercent: 101)
        }
    }
    @Test func validPatternIdPasses() {
        #expect(throws: Never.self) { try InputValidator.validatePatternId("Color-One-Red") }
    }
    @Test func emptyPatternIdRejected() {
        #expect(throws: PSDispatchError.self) { try InputValidator.validatePatternId("") }
    }

    // MARK: - Calibration LUT upload

    @Test func supportedLUTSizesPass() throws {
        for size in [17, 33, 65] {
            #expect(try InputValidator.lutSize(size) == size)
        }
    }

    @Test func unsupportedLUTSizeRejected() {
        for size in [0, 16, 32, 64, 129] {
            #expect(throws: PSDispatchError.self) { try InputValidator.lutSize(size) }
        }
    }

    @Test func lowercaseSHA256AcceptsLowercaseHex() throws {
        let hash = String(repeating: "0123456789abcdef", count: 4)
        #expect(try InputValidator.lowercaseSHA256(hash) == hash)
    }

    @Test func uppercaseOrMalformedSHA256Rejected() {
        let badHashes = [
            String(repeating: "A", count: 64),
            String(repeating: "a", count: 63),
            String(repeating: "a", count: 65),
            String(repeating: "z", count: 64),
            "",
        ]
        for hash in badHashes {
            #expect(throws: PSDispatchError.self) { try InputValidator.lowercaseSHA256(hash) }
        }
    }

    @Test func lutChunkDecodesBase64() throws {
        let data = try InputValidator.lutChunk(base64: "AAAAAAAAAAAAAAAA")
        #expect(data.count == 12)
    }

    @Test func lutChunkAcceptsTheMaximumChunkSize() throws {
        let payload = Data(repeating: 0, count: CalibrationLUTLimits.chunkBytes)
        #expect(try InputValidator.lutChunk(base64: payload.base64EncodedString()).count == CalibrationLUTLimits.chunkBytes)
    }

    @Test func lutChunkRejectsNonBase64EmptyAndMisalignedPayloads() {
        let badChunks = [
            "not base64!!",
            "",
            "AAAAAAAAAAAAAAAAAA", // 13 bytes
            Data(repeating: 0, count: CalibrationLUTLimits.chunkBytes + 12).base64EncodedString(),
        ]
        for chunk in badChunks {
            #expect(throws: PSDispatchError.self) { try InputValidator.lutChunk(base64: chunk) }
        }
    }

    @Test func lutChunkRejectsSamplesThatAreNotFiniteOrOutsideZeroToOne() throws {
        func chunk(_ value: Float) -> String {
            var data = Data()
            for sample in [0, value, 1] as [Float] {
                withUnsafeBytes(of: sample.bitPattern.littleEndian) { data.append(contentsOf: $0) }
            }
            return data.base64EncodedString()
        }
        for value: Float in [.nan, .infinity, -.infinity, -0.001, 1.001] {
            #expect(throws: PSDispatchError.self) { try InputValidator.lutChunk(base64: chunk(value)) }
        }
        for value: Float in [0, -0.0, 0.5, 1] {
            #expect(try InputValidator.lutChunk(base64: chunk(value)).count == 12)
        }
    }
}
