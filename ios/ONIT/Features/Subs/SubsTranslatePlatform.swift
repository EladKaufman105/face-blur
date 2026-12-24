// What this device says about a language pair, asked without a view (a template's run has no panel).
import Foundation

enum SubsTranslatePlatform {
    /// `.unknown` when the device does not answer in time (web `AVAILABILITY_WAIT_MS`: a translation must not hold a video).
    static func status(from: String, to: String) async -> SubsPairStatus {
        #if canImport(Translation)
        if #available(iOS 18.0, *) {
            return await withCheckedContinuation { (c: CheckedContinuation<SubsPairStatus, Never>) in
                let once = SubsActiveFlag()
                let lock = NSLock()
                let answer: (SubsPairStatus) -> Void = { s in
                    lock.lock()
                    let first = once.isOn
                    once.off()
                    lock.unlock()
                    if first { c.resume(returning: s) }
                }
                Task { answer(await SubsAppleAvailability.status(from: from, to: to)) }
                DispatchQueue.main.asyncAfter(deadline: .now() + 20) { answer(.unknown) }
            }
        }
        #endif
        return .unsupported
    }
}
