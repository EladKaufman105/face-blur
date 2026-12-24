// The "edit subtitle" dialog (Android `CueEditorDialog`): the text and the translation, who says it, tap a word to start
// a new subtitle there, merge with the previous or the next one. It opens from a tap on the subtitle on the video, the
// bar under the timeline and "add a subtitle". Also here: the tap on the video, and the group button's dot, which blinks
// while subtitles are being made.
import SwiftUI

/// Over the video: a tap on the subtitle that shows opens its dialog. Taps elsewhere do nothing here. It sits under the
/// faces' layer, so a tap on a face stays the faces'.
struct SubsCueStage: View {
    @ObservedObject var model: EditorModel
    /// Where the picture is inside the stage.
    let rect: CGRect
    @ObservedObject private var session: SubsSession

    init(model: EditorModel, rect: CGRect) {
        self.model = model
        self.rect = rect
        _session = ObservedObject(wrappedValue: SubsSessions.shared.session(for: model.projectID))
    }

    var body: some View {
        Color.clear
            .contentShape(Rectangle())
            .gesture(SpatialTapGesture().onEnded { tap($0.location) })
            .accessibilityHidden(true)
            .fullScreenCover(isPresented: Binding(get: { session.editorCueID != nil },
                                                  set: { if !$0 { session.editorCueID = nil } })) {
                if let id = session.editorCueID {
                    SubsCueDialog(model: model, session: session, cueID: id)
                        .environment(\.layoutDirection, L.current == .he ? .rightToLeft : .leftToRight)
                        .presentationBackground(.clear)
                }
            }
    }

    private func tap(_ point: CGPoint) {
        guard !model.faces.addMode, let s = model.edit.subs, !s.cues.isEmpty else { return }
        let t = model.sourceTime
        guard let shown = Subs.cueAt(SubsExported.cached(s, cutRanges: model.edit.cutRanges), t),
              let box = SubsCueStage.textRect(shown, words: s.words, style: SubsSpeakStyle.forSpeaker(s.style, shown.speaker), t: t, in: rect),
              box.insetBy(dx: -12, dy: -12).contains(point) else { return }
        session.touch(model)
        model.player.pause()
        model.selection = EditorSelection(lane: SubsLane.laneID, id: String(shown.id))
        session.openCueID = shown.id
        session.editorCueID = shown.id
    }

    /// The box of what the subtitle paints, in the stage's points (nil: nothing is painted now).
    static func textRect(_ cue: SubsCue, words: [SubsWord], style: SubsStyle, t: Double, in rect: CGRect) -> CGRect? {
        guard rect.width > 0, rect.height > 0 else { return nil }
        let w = 240, h = max(1, Int((Double(w) * Double(rect.height / rect.width)).rounded()))
        guard let image = SubsRender.cgImage(cue: cue, words: words, style: style, t: t, width: w, height: h),
              let data = image.dataProvider?.data, let bytes = CFDataGetBytePtr(data) else { return nil }
        var x0 = w, y0 = h, x1 = -1, y1 = -1
        for y in 0..<h {
            for x in 0..<w where bytes[y * image.bytesPerRow + x * 4 + 3] > 24 {
                x0 = min(x0, x); x1 = max(x1, x); y0 = min(y0, y); y1 = max(y1, y)
            }
        }
        guard x1 >= x0, y1 >= y0 else { return nil }
        let k = rect.width / CGFloat(w), ky = rect.height / CGFloat(h)
        return CGRect(x: rect.minX + CGFloat(x0) * k, y: rect.minY + CGFloat(y0) * ky,
                      width: CGFloat(x1 - x0 + 1) * k, height: CGFloat(y1 - y0 + 1) * ky)
    }
}

struct SubsCueDialog: View {
    @ObservedObject var model: EditorModel
    @ObservedObject var session: SubsSession
    let cueID: Int
    @State private var spoken = ""
    @State private var translation = ""
    @State private var openedSpoken = ""
    @State private var openedTranslation = ""
    @State private var loaded = false

    private var subs: SubsEdit { model.edit.subsValue }
    private var cue: SubsCue? { subs.cues.first { $0.id == cueID } }

    var body: some View {
        ZStack {
            Color.black.opacity(0.55).ignoresSafeArea().onTapGesture { dismiss() }
            if let c = cue {
                VStack(alignment: .leading, spacing: 14) {
                    Text(L.s("עריכת כתובית"))
                        .font(.allo(22, .bold, relativeTo: .title3))
                        .accessibilityAddTraits(.isHeader)
                    ViewThatFits(in: .vertical) {
                        content(c)
                        ScrollView { content(c) }
                    }
                    HStack(spacing: 4) {
                        Spacer(minLength: 0)
                        Button(L.s("ביטול")) { dismiss() }
                            .accessibilityIdentifier("subs-cue-cancel")
                        Button(L.s("שמור")) { save() }
                            .accessibilityIdentifier("subs-cue-save")
                    }
                    .buttonStyle(OnitTextButtonStyle(color: Pal.primary))
                }
                .padding(24)
                .frame(maxWidth: 360, alignment: .leading)
                .background(Pal.surface2, in: RoundedRectangle(cornerRadius: 20, style: .continuous))
                .padding(24)
                .accessibilityElement(children: .contain)
                .accessibilityIdentifier("subs-cue-dialog")
            }
        }
        .foregroundColor(Pal.text)
        .font(.allo(16))
        // The line is gone (a recognition that ended put new ones): close, not a dimmed screen with nothing on it.
        .onChange(of: cue == nil) { _, gone in
            if gone { session.editorCueID = nil }
        }
        .onChange(of: cue?.tr) { _, new in
            // A translation run that ends while the dialog is open shows in a field nobody typed in.
            if SubsCueDialog.edited(translation, since: openedTranslation) == nil {
                translation = new ?? ""
                openedTranslation = translation
            }
        }
        .onAppear {
            guard !loaded else { return }
            loaded = true
            if let c = cue {
                spoken = c.text
                translation = c.tr ?? ""
                openedSpoken = spoken
                openedTranslation = translation
            } else {
                session.editorCueID = nil
            }
        }
    }

    @ViewBuilder
    private func content(_ c: SubsCue) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            field(L.s("טקסט"), $spoken, id: "subs-cue-text")
            if SubsTranslate.has(subs) {
                field(L.s("תרגום"), $translation, id: "subs-cue-translation")
                if SubsTranslate.hidden(subs, c, cutRanges: model.edit.cutRanges) {
                    Text(L.s("התרגום מוסתר בסרטון כי יש בכתובית מילים מוסתרות והתרגום לא נוצר מהטקסט המוסתר. תרגם שוב כדי להציג אותו."))
                        .font(.allo(13)).foregroundColor(Pal.danger)
                }
            }
            Text(L.s("דובר")).font(.allo(13)).foregroundColor(Pal.muted)
            HStack(spacing: 0) {
                ForEach(1...SubsSpeakCluster.maxSpeakers, id: \.self) { n in speakerDot(n, c) }
            }
            // The words: tap one to start a new subtitle there (at its own time).
            let tokens = SubsAlign.tokensOf(c.text)
            if tokens.count >= 2 && SubsCueDialog.trimmed(spoken) == SubsCueDialog.trimmed(c.text) {
                Text(L.s("הקש על המילה שתתחיל כתובית חדשה")).font(.allo(13)).foregroundColor(Pal.muted)
                FlowLayout(spacing: 6) {
                    ForEach(Array(tokens.indices), id: \.self) { k in
                        OnitChip(title: tokens[k].t, identifier: "subs-cue-word-\(k)") { split(at: tokens[k].i) }
                            .disabled(k == 0)
                            .opacity(k == 0 ? 0.4 : 1)
                    }
                }
            }
            HStack(spacing: 8) {
                Button(L.s("מזג עם הקודמת")) { merge(previous: true) }
                    .accessibilityIdentifier("subs-cue-merge-previous")
                Button(L.s("מזג עם הבאה")) { merge(previous: false) }
                    .accessibilityIdentifier("subs-cue-merge-next")
            }
            .buttonStyle(OnitTextButtonStyle(color: Pal.primary))
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    private func field(_ label: String, _ text: Binding<String>, id: String) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(label).font(.allo(12)).foregroundColor(Pal.muted)
            TextField(label, text: text, axis: .vertical)
                .lineLimit(1...4)
                .onitField()
                .accessibilityIdentifier(id)
        }
    }

    private func speakerDot(_ n: Int, _ c: SubsCue) -> some View {
        let on = max(1, c.speaker ?? 1) == n
        let hex = SubsSpeakColor.color(base: subs.style.color, speaker: n, chosen: subs.style.speakerColors)
        return Button {
            session.tryApply(model, L.s("דובר")) { SubsOps.setSpeaker(&$0, cue: cueID, to: n) }
        } label: {
            Text("\(n)")
                .font(.allo(12, .bold))
                .foregroundColor(SubsSpeakUI.onColor(hex))
                .frame(width: 26, height: 26)
                .background(Circle().fill(Color(SubsDraw.color(hex))))
                .overlay(Circle().stroke(Pal.outline, lineWidth: 1))
                .frame(width: 38, height: 38)
                .overlay(Circle().strokeBorder(on ? Pal.primary : Color.clear, lineWidth: 2))
                .contentShape(Circle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(L.s("דובר %d", n))
        .accessibilityAddTraits(on ? .isSelected : [])
    }

    static func trimmed(_ s: String) -> String { s.trimmingCharacters(in: .whitespacesAndNewlines) }

    private func close() {
        session.editorCueID = nil
    }

    /// Cancel (and a tap outside): a new subtitle left empty isn't kept.
    private func dismiss() {
        if let c = cue, SubsCueDialog.trimmed(c.text).isEmpty && SubsCueDialog.trimmed(c.tr ?? "").isEmpty { delete() }
        close()
    }

    /// What the person typed in a field, trimmed; nil when it is as it was when the dialog opened.
    static func edited(_ now: String, since opened: String) -> String? {
        let t = trimmed(now)
        return t == trimmed(opened) ? nil : t
    }

    private func save() {
        // Only what was changed here is written: a translation that was made meanwhile is not put back.
        let text = SubsCueDialog.edited(spoken, since: openedSpoken), tr = SubsCueDialog.edited(translation, since: openedTranslation)
        let textNow = text ?? SubsCueDialog.trimmed(cue?.text ?? ""), trNow = tr ?? SubsCueDialog.trimmed(cue?.tr ?? "")
        if textNow.isEmpty && trNow.isEmpty {
            delete()
        } else {
            session.tryApply(model, L.s("עריכת כתובית")) { SubsOps.setTexts(&$0, cue: cueID, text: text, translation: tr) }
        }
        close()
    }

    private func delete() {
        model.selection = nil
        session.openCueID = nil
        session.apply(model, L.s("מחק")) { SubsOps.deleteCue(&$0, cue: cueID) }
    }

    private func split(at offset: Int) {
        close()
        let cuts = model.edit.cutRanges
        if session.tryApply(model, L.s("פצל כאן"), { SubsOps.split(&$0, cue: cueID, at: offset, cutRanges: cuts) }) {
            model.selection = nil
        } else {
            model.notice = L.s("אי אפשר לפצל כאן: הכתובית קצרה מדי, יש בה מילה אחת, או שמילה מוסתרת לא תישאר מוסתרת")
        }
    }

    private func merge(previous: Bool) {
        close()
        if session.tryApply(model, L.s("מזג"), { previous ? SubsOps.mergePrevious(&$0, cue: cueID) : SubsOps.mergeNext(&$0, cue: cueID) }) {
            model.selection = nil
        }
    }
}

/// The Subtitles group's dot: there when the video has subtitles, and blinking while they are being made or the speakers
/// found (Android `Groups.kt`: 1 s each way, down to 35 % and 140 % of its size; still with reduced motion).
struct SubsBusyDot: View {
    let color: Color
    let inUse: Bool
    @ObservedObject private var session: SubsSession
    @ObservedObject private var speakers: SubsSpeakJob
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var far = false

    init(projectID: UUID, color: Color, inUse: Bool) {
        self.color = color
        self.inUse = inUse
        _session = ObservedObject(wrappedValue: SubsSessions.shared.session(for: projectID))
        _speakers = ObservedObject(wrappedValue: SubsSpeakJobs.shared.job(for: projectID))
    }

    private var busy: Bool { session.isRunning || speakers.running }

    var body: some View {
        if inUse || busy {
            Circle()
                .fill(color)
                .frame(width: 6, height: 6)
                .scaleEffect(busy && far ? 1.4 : 1)
                .opacity(busy && far ? 0.35 : 1)
                .offset(x: -10, y: 2)
                .onAppear { blink() }
                .onChange(of: busy) { _, _ in blink() }
        }
    }

    private func blink() {
        if busy && !reduceMotion {
            withAnimation(.timingCurve(0.4, 0, 0.2, 1, duration: 1).repeatForever(autoreverses: true)) { far = true }
        } else {
            withAnimation(nil) { far = false }
        }
    }
}
