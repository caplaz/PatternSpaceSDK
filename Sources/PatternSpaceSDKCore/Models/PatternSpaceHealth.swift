import Foundation

/// Public, non-secret information returned before opening a controller session.
public struct PatternSpaceHealth: Codable, Equatable, Sendable {
    public static let path = "/patternspace/health"
    /// Ephemeral identity shared by listeners and discovery in this process.
    public static let localInstanceID = UUID()

    public let service: String
    public let discoveryVersion: Int
    public let instanceID: UUID
    public let platform: String
    public let protocolVersion: String
    public let authRequired: Bool

    public init(authRequired: Bool) {
        service = "PatternSpace"
        discoveryVersion = 1
        instanceID = Self.localInstanceID
        #if os(macOS)
        platform = "macOS"
        #elseif os(tvOS)
        platform = "tvOS"
        #elseif os(iOS)
        platform = "iOS"
        #else
        platform = "unknown"
        #endif
        protocolVersion = PatternSpaceProtocolMetadata.protocolVersion
        self.authRequired = authRequired
    }

    /// Compatibility check only. Discovery does not authenticate a peer.
    public var isCompatible: Bool {
        let parts = protocolVersion.split(separator: ".", omittingEmptySubsequences: false)
        return service == "PatternSpace" && discoveryVersion == 1 &&
            parts.count == 2 && parts[0] == "1" && UInt16(parts[1]) != nil &&
            parts[1].utf8.allSatisfy { (48...57).contains($0) } &&
            (1...32).contains(platform.utf8.count) &&
            platform.rangeOfCharacter(from: .controlCharacters) == nil
    }
}
