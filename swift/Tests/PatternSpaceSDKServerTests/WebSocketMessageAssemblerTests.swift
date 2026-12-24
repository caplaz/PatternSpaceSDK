import Foundation
import Testing
@testable import PatternSpaceSDKServer

@Suite struct WebSocketMessageAssemblerTests {
    @Test func splitUTF8AndControlFrames() {
        var stream = WebSocketMessageAssembler()
        let emoji = Data("🌈".utf8)
        #expect(stream.consume(.init(opcode: .text, payload: emoji.prefix(1), fin: false)) == .wait)
        #expect(stream.consume(.init(opcode: .ping, payload: Data([42]))) == .pong(Data([42])))
        #expect(stream.consume(.init(opcode: .continuation, payload: Data(), fin: false)) == .wait)
        #expect(stream.consume(.init(opcode: .pong, payload: Data())) == .wait)
        #expect(stream.consume(.init(opcode: .continuation, payload: emoji.dropFirst())) == .text(emoji))
        #expect(stream.consume(.init(opcode: .text, payload: Data())) == .text(Data()))
    }

    @Test func boundedPerConnection() {
        let half = Data(repeating: 97, count: 32_768)
        var a = WebSocketMessageAssembler()
        var b = WebSocketMessageAssembler()
        #expect(a.consume(.init(opcode: .text, payload: half, fin: false)) == .wait)
        #expect(b.consume(.init(opcode: .text, payload: Data(), fin: false)) == .wait)
        #expect(a.consume(.init(opcode: .continuation, payload: half)) == .text(half + half))
        #expect(b.consume(.init(opcode: .continuation, payload: half, fin: false)) == .wait)
        #expect(b.consume(.init(opcode: .continuation, payload: half, fin: false)) == .wait)
        #expect(b.consume(.init(opcode: .continuation, payload: Data([97]))) == .close(1009))
    }

    @Test func standaloneBinaryIsUnsupported() {
        var stream = WebSocketMessageAssembler()
        #expect(stream.consume(.init(opcode: .binary, payload: Data([42]))) == .close(1003))
    }

    @Test func invalidSequenceAndClose() {
        var stream = WebSocketMessageAssembler()
        #expect(stream.consume(.init(opcode: .continuation, payload: Data())) == .close(1002))
        for (opcode, code) in [(WebSocketFrame.Opcode.text, 1002), (.binary, 1002), (.close, 1000)] {
            var pending = WebSocketMessageAssembler()
            #expect(pending.consume(.init(opcode: .text, payload: Data(), fin: false)) == .wait)
            #expect(pending.consume(.init(opcode: opcode, payload: Data())) == .close(UInt16(code)))
        }
        var invalid = WebSocketMessageAssembler()
        #expect(invalid.consume(.init(opcode: .text, payload: Data([0xc3]), fin: false)) == .wait)
        #expect(invalid.consume(.init(opcode: .continuation, payload: Data([0x20]))) == .close(1007))
    }

    @Test func malformedHeadersAreRejectedBeforePayload() {
        let invalid: [[UInt8]] = [
            [0xc1, 0x80], [0x09, 0x80], [0x0a, 0x80], [0x08, 0x80],
            [0x89, 0xfe], [0x88, 0x81], [0x80, 0x00], [0x81, 0xfe, 0, 125],
            [0x80, 0xff, 0x80, 0, 0, 0, 0, 0, 0, 0],
            [0x80, 0xff, 0, 0, 0, 0, 0, 0, 0xff, 0xff]
        ]
        for header in invalid {
            guard case .protocolError = WebSocketFrameCodec.decode(from: Data(header)) else {
                Issue.record("Accepted invalid header \(header)")
                continue
            }
        }
    }
}
