// The Faces group's panel (the group has no tabs). It has four states:
//   never searched          -> what a detection does, and "Find faces"
//   detection running       -> its progress with Cancel (the editor stays usable: the status strip shows it too)
//   pending (stopped/failed)-> the same card, the reason, and "No face blur" (the deliberate way to go on without blur)
//   faces known             -> the people (one tile each), the selected blur's tools, the look, "Run detection again"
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
                SelectedTrackCard(model: model, faces: faces)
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

    private func progressRow() -> some View {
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
                Text("\(min(99, Int((faces.progress * 100).rounded(.down))))%")
                    .font(.allo(14, .semibold))
                    .monospacedDigit()
                    .environment(\.layoutDirection, .leftToRight)
            }
            Button(L.s("ביטול")) { faces.userCancel() }
                .buttonStyle(.plain)
                .font(.allo(14, .semibold))
                .foregroundColor(Pal.primary)
                .frame(minWidth: 56, minHeight: 44)
                .accessibilityIdentifier("faces-cancel")
        }
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            if faces.isRunning {
                progressRow()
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
                    .buttonStyle(PrimaryButtonStyle())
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
/// tap turns the whole person's blur off or on; merging and separating by hand; "Run detection again".
struct FaceList: View {
    @ObservedObject var model: EditorModel
    @ObservedObject var faces: FacesSession
    @State private var editing = false
    @State private var picked: [Int] = []

    private func tap(_ p: FacesPerson) {
        if !editing {
            model.togglePerson(p.key)
            return
        }
        if picked.contains(p.key) {
            picked.removeAll { $0 == p.key }
        } else {
            picked = Array((picked + [p.key]).suffix(2))
        }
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

    private func tonal(_ title: String, id: String, wide: Bool = false, enabled: Bool = true,
                       action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(title)
                .monospacedDigit()
                .frame(maxWidth: wide ? .infinity : nil)
        }
        .buttonStyle(SoftButtonStyle())
        .disabled(!enabled)
        .opacity(enabled ? 1 : 0.38)
        .accessibilityIdentifier(id)
    }

    private var rerun: some View {
        tonal(L.s("זהה פנים שוב"), id: "faces-rerun", wide: true, enabled: !(faces.isRunning || faces.isFollowing)) {
            model.player.pause()
            model.selectTrack(nil)
            faces.rerunSheet = true
        }
    }

    var body: some View {
        let list = model.tracks
        let people = model.people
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
                if faces.isRunning { DetectionCard(model: model, faces: faces) }
                rerun
            } else {
                Text(people.count < list.count
                     ? L.s("%d מתוך %d אנשים מטושטשים", people.filter { FacesReid.allOn($0) }.count, people.count)
                     : L.s("%d מתוך %d מטושטשות", list.filter { !$0.off }.count, list.count))
                    .font(.allo(14, .semibold))
                FlowChips(spacing: 8) {
                    ForEach(Array(people.enumerated()), id: \.element.key) { k, p in
                        FacePersonTile(model: model, faces: faces, person: p, index: k, picked: editing && picked.contains(p.key)) {
                            tap(p)
                        }
                    }
                }
                Text(editing ? L.s("בחר שני אנשים שהם אותו אדם, או אדם אחד כדי להפריד אותו.")
                     : L.s("הקש על פנים כדי לבטל או להחזיר את הטשטוש שלהן."))
                    .font(.allo(12))
                    .foregroundColor(Pal.muted)
                HStack(spacing: 8) {
                    tonal(L.s("הכל"), id: "faces-all") { model.setAllOff(false) }
                    tonal(L.s("אף אחד"), id: "faces-none") { model.setAllOff(true) }
                }
                if list.count > 1 {
                    // Blurs the search left without a person (comparing was cancelled, failed or took too long).
                    if faces.canGroup {
                        if !faces.isGrouping && !faces.isRunning {
                            Text(L.s("האיחוד לאנשים לא הושלם. הפנים נשארות מטושטשות."))
                                .font(.allo(12))
                                .foregroundColor(Pal.muted)
                                .accessibilityIdentifier("faces-group-later-note")
                        }
                        let g = faces.grouping ?? faces.comparing
                        tonal(g.map { String(format: L.s("משווה פנים… %d%%"), min(99, Int($0 * 100))) } ?? L.s("אחד פנים של אותו אדם"),
                              id: "faces-group-people", wide: true, enabled: !(faces.isGrouping || faces.isRunning)) {
                            faces.groupNow()
                        }
                    }
                    FlowChips {
                        tonal(editing ? L.s("סיום") : L.s("מזג והפרד ידנית"), id: "faces-merge") {
                            editing.toggle()
                            picked = []
                        }
                        if editing {
                            tonal(L.s("מזג"), id: "faces-merge-picked", enabled: picked.count == 2) { merge() }
                            let one = picked.count == 1 ? people.first(where: { $0.key == picked[0] }) : nil
                            tonal(L.s("הפרד"), id: "faces-separate-all", enabled: (one?.tracks.count ?? 0) > 1) {
                                guard let p = one else { return }
                                model.separateAll(p.key)
                                picked = []
                                model.notice = L.s("הקטעים הופרדו. אפשר לבטל.")
                            }
                        }
                    }
                }
                if faces.isRunning { DetectionCard(model: model, faces: faces) }
                rerun
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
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
            : (rep.manual ? L.s("טשטוש %d", rep.id) : L.s("פנים %d", index + 1))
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

/// Actions for the selected blur.
struct SelectedTrackCard: View {
    @ObservedObject var model: EditorModel
    @ObservedObject var faces: FacesSession

    var body: some View {
        if let t = model.selectedTrack {
            VStack(alignment: .leading, spacing: 12) {
                Rectangle().fill(Pal.outlineSoft).frame(height: 1)
                HStack {
                    Text(L.s("טשטוש #%d", t.id))
                        .font(.allo(16, .semibold, relativeTo: .headline))
                        .foregroundColor(EditorGroup.faces.color)
                    Spacer()
                    Button {
                        model.toggleOff(t.id)
                    } label: {
                        Label(t.off ? L.s("גלוי") : L.s("מטושטש"), onit: t.off ? .eye : .eyeOff)
                    }
                    .buttonStyle(SoftButtonStyle(selected: !t.off))
                }
                FlowChips {
                    Button(L.s("התחלה כאן")) { model.startHere() }
                        .buttonStyle(SoftButtonStyle())
                    Button(L.s("סוף כאן")) { model.endHere() }
                        .buttonStyle(SoftButtonStyle())
                }
                // The blur that is being followed is edited after the following ends (its boxes are about to be replaced).
                .disabled(faces.isFollowingTrack(t.id))
                VStack(alignment: .leading, spacing: 2) {
                    Text(L.s("גודל")).font(.allo(14, .semibold))
                    HStack(spacing: 10) {
                        GestureSlider(model: model, label: L.s("גודל"), value: Double(t.scale),
                                      range: Double(TrackEdits.minScale)...Double(TrackEdits.maxScale)) { e, v in
                            var list = e.faces.tracks
                            if let i = list.firstIndex(where: { $0.id == t.id }) {
                                list[i].scale = min(TrackEdits.maxScale, max(TrackEdits.minScale, Float(v)))
                                list[i].edited = true
                                e.faces.setTracks(list)
                            }
                        }
                        .disabled(faces.isFollowingTrack(t.id))
                        Text(String(format: "×%.1f", t.scale))
                            .font(.allo(13))
                            .monospacedDigit()
                            .environment(\.layoutDirection, .leftToRight)
                    }
                }
                Text(L.s("מעקב אחרי הפנים")).font(.allo(14, .semibold))
                if faces.followingID == t.id {
                    HStack(spacing: 10) {
                        OnitProgressBar(value: faces.followProgress)
                        Text(L.s("עוקב אחרי הפנים…")).font(.allo(13)).foregroundColor(Pal.muted)
                        Button(L.s("ביטול")) { faces.cancelFollow() }
                            .buttonStyle(SoftButtonStyle())
                            .accessibilityIdentifier("faces-follow-cancel")
                    }
                } else {
                    FlowChips {
                        Button { model.followSelected(direction: -1) } label: {
                            Label(L.s("עקוב אחורה"), onit: .trackBack)
                        }
                        .buttonStyle(SoftButtonStyle())
                        .accessibilityIdentifier("faces-follow-back")
                        Button { model.followSelected(direction: 1) } label: {
                            Label(L.s("עקוב קדימה"), onit: .trackForward)
                        }
                        .buttonStyle(SoftButtonStyle())
                        .accessibilityIdentifier("faces-follow-ahead")
                        if let p = model.people.first(where: { $0.tracks.contains(where: { $0.id == t.id }) }), p.tracks.count > 1 {
                            Button(L.s("הפרד")) {
                                if model.separateSelected() { model.notice = L.s("הקטע הופרד. אפשר לבטל.") }
                            }
                            .buttonStyle(SoftButtonStyle())
                            .accessibilityIdentifier("faces-separate")
                        }
                    }
                    .disabled(faces.isFollowing || faces.isRunning)
                }
                FlowChips {
                    Button(L.s("פצל כאן")) {
                        if !model.splitHere() {
                            model.notice = L.s("כדי לפצל, הזז את הסמן לתוך טווח הטשטוש")
                        }
                    }
                    .buttonStyle(SoftButtonStyle())
                    .disabled(faces.isFollowingTrack(t.id))
                    Button {
                        model.deleteSelectedTrack()
                    } label: {
                        Label(L.s("מחק"), onit: .delete)
                            .font(.allo(14, .semibold))
                            .foregroundColor(Pal.danger)
                            .frame(minHeight: 44)
                    }
                    .buttonStyle(.plain)
                }
            }
        }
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
