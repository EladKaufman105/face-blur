// Small building blocks of the Subtitles panels: chips, a wrapping layout, a switch row, the share sheet.
import SwiftUI
import UIKit

/// The Subtitles panels' name for the one chip.
typealias SubsChip = OnitChip

struct SubsSwitchRow: View {
    let title: String
    let on: Bool
    var identifier: String
    let set: (Bool) -> Void

    var body: some View {
        Toggle(isOn: Binding(get: { on }, set: { set($0) })) {
            Text(title).font(.allo(14, .semibold))
        }
        .toggleStyle(OnitSwitchStyle())
        .accessibilityIdentifier(identifier)
    }
}

struct SubsSectionTitle: View {
    let text: String
    var body: some View {
        Text(text).font(.allo(13, .semibold)).foregroundColor(Pal.muted)
    }
}

/// The system share sheet (for the SRT file or files).
struct SubsShareSheet: UIViewControllerRepresentable {
    let urls: [URL]
    init(url: URL) { urls = [url] }
    init(urls: [URL]) { self.urls = urls }
    func makeUIViewController(context: Context) -> UIActivityViewController {
        UIActivityViewController(activityItems: urls, applicationActivities: nil)
    }
    func updateUIViewController(_ vc: UIActivityViewController, context: Context) {}
}

struct SubsSharedFile: Identifiable {
    let urls: [URL]
    init(url: URL) { urls = [url] }
    init(urls: [URL]) { self.urls = urls }
    var url: URL { urls[0] }
    var id: String { urls.map { $0.path }.joined(separator: "|") }
}

enum SubsFormat {
    /// m:ss, always left to right.
    static func clock(_ t: Double) -> String {
        let s = max(0, Int(t.rounded(.down)))
        return String(format: "%d:%02d", s / 60, s % 60)
    }

    static func megabytes(_ b: Int64) -> String {
        let mb = Double(b) / 1_000_000
        return mb >= 1000 ? String(format: "%.1f GB", mb / 1000) : String(format: "%.0f MB", mb)
    }
}

/// The edit's subtitles for reading in a view (an empty one when there are none).
extension EditModel {
    var subsValue: SubsEdit { subs ?? SubsEdit() }
}
