// When a model may download, the user's choice (A/models/NetworkRule.kt): on Wi-Fi only, or on mobile data too, asking first
// for a download larger than `askOverMb`. `SubsNetPolicy.decide` is the same pure decision as Android's `NetworkPolicy`.
import Foundation
import Network

struct SubsNetworkRule: Equatable {
    /// The sizes the user picks from (0: always ask on mobile data).
    static let choicesMB = [0, 25, 50, 100, 250]
    static let defaultMB = 50

    var wifiOnly = false
    var askOverMb = SubsNetworkRule.defaultMB
    var askOverBytes: Int64 { Int64(askOverMb) * 1_000_000 }

    static func load(_ d: UserDefaults = .standard) -> SubsNetworkRule {
        SubsNetworkRule(wifiOnly: d.bool(forKey: "onit.net.wifiOnly"),
                        askOverMb: d.object(forKey: "onit.net.askOverMb") as? Int ?? defaultMB)
    }

    func save(_ d: UserDefaults = .standard) {
        d.set(wifiOnly, forKey: "onit.net.wifiOnly")
        d.set(askOverMb, forKey: "onit.net.askOverMb")
    }
}

/// The network now: none, a metered one (mobile data, a hotspot), or an unmetered one (Wi-Fi).
enum SubsNet: Equatable { case none, metered, unmetered }

enum SubsNetDecision: Equatable { case start, ask, waitWifi, waitNetwork }

enum SubsNetPolicy {
    static func decide(_ rule: SubsNetworkRule, _ net: SubsNet, bytes: Int64, mobileOk: Bool, asking: Bool,
                       wifiWait: Bool = false) -> SubsNetDecision {
        if net == .none { return .waitNetwork }
        if net == .unmetered || mobileOk { return .start }
        if wifiWait || rule.wifiOnly { return .waitWifi }
        if bytes <= rule.askOverBytes && rule.askOverMb > 0 { return .start }
        return asking ? .ask : .waitWifi
    }

    /// Whether the download itself may use mobile data (so a change from Wi-Fi in the middle does not use it unasked).
    static func mayUseMobile(_ rule: SubsNetworkRule, bytes: Int64, mobileOk: Bool) -> Bool {
        mobileOk || (!rule.wifiOnly && rule.askOverMb > 0 && bytes <= rule.askOverBytes)
    }
}

/// The path the system reports, kept current.
final class SubsNetMonitor {
    static let shared = SubsNetMonitor()
    private let monitor = NWPathMonitor()
    /// Unknown until the first report: taken as unmetered, and the download's own session still refuses mobile data.
    private(set) var net: SubsNet = .unmetered
    var onChange: ((SubsNet) -> Void)?

    private init() {
        monitor.pathUpdateHandler = { [weak self] path in
            let n: SubsNet = path.status != .satisfied ? .none : (path.isExpensive || path.isConstrained ? .metered : .unmetered)
            DispatchQueue.main.async {
                guard let self = self else { return }
                self.net = n
                self.onChange?(n)
            }
        }
        monitor.start(queue: DispatchQueue(label: "onit.net", qos: .utility))
    }
}
