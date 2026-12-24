// A speech model's card (Android `ModelCard`, as the Subtitles panel shows it): ready and "delete", downloading, waiting
// for Wi-Fi or a connection, or "download" with the reason the last one failed.
import SwiftUI

struct SubsModelStatus: View {
    let variant: SubsVariant
    let tasks: TaskCenter
    /// Its download is the menu's main job (a panel has at most one); inside another card it is a tonal button.
    var primary = true
    @ObservedObject var store = SubsModelStore.shared
    /// The model whose terms must be accepted before it downloads.
    @State private var consent: SubsVariant?

    var body: some View {
        content
            .onitDialog(L.s("מודל זיהוי דיבור"), isPresented: Binding(get: { consent != nil }, set: { if !$0 { consent = nil } }),
                        message: SubsModelStatus.consentText(consent, store: store),
                        buttons: [OnitDialogButton(title: L.s("ביטול"), role: .cancel) { consent = nil },
                                  OnitDialogButton(title: L.s("הורד והמשך")) {
                                      guard let v = consent else { return }
                                      store.accept(v)
                                      consent = nil
                                      store.download(v, tasks: tasks)
                                  }])
    }

    static func consentText(_ v: SubsVariant?, store: SubsModelStore) -> String {
        guard let v = v, let f = store.file(of: v) else { return "" }
        var parts: [String] = []
        if let t = f.title { parts.append(t) }
        if let l = f.licence { parts.append(l) }
        if let c = f.copyright { parts.append(c) }
        parts.append(SubsFormat.megabytes(f.size))
        return parts.joined(separator: "\n")
    }

    private func fetch(mobileOk: Bool = false) {
        if store.pendingAcceptance(variant) != nil {
            consent = variant
            return
        }
        store.download(variant, tasks: tasks, mobileOk: mobileOk)
    }

    @ViewBuilder
    private var download: some View {
        let button = Button { fetch() } label: { Label(L.s("הורד את המודל"), onit: .download) }
        if primary {
            button.buttonStyle(PanelPrimaryStyle()).accessibilityIdentifier("subs-model-download")
        } else {
            button.buttonStyle(PanelButtonStyle(onCard: true)).fixedSize(horizontal: false, vertical: true)
                .accessibilityIdentifier("subs-model-download")
        }
    }

    @ViewBuilder
    private var content: some View {
        let v = variant
        if store.isReady(v) {
            HStack {
                Text(L.s("המודל מוכן במכשיר")).font(.allo(13, .semibold))
                Spacer()
                Button(L.s("מחק מודל")) { store.delete(v) }
                    .buttonStyle(OnitTextButtonStyle()).accessibilityIdentifier("subs-model-delete")
            }
        } else if let p = store.progress[v.packID] {
            VStack(alignment: .leading, spacing: 4) {
                OnitProgressBar(value: p)
                HStack {
                    Text(L.s("מוריד את המודל…")).font(.allo(12)).foregroundColor(Pal.muted)
                    Spacer()
                    Button(L.s("ביטול")) { store.cancel(v) }.buttonStyle(OnitTextButtonStyle()).accessibilityIdentifier("subs-model-cancel")
                }
            }
        } else if let wifi = store.waiting[v.packID] {
            VStack(alignment: .leading, spacing: 4) {
                Text(wifi ? L.s("ממתין ל-Wi-Fi") : L.s("ממתין לרשת")).font(.allo(13, .semibold))
                Text(wifi ? L.s("ההורדה תתחיל כשתתחבר ל-Wi-Fi.") : L.s("אין חיבור לאינטרנט. ההורדה תתחיל כשתהיה רשת."))
                    .font(.allo(12)).foregroundColor(Pal.muted)
                PanelPair {
                    if wifi {
                        Button(L.s("הורד עכשיו")) { fetch(mobileOk: true) }.buttonStyle(PanelButtonStyle(onCard: true))
                            .accessibilityIdentifier("subs-model-now")
                    }
                    Button(L.s("ביטול")) { store.cancel(v) }.buttonStyle(PanelButtonStyle(onCard: true))
                        .accessibilityIdentifier("subs-model-cancel")
                }
            }
        } else {
            VStack(alignment: .leading, spacing: 4) {
                Text(L.s("המודל יורד פעם אחת: %@", SubsFormat.megabytes(store.expectedSize(v))))
                    .font(.allo(12)).foregroundColor(Pal.muted)
                if let why = store.failed[v.packID] {
                    Text(why).font(.allo(12)).foregroundColor(Pal.danger)
                }
                download
            }
        }
    }
}
