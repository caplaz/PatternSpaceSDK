import Foundation

/// Everything from taking a request to the call of the delegate runs here, so a delegate that is
/// bound to an actor, such as the main actor, sees the requests of a client in the order they were
/// sent. Only waiting for the outcome runs next to other requests.
@globalActor actor RequestOrder {
    static let shared = RequestOrder()
}

/// Requests of one client that wait to be handled, oldest first.
final class RequestQueue: @unchecked Sendable {
    private let lock = NSLock()
    private var requests: [Data] = []

    func append(_ request: Data) {
        lock.lock(); defer { lock.unlock() }
        requests.append(request)
    }

    func removeFirst() -> Data {
        lock.lock(); defer { lock.unlock() }
        return requests.removeFirst()
    }
}
