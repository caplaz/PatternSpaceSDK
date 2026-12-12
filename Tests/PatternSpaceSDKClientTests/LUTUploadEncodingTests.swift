// Tests/PatternSpaceSDKClientTests/LUTUploadEncodingTests.swift
import Testing
import Foundation
@testable import PatternSpaceSDKClient
import PatternSpaceSDKCore

@Suite struct LUTUploadEncodingTests {
    @Test func payloadRejectsWrongCount() {
        let wrongCount = Array(repeating: Float(0.5), count: 3 * 17 * 17 * 17 - 1)
        #expect(throws: (any Error).self) {
            try LUTUploadEncoding.payload(rgb: wrongCount, size: 17)
        }
    }

    @Test func payloadRejectsUnsupportedSize() {
        let rgb = Array(repeating: Float(0.5), count: 3)
        #expect(throws: (any Error).self) {
            try LUTUploadEncoding.payload(rgb: rgb, size: 16)
        }
    }

    @Test func payloadRejectsNaN() {
        var rgb = Array(repeating: Float(0.5), count: 3 * 17 * 17 * 17)
        rgb[0] = .nan
        #expect(throws: (any Error).self) {
            try LUTUploadEncoding.payload(rgb: rgb, size: 17)
        }
    }

    @Test func payloadRejectsAboveOne() {
        var rgb = Array(repeating: Float(0.5), count: 3 * 17 * 17 * 17)
        rgb[1] = 1.0001
        #expect(throws: (any Error).self) {
            try LUTUploadEncoding.payload(rgb: rgb, size: 17)
        }
    }

    @Test func payloadRejectsNegative() {
        var rgb = Array(repeating: Float(0.5), count: 3 * 17 * 17 * 17)
        rgb[2] = -0.0001
        #expect(throws: (any Error).self) {
            try LUTUploadEncoding.payload(rgb: rgb, size: 17)
        }
    }

    @Test func payloadIsLittleEndian() throws {
        var rgb = Array(repeating: Float(0.5), count: 3 * 17 * 17 * 17)
        rgb[0] = 1.0
        rgb[1] = 0
        rgb[2] = 0.5
        let data = try LUTUploadEncoding.payload(rgb: rgb, size: 17)
        #expect(data.count == CalibrationLUTLimits.totalBytes(size: 17))
        #expect(Array(data[0..<4]) == [0x00, 0x00, 0x80, 0x3F])
        #expect(Array(data[4..<8]) == [0x00, 0x00, 0x00, 0x00])
        #expect(Array(data[8..<12]) == [0x00, 0x00, 0x00, 0x3F])
    }

    @Test func payloadSizeMatchesTheProtocolLimit() throws {
        let data = try LUTUploadEncoding.payload(
            rgb: Array(repeating: Float(0.5), count: 3 * 17 * 17 * 17), size: 17)
        #expect(data.count == CalibrationLUTLimits.totalBytes(size: 17))
    }

    @Test func sha256MatchesKnownVector() {
        #expect(LUTUploadEncoding.sha256Hex(Data("abc".utf8))
                == "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad")
    }

    @Test func sha256IsLowercaseHex() {
        let hash = LUTUploadEncoding.sha256Hex(Data("abc".utf8))
        #expect(hash.count == 64)
        #expect(hash == hash.lowercased())
    }

    @Test func chunksSplitAt45000() {
        let payload = Data(repeating: 0xAB, count: CalibrationLUTLimits.totalBytes(size: 65))
        let chunks = LUTUploadEncoding.chunks(payload)
        #expect(chunks.count == 74)
        #expect(chunks.dropLast().allSatisfy { $0.count == 45_000 })
        #expect(chunks.last?.count == 3_295_500 - 73 * 45_000)
        #expect(Data(chunks.joined()) == payload)
    }

    @Test func chunksOfASmallPayloadKeepTheirOrder() {
        let payload = Data((0..<1_000).map { UInt8($0 % 251) })
        let chunks = LUTUploadEncoding.chunks(payload)
        #expect(chunks.count == 1)
        #expect(chunks[0] == payload)
    }
}
