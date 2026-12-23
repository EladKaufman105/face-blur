// The editor's "Template" sheet (web TemplateSheet.tsx): the templates with a line on what each turns on, "Apply", and
// saving the project's settings as a new template; the manager (edit, duplicate, import ...) opens from here.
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
    @State private var managing = false

    private var chosen: Template? { return templates.find(pick) }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    Text(L.s("תבנית מפעילה כמה הגדרות בבת אחת. אפשר לשנות כל דבר אחר כך."))
                        .font(.allo(13))
                        .foregroundColor(Pal.muted)
                    TemplatePickerView(selection: $pick, translate: $translate)
                    if let c = chosen {
                        if c.blursFaces {
                            Text(L.s("התבנית כוללת טשטוש. כשמחילים אותה, מתחיל זיהוי פנים ברקע ואפשר להמשיך לערוך."))
                                .font(.allo(12))
                                .foregroundColor(Pal.muted)
                                .accessibilityIdentifier("template-blur-note")
                        }
                        TemplatePreviewView(template: c)
                    }
                    Button {
                        if let c = chosen {
                            TemplateSession.shared.apply(c.translating(translate), model: model, store: store)
                            dismiss()
                        }
                    } label: {
                        Text(L.s("החל תבנית"))
                    }
                    .buttonStyle(PrimaryButtonStyle())
                    .opacity(chosen == nil || session.isRunning ? 0.4 : 1)
                    .disabled(chosen == nil || session.isRunning)
                    .accessibilityIdentifier("template-apply")
                    Button {
                        saving = true
                    } label: {
                        Label(L.s("שמור את ההגדרות כתבנית"), systemImage: "plus")
                    }
                    .buttonStyle(SoftButtonStyle())
                    .accessibilityIdentifier("template-save-current")
                    Button {
                        managing = true
                    } label: {
                        Label(L.s("ניהול תבניות"), systemImage: "slider.horizontal.3")
                    }
                    .buttonStyle(SoftButtonStyle())
                    .accessibilityIdentifier("template-manage")
                }
                .padding(16)
            }
            .background(Pal.bg.ignoresSafeArea())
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
            .sheet(isPresented: $managing) {
                TemplateManagerView()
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
    @State private var keep: Set<TemplateCategory> = [.blur, .subs, .voice, .background, .stabilize, .export]

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    TextField(L.s("שם התבנית"), text: $name)
                        .focused($typing)
                        .onitField(focused: typing)
                        .accessibilityIdentifier("template-save-name")
                    PanelCard {
                        Text(L.s("מה לשמור בתבנית"))
                            .font(.allo(14, .semibold))
                        ForEach(TemplateCategory.allCases.filter { $0 != .cuts }, id: \.self) { c in
                            Toggle(TemplateText.what(c), isOn: Binding<Bool>(
                                get: { keep.contains(c) },
                                set: { if $0 { keep.insert(c) } else { keep.remove(c) } }
                            ))
                            .toggleStyle(OnitSwitchStyle())
                            .accessibilityIdentifier("template-save-\(c.rawValue)")
                        }
                        Text(L.s("חיתוך לא נשמר מהפרויקט: הוא תלוי בסרטון. אפשר להוסיף אותו בעריכת התבנית."))
                            .font(.allo(12))
                            .foregroundColor(Pal.muted)
                    }
                }
                .padding(16)
            }
            .background(Pal.bg.ignoresSafeArea())
            .font(.allo(16))
            .foregroundColor(Pal.text)
            .navigationTitle(L.s("שמור כתבנית"))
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
    }

    private func save() {
        let prefs = store.project(model.projectID)?.export ?? ExportPrefs()
        let s = TemplateApply.current(of: model.edit, export: prefs, hebrewUI: L.current == .he)
        let t = s.template(id: TemplateStore.newID(), name: name.trimmingCharacters(in: .whitespacesAndNewlines), keep: keep)
        TemplateStore.shared.save(t)
        dismiss()
    }
}
