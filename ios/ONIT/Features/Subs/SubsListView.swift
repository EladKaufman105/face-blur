// The Text tab: the lines (compact), the open line (text, spoken words with cut / bleep, split, merge, delete), the Bleeps fold,
// find and replace, how the lines are cut, SRT save and share. Wording and behaviour: web/src/ui/EditorTabs.tsx, LineEdit.tsx.
import SwiftUI

struct SubsListView: View {
    @ObservedObject var model: EditorModel
    @ObservedObject var session: SubsSession
    @State private var findOpen = false
    @State private var shared: SubsSharedFile?
    @State private var askUnmasked = false
    @Environment(\.layoutDirection) private var direction

    private var subs: SubsEdit { model.edit.subsValue }

    var body: some View {
        let d = SubsDerived.of(subs, cutRanges: model.edit.cutRanges)
        let lines = SubsOps.sorted(subs)
        return VStack(spacing: 12) {
            PanelCard {
                HStack {
                    Text(L.s("הטקסט")).font(.allo(16, .semibold, relativeTo: .headline))
                    Spacer()
                    Text("\(lines.count)").font(.allo(13)).foregroundColor(Pal.muted)
                }
                Text(L.s("הקש על שורה כדי לערוך אותה, לחתוך או לצפצף מילים.")).font(.allo(13)).foregroundColor(Pal.muted)
                if !subs.words.isEmpty || !subs.bleeped.isEmpty { SubsBleepFold(model: model, session: session) }
                srtBlock(d)
                if let note = session.listNote {
                    Text(note).font(.allo(13)).foregroundColor(Pal.primary).accessibilityIdentifier("subs-note")
                }
                VStack(spacing: 8) {
                    ForEach(lines) { c in
                        SubsLineRow(model: model, session: session, cue: c)
                    }
                }
            }
            PanelCard { toolsBlock }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("subs-list")
        .sheet(item: $shared) { f in SubsShareSheet(urls: f.urls) }
        .onitDialog(L.s("להוריד SRT בלי הסתרה?"), isPresented: $askUnmasked,
                    message: L.s("קובץ ה-SRT יכלול את המילים המצופצפות כפי שהן. אל תפרסם אותו."),
                    buttons: [OnitDialogButton(title: L.s("ביטול"), role: .cancel),
                              OnitDialogButton(title: L.s("שמור"), role: .destructive) { share(unmasked: true) }])
    }

    // MARK: actions

    private func addHere() {
        var id: Int?
        let ok = session.tryApply(model, L.s("הוסף כתובית כאן")) { s in
            id = SubsOps.add(&s, at: model.sourceTime)
            return id != nil
        }
        if ok {
            session.listNote = nil
            session.openCueID = id
        } else {
            session.listNote = L.s("אין כאן מקום לכתובית חדשה. אפשר לפצל כתובית קיימת.")
        }
    }

    /// The SRT files into the share sheet. What is being typed is written first, and the mask is asked about again.
    private func share(unmasked: Bool) {
        PendingTextEdits.shared.flush()
        if !unmasked && ExportSrt.blocked(model.edit) { return }
        let urls = session.srtFileURLs(model, unmasked: unmasked)
        if !urls.isEmpty { shared = SubsSharedFile(urls: urls) }
    }

    // MARK: SRT

    private func srtBlock(_ d: SubsDerived) -> some View {
        let hides = subs.style.maskBleeped
        let warned = hides && !d.warned.isEmpty
        let shows = !hides && !subs.bleeped.isEmpty
        return VStack(alignment: .leading, spacing: 8) {
            if warned {
                Text(d.warned.count == 1
                     ? L.s("בכתובית אחת מופיעה מילה שאולי היא המילה המצופצפת, ולכן היא עלולה להיראות גם בקובץ ה-SRT. בדוק אותה לפני ששומרים. אל תפרסם את הקובץ.")
                     : L.s("ב-%d כתוביות מופיעה מילה שאולי היא המילה המצופצפת, ולכן היא עלולה להיראות גם בקובץ ה-SRT. בדוק אותן לפני ששומרים. אל תפרסם את הקובץ.", d.warned.count))
                    .font(.allo(13)).foregroundColor(Pal.primary)
            }
            PanelActions {
                ActionItem(glyph: .download,
                           title: shows ? L.s("שמור כתוביות (SRT, בלי הסתרה)") : L.s("שמור כתוביות (SRT)"),
                           enabled: !warned && !lines.isEmpty && !session.isRunning, tint: EditorGroup.subs.color,
                           identifier: "subs-srt-save") {
                    if shows { askUnmasked = true } else { share(unmasked: false) }
                }
                if hides && !subs.bleeped.isEmpty {
                    ActionItem(glyph: .download, title: L.s("הורד SRT"), note: L.s("(בלי הסתרה, לעריכה)"),
                               enabled: !session.isRunning, tint: EditorGroup.subs.color,
                               identifier: "subs-srt-unmasked") { askUnmasked = true }
                }
            }
        }
    }

    private var lines: [SubsCue] { subs.cues }

    // MARK: tools: find and replace, how the lines are cut

    @ViewBuilder
    private var toolsBlock: some View {
        let tint = EditorGroup.subs.color
        PanelActions {
            ActionItem(glyph: .add, title: L.s("הוסף כתובית כאן"), tint: tint, identifier: "subs-add") { addHere() }
            ActionItem(glyph: .search, title: L.s("חפש והחלף"), opens: !findOpen, on: findOpen, tint: tint,
                       identifier: "subs-find-toggle") {
                findOpen.toggle()
                session.findResult = nil
            }
        }
        if findOpen {
            VStack(spacing: 8) {
                TextField(L.s("חפש"), text: $session.findText)
                    .onitField().accessibilityIdentifier("subs-find")
                TextField(L.s("החלף ב…"), text: $session.replText)
                    .onitField().accessibilityIdentifier("subs-replace")
                Button(L.s("החלף הכל")) {
                    var n = 0
                    let f = session.findText, r = session.replText
                    session.tryApply(model, L.s("החלף הכל")) { s in
                        n = SubsOps.replaceAll(&s, find: f, with: r)
                        return n > 0
                    }
                    session.findResult = n == 0 ? L.s("לא נמצא") : L.s("הוחלפו %d", n)
                }
                .buttonStyle(PanelButtonStyle())
                .disabled(session.findText.isEmpty)
                .accessibilityIdentifier("subs-replace-all")
                if let r = session.findResult { Text(r).font(.allo(13)).foregroundColor(Pal.muted) }
            }
        }
        SubsSplitControls(model: model, session: session)
        if !session.isRunning {
            SubsSrtImportCard(model: model, session: session, identifier: "subs-list-import")
        }
    }
}

/// The SRT import as a card of its own, with what it has to say (Android `SrtImportButton`).
struct SubsSrtImportCard: View {
    @ObservedObject var model: EditorModel
    @ObservedObject var session: SubsSession
    var identifier = "subs-import-srt"

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            PanelActions {
                SubsSrtImportRow(session: session, identifier: identifier)
            }
            SubsSrtImportMessages(model: model, session: session)
        }
    }
}

struct SubsSrtImportRow: View {
    let session: SubsSession
    var identifier = "subs-import-srt"

    var body: some View {
        ActionItem(glyph: .upload, title: L.s("ייבוא קובץ SRT"), tint: EditorGroup.subs.color, identifier: identifier) {
            session.importing = true
        }
    }
}

/// Why a file was not read, and the question before it replaces the subtitles that are there.
struct SubsSrtImportMessages: View {
    @ObservedObject var model: EditorModel
    @ObservedObject var session: SubsSession

    var body: some View {
        if let e = session.importError {
            Text(e).font(.allo(13)).foregroundColor(Pal.danger).accessibilityIdentifier("subs-import-error")
        }
        // Never over a run that writes the subtitles.
        if let list = session.pendingImport, !session.isRunning {
            let bleeps = model.edit.subsValue.bleeped.count
            VStack(alignment: .leading, spacing: 8) {
                Text(L.s("להחליף את הכתוביות?")).font(.allo(14, .semibold))
                Text(bleeps > 0
                     ? L.s("הכתוביות הקיימות יוחלפו בקובץ, והצפצופים (%d) יוסרו. אפשר לבטל את הפעולה.", bleeps)
                     : L.s("הכתוביות הקיימות יוחלפו בקובץ. אפשר לבטל את הפעולה."))
                    .font(.allo(13))
                PanelPair {
                    Button(L.s("החלף")) { session.applyImport(model, list) }
                        .buttonStyle(PanelButtonStyle(danger: true, onCard: true))
                        .accessibilityIdentifier("subs-import-yes")
                    Button(L.s("השאר את הקיימות")) { session.pendingImport = nil }
                        .buttonStyle(PanelButtonStyle(onCard: true))
                        .accessibilityIdentifier("subs-import-no")
                }
            }
            .padding(10)
            .background(Pal.surface2, in: PanelShape.corners)
            .accessibilityElement(children: .contain)
            .accessibilityIdentifier("subs-import-confirm")
        }
    }
}

/// How the lines are cut (Android `SplitControls`): by words or by characters, or whole sentences.
struct SubsSplitControls: View {
    @ObservedObject var model: EditorModel
    @ObservedObject var session: SubsSession

    var body: some View {
        if !model.edit.subsValue.words.isEmpty {
            SubsSplitRuleControls(words: model.edit.subsValue.splitWords, chars: model.edit.subsValue.splitChars) { regroup($0, $1) }
        }
    }

    private func regroup(_ words: Int, _ chars: Int) {
        let dur = model.sourceDuration
        session.openCueID = nil
        session.apply(model, L.s("חלוקת הכתוביות")) { SubsOps.regroup(&$0, maxWords: words, maxChars: chars, duration: dur) }
    }
}

/// "How the lines are cut" (Android `SplitControls`): by words or by characters.
struct SubsSplitRuleControls: View {
    let words: Int
    let chars: Int
    let choose: (Int, Int) -> Void
    @State private var byChars = false

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack {
                Text(L.s("חלוקת הכתוביות")).font(.allo(13)).foregroundColor(Pal.muted)
                Spacer()
                OnitSegmented(items: [(false, L.s("מילים")), (true, L.s("תווים"))], selected: byChars,
                              identifier: "subs-split", ids: ["subs-split-words", "subs-split-chars"]) { byChars = $0 }
                    .frame(width: 180)
            }
            FlowChips {
                ForEach(byChars ? [10, 15, 20, 25, 32, 42] : [1, 2, 3, 4, 5, 6, 8], id: \.self) { n in
                    let rule = byChars ? (words: 0, chars: n) : (words: n, chars: 0)
                    SubsChip(title: byChars ? L.s("עד %d", n) : "\(n)", on: words == rule.words && chars == rule.chars,
                             identifier: "subs-rule-\(n)") { choose(rule.words, rule.chars) }
                }
                SubsChip(title: L.s("משפט שלם"), on: words == 0 && chars == 0, identifier: "subs-rule-all") { choose(0, 0) }
            }
        }
        .onAppear { if chars > 0 { byChars = true } }
        // Undo and a template change the rule from outside: the tab follows. ("A whole sentence" belongs to both.)
        .onChange(of: [words, chars]) { _, now in if now[0] > 0 || now[1] > 0 { byChars = now[1] > 0 } }
    }
}

// MARK: one line

struct SubsLineRow: View {
    @ObservedObject var model: EditorModel
    @ObservedObject var session: SubsSession
    let cue: SubsCue

    private var subs: SubsEdit { model.edit.subsValue }

    var body: some View {
        let d = SubsDerived.of(subs, cutRanges: model.edit.cutRanges)
        let warned = subs.style.maskBleeped && d.warned.contains(cue.id)
        let open = session.openCueID == cue.id
        let now = model.sourceTime >= cue.start && model.sourceTime < cue.end
        return VStack(alignment: .leading, spacing: 6) {
            if warned {
                Text(L.s("מופיעה מילה שאולי היא המילה המצופצפת, ולכן היא עלולה להיראות. בדוק אותה: תקן את הטקסט, או צפצף את המילה שוב."))
                    .font(.allo(13)).foregroundColor(Pal.primary)
                    .accessibilityIdentifier("subs-line-warning-\(cue.id)")
            }
            if open {
                SubsLineEditor(model: model, session: session, cue: cue)
            } else {
                HStack(alignment: .center, spacing: 8) {
                    SubsLineSpeakDot(model: model, session: session, cue: cue)
                    Button(action: {
                        session.openCueID = cue.id
                        if !now { model.seek(source: cue.start + 0.01) }
                    }) {
                        HStack(alignment: .firstTextBaseline, spacing: 10) {
                            Text(SubsFormat.clock(cue.start)).font(.allo(12)).monospacedDigit().foregroundColor(Pal.muted)
                                .environment(\.layoutDirection, .leftToRight)
                            VStack(alignment: .leading, spacing: 2) {
                                Text(SubsExported.shownText(subs, cue, d))
                                    .font(.allo(15)).foregroundColor(Pal.text)
                                    .lineLimit(2).multilineTextAlignment(.leading)
                                    .frame(maxWidth: .infinity, alignment: .leading)
                                SubsTranslateRowText(subs: subs, cue: cue, cutRanges: model.edit.cutRanges)
                            }
                            if warned { OnitIcon(.warnLine, size: 18, label: L.s("ייתכן שמילה מצופצפת תופיע בכתוביות")).foregroundColor(Pal.amber) }
                            if SubsAlign.hasBleeped(cue, subs.bleepedSet) { OnitIcon(.waveform, size: 18).foregroundColor(Pal.muted) }
                        }
                        .padding(10)
                        .background(now ? Pal.surface3 : Pal.surface2, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                    }
                    .buttonStyle(.plain)
                    .accessibilityIdentifier("subs-line-\(cue.id)")
                }
            }
        }
    }
}

struct SubsLineEditor: View {
    @ObservedObject var model: EditorModel
    @ObservedObject var session: SubsSession
    let cue: SubsCue
    @State private var draft: CueDraft
    @State private var field = UUID()
    @State private var picked: Int?
    @FocusState private var focus: Bool
    @Environment(\.layoutDirection) private var direction

    init(model: EditorModel, session: SubsSession, cue: SubsCue) {
        self.model = model
        self.session = session
        self.cue = cue
        _draft = State(initialValue: CueDraft(cue.text))
    }

    private var subs: SubsEdit { model.edit.subsValue }

    private var stored: String? { model.edit.subsValue.cues.first { $0.id == cue.id }?.text }

    private func commit() {
        guard let now = stored, let text = draft.take(stored: now) else { return }
        let id = cue.id
        PendingTextEdits.shared.write { session.apply(model, L.s("טקסט השורה")) { SubsOps.setText(&$0, cue: id, text: text) } }
        if let after = stored { draft.follow(after) }
    }

    var body: some View {
        let line = session.lineSpan(subs, cue)
        let lineCut = session.isCut(model, line)
        return VStack(alignment: .leading, spacing: 10) {
            FlowChips {
                Button(L.s("סגור")) { commit(); session.openCueID = nil }
                    .buttonStyle(SoftButtonStyle()).accessibilityIdentifier("subs-line-close")
                Button(SubsFormat.clock(cue.start)) { model.seek(source: cue.start + 0.01) }
                    .buttonStyle(OnitTextButtonStyle()).environment(\.layoutDirection, .leftToRight)
                SubsLineSpeakDot(model: model, session: session, cue: cue)
            }
            Button {
                commit()
                session.toggleCut(model, line)
            } label: {
                HStack(spacing: 4) {
                    OnitIcon(.cut, size: 18).accessibilityHidden(true)
                    Text(lineCut ? L.s("החזר את כל השורה") : L.s("חתוך את כל השורה"))
                }
            }
            .buttonStyle(PanelButtonStyle(onCard: true, fill: lineCut ? Pal.danger : nil))
            .accessibilityIdentifier("subs-line-cut")
            TextEditor(text: $draft.text)
                .frame(minHeight: 72)
                .scrollContentBackground(.hidden)
                .focused($focus)
                .onitField(focused: focus)
                .accessibilityLabel(L.s("טקסט השורה"))
                .accessibilityIdentifier("subs-line-text")
                .onChange(of: focus) { _, now in if !now { commit() } }
                .followsStoredText(stored, $draft)
                .onAppear { PendingTextEdits.shared.register(field) { commit() } }
                .onDisappear {
                    commit()
                    PendingTextEdits.shared.remove(field)
                }
            if cue.tr != nil {
                SubsTranslateField(model: model, session: session, cue: cue)
            }
            wordsBlock
            PanelPair {
                Button(L.s("פצל כאן")) {
                    PendingTextEdits.shared.flush()
                    let id = cue.id, t = model.sourceTime, cuts = model.edit.cutRanges
                    let ok = session.tryApply(model, L.s("פצל כאן")) { SubsOps.splitAtTime(&$0, cue: id, time: t, cutRanges: cuts) }
                    session.listNote = ok ? nil : L.s("אי אפשר לפצל כאן: הכתובית קצרה מדי, יש בה מילה אחת, או שמילה מוסתרת לא תישאר מוסתרת")
                    if ok { session.openCueID = nil }
                }
                .buttonStyle(PanelButtonStyle(onCard: true)).accessibilityIdentifier("subs-line-split")
                Button(L.s("חבר עם הבאה")) {
                    PendingTextEdits.shared.flush()
                    let id = cue.id
                    session.tryApply(model, L.s("חבר עם הבאה")) { SubsOps.mergeNext(&$0, cue: id) }
                }
                .buttonStyle(PanelButtonStyle(onCard: true)).accessibilityIdentifier("subs-line-merge")
                Button(L.s("מחק")) {
                    let id = cue.id
                    session.openCueID = nil
                    session.apply(model, L.s("מחק")) { SubsOps.deleteCue(&$0, cue: id) }
                }
                .buttonStyle(PanelButtonStyle(danger: true, onCard: true)).accessibilityIdentifier("subs-line-delete")
            }
        }
        .padding(10)
        .background(Pal.surface2, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
        .accessibilityElement(children: .contain)
        .accessibilityLabel(L.s("עריכת שורה"))
        .accessibilityIdentifier("subs-line-editor")
    }

    // MARK: the spoken words

    @ViewBuilder
    private var wordsBlock: some View {
        let ids = cue.words.filter { $0 >= 0 && $0 < subs.words.count }
        if ids.isEmpty {
            Text(L.s("אין כאן מילים מזוהות. אפשר לחתוך את כל השורה.")).font(.allo(13)).foregroundColor(Pal.muted)
        } else {
            HStack(spacing: 8) {
                Text(session.quickBleep ? L.s("צפצוף מהיר: כל נגיעה במילה מצפצפת אותה או מבטלת את הצפצוף.")
                     : L.s("בחר מילה כדי לחתוך אותה מהסרטון או לצפצף אותה. עריכת הטקסט לא משנה את המילים ולא את הצפצופים."))
                    .font(.allo(12)).foregroundColor(Pal.muted)
                    .fixedSize(horizontal: false, vertical: true)
                    .frame(maxWidth: .infinity, alignment: .leading)
                quickBleepToggle
            }
            SubsFlow(rtl: direction == .rightToLeft) {
                ForEach(ids, id: \.self) { k in wordChip(k) }
            }
            if let k = picked, !session.quickBleep, k < subs.words.count { pickedActions(k) }
        }
    }

    /// "Quick bleep": a switch in the menus' shape, filled and ticked while on (Android `WordPicker`).
    private var quickBleepToggle: some View {
        let on = session.quickBleep
        return Button {
            session.quickBleep.toggle()
            picked = nil
        } label: {
            HStack(spacing: 4) {
                if on { OnitIcon(.check, size: 18).accessibilityHidden(true) }
                Text("♪ " + L.s("צפצוף מהיר")).font(.allo(14, .semibold)).lineLimit(1)
            }
            .foregroundColor(on ? Pal.onPrimarySoft : Pal.text)
            .padding(.horizontal, 12)
            .frame(minHeight: 48)
            .background(on ? Pal.primarySoft : Color.clear, in: PanelShape.corners)
            .overlay(PanelShape.corners.strokeBorder(on ? Pal.text : Pal.outline, lineWidth: on ? 2 : 1))
            .contentShape(PanelShape.corners)
        }
        .buttonStyle(.plain)
        .fixedSize()
        .accessibilityAddTraits(on ? [.isSelected] : [])
        .accessibilityIdentifier("subs-quick-bleep")
    }

    private func wordChip(_ k: Int) -> some View {
        let st = SubsOps.state(subs, k)
        let cut = session.wordSpan(subs, k).map { session.isCut(model, $0) } ?? false
        let on = st != .off
        return Button(action: {
            if session.quickBleep {
                session.tryApply(model, L.s("צפצף")) { SubsOps.toggleBleep(&$0, k) }
            } else {
                picked = picked == k ? nil : k
            }
        }) {
            Text(subs.words[k].text)
                .font(.allo(14, .medium))
                .strikethrough(cut)
                .padding(.horizontal, 10).padding(.vertical, 6)
                .foregroundColor(on ? Pal.onPrimary : Pal.text)
                .background(on ? (st == .on ? Pal.primary : Pal.amber) : Pal.surface3, in: Capsule())
                .overlay(Capsule().stroke(picked == k ? Pal.text : Color.clear, lineWidth: 2))
                .opacity(cut ? 0.55 : 1)
        }
        .buttonStyle(.plain)
        .accessibilityLabel(subs.words[k].text + (st == .on ? ", " + L.s("מצופצפת") : "") + (cut ? ", " + L.s("נחתכה") : ""))
        .accessibilityIdentifier("subs-word-\(k)")
    }

    @ViewBuilder
    private func pickedActions(_ k: Int) -> some View {
        let st = SubsOps.state(subs, k)
        let span = session.wordSpan(subs, k)
        let cut = span.map { session.isCut(model, $0) } ?? false
        VStack(alignment: .leading, spacing: 6) {
            // Android's order: the cut first, then the bleep; each filled while it is on.
            PanelPair {
                if let sp = span {
                    Button {
                        session.toggleCut(model, sp)
                    } label: {
                        HStack(spacing: 4) {
                            OnitIcon(.cut, size: 18).accessibilityHidden(true)
                            Text(cut ? L.s("החזר לסרטון") : L.s("חתוך מהסרטון"))
                        }
                    }
                    .buttonStyle(PanelButtonStyle(onCard: true, fill: cut ? Pal.danger : nil))
                    .accessibilityIdentifier("subs-word-cut")
                }
                if st != .covered {
                    Button("♪ " + (st == .on ? L.s("בטל צפצוף") : L.s("צפצף"))) {
                        session.tryApply(model, L.s("צפצף")) { SubsOps.toggleBleep(&$0, k) }
                    }
                    .buttonStyle(PanelButtonStyle(onCard: true, fill: st == .on ? Pal.primary : nil))
                    .accessibilityIdentifier("subs-word-bleep")
                }
            }
            if st == .covered {
                Text(L.s("המילה מצופצפת כי הצפצוף של מילה סמוכה מכסה אותה.")).font(.allo(12)).foregroundColor(Pal.muted)
            }
        }
    }
}

// MARK: the Bleeps fold

struct SubsBleepFold: View {
    @ObservedObject var model: EditorModel
    @ObservedObject var session: SubsSession
    @State private var open = false

    private var subs: SubsEdit { model.edit.subsValue }

    var body: some View {
        let d = SubsDerived.of(subs, cutRanges: model.edit.cutRanges)
        let n = subs.bleeped.count
        // Android's fold: the title row with a chevron, the body under it.
        return VStack(alignment: .leading, spacing: 0) {
            Button { open.toggle() } label: {
                HStack(spacing: 8) {
                    FlowChips {
                        OnitIcon(.waveform, size: 18)
                        Text(L.s("צפצוף\u{200E}")).font(.allo(14, .semibold))
                        if n > 0 { Text(n == 1 ? L.s("מילה אחת") : L.s("%d מילים", n)).font(.allo(12)).foregroundColor(Pal.muted) }
                        if !subs.style.maskBleeped { Text(L.s("מוצגות בכתוביות")).font(.allo(12)).foregroundColor(Pal.amber) }
                        if !d.orphans.isEmpty { Text(L.s("%d בלי כתובית", d.orphans.count)).font(.allo(12)).foregroundColor(Pal.primary) }
                    }
                    OnitIcon(open ? .keyboardArrowUp : .keyboardArrowDown, size: 20)
                        .foregroundColor(Pal.muted)
                }
                .frame(minHeight: 32)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            if open {
            VStack(alignment: .leading, spacing: 10) {
                Text(L.s("כדי לצפצף מילה: הקש על שורה בטקסט, ואז על המילה. היא תוחלף בצפצוף או בשקט."))
                    .font(.allo(12)).foregroundColor(Pal.muted)
                SubsSectionTitle(text: L.s("במקום המילה"))
                FlowChips {
                    SubsChip(title: L.s("צפצוף"), on: subs.bleepTone, identifier: "subs-tone-beep") {
                        session.apply(model, L.s("צפצוף")) { $0.bleepTone = true; $0.touch() }
                    }
                    SubsChip(title: L.s("שקט"), on: !subs.bleepTone, identifier: "subs-tone-silence") {
                        session.apply(model, L.s("שקט")) { $0.bleepTone = false; $0.touch() }
                    }
                }
                SubsSwitchRow(title: L.s("הסתר אותן גם בכתוביות"), on: subs.style.maskBleeped, identifier: "subs-mask-switch") { on in
                    session.setStyle(model, L.s("הסתר אותן גם בכתוביות")) { $0.maskBleeped = on }
                }
                if !d.orphans.isEmpty { orphanBlock(d.orphans) }
                if n > 0 {
                    PanelActions {
                        ActionItem(glyph: .delete, title: L.s("נקה"), tint: EditorGroup.subs.color, identifier: "subs-bleep-clear") {
                            session.apply(model, L.s("נקה")) { SubsOps.clearBleeps(&$0) }
                        }
                    }
                }
            }
            .padding(.top, 6)
            }
        }
        .padding(10)
        .background(Pal.surface2, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
        .onAppear { if !d.orphans.isEmpty { open = true } }
        .onChange(of: d.orphans.count) { _, c in if c > 0 { open = true } }
        .accessibilityIdentifier("subs-bleep-fold")
    }

    private func orphanBlock(_ orphans: [Int]) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(orphans.count == 1
                 ? L.s("מילה מצופצפת אחת היא בלי כתובית, והיא נשארת מצופצפת בסאונד.")
                 : L.s("%d מילים מצופצפות הן בלי כתובית, והן נשארות מצופצפות בסאונד.", orphans.count))
                .font(.allo(13))
            FlowChips {
                ForEach(orphans, id: \.self) { k in
                    if k < subs.words.count {
                        Button(action: { session.apply(model, L.s("החזר את המילה")) { SubsOps.dropOrphans(&$0, only: k) } }) {
                            Text(subs.words[k].text + " " + SubsFormat.clock(subs.words[k].start) + " ✕")
                                .font(.allo(13)).padding(.horizontal, 10).padding(.vertical, 6)
                                .background(Pal.surface3, in: Capsule())
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel(L.s("החזר את המילה") + ": " + subs.words[k].text)
                        .accessibilityIdentifier("subs-orphan-\(k)")
                    }
                }
            }
            PanelActions {
                ActionItem(glyph: .delete, title: L.s("הסר את הצפצופים האלה"), tint: EditorGroup.subs.color,
                           identifier: "subs-orphan-clear") {
                    session.apply(model, L.s("הסר את הצפצופים האלה")) { SubsOps.dropOrphans(&$0) }
                }
            }
        }
        .accessibilityIdentifier("subs-orphans")
    }
}
