// Sources/PatternSpaceSDKCore/Models/RangeScaling.swift

/// Whether the host range-scales a patch's values on their way to the output.
///
/// The field is optional on `pattern.displayColor`, `pattern.displayPatch` and
/// `pattern.displayProbe`, and applies to that request only.
public enum RangeScaling: String, Codable, Sendable, Equatable, CaseIterable {
    /// The host scales the values to the range of its current output. The default.
    case output

    /// The host does no range scaling: `value × (2^bitDepth − 1)` is the code it
    /// hands to the output, clamped to the codes that output can carry.
    case unscaled = "none"
}

/// Result of a pattern call that carried `rangeScaling`.
public struct RangeScalingResult: Codable, Sendable, Equatable {
    /// The range scaling the host applied.
    public let rangeScaling: RangeScaling

    /// Creates a result that confirms the applied range scaling.
    public init(rangeScaling: RangeScaling) {
        self.rangeScaling = rangeScaling
    }
}
