import SwiftUI
import Foundation

enum AppLanguage: String, CaseIterable, Identifiable {
    case he, en
    var id: String { rawValue }
    var locale: Locale { Locale(identifier: self == .he ? "he_IL" : "en_US") }
    var isRTL: Bool { self == .he }
}

enum AppTheme: String, CaseIterable, Identifiable {
    case dark, light, system
    var id: String { rawValue }
    var colorScheme: ColorScheme? {
        switch self {
        case .dark: return .dark
        case .light: return .light
        case .system: return nil
        }
    }
}

/// The user's choices, kept in UserDefaults. Views read texts through `t(_:)`, so a language
/// switch redraws them at once.
final class AppSettings: ObservableObject {
    private let defaults = UserDefaults.standard

    @Published var language: AppLanguage {
        didSet {
            defaults.set(language.rawValue, forKey: "onit.language")
            L.current = language
        }
    }
    @Published var theme: AppTheme {
        didSet { defaults.set(theme.rawValue, forKey: "onit.theme") }
    }
    /// The editor is open: it is always dark, whatever the theme (as Android's). Not kept.
    @Published private(set) var editorOpen = false
    /// The editors on screen. One can take another's place (`onOpenURL`), and the new one appears before the old one
    /// goes: a flag set and cleared by each would end false under an open editor.
    private var openEditors = 0

    func editorAppeared() {
        openEditors += 1
        editorOpen = true
    }

    func editorDisappeared() {
        openEditors = max(0, openEditors - 1)
        editorOpen = openEditors > 0
    }
    /// The look the next project starts with (the last one chosen).
    @Published var look: Look {
        didSet {
            if let data = try? JSONEncoder().encode(look) {
                defaults.set(data, forKey: "onit.look")
            }
        }
    }

    init() {
        let lang = AppLanguage(rawValue: UserDefaults.standard.string(forKey: "onit.language") ?? "") ?? .he
        language = lang
        theme = AppTheme(rawValue: UserDefaults.standard.string(forKey: "onit.theme") ?? "") ?? .dark
        if let data = UserDefaults.standard.data(forKey: "onit.look"),
           let l = try? JSONDecoder().decode(Look.self, from: data) {
            look = l
        } else {
            look = Look.default
        }
        L.current = lang
        #if DEBUG
        if let l = DemoLaunch.language {
            language = l
            L.current = l
        }
        if let t = DemoLaunch.theme { theme = t }
        #endif
    }

    func t(_ key: K) -> String {
        L.string(key, language)
    }

    func t(_ key: K, _ args: CVarArg...) -> String {
        String(format: L.string(key, language), locale: language.locale, arguments: args)
    }

    var layoutDirection: LayoutDirection { language.isRTL ? .rightToLeft : .leftToRight }
}
