// Managing templates: edit, duplicate, rename, delete (own) or restore (an edited built-in), a new one, import and share a
// template file (the same JSON as the web and Android).
import SwiftUI
import UniformTypeIdentifiers

struct TemplateManagerView: View {
    @ObservedObject private var store = TemplateStore.shared
    @Environment(\.dismiss) private var dismiss
    @State private var renaming: Template?
    @State private var renameText = ""
    @State private var deleting: Template?
    @State private var importing = false
    @State private var importFailed = false
    @State private var restoring: Template?
    @State private var editing: Template?
    @State private var editingNew = false

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 8) {
                    if store.saveFailed {
                        Text(L.s("לא הצלחנו לשמור את התבנית."))
                            .font(.allo(13))
                            .foregroundColor(Pal.danger)
                    }
                    HStack {
                        Text(L.s("תבניות")).font(.allo(22, .bold, relativeTo: .title2))
                        Spacer()
                        Button(L.s("תבנית חדשה")) {
                            editingNew = true
                            editing = blank()
                        }
                        .buttonStyle(SoftButtonStyle())
                        .fixedSize()
                        .accessibilityIdentifier("template-new")
                    }
                    Text(L.s("תבנית היא עיצוב ועיבוד לסרטון: כתוביות, טשטוש, קול, חיתוכים וייצוא. אפשר לבחור אותה במסך הסרטון ובעיבוד כמה סרטונים. אפשר ליצור תבנית חדשה כאן או לשמור אותה מהעורך, ולערוך כל תבנית, גם מובנית."))
                        .font(.allo(13))
                        .foregroundColor(Pal.muted)
                    Text(L.s("התבניות שלי"))
                        .font(.allo(14, .semibold))
                        .padding(.top, 4)
                    if store.user.isEmpty {
                        Text(L.s("עדיין אין תבניות. בעורך: ייצוא, ואז \"שמור כתבנית\"."))
                            .font(.allo(14))
                            .foregroundColor(Pal.muted)
                    }
                    ForEach(store.user) { t in row(t) }
                    Text(L.s("מובנות"))
                        .font(.allo(14, .semibold))
                        .padding(.top, 8)
                    ForEach(store.looks) { t in row(t) }
                }
                .padding(16)
            }
            .background(Pal.bg.ignoresSafeArea())
            .font(.allo(16))
            .foregroundColor(Pal.text)
            .navigationDestination(isPresented: Binding<Bool>(get: { editing != nil }, set: { if !$0 { editing = nil } })) {
                if let t = editing { TemplateEditorView(template: t, isNew: editingNew) }
            }
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(L.s("סגור")) { dismiss() }
                }
                ToolbarItem(placement: .primaryAction) {
                    Button { importing = true } label: { Image(systemName: "square.and.arrow.down") }
                        .accessibilityLabel(L.s("ייבא תבנית"))
                        .accessibilityIdentifier("template-import")
                }
            }
            .fileImporter(isPresented: $importing, allowedContentTypes: [.json, .data]) { result in
                guard case .success(let url) = result else { return }
                let scoped = url.startAccessingSecurityScopedResource()
                defer { if scoped { url.stopAccessingSecurityScopedResource() } }
                if let d = try? Data(contentsOf: url), store.importFile(d) != nil {
                    importFailed = false
                } else {
                    importFailed = true
                }
            }
            .onitDialog(L.s("הקובץ לא נראה כמו תבנית."), isPresented: $importFailed,
                        buttons: [OnitDialogButton(title: L.s("סגור"), role: .cancel)])
            .onitDialog(L.s("שם התבנית"), isPresented: Binding<Bool>(get: { renaming != nil }, set: { if !$0 { renaming = nil } }),
                        field: OnitDialogField(placeholder: L.s("שם התבנית"), text: $renameText), buttons: [
                            OnitDialogButton(title: L.s("ביטול"), role: .cancel) { renaming = nil },
                            OnitDialogButton(title: L.s("שמור")) {
                                if let t = renaming { store.rename(t.id, to: renameText) }
                                renaming = nil
                            },
                        ])
            .onitDialog(L.s("למחוק את התבנית?"), isPresented: Binding<Bool>(get: { deleting != nil }, set: { if !$0 { deleting = nil } }),
                        message: L.s("התבנית \"%@\" תימחק. סרטונים שכבר עובדו לא ישתנו.", deleting?.name ?? ""), buttons: [
                OnitDialogButton(title: L.s("ביטול"), role: .cancel) { deleting = nil },
                OnitDialogButton(title: L.s("מחק"), role: .destructive) {
                    if let t = deleting { store.delete(t.id) }
                    deleting = nil
                },
            ])
            .onitDialog(L.s("לשחזר את התבנית המקורית?"), isPresented: Binding<Bool>(get: { restoring != nil }, set: { if !$0 { restoring = nil } }),
                        message: L.s("השינויים שעשית ב\"%@\" יימחקו, והתבנית תחזור למה שהגיע עם האפליקציה.", restoring.map { TemplateText.label($0) } ?? ""), buttons: [
                OnitDialogButton(title: L.s("ביטול"), role: .cancel) { restoring = nil },
                OnitDialogButton(title: L.s("שחזר"), role: .destructive) {
                    if let t = restoring { store.restore(t.id) }
                    restoring = nil
                },
            ])
        }
        .accessibilityIdentifier("template-manager")
    }

    private func blank() -> Template {
        return TemplateSettings.blank(id: TemplateStore.newID(), name: L.s("תבנית חדשה"))
    }

    private func row(_ t: Template) -> some View {
        let edited = t.group == .look && store.isEdited(t.id)
        let shape = RoundedRectangle(cornerRadius: 12, style: .continuous)
        return HStack(spacing: 12) {
            Button {
                open(t)
            } label: {
                HStack(spacing: 12) {
                    TemplatePreviewView(template: t, mini: true)
                        .frame(width: 72, height: 64)
                        .background(Pal.bg, in: RoundedRectangle(cornerRadius: 8, style: .continuous))
                    VStack(alignment: .leading, spacing: 2) {
                        Text(TemplateText.label(t)).font(.allo(15, .semibold)).lineLimit(1)
                        Text((edited ? L.s("ערוכה") + " · " : "") + TemplateText.summary(t, edited: edited))
                            .font(.allo(12)).foregroundColor(Pal.muted).lineLimit(2).multilineTextAlignment(.leading)
                    }
                    Spacer(minLength: 0)
                }
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityIdentifier("template-row-\(t.id)")
            Menu {
                actions(t)
            } label: {
                Image(systemName: "ellipsis")
                    .frame(width: 44, height: 44)
                    .contentShape(Rectangle())
            }
            .accessibilityLabel(L.s("אפשרויות"))
            .accessibilityIdentifier("template-menu-\(t.id)")
        }
        .padding(8)
        .background(Pal.surface, in: shape)
        .overlay(shape.strokeBorder(Pal.outlineSoft, lineWidth: 1))
    }

    private func open(_ t: Template) {
        editingNew = false
        editing = t
    }

    @ViewBuilder
    private func actions(_ t: Template) -> some View {
        Button(L.s("ערוך")) { open(t) }
        if t.group == .user {
            Button(L.s("שנה שם")) {
                renameText = t.name
                renaming = t
            }
        }
        Button(L.s("שכפל")) {
            _ = store.duplicate(t.id, name: L.s("%@ (עותק)", TemplateText.label(t)))
        }
        if let u = store.exportFile(t) {
            ShareLink(item: u) { Text(L.s("שתף קובץ תבנית")) }
        }
        if t.group == .user {
            Button(L.s("מחק"), role: .destructive) { deleting = t }
        } else if store.isEdited(t.id) {
            Button(L.s("שחזר את המקור")) { restoring = t }
        }
    }
}
