// The projects list's entries (A/project/ProjectGroups.kt): a batch's projects are one folder, the rest stay single, newest
// first (a folder by its newest project; inside it, in the order they were made). And the texts of a card's when and size
// (A/ui/ProjectPills.kt).
import Foundation

enum ProjectEntry: Identifiable {
    case single(Project)
    case folder(id: UUID, items: [Project])

    var id: String {
        switch self {
        case .single(let p): return p.id.uuidString
        case .folder(let id, _): return "folder-" + id.uuidString
        }
    }

    var sortKey: Date {
        switch self {
        case .single(let p): return p.modified
        case .folder(_, let items): return items.map { $0.modified }.max() ?? .distantPast
        }
    }
}

enum ProjectGroups {
    static func group(_ projects: [Project]) -> [ProjectEntry] {
        var out: [ProjectEntry] = []
        var folders: [UUID: [Project]] = [:]
        var order: [UUID] = []
        for p in projects {
            guard let b = p.batch else { out.append(.single(p)); continue }
            if folders[b.id] == nil { order.append(b.id) }
            folders[b.id, default: []].append(p)
        }
        for id in order {
            out.append(.folder(id: id, items: (folders[id] ?? []).sorted { $0.created < $1.created }))
        }
        return out.sorted { $0.sortKey > $1.sortKey }
    }

    /// The folder's name: the one it was given, else the batch's day and time ("Batch Dec 21 · 14:28").
    static func folderName(_ items: [Project], now: Date = Date(), language: AppLanguage = L.current,
                           calendar: Calendar = .current) -> String {
        if let given = items.compactMap({ $0.batch?.name }).first(where: { !$0.isEmpty }) { return given }
        let at = items.compactMap { $0.batch?.at }.first ?? items.map { $0.created }.min() ?? now
        let c = calendar.dateComponents([.year, .month, .day, .hour, .minute], from: at)
        let otherYear = c.year != calendar.component(.year, from: now)
        let day: String
        if language == .en {
            let f = DateFormatter()
            f.calendar = calendar
            f.timeZone = calendar.timeZone
            f.locale = Locale(identifier: "en_US_POSIX")
            f.dateFormat = otherYear ? "MMM d, yyyy" : "MMM d"
            day = f.string(from: at)
        } else {
            day = "\(c.day ?? 0).\(c.month ?? 0)" + (otherYear ? String(format: ".%02d", (c.year ?? 0) % 100) : "")
        }
        return String(format: L.s("עיבוד %@", in: language), day + String(format: " · %02d:%02d", c.hour ?? 0, c.minute ?? 0))
    }

    static func durationText(_ seconds: Double) -> String {
        let s = Int((max(0, seconds)).rounded())
        return s >= 3600 ? String(format: "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60) : String(format: "%d:%02d", s / 60, s % 60)
    }

    static func numericDay(_ date: Date, calendar: Calendar = .current) -> String {
        let c = calendar.dateComponents([.year, .month, .day], from: date)
        return "\u{2066}" + String(format: "%d.%d.%02d", c.day ?? 0, c.month ?? 0, (c.year ?? 0) % 100) + "\u{2069}"
    }

    static func projectSize(_ bytes: Int64) -> String {
        let mb = Double(bytes) / (1024 * 1024)
        return "\u{2066}" + String(format: mb >= 10 ? "%.0f MB" : "%.1f MB", mb) + "\u{2069}"
    }
}
