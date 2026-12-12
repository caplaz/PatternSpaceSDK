// Tests/PatternSpaceSDKCoreTests/CalibrationLUTSchemasTests.swift
import Testing
import Foundation
@testable import PatternSpaceSDKCore

@Suite struct CalibrationLUTSchemasTests {
    private func roundTrip<T: Codable>(_ value: T) throws -> T {
        try JSONDecoder().decode(T.self, from: JSONEncoder().encode(value))
    }

    // MARK: - Limits

    @Test func limitsForEachSize() {
        #expect(CalibrationLUTLimits.sizes == [17, 33, 65])
        #expect(CalibrationLUTLimits.chunkBytes == 45_000)
        #expect(CalibrationLUTLimits.totalBytes(size: 17) == 58_956)
        #expect(CalibrationLUTLimits.totalBytes(size: 33) == 431_244)
        #expect(CalibrationLUTLimits.totalBytes(size: 65) == 3_295_500)
        #expect(CalibrationLUTLimits.chunkCount(size: 17) == 2)
        #expect(CalibrationLUTLimits.chunkCount(size: 33) == 10)
        #expect(CalibrationLUTLimits.chunkCount(size: 65) == 74)
    }

    @Test func unsupportedSizeHasNoTransfer() {
        for size in [0, 16, 32, 64, 129] {
            #expect(CalibrationLUTLimits.totalBytes(size: size) == 0)
            #expect(CalibrationLUTLimits.chunkCount(size: size) == 0)
        }
    }

    // MARK: - SDI code mapping

    @Test func codeMappingUsesSpecifiedRawValues() {
        #expect(SDICodeMapping.allCases.map(\.rawValue) == ["standard", "direct"])
    }

    @Test func setMappingParamsRoundTrip() throws {
        let params = SetSDICodeMappingParams(mapping: .direct)
        #expect(try roundTrip(params) == params)
    }

    @Test func setMappingResultRoundTrips() throws {
        let result = SetSDICodeMappingResult(mapping: .direct)
        #expect(try roundTrip(result) == result)
    }

    @Test func unknownMappingFailsToDecode() {
        #expect(throws: (any Error).self) {
            try JSONDecoder().decode(SetSDICodeMappingParams.self, from: Data(#"{"mapping":"turbo"}"#.utf8))
        }
    }

    // MARK: - LUT upload

    @Test func beginParamsRoundTrip() throws {
        let params = BeginLUTUploadParams(size: 17, sha256: String(repeating: "a", count: 64))
        #expect(try roundTrip(params) == params)
    }

    @Test func beginResultRoundTrips() throws {
        let uncached = BeginLUTUploadResult(cached: false, uploadId: "upload-1",
                                            chunkCount: 74, chunkBytes: 45_000)
        #expect(try roundTrip(uncached) == uncached)
        let cached = BeginLUTUploadResult(cached: true, uploadId: nil,
                                          chunkCount: nil, chunkBytes: nil)
        #expect(try roundTrip(cached) == cached)
    }

    @Test func chunkParamsRoundTrip() throws {
        let params = UploadLUTChunkParams(uploadId: "upload-1", index: 0, data: "AAAA")
        #expect(try roundTrip(params) == params)
    }

    @Test func chunkResultRoundTrips() throws {
        let result = UploadLUTChunkResult(received: 45_000)
        #expect(try roundTrip(result) == result)
    }

    @Test func commitParamsRoundTrip() throws {
        let params = CommitLUTUploadParams(uploadId: "upload-1",
                                           sha256: String(repeating: "b", count: 64),
                                           name: "a.cube", apply: true)
        #expect(try roundTrip(params) == params)
    }

    @Test func commitParamsOmitUploadIdForACachedHash() throws {
        let params = CommitLUTUploadParams(uploadId: nil,
                                           sha256: String(repeating: "b", count: 64),
                                           name: nil, apply: nil)
        let decoded = try roundTrip(params)
        #expect(decoded.uploadId == nil)
        #expect(decoded.apply == nil)
    }

    @Test func statusResultRoundTrips() throws {
        let status = CalibrationLUTStatus(state: "active", name: "a.cube", checksum: "ab",
                                           blockedReason: nil, sdiOutput: nil)
        let result = CalibrationLUTStatusResult(calibrationLUT: status)
        #expect(try roundTrip(result) == result)
    }
}
