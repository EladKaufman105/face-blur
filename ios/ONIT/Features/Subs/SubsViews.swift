// Small building blocks of the Subtitles panels: chips, a wrapping layout, a switch row, the share sheet.
import SwiftUI
import UIKit

struct SubsChip: View {
    let title: String
    var on = false
    var tint: Color = EditorGroup.subs.color
    var identifier: String?
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Text(title)
                .font(.allo(14, .medium))
                .padding(.horizontal, 12)
                .padding(.vertical, 7)
                .foregroundColor(on ? Pal.onPrimary : Pal.text)
                .background(on ? tint : Pal.surface2, in: Capsule())
                .overlay(Capsule().stroke(on ? Color.clear : Pal.outlineSoft, lineWidth: 1))
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(on ? [.isSelected] : [])
        .accessibilityIdentifier(identifier ?? "subs-chip")
    }
}

struct SubsSwitchRow: View {
    let title: String
    let on: Bool
    var identifier: String
    let set: (Bool) -> Void

    var body: some View {
        Toggle(isOn: Binding(get: { on }, set: { set($0) })) {
            Text(title).font(.allo(14, .medium))
        }
        .tint(EditorGroup.subs.color)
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
