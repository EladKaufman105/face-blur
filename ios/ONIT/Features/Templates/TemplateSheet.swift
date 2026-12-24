// The editor's "Template" sheet, as the Android app's (TemplateSheet.kt): "no template" and the templates, each with a
// line on what it turns on, "Apply", and saving the video's settings as a new template. The manager is in Settings.
import SwiftUI

struct TemplateSheetView: View {
    @ObservedObject var model: EditorModel
    @EnvironmentObject private var store: ProjectStore
    @ObservedObject private var templates = TemplateStore.shared
    @ObservedObject private var session = TemplateSession.shared
    @Environment(\.dismiss) private var dismiss
    @State private var pick: String?
    @State private var translate = true
    @State private var saving = false
    @ObservedObject private var models = SubsModelStore.shared

    private var chosen: Template? { return templates.find(pick) }

    /// The speech model the chosen template needs and the phone doesn't have (Android `TemplateSheet`: its download card;
    /// "Apply" waits for it).
    private var missingModel: SubsVariant? {
        guard let c = chosen, c.subs?.create == true, SubsRecognizerFactory.isAvailable else { return nil }
        let prefs = store.project(model.projectID)?.export ?? ExportPrefs()
        let s = TemplateSession.settings(for: c.translating(translate), over: model.edit, export: prefs, pictures: false)
        guard TemplateApply.subtitlesWanted(s) else { return nil }
        let v = SubsTemplateSpeech.variant(SubsTemplateSpeech.of(s, store: models).family, store: models)
        return models.isReady(v) ? nil : v
    }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    Text(L.s("תבנית מפעילה כמה הגדרות בבת אחת. אפשר לשנות כל דבר אחר כך."))
                        .font(.allo(13))
                        .foregroundColor(Pal.muted)
                    TemplatePickerView(selection: $pick, translate: $translate)
                    if chosen?.blursFaces == true {
                        Text(L.s("התבנית כוללת טשטוש. כשמחילים אותה, מתחיל זיהוי פנים ברקע ואפשר להמשיך לערוך."))
                            .font(.allo(13))
                            .accessibilityIdentifier("template-blur-note")
                    }
                    if let v = missingModel {
                        SubsModelStatus(variant: v, tasks: model.tasks)
                    }
                    Button {
                        if let c = chosen {
                            TemplateSession.shared.apply(c.translating(translate), model: model, store: store)
                        }
                        dismiss()
                    } label: {
                        Text(L.s("החל תבנית"))
                    }
                    .buttonStyle(PrimaryButtonStyle())
                    .opacity(session.isRunning || missingModel != nil ? 0.4 : 1)
                    .disabled(session.isRunning || missingModel != nil)
                    .accessibilityIdentifier("template-apply")
                    Button {
                        saving = true
                    } label: {
                        Label(L.s("שמור את ההגדרות כתבנית"), onit: .add)
                            .frame(maxWidth: .infinity, minHeight: 48)
                    }
                    .buttonStyle(OnitTextButtonStyle(color: Pal.primary))
                    .accessibilityIdentifier("template-save-current")
                }
                .padding(16)
            }
            .background(Pal.bg.ignoresSafeArea())
            .onAppear { models.refresh() }
            .onChange(of: pick) { _ in translate = true }
            .navigationTitle(L.s("תבנית"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(L.s("סגור")) { dismiss() }
                        .accessibilityIdentifier("template-close")
                }
            }
            .sheet(isPresented: $saving) {
                SaveTemplateView(model: model)
                    .environmentObject(store)
            }
        }
        .accessibilityIdentifier("template-sheet")
    }
}

/// "Save settings as template" (web SaveTemplate.tsx): a name and what to keep.
struct SaveTemplateView: View {
    @ObservedObject var model: EditorModel
    @EnvironmentObject private var store: ProjectStore
    @Environment(\.dismiss) private var dismiss
    @State private var name = ""
    @FocusState private var typing: Bool
    /// What goes in: at first, what the project has something in (Android `categoriesInUse`).
    @State private var keep: Set<TemplateCategory> = []

    static func categoriesInUse(_ e: EditModel) -> Set<TemplateCategory> {
        var c: Set<TemplateCategory> = [.export]
        if e.faces.blurOn || e.faces.analysis != nil { c.insert(.blur) }
        if !(e.subs?.cues.isEmpty ?? true) { c.insert(.subs) }
        let snd = e.soundValue
        if snd.voice != .none || snd.denoise > 0 || snd.enhance || snd.loud { c.insert(.voice) }
        if !e.cutRanges.isEmpty { c.insert(.cuts) }
        if e.pic.background.fill != .none { c.insert(.background) }
        if e.steadyLevel > 0 { c.insert(.stabilize) }
        return c
    }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    TextField(L.s("שם התבנית"), text: $name)
                        .focused($typing)
                        .onitField(focused: typing)
                        .accessibilityIdentifier("template-save-name")
                    Text(L.s("מה ייכנס לתבנית: הבחירות של הסרטון הזה, לפי הקטגוריות שנבחרו. מה שלא נכנס לא ישתנה כשמחילים אותה."))
                        .font(.allo(13))
                        .foregroundColor(Pal.muted)
                    ForEach(TemplateCategory.allCases, id: \.self) { c in
                        Toggle(TemplateText.what(c), isOn: Binding<Bool>(
                            get: { keep.contains(c) },
                            set: { if $0 { keep.insert(c) } else { keep.remove(c) } }
                        ))
                        .toggleStyle(OnitSwitchStyle())
                        .accessibilityIdentifier("template-save-\(c.rawValue)")
                    }
                }
                .padding(16)
            }
            .background(Pal.bg.ignoresSafeArea())
            .font(.allo(16))
            .foregroundColor(Pal.text)
            .navigationTitle(L.s("שמירה כתבנית"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(L.s("ביטול")) { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(L.s("שמור")) { save() }
                        .disabled(name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || keep.isEmpty)
                        .accessibilityIdentifier("template-save-confirm")
                }
            }
        }
        .accessibilityIdentifier("template-save-sheet")
        .onAppear { keep = SaveTemplateView.categoriesInUse(model.edit) }
    }

    private func save() {
        let prefs = store.project(model.projectID)?.export ?? ExportPrefs()
        SubsModelStore.shared.refresh()
        let s = TemplateApply.current(of: model.edit, export: prefs, hebrewUI: L.current == .he)
        let trimmed = String(name.trimmingCharacters(in: .whitespacesAndNewlines).prefix(60))
        let t = s.template(id: TemplateStore.newID(), name: trimmed.isEmpty ? L.s("תבנית חדשה") : trimmed, keep: keep)
        TemplateStore.shared.save(t)
        model.notice = TemplateStore.shared.saveFailed ? L.s("התבנית לא נשמרה") : L.s("התבנית נשמרה")
        dismiss()
    }
}
