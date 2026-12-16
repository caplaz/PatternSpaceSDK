import Foundation
import Network
import dnssd

struct ResolvedService: Equatable, Sendable {
    let hostname: String
    let port: UInt16
    let instanceID: UUID
}

extension ResolvedService {
    static func resolve(_ endpoint: NWEndpoint) async -> ResolvedService? {
        guard case .service(let name, let type, let domain, let interface) = endpoint,
              ["_patternspace._tcp", "_patternspace._tcp."].contains(type.lowercased()),
              ["local", "local."].contains(domain.lowercased()),
              (1...63).contains(name.utf8.count), !name.utf8.contains(0),
              let index = UInt32(exactly: interface?.index ?? 0) else { return nil }
        return await Lookup().run(name: name, index: index)
    }

    // DNS-SD returns a hostname supplied by the peer. Only accept local DNS
    // labels suitable for both the Network endpoint and the HTTP Host header.
    static func isLocalHost(_ host: String) -> Bool {
        guard host.utf8.count <= 253, host.lowercased().hasSuffix(".local") else { return false }
        return host.split(separator: ".", omittingEmptySubsequences: false).allSatisfy { label in
            (1...63).contains(label.utf8.count) && label.utf8.allSatisfy {
                (65...90).contains($0) || (97...122).contains($0) || (48...57).contains($0)
                    || $0 == 45 || $0 == 95
            }
        }
    }

    // The callback, cancellation and DNSServiceRefDeallocate must all use the same queue.
    @MainActor private final class Lookup {
        private var service: DNSServiceRef?
        private var completion: CheckedContinuation<ResolvedService?, Never>?
        private var timeout: Task<Void, Never>?

        func run(name: String, index: UInt32) async -> ResolvedService? {
            await withTaskCancellationHandler {
                await withCheckedContinuation { continuation in
                    completion = continuation
                    guard !Task.isCancelled else { return finish(nil) }
                    let error = DNSServiceResolve(
                        &service, 0, index, name, "_patternspace._tcp", "local.",
                        Self.reply, Unmanaged.passUnretained(self).toOpaque()
                    )
                    guard error == kDNSServiceErr_NoError, let service,
                          DNSServiceSetDispatchQueue(service, .main) == kDNSServiceErr_NoError else {
                        return finish(nil)
                    }
                    // Retain the callback context until completion or timeout.
                    timeout = Task {
                        do { try await Task.sleep(for: .seconds(2)) } catch { return }
                        finish(nil)
                    }
                }
            } onCancel: {
                Task { @MainActor in self.finish(nil) }
            }
        }

        private func finish(_ result: ResolvedService?) {
            guard let completion else { return }
            self.completion = nil
            timeout?.cancel()
            timeout = nil
            if let service { DNSServiceRefDeallocate(service) }
            service = nil
            completion.resume(returning: result)
        }

        private static let reply: DNSServiceResolveReply = { _, _, _, error, _, target, port, length, txt, context in
            guard let context else { return }
            let lookup = Unmanaged<Lookup>.fromOpaque(context).takeUnretainedValue()
            guard error == kDNSServiceErr_NoError, port != 0, let target,
                  let fqdn = String(validatingCString: target), fqdn.hasSuffix("."),
                  isLocalHost(String(fqdn.dropLast())) else {
                return lookup.finish(nil)
            }
            func value(_ key: String) -> String? {
                var count: UInt8 = 0
                guard let txt, let bytes = TXTRecordGetValuePtr(length, txt, key, &count) else { return nil }
                return String(bytes: UnsafeRawBufferPointer(start: bytes, count: Int(count)), encoding: .utf8)
            }
            guard value("discoveryVersion") == "1",
                  let id = value("instanceID").flatMap(UUID.init(uuidString:)) else {
                return lookup.finish(nil)
            }
            lookup.finish(ResolvedService(
                hostname: String(fqdn.dropLast()), port: UInt16(bigEndian: port),
                instanceID: id
            ))
        }
    }
}
