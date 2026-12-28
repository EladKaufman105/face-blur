// The speakers' UI: the "Find speakers" card of the Create tab (how many people speak: an Automatic chip and equal cells), the
// per-line dot (a tap moves the line to the next speaker), and the Style tab's "Speaker colors". Wording and behaviour:
// web/src/ui/Speakers.tsx, SubStyleCard.tsx, EditorTabs.tsx (the line dot).
import SwiftUI

enum SubsSpeakUI {
    /// Dark text on a light dot, light text on a dark one.
    static func onColor(_ hex: String) -> Color {
        let c = SubsDraw.color(hex)
        let comps = c.components ?? [1, 1, 1, 1]
        let (r, g, b) = comps.count >= 3 ? (Double(comps[0]), Double(comps[1]), Double(comps[2])) : (Double(comps[0]), Double(comps[0]), Double(comps[0]))
        return (0.299 * r + 0.587 * g + 0.114 * b) > 0.6 ? Color.black : Color.white
    }
}

/// A line's speaker as a coloured dot with its number.
struct SubsSpeakDot: View {
    let speaker: Int?
    let style: SubsStyle
    /// One more than the speakers now, at most six (web `max`).
    let max: Int
    let onChange: (Int) -> Void

    var body: some View {
        let s = Swift.max(1, speaker ?? 1)
        let hex = SubsSpeakColor.color(base: style.color, speaker: s, chosen: style.speakerColors)
        Button(action: { onChange(SubsSpeak.next(speaker, max: max)) }) {
            Text("\(s)")
                .font(.allo(12, .bold))
                .foregroundColor(SubsSpeakUI.onColor(hex))
                .frame(width: 26, height: 26)
                .background(Circle().fill(Color(SubsDraw.color(hex))))
                .overlay(Circle().stroke(Pal.outline, lineWidth: 1))
        }
        .buttonStyle(.plain)
        .accessibilityLabel(L.s("דובר %d", s))
        .accessibilityIdentifier("subs-speaker-dot")
    }
}

/// The dot of a line, changing its speaker as ONE undo step. Only where speakers were found (two or more, as the web).
struct SubsLineSpeakDot: View {
    @ObservedObject var model: EditorModel
    @ObservedObject var session: SubsSession
    let cue: SubsCue

    var body: some View {
        let subs = model.edit.subsValue
        if SubsSpeak.shows(subs.cues) {
            SubsSpeakDot(speaker: cue.speaker, style: subs.style, max: SubsSpeak.dotMax(subs.cues)) { sp in
                let id = cue.id
                session.apply(model, L.s("דובר")) { SubsOps.setSpeaker(&$0, cue: id, to: sp) }
            }
        }
    }
}

struct SubsSpeakCard: View {
    @ObservedObject var model: EditorModel
    @ObservedObject var session: SubsSession
    @ObservedObject private var job: SubsSpeakJob

    init(model: EditorModel, session: SubsSession) {
        self.model = model
        self.session = session
        _job = ObservedObject(wrappedValue: SubsSpeakJobs.shared.job(for: model.projectID))
    }

    private var subs: SubsEdit { model.edit.subsValue }

    var body: some View {
        let found = Set(subs.cues.compactMap { $0.speaker }.filter { $0 > 0 })
        // Opened under its row, inside the menu's card (Android `SpeakersRow`).
        return VStack(alignment: .leading, spacing: 8) {
            if found.count > 1 {
                Text(L.s("נמצאו %d דוברים. הקש על הנקודה ליד כתובית כדי להחליף דובר.", found.count))
                    .font(.allo(13)).foregroundColor(Pal.muted)
            }
            if job.running {
                running
            } else {
                Text(L.s("כמה מדברים בסרטון?")).font(.allo(13)).foregroundColor(Pal.muted)
                countRow
                if !SubsSpeakJob.modelAvailable {
                    Text(L.s("מודל זיהוי הדוברים חסר בגרסה הזו של האפליקציה."))
                        .font(.allo(13)).foregroundColor(Pal.danger)
                        .accessibilityIdentifier("subs-speakers-missing")
                }
                Button(action: { job.start(model) }) {
                    Text(found.isEmpty ? L.s("זהה דוברים") : L.s("זהה שוב"))
                }
                .buttonStyle(PanelButtonStyle(onCard: true))
                .fixedSize(horizontal: false, vertical: true)
                .disabled(!SubsSpeakJob.modelAvailable || subs.cues.isEmpty || session.isRunning)
                .accessibilityIdentifier("subs-speakers-go")
                if !found.isEmpty { legend(found) }
            }
            if let e = job.error {
                Text(e).font(.allo(13)).foregroundColor(Pal.danger).accessibilityIdentifier("subs-speakers-error")
            }
        }
        .padding(12)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Pal.surface2)
        .onAppear { job.touch(model) }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("subs-speakers")
    }

    private var running: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 10) {
                Text(L.s("מזהה דוברים…")).font(.allo(14, .medium)).frame(maxWidth: .infinity, alignment: .leading)
                Text("\(min(99, Int((job.progress * 100).rounded())))%")
                    .font(.allo(14, .semibold)).monospacedDigit()
                    .environment(\.layoutDirection, .leftToRight)
                Button(L.s("ביטול")) { job.cancel() }
                    .buttonStyle(PanelButtonStyle(onCard: true))
                    .fixedSize()
                    .accessibilityIdentifier("subs-speakers-cancel")
            }
            OnitProgressBar(value: job.progress)
        }
        .accessibilityIdentifier("subs-speakers-running")
    }

    /// An Automatic pill and equal cells 2...6 (Android `OptionRows`).
    private var countRow: some View {
        FlowChips {
            SubsChip(title: L.s("אוטומטי"), on: job.count == nil, identifier: "subs-speakers-auto") { job.count = nil }
            ForEach(2...SubsSpeakCluster.maxSpeakers, id: \.self) { n in
                Button(action: { job.count = n }) {
                    Text("\(n)")
                        .font(.allo(14, .semibold))
                        .foregroundColor(Pal.text)
                        .frame(width: 40, height: 40)
                        .background(job.count == n ? Pal.surface3 : Color.clear,
                                    in: RoundedRectangle(cornerRadius: PanelShape.chip, style: .continuous))
                        .overlay(RoundedRectangle(cornerRadius: PanelShape.chip, style: .continuous)
                            .strokeBorder(job.count == n ? Pal.text : Pal.outlineSoft, lineWidth: job.count == n ? 2 : 1))
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel("\(n)")
                .accessibilityAddTraits(job.count == n ? [.isSelected] : [])
                .accessibilityIdentifier("subs-speakers-n\(n)")
            }
        }
    }

    private func legend(_ found: Set<Int>) -> some View {
        FlowChips {
            ForEach(found.sorted(), id: \.self) { sp in
                let hex = SubsSpeakColor.color(base: subs.style.color, speaker: sp, chosen: subs.style.speakerColors)
                HStack(spacing: 6) {
                    Text("\(sp)").font(.allo(12, .bold)).foregroundColor(SubsSpeakUI.onColor(hex))
                        .frame(width: 24, height: 24).background(Circle().fill(Color(SubsDraw.color(hex))))
                    Text(L.s("דובר %d", sp)).font(.allo(13))
                }
            }
            Button(L.s("נקה")) { session.apply(model, L.s("נקה")) { SubsOps.clearSpeakers(&$0) } }
                .buttonStyle(PanelButtonStyle(onCard: true))
                .fixedSize()
                .accessibilityIdentifier("subs-speakers-clear")
        }
    }
}

/// The Style tab's "Speaker colors": the speakers' dots (1 is the text colour) and the colours to give the chosen one.
struct SubsSpeakColorsCard: View {
    @ObservedObject var model: EditorModel
    @ObservedObject var session: SubsSession
    @State private var speaker = 2

    private var style: SubsStyle { model.edit.subsValue.style }

    var body: some View {
        PanelCard {
            Text(L.s("צבעי דוברים")).font(.allo(13)).foregroundColor(Pal.muted)
            HStack(spacing: 10) {
                ForEach(1...SubsSpeakCluster.maxSpeakers, id: \.self) { n in
                    let hex = SubsSpeakColor.color(base: style.color, speaker: n, chosen: style.speakerColors)
                    Button(action: { speaker = n }) {
                        Text("\(n)").font(.allo(13, .bold)).foregroundColor(SubsSpeakUI.onColor(hex))
                            .frame(width: 30, height: 30)
                            .background(Circle().fill(Color(SubsDraw.color(hex))))
                            .overlay(Circle().stroke(n == speaker ? Pal.primary : Pal.outline, lineWidth: n == speaker ? 3 : 1))
                    }
                    .buttonStyle(.plain)
                    .disabled(n == 1)
                    .opacity(n == 1 ? 0.6 : 1)
                    .accessibilityLabel(L.s("דובר %d", n))
                    .accessibilityIdentifier("subs-speaker-color-\(n)")
                }
                Spacer(minLength: 0)
            }
            FlowChips(spacing: 10) {
                ForEach(SubsPresets.colors.filter { $0 != style.color.lowercased() }, id: \.self) { hex in
                    let current = SubsSpeakColor.color(base: style.color, speaker: speaker, chosen: style.speakerColors).lowercased() == hex
                    Button(action: {
                        let sp = speaker
                        session.setStyle(model, L.s("צבעי דוברים")) { $0.speakerColors = SubsSpeakColor.with(base: $0.color, chosen: $0.speakerColors, speaker: sp, color: hex) }
                    }) {
                        OnitSwatch(color: Color(SubsDraw.color(hex)), selected: current)
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(hex)
                    .accessibilityIdentifier("subs-speaker-swatch-\(hex.dropFirst())")
                }
            }
            .disabled(speaker < 2)
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("subs-speaker-colors")
    }
}
