// Tests/PatternSpaceSDKServerTests/CalibrationLUTDispatchTests.swift
import Testing
import Foundation
@testable import PatternSpaceSDKServer
import PatternSpaceSDKCore

/// A host that implements none of the protocol 1.4 calls.
///
/// It exists to pin the contract that an older host answers `methodNotFound`
/// for the new calls instead of failing them in some other way.
final class UnimplementedProtocol14Host: PatternSpaceServerDelegate, @unchecked Sendable {
    var isSourceActive: Bool = true

    func displayPattern(id: String, context: OutputRequestContext) async throws {}
    func displayColor(_ color: PSColor, bitDepth: BitDepth, context: OutputRequestContext) async throws {}
    func displayPatch(_ params: PatchParams, context: OutputRequestContext) async throws {}
    func clearDisplay(context: OutputRequestContext) async throws {}
    func blankOutput(context: OutputRequestContext) async throws -> OutputStatus {
        throw PSDispatchError(.methodNotFound)
    }
    func resumeOutput(context: OutputRequestContext) async throws -> OutputStatus {
        throw PSDispatchError(.methodNotFound)
    }
    func listPatterns(category: String?, subcategory: String?) async throws -> [PatternInfo] { [] }
    func getPattern(id: String) async throws -> PatternInfo { throw PSDispatchError(.patternNotFound) }
    func deviceInfo() async throws -> DeviceInfo {
        DeviceInfo(name: "Old", resolution: Resolution(width: 1, height: 1), colorFormat: "RGB",
                   bitDepth: 8, hdrMode: "SDR", refreshRate: 60, outputRange: "full")
    }
    func deviceStatus() async throws -> DeviceStatus {
        DeviceStatus(currentPatternId: nil, sourceActive: true)
    }
    func capabilities() async throws -> CapabilitiesResult { throw PSDispatchError(.internalError) }
    func listDisplays() async throws -> DisplayListResult {
        DisplayListResult(platform: .macOS, selectedDisplayId: nil, displays: [])
    }
    func setPeakWhite(_ params: SetPeakWhiteParams) async throws -> DisplayEntry {
        throw PSDispatchError(.displayNotFound)
    }
}

@Suite struct CalibrationLUTDispatchTests {
    private let validHash = String(repeating: "a", count: 64)
    /// 16 base64 characters decode to 12 bytes, one RGB sample.
    private let validChunk = "AAAAAAAAAAAAAAAA"

    private func errorCode(_ data: Data) throws -> JSONValue? {
        try responseObject(from: data).object?["error"]?.object?["code"]
    }

    private func errorReason(_ data: Data) throws -> JSONValue? {
        try responseObject(from: data).object?["error"]?.object?["data"]?.object?["reason"]
    }

    // MARK: - Older hosts

    @Test func unimplementedHostReturnsMethodNotFound() async throws {
        let host = UnimplementedProtocol14Host()
        let d = JSONRPCDispatcher(delegate: host)
        let calls: [(String, String)] = [
            ("output.setSDICodeMapping", #"{"mapping":"direct"}"#),
            ("calibration.beginLUTUpload", #"{"size":17,"sha256":"\#(validHash)"}"#),
            ("calibration.uploadLUTChunk", #"{"uploadId":"upload-1","index":0,"data":"\#(validChunk)"}"#),
            ("calibration.commitLUTUpload", #"{"sha256":"\#(validHash)"}"#),
            ("calibration.clearLUT", "{}"),
        ]

        for (method, params) in calls {
            let resp = await d.dispatch(request(method: method, params: params), context: testContext)
            #expect(try errorCode(resp) == .int(-32601), "method: \(method)")
        }
    }

    // MARK: - Size validation

    @Test func beginRejectsBadSize() async throws {
        let mock = MockDelegate()
        let d = JSONRPCDispatcher(delegate: mock)

        for size in [16, 32, 64, 129] {
            let resp = await d.dispatch(request(
                method: "calibration.beginLUTUpload",
                params: #"{"size":\#(size),"sha256":"\#(validHash)"}"#
            ), context: testContext)

            #expect(try errorCode(resp) == .int(-32602), "\(size)")
            #expect(try errorReason(resp) == .string("badSize"), "\(size)")
        }
        #expect(mock.beginLUTUploadCalls.isEmpty)
    }

    @Test func beginAcceptsEverySupportedSize() async throws {
        let mock = MockDelegate()
        let d = JSONRPCDispatcher(delegate: mock)

        for size in CalibrationLUTLimits.sizes {
            let resp = await d.dispatch(request(
                method: "calibration.beginLUTUpload",
                params: #"{"size":\#(size),"sha256":"\#(validHash)"}"#
            ), context: testContext)

            #expect(try responseObject(from: resp).object?["result"] != nil, "\(size)")
        }
        #expect(mock.beginLUTUploadCalls.map(\.size) == CalibrationLUTLimits.sizes)
    }

    // MARK: - Hash validation

    @Test func beginRejectsUppercaseOrShortHash() async throws {
        let mock = MockDelegate()
        let d = JSONRPCDispatcher(delegate: mock)
        let badHashes = [
            String(repeating: "A", count: 64),
            String(repeating: "a", count: 63),
            String(repeating: "a", count: 65),
            String(repeating: "g", count: 64),
        ]

        for hash in badHashes {
            let resp = await d.dispatch(request(
                method: "calibration.beginLUTUpload",
                params: #"{"size":17,"sha256":"\#(hash)"}"#
            ), context: testContext)

            #expect(try errorCode(resp) == .int(-32602), "hash: \(hash)")
            #expect(try errorReason(resp) == .string("badHash"), "hash: \(hash)")
        }
        #expect(mock.beginLUTUploadCalls.isEmpty)
    }

    @Test func commitRejectsBadHash() async throws {
        let mock = MockDelegate()
        let d = JSONRPCDispatcher(delegate: mock)

        let resp = await d.dispatch(request(
            method: "calibration.commitLUTUpload",
            params: #"{"sha256":"\#(validHash.uppercased())"}"#
        ), context: testContext)

        #expect(try errorCode(resp) == .int(-32602))
        #expect(try errorReason(resp) == .string("badHash"))
        #expect(mock.commitLUTUploadCalls.isEmpty)
    }

    @Test func commitRejectsAMalformedOptionalField() async throws {
        let mock = MockDelegate()
        let d = JSONRPCDispatcher(delegate: mock)
        let malformed: [(String, String)] = [
            ("uploadId", #"{"sha256":"\#(validHash)","uploadId":7}"#),
            ("name", #"{"sha256":"\#(validHash)","name":42}"#),
            ("apply", #"{"sha256":"\#(validHash)","apply":"true"}"#),
        ]

        for (field, params) in malformed {
            let resp = await d.dispatch(request(
                method: "calibration.commitLUTUpload", params: params
            ), context: testContext)

            #expect(try errorCode(resp) == .int(-32602), "field: \(field)")
            #expect(mock.commitLUTUploadCalls.isEmpty, "field: \(field)")
        }
    }

    @Test func commitAcceptsAbsentAndNullOptionalFields() async throws {
        let mock = MockDelegate()
        let d = JSONRPCDispatcher(delegate: mock)
        let accepted: [(String, String)] = [
            ("absent", #"{"sha256":"\#(validHash)"}"#),
            ("null", #"{"sha256":"\#(validHash)","uploadId":null,"name":null,"apply":null}"#),
        ]

        for (label, params) in accepted {
            let resp = await d.dispatch(request(
                method: "calibration.commitLUTUpload", params: params
            ), context: testContext)

            #expect(try responseObject(from: resp).object?["result"] != nil, "case: \(label)")
        }
        #expect(mock.commitLUTUploadCalls.count == accepted.count)
    }

    // MARK: - Chunk validation

    @Test func chunkRejectsNonBase64() async throws {
        let mock = MockDelegate()
        let d = JSONRPCDispatcher(delegate: mock)

        let resp = await d.dispatch(request(
            method: "calibration.uploadLUTChunk",
            params: #"{"uploadId":"upload-1","index":0,"data":"not base64!!"}"#
        ), context: testContext)

        #expect(try errorCode(resp) == .int(-32602))
        #expect(try errorReason(resp) == .string("badChunk"))
        #expect(mock.uploadLUTChunkCalls.isEmpty)
    }

    @Test func chunkRejectsLengthNotMultipleOf12() async throws {
        let mock = MockDelegate()
        let d = JSONRPCDispatcher(delegate: mock)

        // 18 base64 characters decode to 13 bytes.
        let resp = await d.dispatch(request(
            method: "calibration.uploadLUTChunk",
            params: #"{"uploadId":"upload-1","index":0,"data":"AAAAAAAAAAAAAAAAAA"}"#
        ), context: testContext)

        #expect(try errorCode(resp) == .int(-32602))
        #expect(try errorReason(resp) == .string("badChunk"))
        #expect(mock.uploadLUTChunkCalls.isEmpty)
    }

    @Test func chunkRejectsOver45000Bytes() async throws {
        let mock = MockDelegate()
        let d = JSONRPCDispatcher(delegate: mock)

        let oversized = Data(repeating: 0, count: CalibrationLUTLimits.chunkBytes + 12)
            .base64EncodedString()
        let resp = await d.dispatch(request(
            method: "calibration.uploadLUTChunk",
            params: #"{"uploadId":"upload-1","index":0,"data":"\#(oversized)"}"#
        ), context: testContext)

        #expect(try errorCode(resp) == .int(-32602))
        #expect(try errorReason(resp) == .string("badChunk"))
        #expect(mock.uploadLUTChunkCalls.isEmpty)
    }

    @Test func chunkAcceptsExactly45000Bytes() async throws {
        let mock = MockDelegate()
        let d = JSONRPCDispatcher(delegate: mock)

        let exact = Data(repeating: 0, count: CalibrationLUTLimits.chunkBytes)
            .base64EncodedString()
        let resp = await d.dispatch(request(
            method: "calibration.uploadLUTChunk",
            params: #"{"uploadId":"upload-1","index":0,"data":"\#(exact)"}"#
        ), context: testContext)

        #expect(try responseObject(from: resp).object?["result"] != nil)
        #expect(mock.uploadLUTChunkCalls.count == 1)
    }

    @Test func chunkRejectsNegativeIndex() async throws {
        let mock = MockDelegate()
        let d = JSONRPCDispatcher(delegate: mock)

        let resp = await d.dispatch(request(
            method: "calibration.uploadLUTChunk",
            params: #"{"uploadId":"upload-1","index":-1,"data":"\#(validChunk)"}"#
        ), context: testContext)

        #expect(try errorCode(resp) == .int(-32602))
        #expect(mock.uploadLUTChunkCalls.isEmpty)
    }

    // MARK: - Delegate plumbing

    @Test func validBeginReachesDelegateWithContext() async throws {
        let mock = MockDelegate()
        let d = JSONRPCDispatcher(delegate: mock)
        let context = OutputRequestContext(clientID: UUID())

        let resp = await d.dispatch(request(
            method: "calibration.beginLUTUpload",
            params: #"{"size":17,"sha256":"\#(validHash)"}"#
        ), context: context)

        #expect(try responseObject(from: resp).object?["result"] != nil)
        #expect(mock.beginLUTUploadCalls.count == 1)
        #expect(mock.beginLUTUploadCalls.first?.size == 17)
        #expect(mock.beginLUTUploadCalls.first?.sha256 == validHash)
        #expect(mock.beginContexts == [context])
    }

    @Test func setMappingRejectsUnknownValue() async throws {
        let mock = MockDelegate()
        let d = JSONRPCDispatcher(delegate: mock)

        let resp = await d.dispatch(request(
            method: "output.setSDICodeMapping",
            params: #"{"mapping":"turbo"}"#
        ), context: testContext)

        #expect(try errorCode(resp) == .int(-32602))
        #expect(mock.setSDICodeMappingCalls.isEmpty)
    }

    @Test func setMappingReachesDelegateWithContext() async throws {
        let mock = MockDelegate()
        let d = JSONRPCDispatcher(delegate: mock)
        let context = OutputRequestContext(clientID: UUID())

        let resp = await d.dispatch(request(
            method: "output.setSDICodeMapping",
            params: #"{"mapping":"direct"}"#
        ), context: context)

        let result = try #require(try responseObject(from: resp).object?["result"]?.object)
        #expect(result["mapping"] == .string("direct"))
        #expect(mock.setSDICodeMappingCalls == [SetSDICodeMappingParams(mapping: .direct)])
        #expect(mock.mappingContexts == [context])
    }

    @Test func newCallsDoNotRequireAnActiveSource() async throws {
        let mock = MockDelegate()
        mock.isSourceActive = false
        let d = JSONRPCDispatcher(delegate: mock)

        let calls: [(String, String)] = [
            ("output.setSDICodeMapping", #"{"mapping":"standard"}"#),
            ("calibration.beginLUTUpload", #"{"size":33,"sha256":"\#(validHash)"}"#),
            ("calibration.uploadLUTChunk", #"{"uploadId":"upload-1","index":0,"data":"\#(validChunk)"}"#),
            ("calibration.commitLUTUpload", #"{"sha256":"\#(validHash)"}"#),
            ("calibration.clearLUT", "{}"),
        ]

        for (method, params) in calls {
            let resp = await d.dispatch(request(method: method, params: params), context: testContext)
            #expect(try errorCode(resp) != .int(-32005), "method: \(method)")
            #expect(try responseObject(from: resp).object?["result"] != nil, "method: \(method)")
        }
    }

    @Test func clearLUTRejectsParams() async throws {
        let mock = MockDelegate()
        let d = JSONRPCDispatcher(delegate: mock)

        let resp = await d.dispatch(request(
            method: "calibration.clearLUT",
            params: #"{"force":true}"#
        ), context: testContext)

        #expect(try errorCode(resp) == .int(-32602))
        #expect(mock.clearLUTCalls == 0)
    }
}
