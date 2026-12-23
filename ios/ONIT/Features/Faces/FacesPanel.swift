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
        VStack(spacing: 12) {
            if model.edit.faces.blurActive {
                FaceChipsCard(model: model, faces: faces)
                SelectedTrackCard(model: model, faces: faces)
                LookCard(model: model)
            } else {
                DetectionCard(model: model, faces: faces)
            }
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

    var body: some View {
        PanelCard {
            Text(L.s("פנים"))
                .font(.allo(16, .semibold, relativeTo: .headline))
                .onAppear {
                    if !loadedChoice {
                        loadedChoice = true
                        choice = model.edit.faces.detect
                    }
                }
            if faces.isRunning {
                HStack(spacing: 10) {
                    if let c = faces.comparing {
                        Text(String(format: L.s("משווה פנים… %d%%"), min(99, Int(c * 100))))
                            .font(.allo(14, .medium))
                            .monospacedDigit()
                            .frame(maxWidth: .infinity, alignment: .leading)
                    } else {
                        Text(faces.progress <= 0 ? L.s("טוען את מנוע הזיהוי…") : L.s("מזהה פנים…"))
                            .font(.allo(14, .medium))
                            .frame(maxWidth: .infinity, alignment: .leading)
                        Text("\(min(99, Int((faces.progress * 100).rounded())))%")
                            .font(.allo(14, .semibold))
                            .monospacedDigit()
                            .environment(\.layoutDirection, .leftToRight)
                    }
                    Button(L.s("ביטול")) { faces.userCancel() }
                        .buttonStyle(SoftButtonStyle())
                        .accessibilityIdentifier("faces-cancel")
                }
                Text(L.s("אפשר להמשיך לערוך. הזיהוי רץ ברקע על המכשיר, והייצוא יתאפשר כשהוא מסתיים."))
                    .font(.allo(13))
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
                Button {
                    showOptions.toggle()
                } label: {
                    HStack {
                        Text(L.s("זיהוי")).font(.allo(14, .medium))
                        Spacer()
                        Text(FacesDetectText.summary(choice)).font(.allo(13)).foregroundColor(Pal.muted).lineLimit(2).minimumScaleFactor(0.8)
                        Image(systemName: showOptions ? "chevron.up" : "chevron.down")
                            .font(.system(size: 12, weight: .semibold))
                            .foregroundColor(Pal.muted)
                    }
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityIdentifier("faces-detect-options")
                if showOptions {
                    FacesDetectControls(choice: $choice)
                }
                Button(L.s("זהה פנים")) { faces.startDetection(choice: choice) }
                    .buttonStyle(PrimaryButtonStyle())
                    .accessibilityIdentifier("faces-find")
                if model.edit.faces.faceBlurPending {
                    Button(L.s("בלי טשטוש פנים")) { faces.dropFaceBlur() }
                        .buttonStyle(SoftButtonStyle())
                        .frame(maxWidth: .infinity)
                        .accessibilityIdentifier("faces-no-blur")
                }
            }
        }
    }
}

/// The people: one tile each (a face seen in several stretches is ONE tile with the number of stretches), a tap turns the
/// whole person's blur off or on; merging by hand, adding a blur by hand, and "Run detection again".
struct FaceChipsCard: View {
    @ObservedObject var model: EditorModel
    @ObservedObject var faces: FacesSession
    @State private var mergeMode = false
    @State private var mergePick: [Int] = []

    private func tap(_ p: FacesPerson) {
        if !mergeMode {
            model.togglePerson(p.key)
            return
        }
        let next = mergePick.contains(p.key) ? mergePick.filter { $0 != p.key } : mergePick + [p.key]
        if next.count < 2 { mergePick = next; return }
        mergePick = []
        if model.mergePeople(next[0], next[1]) {
            mergeMode = false
            model.notice = L.s("מוזגו לאדם אחד. אפשר לבטל.")
        } else {
            model.notice = L.s("שני אלה מופיעים יחד בסרטון, אז הם לא אותו אדם")
        }
    }

    var body: some View {
        let list = model.tracks
        let people = model.people
        let busy = faces.isRunning || faces.isFollowing
        PanelCard {
            HStack {
                Text(L.s("טשטוש פנים"))
                    .font(.allo(16, .semibold, relativeTo: .headline))
                    .lineLimit(1)
                Spacer(minLength: 6)
                if !list.isEmpty {
                    Text(L.s("%d מתוך %d מטושטשות", people.filter { FacesReid.allOn($0) }.count, people.count))
                        .font(.allo(13))
                        .lineLimit(1)
                        .minimumScaleFactor(0.75)
                        .foregroundColor(Pal.muted)
                }
            }
            if list.isEmpty {
                Text(L.s("לא נמצאו פנים בסרטון."))
                    .font(.allo(14))
                    .foregroundColor(Pal.muted)
                if model.edit.faces.analysis?.detectMode != .extended {
                    Text(L.s("אם יש בסרטון פנים קטנות, רחוקות או מוסתרות חלקית, נסה שוב עם זיהוי מורחב, או סמן אותן ידנית."))
                        .font(.allo(12))
                        .foregroundColor(Pal.muted)
                    Button(L.s("נסה עם זיהוי מורחב")) {
                        let sens = model.edit.faces.analysis?.sensitivityPercent ?? 0
                        faces.rerun(choice: FacesDetectChoice(mode: .extended, sensitivity: sens), mode: .add)
                    }
                    .buttonStyle(SoftButtonStyle())
                    .disabled(busy)
                    .accessibilityIdentifier("faces-try-extended")
                }
            } else {
                FlowChips(spacing: 12) {
                    ForEach(people, id: \.key) { p in
                        FacePersonTile(model: model, faces: faces, person: p, picked: mergePick.contains(p.key), mergeMode: mergeMode) {
                            tap(p)
                        }
                    }
                }
                .padding(.vertical, 4)
                if mergeMode {
                    Text(L.s("בחר שני אנשים שהם אותו אדם"))
                        .font(.allo(12))
                        .foregroundColor(Pal.muted)
                }
                Text(L.s("הקש על פנים כדי לבטל או להחזיר את הטשטוש שלהן. הקש על טשטוש בסרטון או בציר הזמן כדי לערוך אותו, וגרור אותו בסרטון כדי להזיז."))
                    .font(.allo(12))
                    .foregroundColor(Pal.muted)
                FlowChips {
                    Button(L.s("הכל")) { model.setAllOff(false) }
                        .buttonStyle(SoftButtonStyle())
                        .accessibilityIdentifier("faces-all")
                    Button(L.s("אף אחד")) { model.setAllOff(true) }
                        .buttonStyle(SoftButtonStyle())
                        .accessibilityIdentifier("faces-none")
                    if people.count > 1 {
                        Button(L.s("מזג")) {
                            mergeMode.toggle()
                            mergePick = []
                        }
                        .buttonStyle(SoftButtonStyle(selected: mergeMode))
                        .accessibilityIdentifier("faces-merge")
                    }
                    if mergeMode, mergePick.count == 1, let p = people.first(where: { $0.key == mergePick[0] }), p.tracks.count > 1 {
                        Button(L.s("הפרד הכל")) {
                            model.separateAll(p.key)
                            mergePick = []
                            model.notice = L.s("הקטעים הופרדו. אפשר לבטל.")
                        }
                        .buttonStyle(SoftButtonStyle())
                        .accessibilityIdentifier("faces-separate-all")
                    }
                }
                // Blurs the search left without a person (comparing was cancelled, failed or took too long).
                if faces.canGroup {
                    if !faces.isGrouping && !faces.isRunning {
                        Text(L.s("האיחוד לאנשים לא הושלם. הפנים נשארות מטושטשות."))
                            .font(.allo(12))
                            .foregroundColor(Pal.muted)
                            .accessibilityIdentifier("faces-group-later-note")
                    }
                    Button {
                        faces.groupNow()
                    } label: {
                        if let g = faces.grouping ?? faces.comparing {
                            Text(String(format: L.s("משווה פנים… %d%%"), min(99, Int(g * 100))))
                                .monospacedDigit()
                                .frame(maxWidth: .infinity)
                        } else {
                            Text(L.s("אחד פנים של אותו אדם"))
                                .frame(maxWidth: .infinity)
                        }
                    }
                    .buttonStyle(SoftButtonStyle())
                    .disabled(faces.isGrouping || faces.isRunning)
                    .accessibilityIdentifier("faces-group-people")
                }
            }
            Button {
                faces.addMode.toggle()
                if faces.addMode { model.selectTrack(nil) }
            } label: {
                Label(faces.addMode ? L.s("ביטול") : L.s("הוסף טשטוש"), systemImage: faces.addMode ? "xmark" : "plus.circle.fill")
                    .frame(maxWidth: .infinity)
            }
            .buttonStyle(SoftButtonStyle(selected: faces.addMode))
            .disabled(faces.isFollowing || faces.isRunning)
            .accessibilityIdentifier("faces-add")
            Text(L.s("לפנים שלא נמצאו, לוחית רישוי או כל דבר אחר: הקש במקום, והטשטוש יעקוב אחריו."))
                .font(.allo(12))
                .foregroundColor(Pal.muted)
            Button {
                model.player.pause()
                model.selectTrack(nil)
                faces.rerunSheet = true
            } label: {
                Text(L.s("זהה פנים שוב")).frame(maxWidth: .infinity)
            }
            .buttonStyle(SoftButtonStyle())
            .disabled(busy)
            .accessibilityIdentifier("faces-rerun")
        }
    }
}

/// One person: a picture, a mark for on / off / part off, and the number of stretches.
struct FacePersonTile: View {
    @ObservedObject var model: EditorModel
    @ObservedObject var faces: FacesSession
    let person: FacesPerson
    let picked: Bool
    let mergeMode: Bool
    let action: () -> Void

    var body: some View {
        let on = FacesReid.allOn(person), off = FacesReid.allOff(person)
        let rep = person.tracks.first(where: { faces.chipImages[$0.id] != nil }) ?? person.tracks[0]
        let selected = person.tracks.contains(where: { $0.id == model.selectedTrackID })
        let ring: Color = picked ? Pal.primary : (selected ? Pal.amber : Pal.outline)
        let ringWidth: CGFloat = (picked || selected) ? 3 : 1
        let mark = off ? "–" : (on ? "✓" : "~")
        VStack(spacing: 4) {
            Button(action: action) {
                ZStack(alignment: .bottomTrailing) {
                    Group {
                        if let img = faces.chipImages[rep.id] {
                            Image(uiImage: img)
                                .resizable()
                                .scaledToFill()
                        } else {
                            ZStack {
                                Pal.surface3
                                Image(systemName: rep.manual ? "scribble" : "person.fill")
                                    .foregroundColor(Pal.muted)
                            }
                        }
                    }
                    .frame(width: 58, height: 58)
                    .clipShape(Circle())
                    .opacity(off ? 0.4 : 1)
                    .overlay(Circle().stroke(ring, lineWidth: ringWidth))
                    Text(mark)
                        .font(.system(size: 12, weight: .bold))
                        .foregroundColor(off ? Pal.text : Pal.onPrimary)
                        .frame(width: 22, height: 22)
                        .background(off ? Pal.surface3 : Pal.primary, in: Circle())
                        .overlay(Circle().stroke(Pal.bg, lineWidth: 2))
                        .offset(x: 4, y: 4)
                    if person.tracks.count > 1 {
                        Text("×\(person.tracks.count)")
                            .font(.system(size: 11, weight: .bold))
                            .foregroundColor(Pal.text)
                            .padding(.horizontal, 5)
                            .frame(height: 20)
                            .background(Pal.surface3, in: Capsule())
                            .overlay(Capsule().stroke(Pal.bg, lineWidth: 2))
                            .environment(\.layoutDirection, .leftToRight)
                            .offset(x: -4, y: -38)
                    }
                }
                .frame(width: 66, height: 62)
            }
            .buttonStyle(.plain)
            .accessibilityLabel(off ? L.s("גלוי") : (rep.manual ? L.s("ידני") : L.s("מטושטש")))
            .accessibilityValue(person.tracks.count > 1 ? L.s("אותו אדם ב-%d קטעים", person.tracks.count) : "")
            .accessibilityIdentifier("face-chip-\(rep.id)")
            Text(off ? L.s("גלוי") : (rep.manual ? L.s("ידני") : L.s("מטושטש")))
                .font(.allo(11))
                .foregroundColor(selected ? Pal.text : Pal.muted)
                .lineLimit(1)
        }
        .frame(width: 66)
    }
}

/// Actions for the selected blur.
struct SelectedTrackCard: View {
    @ObservedObject var model: EditorModel
    @ObservedObject var faces: FacesSession

    var body: some View {
        if let t = model.selectedTrack {
            PanelCard {
                HStack {
                    Text(t.manual ? L.s("טשטוש %d", t.id + 1) : L.s("פנים %d", t.id + 1))
                        .font(.allo(16, .semibold, relativeTo: .headline))
                    Spacer()
                    Button {
                        model.toggleOff(t.id)
                    } label: {
                        Label(t.off ? L.s("גלוי") : L.s("מטושטש"), systemImage: t.off ? "eye.fill" : "eye.slash.fill")
                    }
                    .buttonStyle(SoftButtonStyle(selected: !t.off))
                }
                FlowChips {
                    Button(L.s("התחלה כאן")) { model.startHere() }
                        .buttonStyle(SoftButtonStyle())
                    Button(L.s("סוף כאן")) { model.endHere() }
                        .buttonStyle(SoftButtonStyle())
                    Button(L.s("פצל כאן")) {
                        if !model.splitHere() {
                            model.notice = L.s("כדי לפצל, הזז את הסמן לתוך טווח הטשטוש")
                        }
                    }
                    .buttonStyle(SoftButtonStyle())
                }
                // The blur that is being followed is edited after the following ends (its boxes are about to be replaced).
                .disabled(faces.isFollowingTrack(t.id))
                if faces.followingID == t.id {
                    HStack(spacing: 10) {
                        ProgressView(value: min(1, max(0, faces.followProgress)))
                            .tint(Pal.primary)
                        Text(L.s("עוקב אחרי הפנים…")).font(.allo(13)).foregroundColor(Pal.muted)
                        Button(L.s("ביטול")) { faces.cancelFollow() }
                            .buttonStyle(SoftButtonStyle())
                            .accessibilityIdentifier("faces-follow-cancel")
                    }
                } else {
                    FlowChips {
                        Button { model.followSelected(direction: -1) } label: {
                            Label(L.s("עקוב אחורה"), systemImage: "backward.fill")
                        }
                        .buttonStyle(SoftButtonStyle())
                        .accessibilityIdentifier("faces-follow-back")
                        Button { model.followSelected(direction: 1) } label: {
                            Label(L.s("עקוב קדימה"), systemImage: "forward.fill")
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
                VStack(alignment: .leading, spacing: 2) {
                    HStack {
                        Text(L.s("גודל")).font(.allo(14, .medium))
                        Spacer()
                        Text("\(Int((t.scale * 100).rounded()))%")
                            .font(.allo(13))
                            .foregroundColor(Pal.muted)
                            .monospacedDigit()
                    }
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
                }
                Button(role: .destructive) {
                    model.deleteSelectedTrack()
                } label: {
                    Label(L.s("מחק"), systemImage: "trash")
                        .font(.allo(14, .medium))
                        .foregroundColor(Pal.danger)
                }
                .buttonStyle(.plain)
            }
        }
    }
}

/// How blurs look: mode, strength and the area around the face.
struct LookCard: View {
    @ObservedObject var model: EditorModel

    private func modeName(_ m: BlurMode) -> String {
        switch m {
        case .blur: return L.s("טשטוש")
        case .pixelate: return L.s("פיקסלים")
        case .solid: return L.s("כיסוי")
        }
    }

    var body: some View {
        let look = model.edit.faces.look
        PanelCard {
            Text(L.s("מראה"))
                .font(.allo(16, .semibold, relativeTo: .headline))
            Picker(L.s("מראה"), selection: Binding<BlurMode>(
                get: { model.edit.faces.look.mode },
                set: { m in
                    var l = model.edit.faces.look
                    l.mode = m
                    model.setLook(l)
                }
            )) {
                ForEach(BlurMode.allCases, id: \.self) { m in
                    Text(modeName(m)).tag(m)
                }
            }
            .pickerStyle(.segmented)
            .accessibilityIdentifier("look-mode")

            if look.mode != .solid {
                VStack(alignment: .leading, spacing: 2) {
                    Text(L.s("עוצמה")).font(.allo(14, .medium))
                    GestureSlider(model: model, label: L.s("עוצמה"), value: Double(look.strength), range: 0...1) { e, v in
                        e.faces.look.strength = Float(v)
                    }
                }
            }
            VStack(alignment: .leading, spacing: 2) {
                Text(L.s("גודל האזור סביב הפנים")).font(.allo(14, .medium))
                GestureSlider(model: model, label: L.s("גודל האזור סביב הפנים"), value: Double(look.padding), range: 1.1...2.4) { e, v in
                    e.faces.look.padding = Float(v)
                }
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("look-panel")
    }
}
