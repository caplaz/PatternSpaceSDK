import CryptoKit
import Foundation
import Network
import Testing
@testable import PatternSpaceSDKClient

/// A host counts a client as connected when it accepts the upgrade request, a moment before the client has
/// read the reply. A client that leaves in between must still close its socket, or the host keeps it.
struct DisconnectWhileConnectingTests {
    enum Reply: CaseIterable, Sendable { case never, afterDisconnect, justBeforeDisconnect }

    @Test(arguments: WebSocketTransportEpochTests.TransportPath.allCases, Reply.allCases)
    func theSocketCloses(path: WebSocketTransportEpochTests.TransportPath, reply: Reply) async throws {
        let server = try await UpgradeServer.start()
        defer { server.stop() }
        for round in 0..<8 {
            let transport = WebSocketTransport()
            transport.connect(to: server.endpoint(path), token: nil)
            try await poll("request \(round)") { server.requests == round + 1 }
            if reply == .justBeforeDisconnect {
                server.accept(round)
                // From before the client reads the reply until after it.
                try await Task.sleep(for: .microseconds(round * 100))
            }
            transport.disconnect()
            transport.flushForTesting()
            if reply == .afterDisconnect { server.accept(round) }
            try await poll("close \(round)") { server.closed == round + 1 }
        }
    }

    private func poll(_ what: String, _ condition: () -> Bool) async throws {
        let deadline = ContinuousClock.now + .seconds(5)
        while !condition() {
            try #require(ContinuousClock.now < deadline, "no \(what) within 5 seconds")
            try await Task.sleep(for: .milliseconds(2))
        }
    }
}

/// Reads upgrade requests and answers only when told to. It never closes a socket itself.
private final class UpgradeServer: @unchecked Sendable {
    private let queue = DispatchQueue(label: "UpgradeServer")
    private let listener: NWListener
    private var sockets: [(connection: NWConnection, key: String)] = []
    private var closedCount = 0

    private init() throws { listener = try NWListener(using: .tcp, on: .any) }

    static func start() async throws -> UpgradeServer {
        let server = try UpgradeServer()
        await withCheckedContinuation { ready in
            server.listener.stateUpdateHandler = { if case .ready = $0 { ready.resume() } }
            server.listener.newConnectionHandler = { [weak server] in server?.serve($0) }
            server.listener.start(queue: server.queue)
        }
        return server
    }

    var requests: Int { queue.sync { sockets.count } }
    var closed: Int { queue.sync { closedCount } }

    func endpoint(_ path: WebSocketTransportEpochTests.TransportPath) -> NWEndpoint {
        let port = listener.port!
        switch path {
        case .urlSession: return .hostPort(host: "127.0.0.1", port: port)
        case .native: return .url(URL(string: "ws://127.0.0.1:\(port.rawValue)/patternspace")!)
        }
    }

    func accept(_ index: Int) {
        queue.sync {
            let digest = Insecure.SHA1.hash(data: Data((sockets[index].key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").utf8))
            let reply = "HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n"
                + "Sec-WebSocket-Accept: \(Data(digest).base64EncodedString())\r\n\r\n"
            sockets[index].connection.send(content: Data(reply.utf8), completion: .contentProcessed { _ in })
        }
    }

    func stop() {
        queue.sync { sockets.forEach { $0.connection.cancel() } }
        listener.cancel()
    }

    private func serve(_ connection: NWConnection) {
        connection.start(queue: queue)
        receive(connection, head: Data())
    }

    private func receive(_ connection: NWConnection, head: Data?) {
        connection.receive(minimumIncompleteLength: 1, maximumLength: 65_536) { [weak self] data, _, end, error in
            guard let self else { return }
            var rest = head
            if let data, var text = rest {
                text.append(data)
                rest = text
                let lines = String(decoding: text, as: UTF8.self)
                if lines.hasSuffix("\r\n\r\n") {
                    let key = lines.split(separator: "\r\n").first { $0.lowercased().hasPrefix("sec-websocket-key:") }
                    sockets.append((connection, String(key?.dropFirst(18) ?? "").trimmingCharacters(in: .whitespaces)))
                    rest = nil
                }
            }
            // A close frame counts: the real server ends the connection when it reads one.
            let closeFrame = head == nil && data?.first == 0x88
            if end || error != nil || closeFrame { closedCount += 1 } else { receive(connection, head: rest) }
        }
    }
}
