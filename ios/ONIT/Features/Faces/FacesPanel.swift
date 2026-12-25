// The Faces group's panel (the group has no tabs). It has four states:
//   never searched          -> what a detection does, and "Find faces"
//   detection running       -> its progress with Cancel (the editor stays usable: the status strip shows it too)
//   pending (stopped/failed)-> the same card, the reason, and "No face blur" (the deliberate way to go on without blur)
//   faces known             -> the people (one tile each), the look, "Run detection again"
// (The selected blur's own tools are UI/Editor/PropertiesPanel.swift, as in the Android app.)
import SwiftUI

struct FacesPanel: View {
    @ObservedObject var model: EditorModel
    @ObservedObject var faces: FacesSession

    /// The sheet starts at how the video was detected.
    private var rerunInitial: FacesDetectChoice {
        if let a = model.edit.faces.analysis { return FacesDetectChoice.of(a) }
        return model.edit.faces.detect
    }

    var body: some View {
        VStack(spacing: 10) {
            if model.edit.faces.blurActive {
                FaceList(model: model, faces: faces)
            } else {
                DetectionCard(model: model, faces: faces)
            }
            LookFold(model: model)
        }
        .sheet(isPresented: $faces.rerunSheet) {
            FacesRerunSheet(faces: faces, initial: rerunInitial)
        }
        .sheet(isPresented: Binding<Bool>(
            get: { faces.rerunAsk != nil },
            set: { if !$0 { faces.rerunAsk = nil } }
        )) {
            if let c = faces.rerunAsk {
                FacesRerunAskSheet(faces: faces, choice: c, count: model.tracks.count)
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("faces-panel")
    }
}

/// What the faces menu shows for its people (Android `FacesList`).
enum FacesMenu {
    enum Row: Equatable { case group, merge, rerun }

    /// There is something to merge or separate.
    static func canMerge(blurs: Int) -> Bool { blurs > 1 }

    /// Merging by hand is a mode of its own: the tiles choose people, and only its hint and its buttons are under them.
    static func merging(blurs: Int, editing: Bool) -> Bool { editing && canMerge(blurs: blurs) }

    /// The rows of the card under All / None. While the faces are compared the grouping rows are away.
    static func rows(blurs: Int, comparing: Bool) -> [Row] {
        canMerge(blurs: blurs) && !comparing ? [.group, .merge, .rerun] : [.rerun]
    }

    /// Who is chosen after a tap in the merging mode: two at most, the newest ones.
    static func picking(_ picked: [Int], tapped key: Int) -> [Int] {
        if picked.contains(key) { return picked.filter { $0 != key } }
        return Array((picked + [key]).suffix(2))
    }
}

/// Scrolls the panel's page to the view with this id (set by the editor around the panel).
private struct PanelScrollKey: EnvironmentKey {
    static let defaultValue: (String) -> Void = { _ in }
}

extension EnvironmentValues {
    var panelScrollTo: (String) -> Void {
        get { self[PanelScrollKey.self] }
        set { self[PanelScrollKey.self] = newValue }
    }
}

/// A running detection: how far it is and Cancel; a tap on the percentage shows how it is doing.
struct DetectionProgress: View {
    @ObservedObject var faces: FacesSession
    @State private var showStats = false

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            row
            if showStats && faces.comparing == nil { FacesStatsPanel(faces: faces) }
        }
    }

    private var row: some View {
        HStack(spacing: 8) {
            if let c = faces.comparing {
                Text(String(format: L.s("משווה פנים… %d%%"), min(99, Int(c * 100))))
                    .font(.allo(14))
                    .monospacedDigit()
                    .frame(maxWidth: .infinity, alignment: .leading)
            } else {
                Text(faces.progress <= 0 ? L.s("טוען את מנוע הזיהוי…") : L.s("מזהה פנים…"))
                    .font(.allo(14))
                    .frame(maxWidth: .infinity, alignment: .leading)
                // A tap on the percentage shows how the detection is doing.
                Button { withAnimation(.easeOut(duration: 0.2)) { showStats.toggle() } } label: {
                    Text("\(min(99, Int((faces.progress * 100).rounded(.down))))%")
                        .font(.allo(14, .semibold))
                        .monospacedDigit()
                        .environment(\.layoutDirection, .leftToRight)
                        .foregroundColor(Pal.primary)
                        .frame(minWidth: 48, minHeight: 44)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityIdentifier("faces-percent")
            }
            Button(L.s("ביטול")) { faces.userCancel() }
                .buttonStyle(.plain)
                .font(.allo(14, .semibold))
                .foregroundColor(Pal.primary)
                .frame(minWidth: 56, minHeight: 44)
                .accessibilityIdentifier("faces-cancel")
        }
    }
}

/// Never searched, running, or pending.
struct DetectionCard: View {
    @ObservedObject var model: EditorModel
    @ObservedObject var faces: FacesSession
    @State private var showOptions = false
    @State private var choice = FacesDetectChoice()
    @State private var loadedChoice = false

    private var issueText: String? {
        guard let i = faces.issue else { return nil }
        switch i {
        case .cannotOpen: return L.s("לא ניתן לפתוח את הסרטון")
        case .modelMissing: return L.s("מודל זיהוי הפנים חסר באפליקציה. התקן את האפליקציה מחדש.")
        case .selfieMissing: return L.s("מודל מצב סלפי חסר באפליקציה. התקן את האפליקציה מחדש.")
        case .readFailed: return L.s("לא הצלחתי לקרוא או לכתוב את הקובץ. בדוק שיש מקום פנוי במכשיר ונסה שוב.")
        case .other(let s): return s.isEmpty ? L.s("משהו השתבש") : s
        }
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            if faces.isRunning {
                DetectionProgress(faces: faces)
                Text(L.s("אפשר להמשיך לערוך. הזיהוי רץ ברקע על המכשיר, והייצוא יתאפשר כשהוא מסתיים."))
                    .font(.allo(12))
                    .foregroundColor(Pal.muted)
            } else {
                Text(L.s("הפנים בסרטון עוד לא זוהו. אפשר לזהות ולטשטש אותן עכשיו; הכתוביות, הסאונד וסימן המים יישארו."))
                    .font(.allo(14))
                    .foregroundColor(Pal.muted)
                if let text = issueText {
                    Text(text)
                        .font(.allo(13, .medium))
                        .foregroundColor(Pal.danger)
                }
                OnitFold(title: L.s("זיהוי"), value: FacesDetectText.summary(choice), open: $showOptions,
                         identifier: "faces-detect-options") {
                    FacesDetectControls(choice: $choice)
                }
                // The choice's own warning stays in view with the settings folded.
                if !showOptions && (choice.mode == .fast || choice.mode == .selfie) {
                    FacesDetectionWarning(text: FacesDetectText.description(choice.mode))
                }
                Button(L.s("זהה פנים")) { faces.startDetection(choice: choice) }
                    .buttonStyle(PanelPrimaryStyle())
                    .accessibilityIdentifier("faces-find")
                if model.edit.faces.faceBlurPending {
                    Button { faces.dropFaceBlur() } label: {
                        Text(L.s("בלי טשטוש פנים"))
                            .font(.allo(14, .semibold))
                            .foregroundColor(Pal.primary)
                            .frame(maxWidth: .infinity, minHeight: 44)
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityIdentifier("faces-no-blur")
                }
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .onAppear {
            if !loadedChoice {
                loadedChoice = true
                choice = model.edit.faces.detect
            }
        }
    }
}

/// The people: one square picture each (a face seen in several stretches is ONE tile with the number of stretches), a
/// tap turns the whole person's blur off or on; All / None, grouping, merging and separating by hand, and "Run
/// detection again", in the menus' button style (Android `FacesList`).
struct FaceList: View {
    @ObservedObject var model: EditorModel
    @ObservedObject var faces: FacesSession
    @State private var editing = false
    @State private var picked: [Int] = []
    @Environment(\.panelScrollTo) private var scrollTo

    /// The count's line: where the merging mode scrolls to.
    private static let topID = "faces-count"

    private func tap(_ p: FacesPerson) {
        if !FacesMenu.merging(blurs: model.tracks.count, editing: editing) {
            model.togglePerson(p.key)
            return
        }
        picked = FacesMenu.picking(picked, tapped: p.key)
    }

    private func merge() {
        guard picked.count == 2 else { return }
        if model.mergePeople(picked[0], picked[1]) {
            picked = []
            model.notice = L.s("מוזגו לאדם אחד. אפשר לבטל.")
        } else {
            model.notice = L.s("שני אלה מופיעים יחד בסרטון, אז הם לא אותו אדם")
        }
    }

    private func leaveMerging() {
        editing = false
        picked = []
    }

    private func hint(_ merging: Bool) -> some View {
        Text(merging ? L.s("בחר שני אנשים שהם אותו אדם, או אדם אחד כדי להפריד אותו.")
             : L.s("הקש על פנים כדי לבטל או להחזיר את הטשטוש שלהן."))
            .font(.allo(12))
            .foregroundColor(Pal.muted)
            .fixedSize(horizontal: false, vertical: true)
    }

    /// The same-person search runs: the strip under the video draws its progress and has its Cancel.
    private var taskPointer: some View {
        Text(L.s("ההתקדמות מוצגת מתחת לסרטון"))
            .font(.allo(12))
            .foregroundColor(Pal.muted)
            .accessibilityIdentifier("faces-group-pointer")
    }

    /// A search that found no face offers the extended one (until it ran).
    private var offersExtended: Bool {
        guard let a = model.edit.faces.analysis else { return false }
        return a.detectMode != .extended && !faces.isRunning
    }

    private var extendedRow: some View {
        ActionItem(glyph: .search, title: L.s("נסה עם זיהוי מורחב"), enabled: !faces.isFollowing,
                   tint: EditorGroup.faces.color, identifier: "faces-try-extended") {
            model.player.pause()
            let sens = model.edit.faces.analysis?.sensitivityPercent ?? 0
            faces.rerun(choice: FacesDetectChoice(mode: .extended, sensitivity: sens), mode: .add)
        }
    }

    private var rerunRow: some View {
        ActionItem(glyph: .refresh, title: L.s("זהה פנים שוב"), enabled: !(faces.isRunning || faces.isFollowing),
                   opens: true, tint: EditorGroup.faces.color, identifier: "faces-rerun") {
            model.player.pause()
            model.selectTrack(nil)
            faces.rerunSheet = true
        }
    }

    @ViewBuilder
    private func row(_ r: FacesMenu.Row) -> some View {
        switch r {
        case .group:
            ActionItem(glyph: .person, title: L.s("אחד פנים של אותו אדם"), enabled: !faces.isRunning,
                       tint: EditorGroup.faces.color, identifier: "faces-group-people") {
                if faces.canGroup {
                    faces.groupNow()
                } else {
                    model.notice = L.s("לא נמצאו פנים של אותו אדם")
                }
            }
        case .merge:
            ActionItem(glyph: .mergeDown, title: L.s("מזג והפרד ידנית"), opens: true, tint: EditorGroup.faces.color,
                       identifier: "faces-merge") {
                editing = true
                picked = []
            }
        case .rerun:
            rerunRow
        }
    }

    /// Merge and separate, and the way out of the mode.
    @ViewBuilder
    private func mergeButtons(_ people: [FacesPerson]) -> some View {
        let comparing = faces.isGrouping
        let one = picked.count == 1 ? people.first(where: { $0.key == picked[0] }) : nil
        // Not while the faces are compared: its result makes people of its own.
        if comparing { taskPointer }
        PanelPair {
            Button(L.s("מזג")) { merge() }
                .buttonStyle(PanelButtonStyle())
                .disabled(comparing || picked.count != 2)
                .accessibilityIdentifier("faces-merge-picked")
            Button(L.s("הפרד")) {
                guard let p = one else { return }
                model.separateAll(p.key)
                picked = []
                model.notice = L.s("הקטעים הופרדו. אפשר לבטל.")
            }
            .buttonStyle(PanelButtonStyle())
            .disabled(comparing || (one?.tracks.count ?? 0) <= 1)
            .accessibilityIdentifier("faces-separate-all")
        }
        Button(L.s("סיום מיזוג")) { leaveMerging() }
            .buttonStyle(PanelQuietStyle())
            .accessibilityIdentifier("faces-merge-done")
        if faces.isRunning { DetectionProgress(faces: faces) }
    }

    var body: some View {
        let list = model.tracks
        let people = model.people
        let merging = FacesMenu.merging(blurs: list.count, editing: editing)
        VStack(alignment: .leading, spacing: 8) {
            if faces.addMode {
                Text(L.s("לפנים שלא נמצאו, לוחית רישוי או כל דבר אחר: הקש במקום, והטשטוש יעקוב אחריו."))
                    .font(.allo(12))
                    .foregroundColor(Pal.muted)
            }
            if list.isEmpty {
                Text(L.s("לא נמצאו פנים בסרטון."))
                    .font(.allo(14))
                    .foregroundColor(Pal.muted)
                if faces.isRunning { DetectionProgress(faces: faces) }
                if offersExtended {
                    Text(L.s("אם יש בסרטון פנים קטנות, רחוקות או מוסתרות חלקית, נסה שוב עם זיהוי מורחב, או סמן אותן ידנית."))
                        .font(.allo(13))
                        .foregroundColor(Pal.muted)
                        .fixedSize(horizontal: false, vertical: true)
                }
                PanelActions {
                    if offersExtended { extendedRow }
                    rerunRow
                }
            } else {
                Text(people.count < list.count
                     ? L.s("%d מתוך %d אנשים מטושטשים", people.filter { FacesReid.allOn($0) }.count, people.count)
                     : L.s("%d מתוך %d מטושטשות", list.filter { !$0.off }.count, list.count))
                    .font(.allo(14, .semibold))
                    .id(FaceList.topID)
                if merging { hint(true) }
                FlowChips(spacing: 8) {
                    ForEach(Array(people.enumerated()), id: \.element.key) { k, p in
                        FacePersonTile(model: model, faces: faces, person: p, index: k, picked: merging && picked.contains(p.key)) {
                            tap(p)
                        }
                    }
                }
                if !merging { hint(false) }
                if merging {
                    mergeButtons(people)
                } else {
                    PanelPair {
                        Button(L.s("הכל")) { model.setAllOff(false) }
                            .buttonStyle(PanelButtonStyle())
                            .accessibilityIdentifier("faces-all")
                        Button(L.s("אף אחד")) { model.setAllOff(true) }
                            .buttonStyle(PanelButtonStyle())
                            .accessibilityIdentifier("faces-none")
                    }
                    if FacesMenu.canMerge(blurs: list.count) && faces.isGrouping { taskPointer }
                    if faces.isRunning { DetectionProgress(faces: faces) }
                    PanelActions {
                        ForEach(FacesMenu.rows(blurs: list.count, comparing: faces.isGrouping), id: \.self) { row($0) }
                    }
                }
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        // With one blur left the mode ends for good.
        .onChange(of: FacesMenu.canMerge(blurs: list.count)) { _, can in
            if !can { leaveMerging() }
        }
        .onChange(of: faces.isGrouping) { _, _ in picked = [] }
        // Its row is at the foot of the list: the tiles to choose from come into view.
        .onChange(of: merging) { _, now in
            if now { DispatchQueue.main.async { scrollTo(FaceList.topID) } }
        }
    }
}

/// One person: a square picture, ringed when blurred, with its state on a band at the foot.
struct FacePersonTile: View {
    @ObservedObject var model: EditorModel
    @ObservedObject var faces: FacesSession
    let person: FacesPerson
    let index: Int
    let picked: Bool
    let action: () -> Void

    var body: some View {
        let on = FacesReid.allOn(person), off = FacesReid.allOff(person)
        let many = person.tracks.count
        let rep = person.tracks.first(where: { faces.chipImages[$0.id] != nil }) ?? person.tracks[0]
        let selected = person.tracks.contains(where: { $0.id == model.selectedTrackID })
        let ring: Color = picked ? EditorGroup.faces.color : (selected ? Pal.amber : (off ? Pal.outlineSoft : Pal.primary))
        let state = off ? L.s("גלוי") : (!on ? L.s("חלקי") : L.s("מטושטש"))
        let band = off ? L.s("גלוי") : (!on ? L.s("חלקי") : (many > 1 ? "\u{2066}×\(many)\u{2069}" : (rep.manual ? L.s("ידני") : L.s("מטושטש"))))
        let name = many > 1 ? L.s("אדם %d", index + 1) + " \u{2066}×\(many)\u{2069}"
            : (rep.manual ? L.s("טשטוש %d", BlurNumber.of(rep.id)) : L.s("פנים %d", index + 1))
        Button(action: action) {
            ZStack(alignment: .bottom) {
                Pal.surface3
                if let img = faces.chipImages[rep.id] {
                    Image(uiImage: img)
                        .resizable()
                        .scaledToFill()
                        .frame(width: 72, height: 72)
                        .opacity(off ? 0.4 : 1)
                } else {
                    OnitIcon(rep.manual ? .edit : .person)
                        .foregroundColor(Pal.muted)
                        .frame(maxHeight: .infinity)
                }
                Text(band)
                    .font(.allo(11))
                    .foregroundColor(Pal.text)
                    .lineLimit(1)
                    .padding(.vertical, 1)
                    .frame(maxWidth: .infinity)
                    .background(Pal.surface.opacity(0.75))
            }
            .frame(width: 72, height: 72)
            .clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))
            .overlay(RoundedRectangle(cornerRadius: 8, style: .continuous).strokeBorder(ring, lineWidth: picked ? 4 : 2))
        }
        .buttonStyle(.plain)
        .accessibilityLabel(name)
        .accessibilityValue(state)
        .accessibilityIdentifier("face-chip-\(rep.id)")
    }
}

/// How blurs look, folded (Android `Fold` + `BlurLookControls`): the style, its strength and the area around the face.
struct LookFold: View {
    @ObservedObject var model: EditorModel
    @State private var open = false

    private func modeName(_ m: BlurMode) -> String {
        switch m {
        case .blur: return L.s("טשטוש")
        case .pixelate: return L.s("פיקסלים")
        case .solid: return L.s("כיסוי")
        }
    }

    private func ends(_ low: String, _ high: String) -> some View {
        HStack {
            Text(low)
            Spacer()
            Text(high)
        }
        .font(.allo(11))
        .foregroundColor(Pal.muted)
    }

    var body: some View {
        let look = model.edit.faces.look
        OnitFold(title: L.s("מראה"), value: modeName(look.mode), open: $open, identifier: "look-panel") {
            Text(L.s("סגנון")).font(.allo(14, .semibold))
            OnitSegmented(items: BlurMode.allCases.map { ($0, modeName($0)) }, selected: look.mode,
                          identifier: "look-mode") { m in
                var l = model.edit.faces.look
                l.mode = m
                model.setLook(l)
            }
            if look.mode != .solid {
                VStack(alignment: .leading, spacing: 2) {
                    Text(L.s("עוצמה")).font(.allo(14, .semibold))
                    GestureSlider(model: model, label: L.s("עוצמה"), value: Double(look.strength), range: 0...1) { e, v in
                        e.faces.look.strength = Float(v)
                    }
                    ends(L.s("עדין"), L.s("חזק"))
                }
            }
            VStack(alignment: .leading, spacing: 2) {
                Text(L.s("גודל האזור סביב הפנים")).font(.allo(14, .semibold))
                GestureSlider(model: model, label: L.s("גודל האזור סביב הפנים"), value: Double(look.padding), range: 1.2...2.4) { e, v in
                    e.faces.look.padding = Float(v)
                }
                ends(L.s("צמוד"), L.s("רחב"))
            }
        }
    }
}
