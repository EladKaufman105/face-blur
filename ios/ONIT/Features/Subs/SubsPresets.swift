// The ready-made looks and the effects, in the web's order and names (web/src/lib/substyle.ts SUB_PRESETS, SUB_EFFECTS).
import Foundation

enum SubsPresets {
    private static let yellow = "#ffe135", red = "#ff2d55", cyan = "#3df2ff", green = "#34e07a", purple = "#9b5cff"

    private static func s(_ f: (inout SubsStyle) -> Void) -> SubsStyle {
        var x = SubsStyle()
        f(&x)
        return x
    }

    static let all: [(name: String, style: SubsStyle)] = [
        ("קלאסי", s { _ in }),
        ("טיקטוק", s { $0.font = "rubik"; $0.size = 1.15; $0.outline = 0.12; $0.effect = "pop"; $0.position = 0.7 }),
        ("מילה מודגשת", s { $0.font = "rubik"; $0.size = 1.15; $0.outline = 0.14; $0.effect = "highlight"; $0.position = 0.7 }),
        ("תיבה צבעונית", s { $0.font = "rubik"; $0.size = 1.1; $0.outline = 0; $0.accent = red; $0.effect = "wordBox"; $0.position = 0.7 }),
        ("מילה אחת", s { $0.font = "secular"; $0.size = 1.7; $0.outline = 0.14; $0.effect = "oneWord"; $0.position = 0.55 }),
        ("ויראלי צהוב", s { $0.font = "secular"; $0.size = 1.25; $0.color = yellow; $0.outline = 0.2; $0.effect = "pop"; $0.position = 0.66 }),
        ("רקע שחור", s { $0.font = "assistant"; $0.outline = 0; $0.shadow = false; $0.box = true; $0.effect = "fade"; $0.position = 0.82 }),
        ("רקע לבן", s { $0.font = "rubik"; $0.color = "#000000"; $0.outline = 0; $0.shadow = false; $0.box = true; $0.boxColor = "#fffffff2"; $0.effect = "pop"; $0.position = 0.75 }),
        ("מכונת כתיבה", s { $0.font = "varela"; $0.outline = 0; $0.shadow = false; $0.box = true; $0.effect = "typewriter"; $0.position = 0.8 }),
        ("ניאון", s { $0.font = "fredoka"; $0.size = 1.15; $0.color = cyan; $0.outline = 0; $0.shadow = false; $0.glow = true; $0.effect = "fade"; $0.position = 0.7 }),
        ("ירוק קריוקי", s { $0.font = "heebo"; $0.size = 1.1; $0.outline = 0.16; $0.accent = green; $0.effect = "highlight"; $0.position = 0.72 }),
        ("סגול", s { $0.font = "fredoka"; $0.size = 1.1; $0.outline = 0; $0.accent = purple; $0.effect = "wordBox"; $0.position = 0.72 }),
        ("כותרת", s { $0.font = "karantina"; $0.size = 1.6; $0.outline = 0.12; $0.effect = "pop"; $0.position = 0.5 }),
        ("כתב יד", s { $0.font = "amatic"; $0.size = 1.5; $0.outline = 0.1; $0.effect = "fade"; $0.position = 0.78 }),
        ("מילים קופצות", s { $0.font = "rubik"; $0.size = 1.2; $0.outline = 0.14; $0.effect = "wordPop"; $0.position = 0.68 }),
        ("זום למילה", s { $0.font = "rubik"; $0.size = 1.15; $0.outline = 0.14; $0.accent = green; $0.effect = "activeZoom"; $0.position = 0.68 }),
        ("קפיצה למילה", s { $0.font = "secular"; $0.size = 1.2; $0.outline = 0.16; $0.effect = "bounce"; $0.position = 0.68 }),
        ("רעידה", s { $0.font = "secular"; $0.size = 1.2; $0.outline = 0.16; $0.accent = red; $0.effect = "shake"; $0.position = 0.66 }),
        ("גליץ'", s { $0.font = "karantina"; $0.size = 1.5; $0.outline = 0; $0.effect = "glitch"; $0.position = 0.6 }),
        ("החלקה", s { $0.font = "assistant"; $0.size = 1.05; $0.outline = 0; $0.shadow = false; $0.box = true; $0.effect = "slideUp"; $0.position = 0.8 }),
        ("זום", s { $0.font = "heebo"; $0.size = 1.2; $0.outline = 0.16; $0.effect = "zoom"; $0.position = 0.7 }),
        ("סיבוב", s { $0.font = "fredoka"; $0.size = 1.2; $0.color = yellow; $0.outline = 0.14; $0.effect = "rotate"; $0.position = 0.66 }),
        ("ניאון מהבהב", s { $0.font = "fredoka"; $0.size = 1.15; $0.color = "#ff6fb5"; $0.outline = 0; $0.shadow = false; $0.glow = true; $0.effect = "flicker"; $0.position = 0.7 }),
        ("אות אחר אות", s { $0.font = "varela"; $0.size = 1.05; $0.outline = 0.12; $0.effect = "letters"; $0.position = 0.78 }),
        ("הקלדה", s { $0.font = "assistant"; $0.size = 1.05; $0.outline = 0; $0.shadow = false; $0.box = true; $0.boxColor = "#000000e6"; $0.effect = "typing"; $0.position = 0.8 }),
        ("מילים בהדרגה", s { $0.font = "assistant"; $0.size = 1.1; $0.outline = 0.1; $0.effect = "wordFade"; $0.position = 0.75 }),
        ("עגול", s { $0.font = "allo"; $0.weight = 900; $0.size = 1.2; $0.outline = 0.14; $0.effect = "pop"; $0.position = 0.68 }),
        ("אלגנטי", s { $0.font = "allo"; $0.weight = 300; $0.size = 1.1; $0.outline = 0; $0.effect = "wordFade"; $0.position = 0.8 }),
    ]

    static let effects: [(id: String, name: String)] = [
        ("none", "בלי"), ("fade", "הופעה רכה"), ("pop", "קפיצה"), ("slideUp", "החלקה למעלה"), ("zoom", "זום"), ("rotate", "סיבוב"),
        ("typewriter", "מכונת כתיבה"), ("typing", "הקלדה"), ("letters", "אות אחר אות"), ("wordFade", "מילים בהדרגה"), ("wordPop", "מילים קופצות"),
        ("oneWord", "מילה אחת"), ("highlight", "מילה מודגשת"), ("wordBox", "תיבה על המילה"), ("activeZoom", "זום למילה"), ("bounce", "קפיצה למילה"),
        ("shake", "רעידה"), ("glitch", "גליץ'"), ("flicker", "ניאון מהבהב"),
    ]

    static let colors = ["#ffffff", "#ffe135", "#ffb020", "#ff2d55", "#ff6fb5", "#9b5cff", "#4d8dff", "#3df2ff", "#34e07a", "#000000"]

    /// A preset applied over the current style: the bleep settings and what is shown are the project's, not the look's.
    static func applying(_ p: SubsStyle, over cur: SubsStyle) -> SubsStyle {
        var o = p
        o.maskBleeped = cur.maskBleeped
        o.show = cur.show
        o.speakerColors = cur.speakerColors
        return o
    }
}
