// "Remember my choice" (A/prefs/RememberedChoices.kt, shared/prefs/choices.json): the one key, what "Run detection
// again" does with the blurs that are there. No value: ask each time.
import SwiftUI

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

/// Settings > Remembered choices.
struct FacesRememberedSettings: View {
    @State private var value = FacesRemembered().rerun

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(L.s("בחירות שנשמרו")).font(.allo(15, .semibold))
            if let v = value {
                HStack(spacing: 10) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(L.s("זיהוי פנים שוב: מה לעשות בטשטושים הקיימים")).font(.allo(14))
                        Text(v == .add ? L.s("להוסיף לטשטושים הקיימים") : L.s("להחליף את הטשטושים הקיימים"))
                            .font(.allo(14, .semibold))
                            .foregroundColor(Pal.primary)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    Button(L.s("נקה")) {
                        FacesRemembered().clear()
                        value = nil
                    }
                    .buttonStyle(SoftButtonStyle())
                    .accessibilityIdentifier("remembered-clear")
                }
            } else {
                Text(L.s("כשתסמנו \"זכור את הבחירה שלי\" בחלון, הבחירה תופיע כאן, ואפשר יהיה לנקות אותה."))
                    .font(.allo(13))
                    .foregroundColor(Pal.muted)
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("settings-remembered")
    }
}
