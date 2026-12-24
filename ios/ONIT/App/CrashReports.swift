// "Something went wrong" (A/CrashLog.kt, MainScreen's CrashDialog): the system gives the app its own crash diagnostics on the
// device (MetricKit), the next time it runs. ONIT keeps the last one and shows it, to send by the share sheet: nothing is
// sent by the app itself.
import SwiftUI
import MetricKit

final class CrashReports: NSObject, ObservableObject, MXMetricManagerSubscriber {
    static let shared = CrashReports()
    private let key = "onit.crash.report"
    @Published var report: String?

    func install() {
        report = UserDefaults.standard.string(forKey: key)
        MXMetricManager.shared.add(self)
    }

    func clear() {
        report = nil
        UserDefaults.standard.removeObject(forKey: key)
    }

    func didReceive(_ payloads: [MXDiagnosticPayload]) {
        var found: String?
        for p in payloads {
            for c in p.crashDiagnostics ?? [] {
                found = CrashReports.text(version: c.applicationVersion, type: c.exceptionType?.intValue,
                                          signal: c.signal?.intValue, reason: c.terminationReason,
                                          json: String(data: c.jsonRepresentation(), encoding: .utf8) ?? "")
            }
        }
        guard let text = found else { return }
        UserDefaults.standard.set(text, forKey: key)
        DispatchQueue.main.async { self.report = text }
    }

    static func text(version: String, type: Int?, signal: Int?, reason: String?, json: String) -> String {
        var head = "ONIT \(version) · iOS"
        if let t = type { head += " · exception \(t)" }
        if let s = signal { head += " · signal \(s)" }
        if let r = reason { head += " · \(r)" }
        return head + "\n\n" + String(json.prefix(20_000))
    }
}

struct CrashDialogHost: View {
    @ObservedObject private var crashes = CrashReports.shared
    @State private var sharing: String?

    var body: some View {
        Color.clear
            .onitDialog(L.s("משהו השתבש"),
                        isPresented: Binding(get: { crashes.report != nil && sharing == nil }, set: { if !$0 && sharing == nil { crashes.clear() } }),
                        message: L.s("האפליקציה נתקלה בשגיאה. שלח את הפרטים כדי שאפשר יהיה לתקן אותה.") + "\n\n\u{2066}"
                            + String((crashes.report ?? "").prefix(1500)) + "\u{2069}",
                        buttons: [OnitDialogButton(title: L.s("סגור"), role: .cancel) { crashes.clear() },
                                  OnitDialogButton(title: L.s("שלח")) { sharing = crashes.report }])
            .sheet(isPresented: Binding(get: { sharing != nil }, set: { if !$0 { sharing = nil; crashes.clear() } })) {
                ShareSheet(items: [sharing ?? ""])
            }
    }
}
