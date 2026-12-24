import Foundation
import Network
import PatternSpaceSDKCore
@testable import PatternSpaceSDKServer
import Testing

private struct Received {
    let data: Data?
    let eof: Bool
    let error: NWError?
}

private func receiveOnce(_ connection: NWConnection) async -> Received {
    await withCheckedContinuation { continuation in
        connection.receive(minimumIncompleteLength: 1, maximumLength: 4096) { data, _, eof, error in
            continuation.resume(returning: Received(data: data, eof: eof, error: error))
        }
    }
}

/// Every listener event, so a refused connection can name what the server reported.
private final class ListenerLog: @unchecked Sendable {
    private let lock = NSLock()
    private var events: [String] = []

    func add(_ event: PatternSpaceServerListenerEvent) { lock.withLock { events.append("\(event)") } }
    var description: String { lock.withLock { events.joined(separator: ", ") } }
}

/// Exercise the actual frame boundary used by ColourSpace. A WebSocket client
/// API would decide for itself where to split and when to send the ping.
struct FragmentedLUTUploadTests {
    private func withConnection(
        port: UInt16, body: (NWConnection, MockDelegate, Data) async throws -> Void
    ) async throws {
        let delegate = MockDelegate()
        let server = PatternSpaceServer(token: "test-token", delegate: delegate) { authenticated in
            ConnectionReadyParams(
                protocolVersion: PatternSpaceProtocolMetadata.protocolVersion,
                name: "LUT test", resolution: Resolution(width: 1920, height: 1080),
                colorFormat: "RGB", bitDepth: 10, hdrMode: "SDR", refreshRate: 60,
                outputRange: "full", currentPatternId: nil, sourceActive: true, authenticated: authenticated
            )
        }
        let (ready, events) = AsyncStream<Bool>.makeStream()
        let log = ListenerLog()
        server.onListenerEvent = { event in
            log.add(event)
            if case .ready = event { events.yield(true) } else { events.yield(false) }
        }
        // These tests run at the same time, and one name for all makes their listeners restart.
        try server.start(port: port, deviceName: "PatternSpaceSDK fragmented upload \(port)")
        defer { server.stop() }
        let bindTimeout = Task {
            try await Task.sleep(for: .seconds(5))
            events.finish()
        }
        defer { bindTimeout.cancel() }
        var iterator = ready.makeAsyncIterator()
        try #require(await iterator.next() == true)
        let connection = try await connect(to: try #require(NWEndpoint.Port(rawValue: port)), log: log)
        let timeout = Task {
            try await Task.sleep(for: .seconds(5))
            connection.cancel()
        }
        defer { timeout.cancel(); connection.cancel() }
        let upgrade = "GET /patternspace HTTP/1.1\r\nHost: 127.0.0.1:\(port)\r\n"
            + "Upgrade: websocket\r\nConnection: Upgrade\r\n"
            + "Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\nSec-WebSocket-Version: 13\r\n"
            + "Authorization: Bearer test-token\r\n\r\n"
        try await body(connection, delegate, Data(upgrade.utf8))
    }

    private func connect(to port: NWEndpoint.Port, log: ListenerLog) async throws -> NWConnection {
        let deadline = ContinuousClock.now + .seconds(2)
        while true {
            let connection = NWConnection(host: .ipv4(.loopback), port: port, using: .tcp)
            let (states, continuation) = AsyncStream<NWConnection.State>.makeStream()
            connection.stateUpdateHandler = { continuation.yield($0) }
            connection.start(queue: .global())
            for await state in states {
                let refusal: NWError
                switch state {
                case .ready: return connection
                case .waiting(let error), .failed(let error): refusal = error
                default: continue
                }
                connection.cancel()
                let retry = refusal == .posix(.ECONNREFUSED) && ContinuousClock.now < deadline
                try #require(retry, """
                    port \(port): \(refusal), listener: \(log.description), \
                    open sockets: \(retry ? "" : openSockets(on: port))
                    """)
                break
            }
            try await Task.sleep(for: .milliseconds(20))
        }
    }

    /// What the system itself says about `port`, to tell a listener that never bound from one that refuses.
    private func openSockets(on port: NWEndpoint.Port) -> String {
        #if os(macOS)
        let lsof = Process()
        lsof.executableURL = URL(filePath: "/usr/sbin/lsof")
        lsof.arguments = ["-nP", "-iTCP:\(port.rawValue)"]
        let output = Pipe()
        lsof.standardOutput = output
        lsof.standardError = output
        do { try lsof.run() } catch { return "\(error)" }
        let data = output.fileHandleForReading.readDataToEndOfFile()
        lsof.waitUntilExit()
        return data.isEmpty ? "none" : String(decoding: data, as: UTF8.self)
        #else
        return "unknown"
        #endif
    }

    private func paddedHeader(_ upgrade: Data, size: Int) -> Data {
        var header = Data(upgrade.dropLast(2))
        header.append(Data("X-Padding: ".utf8))
        header.append(Data(repeating: 97, count: size - header.count - 4))
        header.append(Data("\r\n\r\n".utf8))
        return header
    }

    @Test func headerLimitExcludesFirstFragment() async throws {
        try await withConnection(port: 18_818) { connection, _, upgrade in
            // One write encourages coalescing. TCP can still split it anywhere.
            let header = paddedHeader(upgrade, size: 16_384)
            let requestData = request(method: "device.status")
            let first = masked(0x01, requestData.prefix(12))
            connection.send(content: header + first, completion: .idempotent)
            var reader = Reader(connection: connection)
            try await reader.readUpgrade()
            connection.send(content: masked(0x80, requestData.dropFirst(12)), completion: .idempotent)
            let response = try await reader.frame(0x81)
            let rpc = try responseObject(from: response)
            #expect(rpc.object?["id"] == .string("1"))
            #expect(rpc.object?["result"] != nil)
        }
    }

    @Test(arguments: [true, false])
    func oversizedHeaderClosesBeforeUpgrade(terminated: Bool) async throws {
        try await withConnection(port: terminated ? 18_819 : 18_820) { connection, _, upgrade in
            let header = paddedHeader(upgrade, size: 16_385)
            let input = terminated ? header : Data(header.dropLast(4)) + Data("aaaa".utf8)
            connection.send(content: input, completion: .idempotent)
            let received = await receiveOnce(connection)
            // A local watchdog cancellation must never count as a remote close.
            let reset = received.error == .posix(.ECONNRESET)
            #expect(received.data?.isEmpty != false && (reset || (received.eof && received.error == nil)),
                    "\(received), connection \(connection.state)")
        }
    }

    @Test(arguments: [1003, 1007])
    func invalidMessageReturnsCloseCode(code: Int) async throws {
        try await withConnection(port: code == 1003 ? 18_821 : 18_822) { connection, _, upgrade in
            connection.send(content: upgrade, completion: .idempotent)
            var reader = Reader(connection: connection)
            try await reader.readUpgrade()
            let input = code == 1003
                ? masked(0x82, Data([42]))
                : masked(0x01, Data([0xc3])) + masked(0x80, Data([0x20]))
            connection.send(content: input, completion: .idempotent)
            let close = try await reader.frame(0x88)
            #expect(close == Data([UInt8(code >> 8), UInt8(code & 255)]))
        }
    }

    @Test func colourSpaceChunkDispatchesOnceAfterContinuation() async throws {
        try await withConnection(port: 18_817) { connection, delegate, upgrade in
            connection.send(content: upgrade, completion: .idempotent)
            var reader = Reader(connection: connection)
            try await reader.readUpgrade()
            try await verifyChunks(connection, delegate, &reader)
        }
    }

    private func verifyChunks(_ connection: NWConnection, _ delegate: MockDelegate, _ reader: inout Reader) async throws {
        // 3,750 RGB samples in the protocol's little-endian Float32 format.
        let samples = (0..<11_250).map { (Float($0 % 256) / 255).bitPattern.littleEndian }
        let raw = samples.withUnsafeBytes { Data($0) }
        let message = request(method: "calibration.uploadLUTChunk",
                              params: #"{"uploadId":"upload-1","index":0,"data":"\#(raw.base64EncodedString())"}"#)
        let split = 32_768
        let ping = Data("still here".utf8)
        let first = masked(0x01, message.prefix(split)) + masked(0x89, ping)
        connection.send(content: first, completion: .idempotent)
        // Withhold FIN until the pong arrives. The first fragment cannot
        // generate an RPC error, dispatch a chunk or block a control frame.
        let pong = try await reader.frame(0x8a)
        #expect(pong == ping)
        #expect(delegate.chunkContexts.isEmpty)

        connection.send(content: masked(0x80, message.dropFirst(split)), completion: .idempotent)
        let reply = try await reader.frame(0x81)
        let rpc = try responseObject(from: reply)
        try #require(rpc.object?["error"] == nil, "\(String(decoding: reply, as: UTF8.self))")
        #expect(rpc.object?["id"] == .string("1"))
        #expect(rpc.object?["result"]?.object?["received"] == .int(45_000))
        #expect(delegate.lutChunkIndexes == [0])
        #expect(delegate.lutUploadBytes == raw)

        // More than 60 frames still constitute a single additional request.
        let second = request(method: "calibration.uploadLUTChunk",
                             params: #"{"uploadId":"upload-1","index":1,"data":"\#(raw.base64EncodedString())"}"#)
        var frames = Data()
        for start in stride(from: 0, to: second.count, by: 900) {
            let end = min(start + 900, second.count)
            let opcode: UInt8 = start == 0 ? 0x01 : (end == second.count ? 0x80 : 0x00)
            frames.append(masked(opcode, second[start..<end]))
        }
        connection.send(content: frames, completion: .idempotent)
        let next = try await reader.frame(0x81)
        #expect(try responseObject(from: next).object?["result"]?.object?["received"] == .int(90_000))
        #expect(delegate.lutChunkIndexes == [0, 1])

        // Two individually valid frames exceed the aggregate message bound.
        let oversized = masked(0x01, Data(repeating: 32, count: 32_768))
            + masked(0x80, Data(repeating: 32, count: 32_769))
        connection.send(content: oversized, completion: .idempotent)
        let close = try await reader.frame(0x88)
        #expect(close == Data([0x03, 0xf1])) // 1009
        #expect(delegate.lutChunkIndexes == [0, 1])
    }

    private func masked(_ first: UInt8, _ payload: Data) -> Data {
        let key = (0..<4).map { _ in UInt8.random(in: .min ... .max) }
        var frame = Data([first])
        if payload.count < 126 {
            frame.append(0x80 | UInt8(payload.count))
        } else {
            frame.append(contentsOf: [0xfe, UInt8(payload.count >> 8), UInt8(truncatingIfNeeded: payload.count)])
        }
        frame.append(contentsOf: key)
        frame.append(contentsOf: payload.enumerated().map { $0.element ^ key[$0.offset % 4] })
        return frame
    }

    /// Preserve any coalesced bytes following the HTTP header or a reply.
    private struct Reader {
        let connection: NWConnection
        var buffer = Data()

        mutating func readUpgrade() async throws {
            let end = Data("\r\n\r\n".utf8)
            while buffer.range(of: end) == nil { try await receive() }
            let boundary = try #require(buffer.range(of: end))
            try #require(buffer.starts(with: "HTTP/1.1 101".utf8))
            buffer.removeSubrange(buffer.startIndex..<boundary.upperBound)
            let greeting = try await frame(0x81)
            try #require(try responseObject(from: greeting).object?["method"] == .string("connectionReady"))
        }

        mutating func frame(_ expected: UInt8) async throws -> Data {
            while buffer.count < 2 { try await receive() }
            let first = buffer.removeFirst()
            try #require(first == expected)
            var count = Int(buffer.removeFirst())
            try #require(count <= 126)
            if count == 126 {
                while buffer.count < 2 { try await receive() }
                let high = Int(buffer.removeFirst())
                count = high << 8 | Int(buffer.removeFirst())
            }
            while buffer.count < count { try await receive() }
            defer { buffer.removeFirst(count) }
            return Data(buffer.prefix(count))
        }

        mutating func receive() async throws {
            let received = await receiveOnce(connection)
            let bytes = try #require(received.data, "\(received), connection \(connection.state)")
            try #require(!bytes.isEmpty && buffer.count + bytes.count <= 16_384)
            buffer.append(bytes)
        }
    }
}
