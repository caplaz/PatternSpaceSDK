import Foundation
import Network
import PatternSpaceSDKCore
import dnssd

/// An advertisement whose identity matched a live health response.
public struct VerifiedPatternSpaceService: Sendable, Identifiable, Equatable {
    public let name: String
    public let hostname: String
    public let ipAddress: String
    public let port: UInt16
    public let health: PatternSpaceHealth
    public var id: UUID { health.instanceID }

    /// Connect to the address that answered the probe, without resolving the name again.
    public var service: PatternSpaceService {
        let endpoint = NWEndpoint.hostPort(host: NWEndpoint.Host(ipAddress), port: NWEndpoint.Port(rawValue: port)!)
        return PatternSpaceService(name: name, endpoint: endpoint, port: port)
    }
}

public enum PatternSpaceDiscoveryError: Error, Sendable {
    case localNetworkDenied
    case browserFailed(NWError)
}

extension PatternSpaceDiscovery {
    /// Yields complete snapshots of responsive discovery v1 hosts on the local network.
    /// Cancelling the consuming task stops browsing and in-flight probes.
    /// Pass nil to include servers in this process (for example, in integration tests).
    public func verifiedServices(
        excluding instanceID: UUID? = PatternSpaceHealth.localInstanceID
    ) -> AsyncThrowingStream<[VerifiedPatternSpaceService], Error> {
        AsyncThrowingStream(bufferingPolicy: .bufferingNewest(1)) { output in
            let browser = NWBrowser(for: .bonjourWithTXTRecord(type: "_patternspace._tcp", domain: "local."), using: .tcp)
            let (events, input) = AsyncStream<Set<NWBrowser.Result>>.makeStream(bufferingPolicy: .bufferingNewest(1))
            browser.stateUpdateHandler = { state in
                switch state {
                case .waiting(.dns(let code)) where code == kDNSServiceErr_PolicyDenied,
                     .failed(.dns(let code)) where code == kDNSServiceErr_PolicyDenied:
                    output.finish(throwing: PatternSpaceDiscoveryError.localNetworkDenied)
                case .failed(let error):
                    output.finish(throwing: PatternSpaceDiscoveryError.browserFailed(error))
                case .waiting:
                    input.yield([])
                case .cancelled:
                    input.finish()
                default: break
                }
            }
            browser.browseResultsChangedHandler = { results, _ in input.yield(results) }
            let worker = Task {
                let monitor = ServiceMonitor(excluding: instanceID, output: output)
                for await results in events {
                    await monitor.replace(results)
                }
                await monitor.stop()
                output.finish()
            }
            output.onTermination = { _ in
                worker.cancel()
                input.finish()
                browser.cancel()
            }
            browser.start(queue: DispatchQueue(label: "com.patternspace.verified-discovery"))
        }
    }
}

/// A new Bonjour snapshot invalidates pending replies from the old one.
/// Periodic probes also catch a silent host whose DNS record has not expired.
private actor ServiceMonitor {
    let excluded: UUID?
    let output: AsyncThrowingStream<[VerifiedPatternSpaceService], Error>.Continuation
    private var current: [NWBrowser.Result: VerifiedPatternSpaceService] = [:]
    private var last: [VerifiedPatternSpaceService] = []
    private var task: Task<Void, Never>?

    init(excluding: UUID?, output: AsyncThrowingStream<[VerifiedPatternSpaceService], Error>.Continuation) {
        excluded = excluding
        self.output = output
    }

    func stop() {
        task?.cancel()
        task = nil
    }

    func replace(_ results: Set<NWBrowser.Result>) {
        stop()
        current = current.filter { results.contains($0.key) }
        publish()
        let candidates = results.filter { result in
            guard case .bonjour(let txt) = result.metadata,
                  let id = ServiceProbe.advertisedID(txt.dictionary) else { return false }
            return id != excluded
        }
        guard !candidates.isEmpty else { return }
        task = Task {
            repeat {
                await check(candidates)
                do { try await Task.sleep(for: .seconds(15)) } catch { return }
            } while !Task.isCancelled
        }
    }

    private func check(_ results: Set<NWBrowser.Result>) async {
        await withTaskGroup(of: (NWBrowser.Result, VerifiedPatternSpaceService?).self) { group in
            var remaining = results.makeIterator()
            for _ in 0..<4 {
                guard let result = remaining.next() else { break }
                group.addTask { (result, await ServiceProbe.verify(result)) }
            }
            for await (result, host) in group {
                guard !Task.isCancelled else { return }
                current[result] = host
                publish()
                if let next = remaining.next() {
                    group.addTask { (next, await ServiceProbe.verify(next)) }
                }
            }
        }
    }

    private func publish() {
        let snapshot = PatternSpaceDiscovery.snapshot(current.values, excluding: excluded)
        if last != snapshot {
            last = snapshot
            output.yield(snapshot)
        }
    }
}

extension PatternSpaceDiscovery {
    static func snapshot(_ services: some Sequence<VerifiedPatternSpaceService>,
                         excluding instanceID: UUID?) -> [VerifiedPatternSpaceService] {
        var seen = Set<UUID>()
        return services.sorted { ($0.name, $0.ipAddress, $0.port) < ($1.name, $1.ipAddress, $1.port) }
            .filter { $0.id != instanceID && seen.insert($0.id).inserted }
    }
}
