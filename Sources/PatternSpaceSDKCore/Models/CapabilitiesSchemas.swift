import Foundation

/// App version metadata returned by `capabilities.list`.
public struct AppMetadata: Codable, Sendable, Equatable {
    public let name: String
    public let version: String
    public let build: String

    public init(name: String, version: String, build: String) {
        self.name = name
        self.version = version
        self.build = build
    }
}

/// Feature flags returned by `capabilities.list`.
public struct CapabilityFeatures: Codable, Sendable, Equatable {
    public let events: Bool
    public let displayInventory: Bool
    public let peakWhiteControl: Bool
    public let outputColorPresets: Bool
    public let measurementRange: Bool
    public let catalogPatterns: Bool
    public let customICCBuilder: Bool
    public let httpBridge: Bool
    public let signalSnapshot: Bool?
    public let signalProbe: Bool?
    /// Whether the host honours `rangeScaling` on pattern calls, on every output it can select.
    public let rangeScalingControl: Bool?
    /// Whether the host accepts chunked calibration LUT uploads.
    public let calibrationLUTUpload: Bool?

    public init(
        events: Bool,
        displayInventory: Bool,
        peakWhiteControl: Bool,
        outputColorPresets: Bool,
        measurementRange: Bool,
        catalogPatterns: Bool,
        customICCBuilder: Bool,
        httpBridge: Bool,
        signalSnapshot: Bool? = nil,
        signalProbe: Bool? = nil,
        rangeScalingControl: Bool? = nil,
        calibrationLUTUpload: Bool? = nil
    ) {
        self.events = events
        self.displayInventory = displayInventory
        self.peakWhiteControl = peakWhiteControl
        self.outputColorPresets = outputColorPresets
        self.measurementRange = measurementRange
        self.catalogPatterns = catalogPatterns
        self.customICCBuilder = customICCBuilder
        self.httpBridge = httpBridge
        self.signalSnapshot = signalSnapshot
        self.signalProbe = signalProbe
        self.rangeScalingControl = rangeScalingControl
        self.calibrationLUTUpload = calibrationLUTUpload
    }
}

/// Result payload for `capabilities.list`.
public struct CapabilitiesResult: Codable, Sendable, Equatable {
    public let protocolVersion: String
    public let app: AppMetadata
    public let sdkVersion: String
    public let platform: PlatformName
    public let authRequired: Bool
    public let namespaces: [String: [String]]
    public let features: CapabilityFeatures

    /// Whether the host supports `output.blank` / `output.resume`; nil from older hosts.
    public let outputBlank: Bool?

    public init(
        protocolVersion: String,
        app: AppMetadata,
        sdkVersion: String,
        platform: PlatformName,
        authRequired: Bool,
        namespaces: [String: [String]],
        features: CapabilityFeatures,
        outputBlank: Bool? = nil
    ) {
        self.protocolVersion = protocolVersion
        self.app = app
        self.sdkVersion = sdkVersion
        self.platform = platform
        self.authRequired = authRequired
        self.namespaces = namespaces
        self.features = features
        self.outputBlank = outputBlank
    }
}
