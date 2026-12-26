import Foundation
import Testing
@testable import PatternSpaceSDKServer
import PatternSpaceSDKCore

/// Keeps every color waiting until the test releases it. It is bound to the main actor, like the
/// delegate of an app.
@MainActor private final class HoldingDelegate: PatternSpaceServerDelegate {
    nonisolated let isSourceActive = true
    private(set) var admitted: [Int] = []
    private var waiting: [CheckedContinuation<Void, Never>] = []

    func displayColor(_ color: PSColor, bitDepth: BitDepth, context: OutputRequestContext) async throws {
        admitted.append(Int(color.r * 1000))
        await withCheckedContinuation { waiting.append($0) }
    }

    func awaitAdmitted(_ count: Int) async throws {
        for _ in 0..<500 where admitted.count < count { try await Task.sleep(for: .milliseconds(10)) }
        try #require(admitted.count == count)
    }

    /// The server must not call this for a delegate without range scaling. The SDK's default runs on
    /// Swift's thread pool, where two colors can swap places.
    private(set) var detours = 0
    func displayColor(_ color: PSColor, bitDepth: BitDepth, rangeScaling: RangeScaling?,
                      context: OutputRequestContext) async throws {
        detours += 1
        try await displayColor(color, bitDepth: bitDepth, context: context)
    }

    func forgetAdmitted() { admitted = [] }

    func releaseAll() {
        waiting.forEach { $0.resume() }
        waiting = []
    }

    private static let status = OutputStatus(
        owner: .jsonClient, ownerConnected: true, blankRequester: .jsonClient,
        blanked: .remote, blankPending: false, failure: nil, idleBlankSeconds: nil,
        epoch: "6F9619FF-8B86-D011-B42D-00C04FC964FF", revision: 5
    )
    func blankOutput(context: OutputRequestContext) async throws -> OutputStatus { Self.status }
    func resumeOutput(context: OutputRequestContext) async throws -> OutputStatus { Self.status }
    func displayPattern(id: String, context: OutputRequestContext) async throws {}
    func displayPatch(_ params: PatchParams, context: OutputRequestContext) async throws {}
    func clearDisplay(context: OutputRequestContext) async throws {}
    func listPatterns(category: String?, subcategory: String?) async throws -> [PatternInfo] { [] }
    func getPattern(id: String) async throws -> PatternInfo { throw PSDispatchError(.patternNotFound) }
    func deviceInfo() async throws -> DeviceInfo { throw PSDispatchError(.internalError) }
    func deviceStatus() async throws -> DeviceStatus { DeviceStatus(currentPatternId: nil, sourceActive: true) }
    func capabilities() async throws -> CapabilitiesResult { throw PSDispatchError(.internalError) }
    func listDisplays() async throws -> DisplayListResult {
        DisplayListResult(platform: .macOS, selectedDisplayId: nil, displays: [])
    }
    func setPeakWhite(_ params: SetPeakWhiteParams) async throws -> DisplayEntry {
        throw PSDispatchError(.displayNotFound)
    }
}

@Suite(.serialized) @MainActor struct PatternSpaceServerLiveTests {
    private let holding = HoldingDelegate()

    private func serve(port: UInt16, _ body: (URLSessionWebSocketTask) async throws -> Void) async throws {
        let server = PatternSpaceServer(token: nil, delegate: holding) { authenticated in
            ConnectionReadyParams(
                protocolVersion: PatternSpaceProtocolMetadata.protocolVersion,
                name: "Test PatternSpace", resolution: Resolution(width: 1920, height: 1080),
                colorFormat: "RGB", bitDepth: 10, hdrMode: "SDR", refreshRate: 60,
                outputRange: "full", currentPatternId: nil, sourceActive: true, authenticated: authenticated
            )
        }
        let (listening, events) = AsyncStream.makeStream(of: Bool.self)
        server.onListenerEvent = { event in
            if case .ready = event { events.yield(true) } else { events.yield(false) }
        }
        try server.start(port: port, deviceName: "PatternSpaceSDK order test")
        defer { server.stop() }
        try #require(await listening.first { _ in true } == true)
        let client = URLSession.shared.webSocketTask(with: URL(string: "ws://127.0.0.1:\(port)/patternspace")!)
        client.resume()
        defer { client.cancel() }
        _ = try await client.receive() // connection.ready
        try await body(client)
        holding.releaseAll()
    }

    private func color(_ number: Int) -> URLSessionWebSocketTask.Message {
        .string(#"{"jsonrpc":"2.0","id":\#(number),"method":"pattern.displayColor","#
            + #""params":{"r":\#(Double(number) / 1000 + 0.0001),"g":0,"b":0,"bitDepth":10}}"#)
    }

    private func nextId(_ client: URLSessionWebSocketTask) async throws -> JSONValue? {
        guard case .string(let text) = try await client.receive() else { return nil }
        return try JSONDecoder().decode(JSONValue.self, from: Data(text.utf8)).object?["id"]
    }

    @Test func requestsAreAdmittedInWireOrder() async throws {
        // Several rounds, because two requests swap places only now and then.
        for _ in 1...10 {
            holding.forgetAdmitted()
            try await serve(port: 18_851) { client in
                for number in 1...60 { try await client.send(color(number)) }
                try await holding.awaitAdmitted(60)
                #expect(holding.admitted == Array(1...60))
                #expect(holding.detours == 0)
            }
        }
    }

    @Test func blankIsAnsweredWhileAPatchIsWaiting() async throws {
        try await serve(port: 18_852) { client in
            try await client.send(color(1))
            try await holding.awaitAdmitted(1)
            try await client.send(.string(#"{"jsonrpc":"2.0","id":2,"method":"output.blank"}"#))
            #expect(try await nextId(client) == .int(2))
            holding.releaseAll()
            #expect(try await nextId(client) == .int(1))
        }
    }
}
