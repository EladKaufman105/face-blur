// What a project's card says about it (A/ui/ProjectPills.kt, web/src/ui/Projects.tsx `pills`) and when it was changed.
import Foundation

enum ProjectPillKind: Equatable {
    case unfinished, blurs, subs, bleeped, voice, sounds, background, cuts, none
}

struct ProjectPillSpec: Equatable {
    var kind: ProjectPillKind
    var text: String
}

enum ProjectPills {
    /// An unfinished face detection first (never an ordinary edit), then blurs, subtitles (or "subtitles only"),
    /// bleeped words, a changed voice, sound effects, a background, cuts; "no edits yet" if none.
    static func of(_ edit: EditModel) -> [ProjectPillSpec] {
        var out: [ProjectPillSpec] = []
        func count(_ kind: ProjectPillKind, _ n: Int, _ one: String, _ many: String) {
            out.append(ProjectPillSpec(kind: kind, text: n == 1 ? one : String(format: many, n)))
        }
        let blurs = edit.faces.enabledCount
        let cues = edit.subs?.cues.count ?? 0
        if edit.faces.faceBlurPending { out.append(ProjectPillSpec(kind: .unfinished, text: L.s("זיהוי הפנים לא הסתיים"))) }
        // Face blur never asked for and no blur added by hand: "subtitles only" when it has subtitles.
        if !edit.faces.blurOn && edit.faces.tracks.isEmpty {
            if cues > 0 { out.append(ProjectPillSpec(kind: .subs, text: L.s("כתוביות בלבד"))) }
        } else {
            if blurs > 0 { count(.blurs, blurs, L.s("טשטוש אחד"), L.s("%d טשטושים")) }
            if cues > 0 { count(.subs, cues, L.s("כתובית אחת"), L.s("%d כתוביות")) }
        }
        let bleeped = edit.subs?.bleeped.count ?? 0
        if bleeped > 0 { count(.bleeped, bleeped, L.s("מילה מצופצפת"), L.s("%d מצופצפות")) }
        // (The invisible mark keeps these apart from "רקע" and "שינוי קול" elsewhere, which read differently in English.)
        if edit.soundValue.voice != .none { out.append(ProjectPillSpec(kind: .voice, text: L.s("שינוי קול\u{2060}"))) }
        let sounds = edit.soundValue.sfx.count
        if sounds > 0 { count(.sounds, sounds, L.s("צליל אחד"), L.s("%d צלילים")) }
        if edit.picture?.background.active == true { out.append(ProjectPillSpec(kind: .background, text: L.s("רקע\u{2060}"))) }
        let cuts = edit.cutRanges.count
        if cuts > 0 { count(.cuts, cuts, L.s("חיתוך אחד"), L.s("%d חיתוכים")) }
        if out.isEmpty { out.append(ProjectPillSpec(kind: .none, text: L.s("עדיין בלי עריכות"))) }
        return out
    }

    /// "Today 18:29", "Yesterday 18:29", else the day (with the year when it isn't this year).
    static func when(_ date: Date, now: Date = Date(), language: AppLanguage, calendar: Calendar = .current, time clockShown: Bool = true) -> String {
        let clock = calendar.dateComponents([.hour, .minute], from: date)
        // (Left to right inside a Hebrew line.)
        let time = clockShown ? " \u{2066}" + String(format: "%02d:%02d", clock.hour ?? 0, clock.minute ?? 0) + "\u{2069}" : ""
        if calendar.isDate(date, inSameDayAs: now) { return L.s("היום", in: language) + time }
        if let y = calendar.date(byAdding: .day, value: -1, to: now), calendar.isDate(date, inSameDayAs: y) {
            return L.s("אתמול", in: language) + time
        }
        let thisYear = calendar.component(.year, from: date) == calendar.component(.year, from: now)
        let f = DateFormatter()
        f.calendar = calendar
        f.timeZone = calendar.timeZone
        if language == .en {
            f.locale = Locale(identifier: "en_US_POSIX")
            f.dateFormat = thisYear ? "MMM d" : "MMM d, yyyy"
        } else {
            f.locale = Locale(identifier: "he_IL")
            f.dateFormat = thisYear ? "d 'ב'MMM" : "d 'ב'MMM yyyy"
        }
        return f.string(from: date)
    }
}
