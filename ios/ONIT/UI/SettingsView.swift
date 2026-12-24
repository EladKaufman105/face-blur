// Settings (A/ui/SettingsPage.kt): a full page with back and the title; General, Data and privacy (Models, Remembered
// choices), Templates, About ONIT. "Models" is its one sub-page. Seven taps on the version open the speed test
// (UI/SpeedTest.swift). (Android's "new phone editor" switch has no meaning here: the iPhone app has one editor. Its
// line about sharing from the gallery is left out: iOS can't do that without a share extension.)
import SwiftUI

struct SettingsView: View {
    @EnvironmentObject private var settings: AppSettings
    @Environment(\.dismiss) private var dismiss

    @State private var models = false
    @State private var showRemembered = false
    @State private var showLicences = false
    @State private var showTemplates = false
    @State private var remembered = FacesRemembered().rerun
    @State private var versionTaps = 0
    @State private var speedTest = false

    private var versionText: String {
        Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? ""
    }

    var body: some View {
        VStack(spacing: 0) {
            HStack(spacing: 8) {
                Button {
                    if models { models = false } else { dismiss() }
                } label: {
                    OnitIcon(.arrowBack, size: 24)
                        .foregroundColor(Pal.text)
                        .frame(width: 48, height: 48)
                        .contentShape(Rectangle())
                }
                .accessibilityLabel(L.s("חזרה"))
                .accessibilityIdentifier("settings-back")
                Text(models ? L.s("מודלים") : L.s("הגדרות"))
                    .font(.allo(20, .semibold, relativeTo: .title3))
                    .accessibilityAddTraits(.isHeader)
                Spacer()
            }
            .frame(minHeight: 56)
            .padding(.horizontal, 8)

            // Each page scrolls from its own top.
            ScrollView {
                VStack(alignment: .leading, spacing: 24) {
                    if models {
                        ModelsSettingsContent()
                    } else {
                        page
                    }
                }
                .padding(.horizontal, 16)
                .padding(.top, 8)
                .padding(.bottom, 24)
            }
            .id(models)
        }
        .frame(maxWidth: 640)
        .frame(maxWidth: .infinity)
        .foregroundColor(Pal.text)
        .background(Pal.bg.ignoresSafeArea())
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("settings-root")
        // The translation row of Models asks iOS for the languages from here.
        .background(SubsTranslateHostSlot())
        .sheet(isPresented: $speedTest) {
            OnitBottomSheet(settings: settings) { SpeedTestContent() }
        }
        .sheet(isPresented: $showTemplates) {
            TemplateManagerView()
                .environmentObject(settings)
                .environment(\.layoutDirection, settings.layoutDirection)
                .environment(\.locale, settings.language.locale)
                .preferredColorScheme(settings.theme.colorScheme)
                .font(.allo(16))
        }
        .sheet(isPresented: $showLicences) {
            LicencesView().environmentObject(settings).presentationCornerRadius(20)
        }
        .sheet(isPresented: $showRemembered, onDismiss: { remembered = FacesRemembered().rerun }) {
            OnitBottomSheet(settings: settings) { RememberedChoicesContent() }
        }
    }

    @ViewBuilder private var page: some View {
        section(L.s("כללי")) {
            caption(settings.t(.language))
            OnitSegmented(items: [(AppLanguage.he, "עברית"), (AppLanguage.en, "English")],
                          selected: settings.language, identifier: "settings-language") { settings.language = $0 }
            caption(L.s("מצב תצוגה"))
            OnitSegmented(items: [(AppTheme.dark, L.s("כהה")), (AppTheme.light, L.s("בהיר")), (AppTheme.system, L.s("לפי המכשיר"))],
                          selected: settings.theme, identifier: "settings-theme") { settings.theme = $0 }
        }
        section(L.s("נתונים ופרטיות")) {
            VStack(spacing: 0) {
                row(L.s("מודלים"), L.s("מה במכשיר, הורדה ומחיקה, והורדות בסלולרי"), id: "settings-models") { models = true }
                Rectangle().fill(Pal.outlineSoft).frame(height: 1)
                row(L.s("בחירות שנשמרו"), remembered == nil ? L.s("שואלים בכל פעם") : L.s("%d בחירות שמורות", 1),
                    id: "settings-remembered") { showRemembered = true }
            }
        }
        section(L.s("תבניות")) {
            row(nil, L.s("מראה, יעד ועיבוד לסרטונים: שינוי שם, שכפול, עריכה ומחיקה"), id: "settings-templates") { showTemplates = true }
        }
        section(L.s("אודות ONIT")) {
            VStack(spacing: 0) {
                row(L.s("רישיונות קוד פתוח"), L.s("המודלים, הספריות והגופנים ש-ONIT בנוי מהם"), id: "settings-licences") { showLicences = true }
                Rectangle().fill(Pal.outlineSoft).frame(height: 1)
                note("\u{2066}ONIT \(versionText)\u{2069}")
                    .frame(maxWidth: .infinity, minHeight: 48, alignment: .leading)
                    .contentShape(Rectangle())
                    .onTapGesture {
                        versionTaps += 1
                        if versionTaps >= 7 {
                            versionTaps = 0
                            speedTest = true
                        }
                    }
                    .accessibilityIdentifier("settings-version")
            }
        }
        HStack(spacing: 4) {
            OnitIcon(.lock, size: 14)
            Text(L.s("הכל מעובד על המכשיר. שום דבר לא עולה לרשת.")).font(.allo(14)).multilineTextAlignment(.center)
        }
        .foregroundColor(Pal.muted)
        .frame(maxWidth: .infinity)
    }

    private func section<Content: View>(_ title: String, @ViewBuilder _ content: () -> Content) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(title).font(.allo(16, .bold, relativeTo: .headline)).accessibilityAddTraits(.isHeader)
            content()
        }
    }

    private func caption(_ text: String) -> some View {
        Text(text).font(.allo(12, .medium)).foregroundColor(Pal.muted)
    }

    private func note(_ text: String) -> some View {
        Text(text).font(.allo(14)).foregroundColor(Pal.muted)
    }

    /// A row that opens something: its title (or none), a line about it, and a chevron.
    private func row(_ title: String?, _ sub: String, id: String, _ action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 12) {
                VStack(alignment: .leading, spacing: 2) {
                    if let t = title { Text(t).font(.allo(16)) }
                    note(sub)
                }
                .multilineTextAlignment(.leading)
                .frame(maxWidth: .infinity, alignment: .leading)
                OnitIcon(.keyboardArrowRight, size: 20)
                    .foregroundColor(Pal.muted)
            }
            .padding(.vertical, 8)
            .frame(minHeight: 64)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityIdentifier(id)
    }
}

/// Settings > Remembered choices (A/ui/RememberedChoicesUi.kt): every kept choice with its value, "Clear" (back to asking)
/// and "Clear all". The labels are shared/prefs/choices.json's.
struct RememberedChoicesContent: View {
    @State private var value = FacesRemembered().rerun

    var body: some View {
        VStack(alignment: .leading, spacing: 16) {
            Text(L.s("בחירות שנשמרו")).font(.allo(20, .semibold, relativeTo: .title3))
            if let v = value {
                Text(L.s("בחירות שנשמרו כדי שלא נשאל שוב. ניקוי מחזיר את השאלה.")).font(.allo(12)).foregroundColor(Pal.muted)
                Rectangle().fill(Pal.outlineSoft).frame(height: 1)
                HStack {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(L.s("זיהוי פנים שוב: מה לעשות בטשטושים הקיימים")).font(.allo(14, .semibold))
                        Text(v == .add ? L.s("להוסיף לטשטושים הקיימים") : L.s("להחליף את הטשטושים הקיימים"))
                            .font(.allo(14))
                            .foregroundColor(Pal.primary)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    Button(L.s("נקה")) { clear() }
                        .buttonStyle(SoftButtonStyle())
                        .accessibilityIdentifier("remembered-clear")
                }
                Rectangle().fill(Pal.outlineSoft).frame(height: 1)
                Button(L.s("נקה הכל")) { clear() }
                    .buttonStyle(OnitTextButtonStyle())
                    .accessibilityIdentifier("remembered-clear-all")
            } else {
                VStack(alignment: .leading, spacing: 4) {
                    Text(L.s("אין בחירות שמורות")).font(.allo(14, .semibold))
                    Text(L.s("כשתסמנו \"זכור את הבחירה שלי\" בחלון, הבחירה תופיע כאן, ואפשר יהיה לנקות אותה."))
                        .font(.allo(12))
                        .foregroundColor(Pal.muted)
                }
            }
        }
    }

    private func clear() {
        FacesRemembered().clear()
        value = nil
    }
}
