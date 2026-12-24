// "Subtitles in the exported video" (Android `SubtitleExportOptions`): in the Subtitles panel and in the export sheet.
import SwiftUI

struct SubsExportOptions: View {
    @ObservedObject var model: EditorModel
    @Binding var burn: Bool

    private enum Choice: Hashable { case src, tr, both, none }

    private var choice: Choice {
        if !burn { return .none }
        switch model.edit.subs?.style.show ?? .src {
        case .src: return .src
        case .tr: return .tr
        case .both: return .both
        }
    }

    var body: some View {
        let translated = SubsTranslate.has(model.edit.subsValue)
        VStack(alignment: .leading, spacing: 6) {
            Text(L.s("כתוביות בסרטון המיוצא")).font(.allo(15, .semibold))
            if translated {
                OnitSegmented(items: [(Choice.src, L.s("כמו שנאמר")), (.tr, L.s("תרגום")), (.both, L.s("שתיהן")), (.none, L.s("בלי"))],
                              selected: choice, identifier: "export-burn") { choose($0) }
            } else {
                OnitSegmented(items: [(true, L.s("לצרוב בסרטון")), (false, L.s("לא לצרוב"))],
                              selected: burn, identifier: "export-burn") { burn = $0 }
            }
            Text(burn ? L.s("הכתוביות ייצרבו בתמונה ויופיעו בכל נגן.") : L.s("הכתוביות לא ייצרבו בסרטון."))
                .font(.allo(13))
                .foregroundColor(Pal.muted)
        }
    }

    private func choose(_ c: Choice) {
        burn = c != .none
        let show: SubsShow
        switch c {
        case .src: show = .src
        case .tr: show = .tr
        case .both: show = .both
        case .none: return
        }
        if model.edit.subs != nil && model.edit.subs?.style.show != show {
            model.mutate(L.s("כתוביות בסרטון המיוצא")) { $0.subs?.style.show = show }
        }
    }
}
