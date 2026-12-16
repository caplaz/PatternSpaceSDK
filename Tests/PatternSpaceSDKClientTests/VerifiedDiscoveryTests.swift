import Foundation
import Network
import PatternSpaceSDKCore
import Testing
@testable import PatternSpaceSDKClient

struct VerifiedDiscoveryTests {
    @Test func duplicateNamesAreDistinctButMultipleInterfacesAreOneDevice() throws {
        let local = PatternSpaceHealth(authRequired: true)
        let encoded = try JSONEncoder().encode(local)
        func device(_ id: UUID, ip: String) throws -> VerifiedPatternSpaceService {
            let text = String(decoding: encoded, as: UTF8.self)
                .replacingOccurrences(of: local.instanceID.uuidString, with: id.uuidString)
            let health = try JSONDecoder().decode(PatternSpaceHealth.self, from: Data(text.utf8))
            return VerifiedPatternSpaceService(name: "Studio", hostname: "studio.local",
                                               ipAddress: ip, port: 53089, health: health)
        }
        let a = UUID(), b = UUID()
        let list = try [device(local.instanceID, ip: "192.0.2.1"), device(a, ip: "192.0.2.2"),
                        device(a, ip: "192.0.2.3"), device(b, ip: "192.0.2.4")]
        let snapshot = PatternSpaceDiscovery.snapshot(list, excluding: PatternSpaceHealth.localInstanceID)
        #expect(snapshot.map(\.id) == [a, b])
        #expect(snapshot.first?.service.endpoint == .hostPort(host: "192.0.2.2", port: 53089))
        #expect(PatternSpaceDiscovery.snapshot(list, excluding: nil).count == 3)
    }
}
