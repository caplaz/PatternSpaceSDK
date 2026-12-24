import Foundation
import PatternSpaceSDKCore

struct ValueCase: Encodable { let text: String; let kind: String; let value: JSONValue? }

/// How Swift reads JSON text, including text that a more forgiving parser would accept.
func writeJSONValues() throws {
    let texts = [
        "null", "true", "false", "0", "-0", "1", "-1", "10.0", "10.5", "1e2", "1E+2", "1.5e1", "1e-2", "-10.0",
        "2147483648", "4294967296", "9007199254740993", "9223372036854775807", "-9223372036854775808",
        "9223372036854775808", "18446744073709551615", "1e18", "1e19", "1e400", "1e-400",
        #""text""#, #""10""#, #""true""#, #""\u00e9\n""#, #""\ud83d\ude00""#, #""\ud83d""#,
        "[]", "{}", "[1,2]", #"{"a":{"b":[null]}}"#, " 1 ", "",
        "NaN", "Infinity", "-Infinity", "nan", "abc", "tru", "TRUE", "01", "+1", ".5", "1.", "1f", "1d", "0x10",
        "'a'", "[1,]", #"{"a":1,}"#, "{a:1}", #"{"a" 1}"#, "[1 2]", "1 2", "[1", "//x\n1", "\"a\nb\"", "\"\t\"", #""\x""#
    ]
    let cases = texts.map { text -> ValueCase in
        guard let value = try? JSONDecoder().decode(JSONValue.self, from: Data(text.utf8)) else {
            return ValueCase(text: text, kind: "error", value: nil)
        }
        let kind: String
        switch value {
        case .null: kind = "null"
        case .bool: kind = "bool"
        case .int: kind = "int"
        case .double: kind = "double"
        case .string: kind = "string"
        case .array: kind = "array"
        case .object: kind = "object"
        }
        return ValueCase(text: text, kind: kind, value: value)
    }
    try write("json-values", cases)

    func nested(_ depth: Int) -> Data { Data((String(repeating: "[", count: depth) + String(repeating: "]", count: depth)).utf8) }
    let deepest = (1...2_000).last { (try? JSONSerialization.jsonObject(with: nested($0))) != nil } ?? 0
    let decodes = (1...2_000).last { (try? JSONDecoder().decode(JSONValue.self, from: nested($0))) != nil } ?? 0
    FileHandle.standardError.write(Data("deepest nesting: parser \(deepest), JSONValue \(decodes)\n".utf8))
}

struct Verdict: Encodable { let value: String; let accepted: Bool }

func writeRules() throws {
    let versions = ["1.0", "1.4", "1.9", "1.65535", "1.65536", "2.0", "1", "1.", "1.4.0", "01.4", "1.04", "1.+4", "1.-1", "", "1.٤"]
    let platforms = ["macOS", "Android", "visionOS", "", String(repeating: "x", count: 32), String(repeating: "x", count: 33),
                     "Android\n", "Andr\u{7F}oid", "Andr\u{200B}oid", "Andr\u{85}oid", "é"]
    func health(_ version: String, _ platform: String) throws -> Bool {
        let object: [String: Any] = ["service": "PatternSpace", "discoveryVersion": 1, "instanceID": UUID().uuidString,
                                     "platform": platform, "protocolVersion": version, "authRequired": false]
        return try JSONDecoder().decode(PatternSpaceHealth.self, from: JSONSerialization.data(withJSONObject: object)).isCompatible
    }
    try write("health-versions", versions.map { Verdict(value: $0, accepted: try health($0, "macOS")) })
    try write("health-platforms", platforms.map { Verdict(value: $0, accepted: try health("1.4", $0)) })
    try write("probe-guards", ["g", "", "a b", "~!", "é", "a\n", String(repeating: "g", count: 512), String(repeating: "g", count: 513)]
        .map { Verdict(value: $0, accepted: SignalProbeParams.isValidGuard($0)) })
    try write("lut-limits", CalibrationLUTLimits.sizes.map {
        ["size": $0, "totalBytes": CalibrationLUTLimits.totalBytes(size: $0),
         "chunkCount": CalibrationLUTLimits.chunkCount(size: $0), "chunkBytes": CalibrationLUTLimits.chunkBytes]
    })
    let codes: [PSErrorCode] = [
        .parseError, .invalidRequest, .methodNotFound, .invalidParams, .internalError, .patternNotFound, .displayError,
        .invalidBitDepth, .sourceNotActive, .rateLimitExceeded, .displayNotFound, .peakWhiteOutOfRange, .notAuthorized,
        .displaySelectionMismatch, .outputColorPresetUnsupported, .outputNotConfirmed
    ]
    try write("error-codes", Dictionary(uniqueKeysWithValues: codes.map { (String($0.rawValue), $0.defaultMessage) }))
}
