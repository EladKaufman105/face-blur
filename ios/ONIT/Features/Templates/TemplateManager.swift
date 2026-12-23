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

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 8) {
                    if store.saveFailed {
                        Text(L.s("לא הצלחנו לשמור את התבנית."))
                            .font(.allo(13))
                            .foregroundColor(Pal.danger)
                    }
                    Text(L.s("התבניות שלי"))
                        .font(.allo(14, .semibold))
                        .padding(.top, 4)
                    if store.user.isEmpty {
                        Text(L.s("עדיין אין תבניות משלך. אפשר ליצור אחת, לשכפל תבנית או לייבא קובץ."))
                            .font(.allo(13))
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
            .navigationTitle(L.s("תבניות"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(L.s("סגור")) { dismiss() }
                }
                ToolbarItemGroup(placement: .primaryAction) {
                    Button { importing = true } label: { Image(systemName: "square.and.arrow.down") }
                        .accessibilityLabel(L.s("ייבא תבנית"))
                        .accessibilityIdentifier("template-import")
                    NavigationLink(destination: TemplateEditorView(template: blank())) {
                        Image(systemName: "plus")
                    }
                    .accessibilityLabel(L.s("תבנית חדשה"))
                    .accessibilityIdentifier("template-new")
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
            .onitDialog(L.s("שינוי שם"), isPresented: Binding<Bool>(get: { renaming != nil }, set: { if !$0 { renaming = nil } }),
                        field: OnitDialogField(placeholder: L.s("שם התבנית"), text: $renameText), buttons: [
                            OnitDialogButton(title: L.s("ביטול"), role: .cancel) { renaming = nil },
                            OnitDialogButton(title: L.s("שמור")) {
                                if let t = renaming { store.rename(t.id, to: renameText) }
                                renaming = nil
                            },
                        ])
            .onitDialog(L.s("למחוק את התבנית?"), isPresented: Binding<Bool>(get: { deleting != nil }, set: { if !$0 { deleting = nil } }), buttons: [
                OnitDialogButton(title: L.s("ביטול"), role: .cancel) { deleting = nil },
                OnitDialogButton(title: L.s("מחק"), role: .destructive) {
                    if let t = deleting { store.delete(t.id) }
                    deleting = nil
                },
            ])
        }
        .accessibilityIdentifier("template-manager")
    }

    private func blank() -> Template {
        return TemplateSettings.blank(id: TemplateStore.newID(), name: L.s("תבנית חדשה"))
    }

    private func row(_ t: Template) -> some View {
        NavigationLink(destination: TemplateEditorView(template: t)) {
            VStack(alignment: .leading, spacing: 2) {
                Text(TemplateText.label(t)).font(.allo(15, .semibold))
                Text(TemplateText.summary(t)).font(.allo(12)).foregroundColor(Pal.muted)
                if store.isEdited(t.id) {
                    Text(L.s("נערכה")).font(.allo(11)).foregroundColor(Pal.amber)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(12)
            .background(Pal.surface, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
            .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).strokeBorder(Pal.outlineSoft, lineWidth: 1))
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityIdentifier("template-row-\(t.id)")
        .contextMenu {
            Button {
                _ = store.duplicate(t.id, name: TemplateText.label(t) + " " + L.s("(עותק)"))
            } label: { Label(L.s("שכפל"), systemImage: "plus.square.on.square") }
            if t.group == .user {
                Button {
                    renameText = t.name
                    renaming = t
                } label: { Label(L.s("שינוי שם"), systemImage: "pencil") }
            }
            if let u = store.exportFile(t) {
                ShareLink(item: u) { Label(L.s("שתף קובץ תבנית"), systemImage: "square.and.arrow.up") }
            }
            if t.group == .user {
                Button(role: .destructive) { deleting = t } label: { Label(L.s("מחק"), systemImage: "trash") }
            } else if store.isEdited(t.id) {
                Button { store.restore(t.id) } label: { Label(L.s("שחזר מקור"), systemImage: "arrow.uturn.backward") }
            }
        }
    }
}
