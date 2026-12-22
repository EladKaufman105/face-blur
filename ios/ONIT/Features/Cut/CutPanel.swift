// The Edit group's panels: Cut (silences, filler words, a stretch by hand, words by text through the subtitles list, the bar of
// the selected cut) and Stabilize (off / light / medium / strong). web/src/ui/CutTab.tsx, CutBar.tsx, PictureTab.tsx StabilizeCard.
import SwiftUI

/// What EditorPanels shows for the Edit group: the tab's panel.
struct CutPanels: View {
    @ObservedObject var model: EditorModel
    let tab: EditorTab

    var body: some View {
        if tab == .steady {
            StabilizePanel(model: model, engine: SteadyEngine.shared)
        } else {
            CutPanel(model: model, player: model.player, session: CutSession.shared)
        }
    }
}

struct CutPanel: View {
    @ObservedObject var model: EditorModel
    @ObservedObject var player: PlayerController
    @ObservedObject var session: CutSession

    private var total: Double { CutRanges.total(model.edit.cutRanges) }
    private var hasWords: Bool { !FeatureBridge.spokenWords(model.edit).isEmpty }

    var body: some View {
        VStack(spacing: 12) {
            if let sel = CutFeature.selectedCut(model) {
                CutBarCard(model: model, cut: sel)
            }
            summaryCard
            automaticCard
            manualCard
            textCard
        }
        .onAppear { session.attach(model) }
        .onChange(of: player.isPlaying) { playing in
            // Playing closes the cut's bar (the video never changes by a pass over a cut).
            if playing, model.selection?.lane == CutFeature.laneID { model.selection = nil }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("cut-panel")
    }

    private var summaryCard: some View {
        PanelCard {
            Text(L.s("חיתוך"))
                .font(.allo(16, .semibold, relativeTo: .headline))
            let n = model.edit.cutRanges.count
            Text(n == 0
                 ? L.s("עדיין לא נחתך כלום. חיתוך לא מוחק מהמקור, ואפשר להחזיר כל קטע.")
                 : L.s("נחתכו %d קטעים · הסרטון %@ במקום %@", n, clockString(max(0, model.sourceDuration - total)), clockString(model.sourceDuration)))
                .font(.allo(14))
                .foregroundColor(Pal.muted)
                .accessibilityIdentifier("cut-summary")
        }
    }

    private var automaticCard: some View {
        PanelCard {
            Text(L.s("אוטומטי"))
                .font(.allo(14, .semibold))
            FlowChips {
                Text(L.s("שתיקה מעל"))
                    .font(.allo(13))
                    .foregroundColor(Pal.muted)
                    .frame(minHeight: 36)
                ForEach([0.5, 0.8, 1.2], id: \.self) { s in
                    Button {
                        session.pause = s
                    } label: {
                        Text(String(format: "%.1f", s) + " " + L.s("שנ׳"))
                            .environment(\.layoutDirection, .leftToRight)
                    }
                    .buttonStyle(SoftButtonStyle(selected: session.pause == s))
                    .accessibilityIdentifier("cut-pause-\(Int(s * 10))")
                }
            }
            HStack(spacing: 8) {
                Button { session.cutSilences(model) } label: {
                    Text(L.s("הסר שתיקות")).frame(maxWidth: .infinity)
                }
                .buttonStyle(PrimaryButtonStyle(tint: EditorGroup.edit.color, fg: Pal.bg))
                .disabled(session.busy)
                .accessibilityIdentifier("cut-silences")
                if session.busy { ProgressView().tint(EditorGroup.edit.color) }
            }
            Button { session.cutFillers(model) } label: {
                Text(L.s("הסר \"אממ\" ו\"אה\"")).frame(maxWidth: .infinity)
            }
            .buttonStyle(SoftButtonStyle())
            .disabled(session.busy || !hasWords)
            .accessibilityIdentifier("cut-fillers")
        }
    }

    private var manualCard: some View {
        PanelCard {
            Text(L.s("ידני"))
                .font(.allo(14, .semibold))
            if let start = session.cutStart {
                HStack(spacing: 8) {
                    Button { session.endCut(model) } label: {
                        Text(L.s("סיים כאן (%@ שנ׳)", String(format: "%.1f", abs(model.sourceTime - start))))
                            .environment(\.layoutDirection, .leftToRight)
                            .frame(maxWidth: .infinity)
                    }
                    .buttonStyle(PrimaryButtonStyle(tint: EditorGroup.edit.color, fg: Pal.bg))
                    .accessibilityIdentifier("cut-end")
                    Button(L.s("ביטול")) { session.cutStart = nil }
                        .buttonStyle(SoftButtonStyle())
                        .accessibilityIdentifier("cut-cancel")
                }
                Text(L.s("הזז את ציר הזמן לסוף הקטע ולחץ \"סיים כאן\"."))
                    .font(.allo(12))
                    .foregroundColor(Pal.muted)
            } else {
                Button { session.startCut(model) } label: {
                    Text(L.s("התחל חיתוך כאן")).frame(maxWidth: .infinity)
                }
                .buttonStyle(SoftButtonStyle())
                .accessibilityIdentifier("cut-start")
            }
            let here = CutRanges.cutAt(model.edit.cutRanges, model.sourceTime)
            if here != nil || !model.edit.cutRanges.isEmpty {
                FlowChips {
                    if let h = here {
                        Button(L.s("החזר את הקטע כאן")) {
                            model.mutate(L.s("החזר")) { CutOps.restore(&$0, h) }
                        }
                        .buttonStyle(SoftButtonStyle())
                        .accessibilityIdentifier("cut-restore-here")
                    }
                    if !model.edit.cutRanges.isEmpty {
                        Button(L.s("החזר הכל")) {
                            model.mutate(L.s("החזר")) { CutOps.restoreAll(&$0) }
                        }
                        .buttonStyle(SoftButtonStyle())
                        .accessibilityIdentifier("cut-clear")
                    }
                }
            }
        }
    }

    private var textCard: some View {
        PanelCard {
            Text(L.s("לפי הטקסט"))
                .font(.allo(14, .semibold))
            if !hasWords {
                Text(L.s("כדי לחתוך לפי הטקסט צריך קודם כתוביות: הן מסמנות מתי כל מילה נאמרת."))
                    .font(.allo(13))
                    .foregroundColor(Pal.muted)
                Button(L.s("צור כתוביות")) {
                    model.open(.subs)
                    model.setTab(.make, for: .subs)
                }
                .buttonStyle(SoftButtonStyle())
                .accessibilityIdentifier("cut-make-subs")
            } else {
                Text(L.s("לחיתוך או לצפצוף של מילה או של שורה: פתח את רשימת הכתוביות, הקש על שורה ואז על מילה."))
                    .font(.allo(13))
                    .foregroundColor(Pal.muted)
                Button(L.s("פתח את רשימת הכתוביות")) {
                    model.open(.subs)
                    model.setTab(.list, for: .subs)
                }
                .buttonStyle(SoftButtonStyle())
                .accessibilityIdentifier("cut-lines")
            }
        }
    }
}

/// The bar of a cut the user tapped on the timeline: bring it back (one undo step), or close the bar.
struct CutBarCard: View {
    @ObservedObject var model: EditorModel
    let cut: TimeSpan

    var body: some View {
        PanelCard {
            HStack(spacing: 8) {
                Circle().fill(EditorGroup.edit.color).frame(width: 10, height: 10)
                Text(L.s("קטע חתוך"))
                    .font(.allo(15, .semibold))
                    .lineLimit(1)
                    .minimumScaleFactor(0.8)
                Text(String(format: "%.1f", cut.length) + " " + L.s("שנ׳"))
                    .font(.allo(13))
                    .lineLimit(1)
                    .foregroundColor(Pal.muted)
                    .environment(\.layoutDirection, .leftToRight)
                Spacer(minLength: 4)
                Button {
                    model.mutate(L.s("החזר")) { CutOps.restore(&$0, cut) }
                    model.selection = nil
                } label: {
                    Label(L.s("החזר"), systemImage: "arrow.uturn.backward")
                        .lineLimit(1)
                        .minimumScaleFactor(0.8)
                }
                .buttonStyle(SoftButtonStyle())
                .accessibilityIdentifier("cut-restore")
                Button { model.selection = nil } label: {
                    Image(systemName: "checkmark").frame(minWidth: 24)
                }
                .buttonStyle(SoftButtonStyle())
                .accessibilityLabel(L.s("סיום"))
                .accessibilityIdentifier("cut-bar-close")
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("cut-bar")
    }
}

struct StabilizePanel: View {
    @ObservedObject var model: EditorModel
    @ObservedObject var engine: SteadyEngine

    private var level: Int { model.edit.steadyLevel }

    private func choose(_ l: Int) {
        if l == level { return }
        model.mutate(L.s("ייצוב")) { e in
            var c = e.cut ?? CutEdit()
            c.steady = l
            e.cut = c
        }
        if l > 0 { engine.ensure(model) }
    }

    var body: some View {
        let labels = [L.s("כבוי"), L.s("קל"), L.s("בינוני"), L.s("חזק")]
        VStack(spacing: 12) {
            PanelCard {
                Text(L.s("ייצוב"))
                    .font(.allo(16, .semibold, relativeTo: .headline))
                HStack(spacing: 6) {
                    ForEach(0..<4, id: \.self) { k in
                        Button { choose(k) } label: {
                            Text(labels[k]).lineLimit(1).minimumScaleFactor(0.7).frame(maxWidth: .infinity)
                        }
                        .buttonStyle(SoftButtonStyle(selected: level == k))
                        .accessibilityIdentifier("steady-\(k)")
                    }
                }
                info
            }
        }
        .onAppear { if level > 0 { engine.ensure(model) } }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("steady-panel")
    }

    @ViewBuilder
    private var info: some View {
        if level > 0, engine.phase(for: model.projectID) == .measuring {
            HStack(spacing: 10) {
                ProgressView().tint(EditorGroup.edit.color)
                Text(L.s("מודד את תנועת המצלמה…"))
                    .font(.allo(13, .medium))
                    .lineLimit(2)
                    .minimumScaleFactor(0.8)
                Text("\(min(99, Int((engine.progress(for: model.projectID) * 100).rounded())))%")
                    .font(.allo(13, .semibold))
                    .monospacedDigit()
                    .environment(\.layoutDirection, .leftToRight)
                Spacer(minLength: 4)
                Button(L.s("ביטול")) {
                    engine.cancel(model)
                    choose(0)
                }
                .buttonStyle(SoftButtonStyle())
                .accessibilityIdentifier("steady-cancel")
            }
            Text(L.s("המדידה רצה ברקע. אפשר להמשיך לערוך."))
                .font(.allo(12))
                .foregroundColor(Pal.muted)
        } else if level > 0, engine.phase(for: model.projectID) == .failed {
            Text(L.s("מדידת תנועת המצלמה נכשלה, אז הייצוב לא פועל"))
                .font(.allo(13, .medium))
                .foregroundColor(Pal.danger)
            Button(L.s("נסה שוב")) { engine.retry(model) }
                .buttonStyle(SoftButtonStyle())
                .accessibilityIdentifier("steady-retry")
        } else if level > 0, let r = engine.result(level: level, for: model.projectID) {
            switch r {
            case .path(let p):
                Text(L.s("התמונה מוגדלת ב-%d%% כדי להסתיר את השוליים. נראה מיד בנגן.", Int(((p.zoom - 1) * 100).rounded())))
                    .font(.allo(13))
                    .accessibilityIdentifier("steady-info")
            case .nothing:
                Text(L.s("המצלמה כמעט לא זזה: אין מה לייצב."))
                    .font(.allo(13))
                    .foregroundColor(Pal.muted)
                    .accessibilityIdentifier("steady-nothing")
            }
        } else if level > 0 {
            ProgressView().tint(EditorGroup.edit.color)
        } else {
            Text(L.s("קל: רעידות קטנות, כמעט בלי חיתוך. חזק: הליכה וצילום ביד, עם יותר חיתוך של השוליים."))
                .font(.allo(13))
                .foregroundColor(Pal.muted)
        }
    }
}
