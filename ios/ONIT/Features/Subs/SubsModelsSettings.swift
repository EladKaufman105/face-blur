// Settings > Models: the speech models (download, progress, delete, licence). A model for a feature is also offered in that
// feature's own card (the Create tab); this lists them all in one place. Nothing is downloaded without a tap.
import SwiftUI

struct SubsModelsSettings: View {
    @ObservedObject private var store = SubsModelStore.shared
    @State private var consent: SubsVariant?

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(L.s("מודלים"))
                .font(.allo(13, .semibold))
                .foregroundColor(Pal.muted)
                .padding(.horizontal, 4)
            VStack(alignment: .leading, spacing: 16) {
                Text(L.s("מודל זיהוי דיבור")).font(.allo(15, .semibold))
                ForEach(SubsVariant.all) { v in row(v) }
                Text(L.s("המודלים יורדים למכשיר רק כשמבקשים. בלי מודל אי אפשר ליצור כתוביות."))
                    .font(.allo(12)).foregroundColor(Pal.muted)
            }
            .padding(16)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(Pal.surface, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
        }
        .onAppear { store.refresh() }
        .accessibilityIdentifier("settings-models")
        .onitDialog(L.s("להוריד את מודל זיהוי הדיבור?"), isPresented: Binding(get: { consent != nil }, set: { if !$0 { consent = nil } }),
                    message: licenceText(consent),
                    buttons: [OnitDialogButton(title: L.s("ביטול"), role: .cancel) { consent = nil },
                              OnitDialogButton(title: L.s("הורד והמשך")) {
                                  if let v = consent { store.accept(v); store.download(v) }
                                  consent = nil
                              }])
    }

    private func licenceText(_ v: SubsVariant?) -> String {
        guard let v = v, let f = store.file(of: v) else { return "" }
        return [f.title, f.licence, f.copyright].compactMap { $0 }.joined(separator: "\n")
    }

    private func row(_ v: SubsVariant) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack {
                VStack(alignment: .leading, spacing: 2) {
                    Text(v.family.title + " · " + v.tier.title).font(.allo(14, .medium))
                    Text(SubsFormat.megabytes(store.expectedSize(v)) + (store.file(of: v)?.licence.map { " · " + $0 } ?? ""))
                        .font(.allo(12)).foregroundColor(Pal.muted)
                }
                Spacer()
                if store.isReady(v) {
                    Button(L.s("מחק מודל")) { store.delete(v) }
                        .buttonStyle(SoftButtonStyle())
                        .accessibilityIdentifier("settings-model-delete-\(v.packID)")
                } else if store.isDownloading(v) {
                    Button(L.s("ביטול")) { store.cancel(v) }
                        .buttonStyle(SoftButtonStyle())
                        .accessibilityIdentifier("settings-model-cancel-\(v.packID)")
                } else {
                    Button(L.s("הורד")) {
                        if store.pendingAcceptance(v) != nil { consent = v } else { store.download(v) }
                    }
                    .buttonStyle(SoftButtonStyle())
                    .accessibilityIdentifier("settings-model-download-\(v.packID)")
                }
            }
            if let p = store.progress[v.packID] { OnitProgressBar(value: p) }
            if let why = store.failed[v.packID] { Text(why).font(.allo(12)).foregroundColor(Pal.danger) }
        }
    }
}
