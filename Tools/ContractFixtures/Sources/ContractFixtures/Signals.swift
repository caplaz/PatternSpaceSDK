import Foundation
import PatternSpaceSDKCore

func writeSignals() throws {
    let interval = SignalCaptureInterval(startedAt: 1.5, completedAt: 2.5)
    let field = SignalFieldEvidence(name: "range", provenance: .appReported, number: 1.5, integer: 9_007_199_254_740_993,
                                    token: .current, flag: true, text: "full", units: SignalToken(rawValue: "nits"),
                                    reason: .pending, capture: interval)
    let integers = SignalIntegerComponents(first: 940, second: 64, third: 512)
    let values = SignalComponents(first: 1, second: 0, third: 0.5)
    let sample = SignalSampleEvidence(role: .rectangle, ordinal: 1, representation: .receivedInteger,
                                      declaredBitDepth: 10, receivedIntegers: integers, receivedValues: values,
                                      effectiveRendererInput: values, calculatedCodes: integers,
                                      geometry: NormalizedRectangle(x: 0, y: 0, width: 1, height: 1),
                                      fields: [field], reason: .rectangleLimit)
    let stage = SignalStageEvidence(status: .confirmed, provenance: .packed, reason: .timedOut, contentID: "c",
                                    configurationIdentity: "cfg", mappingIdentity: "map", presentationIdentity: "pres",
                                    targetLifetime: "t", drawSequence: 7, submittedAt: 1, presentedAt: 2,
                                    capture: interval, fields: [field],
                                    samples: [sample, SignalSampleEvidence(role: .background, ordinal: 0)],
                                    totalSampleCount: 5)
    let identity = SignalSnapshotIdentity(diagnosticsEpoch: "e", revision: 1, targetLifetime: "t", targetRevision: 2,
                                          configurationRevision: 3, ownershipRevision: 4, sourceLifetime: "s",
                                          acceptedContentID: "a", acceptedSequence: 5, publishedContentID: "p",
                                          publishedSequence: 6)
    let context = SignalProbeContext(diagnosticsEpoch: "e", targetLifetime: "t", targetRevision: 2,
                                     configurationRevision: 3, ownershipRevision: 4)
    try write("signal-snapshot.minimal", SignalSnapshotResponse(evidence: SignalSnapshotEvidence(
        identity: SignalSnapshotIdentity(diagnosticsEpoch: "e", revision: 1), capture: interval, freshness: .unknown)))
    try write("signal-snapshot.full", SignalSnapshotResponse(
        evidence: SignalSnapshotEvidence(identity: identity, capture: interval, freshness: .current, source: stage,
                                         appMapping: stage, sdiFrame: stage, physicalSignal: stage,
                                         omissions: [.payloadLimit]),
        probeAuthorization: SignalProbeAuthorization(expectedContextGuard: "guard-1", context: context)))
    // Values that are not finite are dropped and explained when evidence is created.
    try write("signal-field.non-finite", SignalFieldEvidence(name: "n", provenance: .calculated, number: .nan))
    try write("signal-sample.non-finite", SignalSampleEvidence(
        role: .rectangle, ordinal: 0, receivedValues: SignalComponents(first: .infinity, second: 0, third: 0)))
    try write("signal-stage.truncated", SignalStageEvidence(
        samples: (0..<70).map { SignalSampleEvidence(role: .rectangle, ordinal: $0) }))
    for (name, scaling) in [("minimal", nil), ("full", RangeScaling.unscaled)] {
        try write("signal-probe-params.\(name)", SignalProbeParams(
            patch: PatchParams(background: red, rectangles: [rectangle], bitDepth: .ten, rangeScaling: scaling),
            expectedContextGuard: "guard-1"))
    }

    // A response too large for the wire, and what `validatedData()` reduces it to.
    let long = SignalFieldEvidence(name: "text", provenance: .appReported, text: String(repeating: "x", count: 300_000))
    let large = SignalSnapshotResponse(evidence: SignalSnapshotEvidence(
        identity: identity, capture: interval, freshness: .current,
        source: SignalStageEvidence(status: .available, reason: .pending, fields: [long]),
        appMapping: SignalStageEvidence(status: .available, reason: .pending)))
    try write("signal-snapshot.reduced", JSONDecoder().decode(JSONValue.self, from: large.validatedData()))
}
