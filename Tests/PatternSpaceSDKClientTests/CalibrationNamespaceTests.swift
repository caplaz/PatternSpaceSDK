// Tests/PatternSpaceSDKClientTests/CalibrationNamespaceTests.swift
import Testing
import Foundation
import Network
@testable import PatternSpaceSDKClient
import PatternSpaceSDKCore

/// A scripted PatternSpace host for the client tests.
@Suite(.serialized) struct CalibrationNamespaceTests {

    // MARK: - Host script

    /// What the fake host answers for each request.
    struct HostScript: Sendable {
        var features: [String: Bool] = [:]
        var beginResult: String?
        var beginError: String?
        var chunkResult: String = #"{"received":45000}"#
        var commitResult: String = #"{"calibrationLUT":{"state":"active","name":"a.cube","checksum":"ab","blockedReason":null,"sdiOutput":null}}"#
        var failChunkIndex: Int?
    }

    private func capabilitiesPayload(features: [String: Bool]) -> String {
        var featureObject = """
        "events":true,"displayInventory":true,"peakWhiteControl":true,
        "outputColorPresets":true,"measurementRange":true,"catalogPatterns":true,
        "customICCBuilder":false,"httpBridge":false
        """
        for (name, value) in features {
            featureObject += ",\"\(name)\":\(value)"
        }
        return """
        {"protocolVersion":"1.4",
         "app":{"name":"PatternSpace","version":"2.6.0","build":"1"},
         "sdkVersion":"1.5.0","platform":"macOS","authRequired":false,
         "namespaces":{"capabilities":["list"]},
         "features":{\(featureObject)}}
        """
    }

    /// Starts a fake host and returns the server plus the client's request log.
    private func startHost(_ script: HostScript) async throws -> (TestWebSocketServer, PatternSpaceClient) {
        let server = try await TestWebSocketServer.start()
        let capabilities = capabilitiesPayload(features: script.features)
        server.setResponder { request in
            guard let id = request["id"] as? String else { return nil }
            let method = request["method"] as? String ?? ""
            switch method {
            case "capabilities.list":
                return #"{"jsonrpc":"2.0","id":"\#(id)","result":\#(capabilities)}"#
            case "calibration.beginLUTUpload":
                if let error = script.beginError {
                    return #"{"jsonrpc":"2.0","id":"\#(id)","error":\#(error)}"#
                }
                let result = script.beginResult ?? #"{"cached":false,"uploadId":"upload-1","chunkCount":2,"chunkBytes":45000}"#
                return #"{"jsonrpc":"2.0","id":"\#(id)","result":\#(result)}"#
            case "calibration.uploadLUTChunk":
                let index = (request["params"] as? [String: Any])?["index"] as? Int ?? -1
                if index == script.failChunkIndex {
                    return #"{"jsonrpc":"2.0","id":"\#(id)","error":{"code":-32603,"message":"chunk rejected"}}"#
                }
                return #"{"jsonrpc":"2.0","id":"\#(id)","result":\#(script.chunkResult)}"#
            case "calibration.commitLUTUpload":
                return #"{"jsonrpc":"2.0","id":"\#(id)","result":\#(script.commitResult)}"#
            case "calibration.clearLUT":
                return #"{"jsonrpc":"2.0","id":"\#(id)","result":\#(script.commitResult)}"#
            case "output.setSDICodeMapping":
                let mapping = (request["params"] as? [String: Any])?["mapping"] as? String ?? "standard"
                return #"{"jsonrpc":"2.0","id":"\#(id)","result":{"mapping":"\#(mapping)"}}"#
            default:
                return #"{"jsonrpc":"2.0","id":"\#(id)","error":{"code":-32601,"message":"Method not found"}}"#
            }
        }
        let client = PatternSpaceClient(
            service: .init(name: "lut-test",
                           endpoint: .hostPort(host: .ipv4(.loopback),
                                               port: NWEndpoint.Port(rawValue: server.port)!),
                           port: server.port),
            token: nil)
        client.connect()
        return (server, client)
    }

    private func requestMethods(_ server: TestWebSocketServer, on index: Int = 0) -> [String] {
        server.receivedRequests(on: index).compactMap { $0["method"] as? String }
    }

    private func rampRGB(size: Int) -> [Float] {
        let count = 3 * size * size * size
        return (0..<count).map { Float($0 % 1000) / 1000 }
    }

    // MARK: - Capability checks

    @Test func oldHostReportsUploadUnsupported() async throws {
        let (server, client) = try await startHost(HostScript())
        defer { client.disconnect(); server.stop() }

        #expect(try await client.calibration.isUploadSupported() == false)
        await #expect(throws: PatternSpaceClientError.featureUnavailable("calibrationLUTUpload")) {
            try await client.calibration.uploadLUT(size: 17, rgb: rampRGB(size: 17),
                                                   name: nil, apply: false)
        }
        #expect(requestMethods(server) == ["capabilities.list"])
    }

    @Test func setMappingOnOldHostThrowsFeatureUnavailable() async throws {
        let (server, client) = try await startHost(HostScript())
        defer { client.disconnect(); server.stop() }

        #expect(try await client.output.isSDICodeMappingSupported() == false)
        await #expect(throws: PatternSpaceClientError.featureUnavailable("sdiDirectCodes")) {
            try await client.output.setSDICodeMapping(.direct)
        }
        #expect(requestMethods(server) == ["capabilities.list"])
    }

    @Test func methodNotFoundMapsToFeatureUnavailable() async throws {
        var script = HostScript(features: ["calibrationLUTUpload": true])
        script.beginError = #"{"code":-32601,"message":"Method not found"}"#
        let (server, client) = try await startHost(script)
        defer { client.disconnect(); server.stop() }

        await #expect(throws: PatternSpaceClientError.featureUnavailable("calibrationLUTUpload")) {
            _ = try await client.calibration.beginLUTUpload(size: 17, sha256: String(repeating: "a", count: 64))
        }
    }

    @Test func capabilitiesAreReadOnce() async throws {
        let (server, client) = try await startHost(HostScript(features: ["calibrationLUTUpload": true]))
        defer { client.disconnect(); server.stop() }

        #expect(try await client.calibration.isUploadSupported() == true)
        #expect(try await client.calibration.isUploadSupported() == true)
        #expect(requestMethods(server).filter { $0 == "capabilities.list" }.count == 1)
    }

    // MARK: - Upload helper

    @Test func uploadLUTRejectsBadInputBeforeAnyRequest() async throws {
        let (server, client) = try await startHost(HostScript(features: ["calibrationLUTUpload": true]))
        defer { client.disconnect(); server.stop() }

        var wrongCount = rampRGB(size: 17)
        wrongCount.removeLast()
        var aboveOne = rampRGB(size: 17)
        aboveOne[0] = 1.0001
        var belowZero = rampRGB(size: 17)
        belowZero[0] = -0.0001
        var notFinite = rampRGB(size: 17)
        notFinite[0] = .nan

        let badInputs: [[Float]] = [wrongCount, aboveOne, belowZero, notFinite]
        for input in badInputs {
            await #expect(throws: (any Error).self) {
                try await client.calibration.uploadLUT(size: 17, rgb: input, name: nil, apply: false)
            }
        }
        #expect(requestMethods(server).isEmpty)
    }

    @Test func cachedBeginSkipsTransfer() async throws {
        var script = HostScript(features: ["calibrationLUTUpload": true])
        script.beginResult = #"{"cached":true}"#
        let (server, client) = try await startHost(script)
        defer { client.disconnect(); server.stop() }

        let status = try await client.calibration.uploadLUT(size: 17, rgb: rampRGB(size: 17),
                                                            name: "a.cube", apply: true)
        #expect(status.state == "active")
        #expect(requestMethods(server) == ["capabilities.list",
                                          "calibration.beginLUTUpload",
                                          "calibration.commitLUTUpload"])
    }

    @Test func chunksAreSentInOrderWithPacing() async throws {
        let (server, client) = try await startHost(HostScript(features: ["calibrationLUTUpload": true]))
        defer { client.disconnect(); server.stop() }

        let sleeper = SleepRecorder()
        _ = try await client.calibration.uploadLUT(
            size: 17, rgb: rampRGB(size: 17), name: nil, apply: false,
            requestInterval: .milliseconds(20),
            progress: nil,
            sleep: { try await sleeper.record($0) })

        let chunkRequests = server.receivedRequests(on: 0)
            .filter { ($0["method"] as? String) == "calibration.uploadLUTChunk" }
        #expect(chunkRequests.count == 2)
        let indexes = chunkRequests.compactMap {
            ($0["params"] as? [String: Any])?["index"] as? Int
        }
        #expect(indexes == [0, 1])
        #expect(sleeper.durations == [.milliseconds(20)])
    }

    @Test func serverErrorStopsUpload() async throws {
        var script = HostScript(features: ["calibrationLUTUpload": true])
        script.failChunkIndex = 1
        let (server, client) = try await startHost(script)
        defer { client.disconnect(); server.stop() }

        await #expect(throws: (any Error).self) {
            try await client.calibration.uploadLUT(size: 17, rgb: rampRGB(size: 17),
                                                   name: nil, apply: false)
        }
        let methods = requestMethods(server)
        #expect(methods.contains("calibration.commitLUTUpload") == false)
        #expect(methods.filter { $0 == "calibration.uploadLUTChunk" }.count == 2)
    }

    @Test func uploadLUTSendsTheWholePayload() async throws {
        let (server, client) = try await startHost(HostScript(features: ["calibrationLUTUpload": true]))
        defer { client.disconnect(); server.stop() }

        let rgb = rampRGB(size: 17)
        _ = try await client.calibration.uploadLUT(size: 17, rgb: rgb, name: nil, apply: false)

        let chunks = server.receivedRequests(on: 0)
            .filter { ($0["method"] as? String) == "calibration.uploadLUTChunk" }
            .compactMap { ($0["params"] as? [String: Any])?["data"] as? String }
            .compactMap { Data(base64Encoded: $0) }
        let expected = try LUTUploadEncoding.payload(rgb: rgb, size: 17)
        #expect(Data(chunks.joined()) == expected)
    }

    // MARK: - Individual calls

    @Test func clearLUTReturnsTheHostStatus() async throws {
        let (server, client) = try await startHost(HostScript(features: ["calibrationLUTUpload": true]))
        defer { client.disconnect(); server.stop() }

        let status = try await client.calibration.clearLUT()
        #expect(status.state == "active")
    }

    @Test func setSDICodeMappingReturnsTheHostMapping() async throws {
        let (server, client) = try await startHost(HostScript(features: ["sdiDirectCodes": true]))
        defer { client.disconnect(); server.stop() }

        #expect(try await client.output.setSDICodeMapping(.direct) == .direct)
    }
}

/// Records the sleeps a paced upload asks for.
final class SleepRecorder: @unchecked Sendable {
    private let lock = NSLock()
    private var recorded: [Duration] = []

    func record(_ duration: Duration) async throws {
        lock.withLock { recorded.append(duration) }
    }

    var durations: [Duration] { lock.withLock { recorded } }
}
