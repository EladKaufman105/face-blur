// "Remember my choice" (A/prefs/RememberedChoices.kt, shared/prefs/choices.json): the one key, what "Run detection
// again" does with the blurs that are there. No value: ask each time.
import Foundation

struct FacesRemembered {
    static let key = "choice_rerun.merge"
    var defaults: UserDefaults = .standard

    /// The remembered choice, or nil: ask. A stored value this version does not know is as if never set.
    var rerun: FacesRerunMode? {
        defaults.string(forKey: FacesRemembered.key).flatMap { FacesRerunMode(rawValue: $0) }
    }

    func remember(_ mode: FacesRerunMode) { defaults.set(mode.rawValue, forKey: FacesRemembered.key) }
    func clear() { defaults.removeObject(forKey: FacesRemembered.key) }
}
