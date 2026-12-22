// The editor's five groups of tools, in the web's order (web/src/ui/Editor.tsx GROUPS), each with its one fixed
// color (styles.css --c-*; A/ui/Groups.kt) and a line icon; and the tabs of a group (web/src/ui/panels.tsx subsOf).
import SwiftUI

enum EditorGroup: String, CaseIterable, Identifiable {
    case faces, edit, picture, subs, sound

    var id: String { rawValue }

    var title: String {
        switch self {
        case .faces: return L.s("פנים")
        case .edit: return L.s("עריכה")
        case .picture: return L.s("תמונה")
        case .subs: return L.s("כתוביות")
        case .sound: return L.s("סאונד")
        }
    }

    /// SF Symbols that match the web's line icons (a face, scissors, a picture, a caption, a speaker).
    var symbol: String {
        switch self {
        case .faces: return "face.smiling"
        case .edit: return "scissors"
        case .picture: return "photo"
        case .subs: return "captions.bubble"
        case .sound: return "speaker.wave.2"
        }
    }

    /// Fixed per group: bright on dark, deep on light (the web's --c-faces ... --c-sound).
    var color: Color {
        switch self {
        case .faces: return Pal.dyn(0x3ddcff, 0x00657f)
        case .edit: return Pal.dyn(0xa3e04f, 0x446812)
        case .picture: return Pal.dyn(0x62a0ff, 0x0053d2)
        case .subs: return Pal.dyn(0xffc53d, 0x7d5700)
        case .sound: return Pal.dyn(0xcba6ff, 0x6a00ff)
        }
    }

    /// One row of 2 to 4 tabs; none for a group that has just its one panel.
    var tabs: [EditorTab] {
        switch self {
        case .faces: return []
        case .edit: return [.cut, .steady]
        case .picture: return [.background, .frame, .mark]
        case .subs: return [.make, .list, .style]
        case .sound: return [.clean, .voice, .sfx]
        }
    }

    /// The tab a group opens on.
    var firstTab: EditorTab { tabs.first ?? .main }
}

enum EditorTab: String, Identifiable {
    /// The panel of a group that has no tabs.
    case main
    case cut, steady
    case background, frame, mark
    case make, list, style
    case clean, voice, sfx

    var id: String { rawValue }

    var title: String {
        switch self {
        case .main: return ""
        case .cut: return L.s("חיתוך")
        case .steady: return L.s("ייצוב")
        case .background: return L.s("רקע")
        case .frame: return L.s("פורמט")
        case .mark: return L.s("סימן מים")
        case .make: return L.s("יצירה")
        case .list: return L.s("טקסט")
        case .style: return L.s("עיצוב")
        case .clean: return L.s("ניקוי")
        case .voice: return L.s("קול")
        case .sfx: return L.s("אפקטים")
        }
    }
}
