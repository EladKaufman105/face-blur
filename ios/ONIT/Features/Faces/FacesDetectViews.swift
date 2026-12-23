// How faces are looked for: the four modes (fast's and selfie's warnings stand out), the sensitivity, and "Run detection again".
// Port of web/src/ui/DetectControls.tsx, RerunSheet.tsx (the Android twin is A/ui/RerunUi.kt, DetectionControls).
import SwiftUI

enum FacesDetectText {
    /// The mode's name for the segmented control (web DetectControls `modes`).
    static func modeName(_ m: DetectMode) -> String {
        switch m {
        case .fast: return L.s("מהיר")
        case .normal: return L.s("רגיל")
        case .extended: return L.s("מעמיק")
        case .selfie: return L.s("סלפי")
        }
    }

    /// "Fast detection · Caution 40%" (web `detectSummary`).
    static func summary(_ c: FacesDetectChoice) -> String {
        let name: String
        switch c.mode {
        case .fast: name = L.s("זיהוי מהיר")
        case .selfie: name = L.s("זיהוי סלפי")
        case .extended: name = L.s("זיהוי מעמיק")
        case .normal: name = L.s("זיהוי רגיל")
        }
        return c.sensitivity > 0 ? name + " · " + L.s("מידת זהירות %d%%", c.sensitivity) : name
    }

    static func description(_ m: DetectMode) -> String {
        switch m {
        case .selfie: return FacesFeature.selfieText()
        case .fast: return FacesFeature.fastText()
        case .extended:
            return L.s("בודק כל פריים ומטשטש גם פנים שהמערכת פחות בטוחה בהן. מפספס פחות, אבל עלול לטשטש גם דברים מיותרים, ואיטי יותר: בסרטון גדול הוא בודק כל פריים גם בחלקים כדי למצוא פנים קטנות ורחוקות, וזה לוקח כמה פעמים יותר זמן.")
        case .normal:
            return L.s("בודק כ-15 פריימים בכל שנייה של וידאו. מתאים לרוב הסרטונים.")
        }
    }
}

/// The mode and the sensitivity (0...100 in steps of 5, only ever more blur than the default).
struct FacesDetectControls: View {
    @Binding var choice: FacesDetectChoice

    private let modes: [DetectMode] = [.fast, .normal, .extended, .selfie]

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(L.s("סוג הזיהוי")).font(.allo(14, .semibold))
            OnitSegmented(items: modes.map { ($0, FacesDetectText.modeName($0)) }, selected: choice.mode,
                          identifier: "detect-mode") { choice.mode = $0 }
            if choice.mode == .fast || choice.mode == .selfie {
                FacesDetectionWarning(text: FacesDetectText.description(choice.mode))
                    .accessibilityIdentifier("detect-desc")
            } else {
                Text(FacesDetectText.description(choice.mode))
                    .font(.allo(12))
                    .foregroundColor(Pal.muted)
                    .fixedSize(horizontal: false, vertical: true)
                    .accessibilityIdentifier("detect-desc")
            }
            HStack {
                Text(L.s("מידת זהירות")).font(.allo(14, .medium))
                Spacer()
                Text(choice.sensitivity > 0 ? "\(choice.sensitivity)%" : L.s("רגילה"))
                    .font(.allo(13))
                    .foregroundColor(Pal.muted)
                    .environment(\.layoutDirection, .leftToRight)
            }
            OnitSlider(value: Binding<Double>(
                get: { Double(choice.sensitivity) },
                set: { choice.sensitivity = Sensitivity.quantize(Int($0.rounded())) }
            ), range: 0...100, step: 5)
                .accessibilityLabel(L.s("מידת זהירות"))
                .accessibilityIdentifier("detect-sensitivity")
            HStack {
                Text(L.s("רגילה"))
                Spacer()
                Text(L.s("הכי רגישה"))
            }
            .font(.allo(11))
            .foregroundColor(Pal.muted)
            Text(L.s("זהירות גבוהה יותר מטשטשת גם פנים שהמערכת פחות בטוחה בהן, ולכן עלולה לטשטש גם דברים שאינם פנים. היא אף פעם לא מטשטשת פחות מהרגיל."))
                .font(.allo(12))
                .foregroundColor(Pal.muted)
                .fixedSize(horizontal: false, vertical: true)
        }
    }
}

/// What fast or selfie detection may miss, in a box that stands out.
struct FacesDetectionWarning: View {
    let text: String

    var body: some View {
        Text(text)
            .font(.allo(12, .semibold))
            .foregroundColor(Pal.onTertiaryContainer)
            .fixedSize(horizontal: false, vertical: true)
            .padding(.horizontal, 12)
            .padding(.vertical, 8)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(Pal.tertiaryContainer, in: RoundedRectangle(cornerRadius: 8, style: .continuous))
    }
}

/// "Run detection again": the detection's mode (with its warnings) and the sensitivity, then Run.
struct FacesRerunSheet: View {
    @ObservedObject var faces: FacesSession
    let initial: FacesDetectChoice
    @State private var choice: FacesDetectChoice

    init(faces: FacesSession, initial: FacesDetectChoice) {
        self.faces = faces
        self.initial = initial
        _choice = State(initialValue: initial)
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 16) {
            Text(L.s("זהה פנים שוב"))
                .font(.allo(20, .semibold, relativeTo: .title3))
            ScrollView {
                FacesDetectControls(choice: $choice)
            }
            HStack(spacing: 10) {
                Spacer()
                Button(L.s("ביטול")) { faces.rerunSheet = false }
                    .buttonStyle(.plain)
                    .font(.allo(14, .semibold))
                    .foregroundColor(Pal.primary)
                    .frame(minWidth: 64, minHeight: 44)
                    .accessibilityIdentifier("rerun-cancel")
                Button(L.s("הרץ")) { faces.chosen(choice) }
                    .buttonStyle(PrimaryButtonStyle())
                    .fixedSize()
                    .accessibilityIdentifier("rerun-run")
            }
        }
        .padding(20)
        .foregroundColor(Pal.text)
        .background(Pal.bg.ignoresSafeArea())
        .presentationDetents([.large])
        .presentationCornerRadius(20)
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("rerun-sheet")
    }
}

/// What to do with the blurs that are there, asked once the detection is chosen. "Add" is first and recommended:
/// it never leaves fewer blurs.
struct FacesRerunAskSheet: View {
    @ObservedObject var faces: FacesSession
    let choice: FacesDetectChoice
    let count: Int
    @State private var mode: FacesRerunMode = .add
    @State private var keep = false

    private func option(_ m: FacesRerunMode, _ title: String, recommended: Bool, _ detail: String, warn: String? = nil) -> some View {
        Button {
            mode = m
        } label: {
            HStack(alignment: .top, spacing: 12) {
                OnitIcon(mode == m ? .radioButtonChecked : .radioButtonUnchecked, size: 24)
                    .foregroundColor(mode == m ? Pal.primary : Pal.muted)
                VStack(alignment: .leading, spacing: 4) {
                    HStack(spacing: 8) {
                        Text(title).font(.allo(15, .semibold))
                        if recommended {
                            Text(L.s("מומלץ"))
                                .font(.allo(11, .semibold))
                                .foregroundColor(Pal.onPrimary)
                                .padding(.horizontal, 8)
                                .padding(.vertical, 2)
                                .background(Pal.primary, in: Capsule())
                        }
                    }
                    Text(detail).font(.allo(12)).foregroundColor(Pal.muted)
                    if let w = warn {
                        FacesDetectionWarning(text: w)
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .padding(12)
            .background(mode == m ? Pal.primarySoft : Pal.surface2, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
        }
        .buttonStyle(.plain)
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            Text(L.s("מה לעשות בטשטושים הקיימים?"))
                .font(.allo(20, .semibold, relativeTo: .title3))
            Text(L.s("יש %d טשטושים בסרטון.", count))
                .font(.allo(14))
                .foregroundColor(Pal.muted)
            option(.add, L.s("הוסף לטשטושים הקיימים"), recommended: true, L.s("אף פעם לא פחות טשטושים. עריכות ידניות נשמרות."))
                .accessibilityIdentifier("rerun-add")
            option(.replace, L.s("החלף את הטשטושים הקיימים"), recommended: false, L.s("עריכות ידניות נשמרות."),
                   warn: L.s("שים לב: טשטושים שזוהו אוטומטית ולא נמצאו שוב יוסרו."))
                .accessibilityIdentifier("rerun-replace")
            Button {
                keep.toggle()
            } label: {
                HStack(spacing: 10) {
                    OnitIcon(keep ? .checkBox : .checkBoxOutlineBlank, size: 22)
                        .foregroundColor(keep ? Pal.primary : Pal.muted)
                    Text(L.s("זכור את הבחירה שלי")).font(.allo(14))
                    Spacer()
                }
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityAddTraits(keep ? .isSelected : [])
            .accessibilityIdentifier("rerun-remember")
            Spacer(minLength: 0)
            HStack(spacing: 10) {
                Button(L.s("ביטול")) { faces.rerunAsk = nil }
                    .buttonStyle(SoftButtonStyle())
                Button(L.s("המשך")) {
                    if keep { faces.remembered.remember(mode) }
                    faces.rerunAsk = nil
                    faces.rerun(choice: choice, mode: mode)
                }
                .buttonStyle(PrimaryButtonStyle())
                .accessibilityIdentifier("rerun-ask-go")
            }
        }
        .padding(20)
        .foregroundColor(Pal.text)
        .background(Pal.bg.ignoresSafeArea())
        .presentationDetents([.medium, .large])
        .presentationCornerRadius(20)
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("rerun-ask")
    }
}

/// The export sheet's footer: what this detection may have missed ("Detection caveat after closing": said before the
/// export, whatever the strip showed).
struct FacesExportCaveat: View {
    let edit: EditModel

    var body: some View {
        let list = FacesFeature.caveats(edit.faces)
        if !list.isEmpty {
            VStack(alignment: .leading, spacing: 6) {
                ForEach(list) { c in
                    HStack(alignment: .top, spacing: 8) {
                        OnitIcon(.warnLine, size: 20).foregroundColor(Pal.amber)
                        Text(c.text)
                            .font(.allo(13))
                            .foregroundColor(Pal.muted)
                            .frame(maxWidth: .infinity, alignment: .leading)
                    }
                }
            }
            .accessibilityElement(children: .contain)
            .accessibilityIdentifier("export-detection-caveat")
        }
    }
}
