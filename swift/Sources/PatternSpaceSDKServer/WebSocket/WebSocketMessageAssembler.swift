import Foundation

/// One per connection, fed serially by the receive loop. Only complete UTF-8
/// messages reach JSON-RPC. Control frames can arrive between any two fragments.
struct WebSocketMessageAssembler {
    enum Action: Equatable {
        case wait
        case text(Data)
        case pong(Data)
        case close(UInt16)
    }

    private var partial: Data?

    mutating func consume(_ frame: WebSocketFrame) -> Action {
        switch frame.opcode {
        case .ping: return .pong(frame.payload)
        case .pong: return .wait
        case .close: return .close(1000)
        case .binary: return .close(partial == nil ? 1003 : 1002)
        case .text:
            guard partial == nil else { return .close(1002) }
            // The codec already bounds the first frame.
            if frame.fin { return complete(frame.payload) }
            partial = frame.payload
            return .wait
        case .continuation:
            guard let count = partial?.count else { return .close(1002) }
            guard frame.payload.count <= WebSocketFrameCodec.maxPayloadBytes - count else {
                return .close(1009)
            }
            partial?.append(frame.payload)
            guard frame.fin, let message = partial else { return .wait }
            partial = nil
            return complete(message)
        }
    }

    private func complete(_ message: Data) -> Action {
        guard String(data: message, encoding: .utf8) != nil else { return .close(1007) }
        return .text(message)
    }
}
