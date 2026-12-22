// The Faces group's panel (the group has no tabs). It has four states:
//   never searched          -> what a detection does, and "Find faces"
//   detection running       -> its progress with Cancel (the editor stays usable: the status strip shows it too)
//   pending (stopped/failed)-> the same card, the reason, and "No face blur" (the deliberate way to go on without blur)
//   faces known             -> the faces, the selected blur's tools, the look
import SwiftUI

struct FacesPanel: View {
    @ObservedObject var model: EditorModel
    @ObservedObject var faces: FacesSession

    var body: some View {
        VStack(spacing: 12) {
            if model.edit.faces.blurActive {
                FaceChipsCard(model: model, faces: faces)
                SelectedTrackCard(model: model)
                LookCard(model: model)
            } else {
                DetectionCard(model: model, faces: faces)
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

    private var issueText: String? {
        guard let i = faces.issue else { return nil }
        switch i {
        case .cannotOpen: return L.s("לא ניתן לפתוח את הסרטון")
        case .modelMissing: return L.s("מודל זיהוי הפנים חסר באפליקציה. התקן את האפליקציה מחדש.")
        case .readFailed: return L.s("לא הצלחתי לקרוא או לכתוב את הקובץ. בדוק שיש מקום פנוי במכשיר ונסה שוב.")
        case .other(let s): return s.isEmpty ? L.s("משהו השתבש") : s
        }
    }

    var body: some View {
        PanelCard {
            Text(L.s("פנים"))
                .font(.allo(16, .semibold, relativeTo: .headline))
            if faces.isRunning {
                HStack(spacing: 10) {
                    Text(faces.progress <= 0 ? L.s("טוען את מנוע הזיהוי…") : L.s("מזהה פנים…"))
                        .font(.allo(14, .medium))
                        .frame(maxWidth: .infinity, alignment: .leading)
                    Text("\(min(99, Int((faces.progress * 100).rounded())))%")
                        .font(.allo(14, .semibold))
                        .monospacedDigit()
                        .environment(\.layoutDirection, .leftToRight)
                    Button(L.s("ביטול")) { faces.cancelDetection() }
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
                Button(L.s("זהה פנים")) { faces.startDetection() }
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

/// The row of faces: a thumbnail each, tap to select, the eye to turn its blur off or on; adding a blur by hand.
struct FaceChipsCard: View {
    @ObservedObject var model: EditorModel
    @ObservedObject var faces: FacesSession

    var body: some View {
        let list = model.tracks
        PanelCard {
            HStack {
                Text(L.s("טשטוש פנים"))
                    .font(.allo(16, .semibold, relativeTo: .headline))
                Spacer()
                if !list.isEmpty {
                    Text(L.s("%d מתוך %d מטושטשות", list.filter { !$0.off }.count, list.count))
                        .font(.allo(13))
                        .foregroundColor(Pal.muted)
                }
            }
            if list.isEmpty {
                Text(L.s("לא נמצאו פנים בסרטון."))
                    .font(.allo(14))
                    .foregroundColor(Pal.muted)
            } else {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 12) {
                        ForEach(list) { t in
                            FaceChip(model: model, faces: faces, track: t)
                        }
                    }
                    .padding(.vertical, 4)
                    .padding(.horizontal, 2)
                }
                Text(L.s("הקש על פנים כדי לבטל או להחזיר את הטשטוש שלהן. הקש על טשטוש בסרטון או בציר הזמן כדי לערוך אותו, וגרור אותו בסרטון כדי להזיז."))
                    .font(.allo(12))
                    .foregroundColor(Pal.muted)
                HStack(spacing: 8) {
                    Button(L.s("הכל")) { model.setAllOff(false) }
                        .buttonStyle(SoftButtonStyle())
                    Button(L.s("אף אחד")) { model.setAllOff(true) }
                        .buttonStyle(SoftButtonStyle())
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
            .accessibilityIdentifier("faces-add")
            Text(L.s("לפנים שלא נמצאו, לוחית רישוי או כל דבר אחר: הקש במקום, והטשטוש יעקוב אחריו."))
                .font(.allo(12))
                .foregroundColor(Pal.muted)
        }
    }
}

struct FaceChip: View {
    @ObservedObject var model: EditorModel
    @ObservedObject var faces: FacesSession
    let track: Track

    private var label: String {
        track.manual ? L.s("טשטוש %d", track.id + 1) : L.s("פנים %d", track.id + 1)
    }

    var body: some View {
        let selected = model.selectedTrackID == track.id
        VStack(spacing: 4) {
            ZStack(alignment: .bottomTrailing) {
                Group {
                    if let img = faces.chipImages[track.id] {
                        Image(uiImage: img)
                            .resizable()
                            .scaledToFill()
                    } else {
                        ZStack {
                            Pal.surface3
                            Image(systemName: track.manual ? "scribble" : "person.fill")
                                .foregroundColor(Pal.muted)
                        }
                    }
                }
                .frame(width: 58, height: 58)
                .accessibilityIdentifier("face-chip-\(track.id)")
                .clipShape(Circle())
                .opacity(track.off ? 0.4 : 1)
                .overlay(Circle().stroke(selected ? Pal.amber : Pal.outline, lineWidth: selected ? 3 : 1))
                .onTapGesture {
                    model.selectTrack(track.id)
                    model.player.pause()
                    model.seek(frame: track.best)
                }

                Button {
                    model.toggleOff(track.id)
                } label: {
                    Image(systemName: track.off ? "eye.fill" : "eye.slash.fill")
                        .font(.system(size: 11, weight: .bold))
                        .foregroundColor(track.off ? Pal.text : Pal.onPrimary)
                        .frame(width: 24, height: 24)
                        .background(track.off ? Pal.surface3 : Pal.primary, in: Circle())
                        .overlay(Circle().stroke(Pal.bg, lineWidth: 2))
                }
                .buttonStyle(.plain)
                .offset(x: 4, y: 4)
                .accessibilityLabel(track.off ? L.s("גלוי") : L.s("מטושטש"))
            }
            Text(label)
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
                HStack(spacing: 8) {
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
                .lineLimit(1)
                .minimumScaleFactor(0.8)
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
