// Words for templates: the one-line summary of what a template turns on (web TemplateSheet.tsx `summaryOf`).
import Foundation

enum TemplateText {
    /// What each category turns on, in a word (the web's WHAT).
    static func what(_ c: TemplateCategory) -> String {
        switch c {
        case .blur: return L.s("טשטוש פנים")
        case .subs: return L.s("כתוביות")
        case .voice: return L.s("קול")
        case .cuts: return L.s("חיתוכים")
        case .background: return L.s("רקע\u{200E}")
        case .stabilize: return L.s("ייצוב")
        case .export: return L.s("ייצוא")
        }
    }

    /// The line in the editor's sheet: what the template turns on (Android `sheetSummary`).
    static func sheetSummary(_ t: Template) -> String {
        var names = t.categories.filter { !($0 == .blur && t.blur?.none == true) }.map { what($0) }
        if t.blur?.none == true { names.insert(L.s("בלי טשטוש פנים"), at: 0) }
        return names.isEmpty ? L.s("בלי שינוי") : names.joined(separator: " · ")
    }

    /// The line in the manager and the batch setup (Android `templateSummary`): a built-in look as shipped has its own.
    static func summary(_ t: Template, edited: Bool) -> String {
        if t.group == .look && !edited { return L.s("עיצוב כתוביות וטשטוש, ויוצר כתוביות") }
        return t.categories.isEmpty ? L.s("ריקה") : t.categories.map { what($0) }.joined(separator: " · ")
    }

    /// A built-in's name is Hebrew text with an English table; a user's own name is shown as typed.
    static func label(_ t: Template) -> String {
        return t.group == .look ? L.s(t.name) : t.name
    }
}
