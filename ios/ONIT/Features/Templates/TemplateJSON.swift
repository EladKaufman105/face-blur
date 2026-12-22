// A small JSON value for the template files. A template is stored as the SAME JSON the Android app and the web app
// write (web/src/lib/template.ts `templateToJson`), so a file made on one platform loads on the others. The value keeps
// the order of an object's keys (so what iOS writes is byte for byte what the web writes) and compares objects by
// their keys, not their order (so a test can compare a file from another platform).
import Foundation

struct TemplateJSONMember: Equatable {
    var key: String
    var value: TemplateJSON
}

enum TemplateJSON: Equatable {
    case null
    case bool(Bool)
    case number(Double)
    case string(String)
    case array([TemplateJSON])
    case object([TemplateJSONMember])

    static func == (a: TemplateJSON, b: TemplateJSON) -> Bool {
        switch (a, b) {
        case (.null, .null): return true
        case (.bool(let x), .bool(let y)): return x == y
        case (.number(let x), .number(let y)): return x == y
        case (.string(let x), .string(let y)): return x == y
        case (.array(let x), .array(let y)): return x == y
        case (.object(let x), .object(let y)):
            if x.count != y.count { return false }
            var left: [String: TemplateJSON] = [:]
            for m in x { left[m.key] = m.value }
            for m in y {
                guard let v = left[m.key], v == m.value else { return false }
            }
            return true
        default: return false
        }
    }

    // MARK: Building

    /// An object from (key, value) pairs, in this order.
    static func obj(_ pairs: [(String, TemplateJSON)]) -> TemplateJSON {
        return .object(pairs.map { TemplateJSONMember(key: $0.0, value: $0.1) })
    }

    static func num(_ v: Int) -> TemplateJSON { return .number(Double(v)) }

    // MARK: Reading

    var object: [String: TemplateJSON]? {
        guard case .object(let m) = self else { return nil }
        var out: [String: TemplateJSON] = [:]
        for x in m { out[x.key] = x.value }
        return out
    }

    var stringValue: String? {
        if case .string(let s) = self { return s }
        return nil
    }

    var numberValue: Double? {
        if case .number(let d) = self { return d }
        return nil
    }

    var boolValue: Bool? {
        if case .bool(let b) = self { return b }
        return nil
    }

    var arrayValue: [TemplateJSON]? {
        if case .array(let a) = self { return a }
        return nil
    }

    /// JavaScript truthiness (the web's `!!value`).
    var truthy: Bool {
        switch self {
        case .null: return false
        case .bool(let b): return b
        case .number(let d): return d != 0 && !d.isNaN
        case .string(let s): return !s.isEmpty
        case .array, .object: return true
        }
    }

    // MARK: Parsing

    static func parse(_ text: String) -> TemplateJSON? {
        guard let data = text.data(using: .utf8) else { return nil }
        return parse(data)
    }

    static func parse(_ data: Data) -> TemplateJSON? {
        guard let any = try? JSONSerialization.jsonObject(with: data, options: [.fragmentsAllowed]) else { return nil }
        return from(any)
    }

    private static func from(_ any: Any) -> TemplateJSON {
        if any is NSNull { return .null }
        if let n = any as? NSNumber {
            if CFGetTypeID(n) == CFBooleanGetTypeID() { return .bool(n.boolValue) }
            return .number(n.doubleValue)
        }
        if let s = any as? String { return .string(s) }
        if let a = any as? [Any] { return .array(a.map { from($0) }) }
        if let d = any as? [String: Any] {
            return .object(d.keys.sorted().map { TemplateJSONMember(key: $0, value: from(d[$0]!)) })
        }
        return .null
    }

    // MARK: Writing (JSON.stringify)

    func serialized() -> String {
        var out = ""
        write(into: &out)
        return out
    }

    private func write(into out: inout String) {
        switch self {
        case .null: out += "null"
        case .bool(let b): out += b ? "true" : "false"
        case .number(let d): out += TemplateJSON.format(d)
        case .string(let s): TemplateJSON.writeString(s, into: &out)
        case .array(let a):
            out += "["
            for (i, v) in a.enumerated() {
                if i > 0 { out += "," }
                v.write(into: &out)
            }
            out += "]"
        case .object(let m):
            out += "{"
            for (i, x) in m.enumerated() {
                if i > 0 { out += "," }
                TemplateJSON.writeString(x.key, into: &out)
                out += ":"
                x.value.write(into: &out)
            }
            out += "}"
        }
    }

    /// A number as JavaScript prints it: whole numbers without a decimal point.
    static func format(_ d: Double) -> String {
        if !d.isFinite { return "null" }
        if d == d.rounded() && abs(d) < 1e15 { return String(Int64(d)) }
        return "\(d)"
    }

    private static func writeString(_ s: String, into out: inout String) {
        out += "\""
        for u in s.unicodeScalars {
            switch u {
            case "\"": out += "\\\""
            case "\\": out += "\\\\"
            case "\n": out += "\\n"
            case "\r": out += "\\r"
            case "\t": out += "\\t"
            case "\u{08}": out += "\\b"
            case "\u{0C}": out += "\\f"
            default:
                if u.value < 0x20 {
                    out += String(format: "\\u%04x", u.value)
                } else {
                    out.unicodeScalars.append(u)
                }
            }
        }
        out += "\""
    }
}
