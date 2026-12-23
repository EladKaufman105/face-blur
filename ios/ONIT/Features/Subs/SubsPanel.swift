// The Subtitles group's panel: Create, Text and Style tabs (EditorPanels registers `SubsPanel`).
import SwiftUI

struct SubsPanel: View {
    @ObservedObject var model: EditorModel
    let tab: EditorTab
    @ObservedObject private var session: SubsSession

    init(model: EditorModel, tab: EditorTab) {
        self.model = model
        self.tab = tab
        _session = ObservedObject(wrappedValue: SubsSessions.shared.session(for: model.projectID))
    }

    var body: some View {
        Group {
            switch tab {
            case .list:
                if model.edit.subsValue.cues.isEmpty { SubsMakeView(model: model, session: session) } else { SubsListView(model: model, session: session) }
            case .style:
                SubsStyleView(model: model, session: session)
            default:
                SubsMakeView(model: model, session: session)
            }
        }
        .onAppear { session.touch(model); session.refreshResumable() }
        // Apple hands out a translation session only to a view: this one lives as long as the Subtitles panel is on screen.
        .background(SubsTranslateHostSlot(job: SubsTranslateJobs.shared.job(for: model.projectID)))
        .fileImporter(isPresented: $session.importing, allowedContentTypes: SubsMakeView.srtTypes) { result in
            if case .success(let url) = result { SubsMakeView.readFile(url, model: model, session: session) }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("subs-panel")
    }
}
