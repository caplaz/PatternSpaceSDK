import Foundation
import PatternSpaceSDKCore
import Testing
@testable import PatternSpaceSDKClient

/// What a call does when the host stays silent or answers with something that is no answer.
/// Every test runs over URLSession and over Network framework.
@Suite(.serialized) struct PatternSpaceClientTests {
    typealias Path = WebSocketTransportEpochTests.TransportPath

    @Test(arguments: Path.allCases)
    func unansweredCallTimesOutAndReconnects(path: Path) async throws {
        let server = try await TestWebSocketServer.start()
        defer { server.stop() }
        let client = makeClient(server, path, callTimeout: 0.3)
        let failures = FailureRecorder(client)
        defer { client.disconnect() }
        client.connect()
        try await poll("the client is connected") { server.connectionCount == 1 }

        #expect(await failure { _ = try await client.device.status() } == .timedOut("device.status"))
        try await poll("the client is connected again") { server.connectionCount == 2 }
        #expect(server.receivedRequests(on: 1).isEmpty)
        #expect(failures.all == [.timedOut("device.status")])
    }

    @Test(arguments: Path.allCases)
    func onlyTheUnansweredCallTimesOut(path: Path) async throws {
        let server = try await TestWebSocketServer.start()
        defer { server.stop() }
        let client = makeClient(server, path, callTimeout: 1)
        defer { client.disconnect() }
        client.connect()

        async let first = failure { _ = try await client.device.status() }
        try await poll("the first call is sent") { server.requestIDs(on: 0).count == 1 }
        try await Task.sleep(for: .milliseconds(500))
        async let second = failure { _ = try await client.device.info() }
        #expect(await first == .timedOut("device.status"))
        #expect(await second == .disconnected)
    }

    @Test(arguments: Path.allCases)
    func answeredCallKeepsTheConnection(path: Path) async throws {
        let server = try await TestWebSocketServer.start()
        defer { server.stop() }
        server.setResponder { request in
            (request["id"] as? String).map { #"{"jsonrpc":"2.0","id":"\#($0)","result":true}"# }
        }
        let client = makeClient(server, path, callTimeout: 0.5)
        defer { client.disconnect() }
        client.connect()

        try await client.pattern.clear()
        try await Task.sleep(for: .milliseconds(800))
        try await client.pattern.clear()
        #expect(server.connectionCount == 1)
    }

    @Test(arguments: [#""id":"ID""#, #""id":"ID","error":{"message":"no code"}"#, #""id":"ID","error":"text""#])
    func answerWithoutResultOrErrorFailsTheCall(members: String) async throws {
        let server = try await TestWebSocketServer.start()
        defer { server.stop() }
        server.setResponder { request in
            (request["id"] as? String).map { "{\"jsonrpc\":\"2.0\",\(members.replacingOccurrences(of: "ID", with: $0))}" }
        }
        let client = makeClient(server, .urlSession, callTimeout: 5)
        defer { client.disconnect() }
        client.connect()

        #expect(await failure { try await client.pattern.clear() }
                == .invalidResponse("the answer has neither a result nor an error"))
        #expect(server.connectionCount == 1)
    }

    private func makeClient(_ server: TestWebSocketServer, _ path: Path, callTimeout: TimeInterval) -> PatternSpaceClient {
        PatternSpaceClient(
            service: PatternSpaceService(name: "test", endpoint: server.endpoint(path), port: server.port),
            token: nil, transport: WebSocketTransport(), reconnectDelay: 0.05, callTimeout: callTimeout
        )
    }

    private func failure(_ call: () async throws -> Void) async -> PatternSpaceClientError? {
        do { try await call() } catch { return error as? PatternSpaceClientError }
        return nil
    }

    private func poll(_ what: Comment, _ condition: () -> Bool) async throws {
        let deadline = ContinuousClock.now + .seconds(5)
        while !condition() {
            try #require(ContinuousClock.now < deadline, what)
            try await Task.sleep(for: .milliseconds(10))
        }
    }
}

/// Collects why the client reported a lost connection.
private final class FailureRecorder: @unchecked Sendable {
    private let lock = NSLock()
    private var recorded: [PatternSpaceClientError?] = []

    init(_ client: PatternSpaceClient) {
        let events = client.events
        Task { [self] in
            for await case .connectionFailed(let error) in events {
                lock.withLock { recorded.append(error as? PatternSpaceClientError) }
            }
        }
    }

    var all: [PatternSpaceClientError?] { lock.withLock { recorded } }
}
