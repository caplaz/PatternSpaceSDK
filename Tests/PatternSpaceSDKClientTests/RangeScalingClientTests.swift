// Tests/PatternSpaceSDKClientTests/RangeScalingClientTests.swift
import Foundation
import Network
import Testing
@testable import PatternSpaceSDKClient
import PatternSpaceSDKCore

@Suite(.serialized) struct RangeScalingClientTests {
    private let white = PSColor(r: 1, g: 1, b: 1)

    private func startHost(supported: Bool, patchResult: String) async throws
        -> (TestWebSocketServer, PatternSpaceClient) {
        let server = try await TestWebSocketServer.start()
        let flag = supported ? #","rangeScalingControl":true"# : ""
        let capabilities = #"{"protocolVersion":"1.4","app":{"name":"PatternSpace","version":"2.6.0","build":"1"},"sdkVersion":"1.5.0","platform":"macOS","authRequired":false,"namespaces":{"capabilities":["list"]},"features":{"events":true,"displayInventory":true,"peakWhiteControl":true,"outputColorPresets":true,"measurementRange":true,"catalogPatterns":true,"customICCBuilder":false,"httpBridge":false\#(flag)}}"#
        server.setResponder { request in
            guard let id = request["id"] as? String else { return nil }
            let result = request["method"] as? String == "capabilities.list" ? capabilities : patchResult
            return #"{"jsonrpc":"2.0","id":"\#(id)","result":\#(result)}"#
        }
        let client = PatternSpaceClient(
            service: .init(name: "range-test",
                           endpoint: .hostPort(host: .ipv4(.loopback),
                                               port: NWEndpoint.Port(rawValue: server.port)!),
                           port: server.port),
            token: nil)
        client.connect()
        for await event in client.events {
            if case .connectionReady = event { break }
            break
        }
        return (server, client)
    }

    private func methods(_ server: TestWebSocketServer) -> [String] {
        server.receivedRequests(on: 0).compactMap { $0["method"] as? String }
    }

    @Test func unscaledIsRefusedBeforeSendingToAHostWithoutTheFlag() async throws {
        let (server, client) = try await startHost(supported: false, patchResult: "{}")
        defer { client.disconnect(); server.stop() }

        await #expect(throws: PatternSpaceClientError.featureUnavailable("rangeScalingControl")) {
            try await client.pattern.displayColor(white, bitDepth: .ten, rangeScaling: .unscaled)
        }
        #expect(methods(server) == ["capabilities.list"])
    }

    @Test func unscaledIsSentAndConfirmed() async throws {
        let (server, client) = try await startHost(supported: true, patchResult: #"{"rangeScaling":"none"}"#)
        defer { client.disconnect(); server.stop() }

        try await client.pattern.displayColor(white, bitDepth: .ten, rangeScaling: .unscaled)
        try await client.pattern.displayPatch(background: white, rectangles: [], bitDepth: .ten,
                                               rangeScaling: .unscaled)
        let sent = server.receivedRequests(on: 0).compactMap {
            ($0["params"] as? [String: Any])?["rangeScaling"] as? String
        }
        #expect(sent == ["none", "none"])
    }

    @Test func aReplyThatDoesNotConfirmUnscaledIsAnError() async throws {
        let (server, client) = try await startHost(supported: true, patchResult: "{}")
        defer { client.disconnect(); server.stop() }

        await #expect(throws: PatternSpaceClientError.invalidResponse(
            "the host did not confirm unscaled output")) {
            try await client.pattern.displayColor(white, bitDepth: .ten, rangeScaling: .unscaled)
        }
    }

    @Test func patchesWithoutTheFieldAskForNoCapabilities() async throws {
        let (server, client) = try await startHost(supported: false, patchResult: "{}")
        defer { client.disconnect(); server.stop() }

        try await client.pattern.displayColor(white, bitDepth: .ten)
        #expect(methods(server) == ["pattern.displayColor"])
    }
}
