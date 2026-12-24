// Sources/PatternSpaceSDKCore/Models/PanelChangeSchemas.swift
import Foundation

/// A pending output panel change reported by the host.
///
/// The host pauses live output when the panel showing it changes — a folded
/// screen, a different panel of a dual-screen device, or a reconfigured
/// display — and reports the transition here until a new patch supersedes it.
///
/// Both fields are open strings: hosts report their own panel vocabulary and
/// clients must accept values they do not know.
public struct PanelChangeNotice: Codable, Sendable, Equatable {
    /// The panel that was showing output before the change.
    public let from: String

    /// The panel that is showing output after the change.
    public let to: String

    /// Creates a panel change notice.
    public init(from: String, to: String) {
        self.from = from
        self.to = to
    }
}
