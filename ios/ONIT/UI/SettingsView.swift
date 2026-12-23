import SwiftUI

struct SettingsView: View {
    @EnvironmentObject private var settings: AppSettings
    @Environment(\.dismiss) private var dismiss

    @State private var showLicences = false
    @State private var showTemplates = false

    private var versionText: String {
        let v = Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? ""
        return v
    }

    private func themeName(_ t: AppTheme) -> String {
        switch t {
        case .dark: return settings.t(.themeDark)
        case .light: return settings.t(.themeLight)
        case .system: return settings.t(.themeSystem)
        }
    }

    var body: some View {
        content
            .accessibilityElement(children: .contain)
            .accessibilityIdentifier("settings-root")
    }

    private var content: some View {
        VStack(spacing: 0) {
            HStack {
                Text(L.s("הגדרות"))
                    .font(.allo(20, .semibold, relativeTo: .title3))
                Spacer()
                Button {
                    dismiss()
                } label: {
                    Image(systemName: "xmark.circle.fill")
                        .font(.system(size: 26))
                        .foregroundColor(Pal.muted)
                }
                .accessibilityLabel(settings.t(.close))
            }
            .padding(.horizontal, 20)
            .padding(.top, 18)
            .padding(.bottom, 8)

            ScrollView {
                VStack(alignment: .leading, spacing: 24) {
                    section(L.s("כללי")) {
                        VStack(alignment: .leading, spacing: 8) {
                            Text(settings.t(.language)).font(.allo(15, .semibold))
                            Picker(settings.t(.language), selection: $settings.language) {
                                Text("עברית").tag(AppLanguage.he)
                                Text("English").tag(AppLanguage.en)
                            }
                            .pickerStyle(.segmented)
                            .accessibilityIdentifier("settings-language")
                        }
                        VStack(alignment: .leading, spacing: 8) {
                            Text(settings.t(.appearance)).font(.allo(15, .semibold))
                            Picker(settings.t(.appearance), selection: $settings.theme) {
                                ForEach(AppTheme.allCases) { t in
                                    Text(themeName(t)).tag(t)
                                }
                            }
                            .pickerStyle(.segmented)
                            .accessibilityIdentifier("settings-theme")
                        }
                    }

                    section(L.s("תבניות")) {
                        Button {
                            showTemplates = true
                        } label: {
                            HStack {
                                Text(L.s("מראה, יעד ועיבוד לסרטונים: שינוי שם, שכפול, עריכה ומחיקה"))
                                    .font(.allo(15))
                                    .multilineTextAlignment(.leading)
                                Spacer()
                                Image(systemName: "chevron.forward")
                                    .font(.system(size: 13, weight: .semibold))
                                    .foregroundColor(Pal.muted)
                            }
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                        .accessibilityIdentifier("settings-templates")
                        FacesRememberedSettings()
                    }

                    section(L.s("נתונים ופרטיות")) {
                        Label(settings.t(.onDeviceOnly), systemImage: "lock.fill")
                            .font(.allo(14))
                        Text(settings.t(.videoNeverLeaves))
                            .font(.allo(14))
                            .foregroundColor(Pal.muted)
                    }

                    SubsModelsSettings()   // Features/Subs: Settings > Models

                    section(L.s("אודות ONIT")) {
                        HStack(spacing: 12) {
                            OnitLogo(size: 40)
                            VStack(alignment: .leading, spacing: 2) {
                                Text(settings.t(.appName)).font(.allo(16, .semibold))
                                if !versionText.isEmpty {
                                    Text(settings.t(.versionLine, versionText))
                                        .font(.allo(12))
                                        .foregroundColor(Pal.muted)
                                }
                            }
                        }
                        Button {
                            showLicences = true
                        } label: {
                            HStack {
                                Text(L.s("רישיונות קוד פתוח")).font(.allo(16, .semibold))
                                Spacer()
                                Image(systemName: "chevron.forward")
                                    .font(.system(size: 13, weight: .semibold))
                                    .foregroundColor(Pal.muted)
                            }
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                        .accessibilityIdentifier("settings-licences")
                    }
                }
                .padding(20)
            }
        }
        .foregroundColor(Pal.text)
        .background(Pal.bg.ignoresSafeArea())
        .sheet(isPresented: $showTemplates) {
            TemplateManagerView()
                .environmentObject(settings)
                .environment(\.layoutDirection, settings.layoutDirection)
                .environment(\.locale, settings.language.locale)
                .preferredColorScheme(settings.theme.colorScheme)
                .font(.allo(16))
        }
        .sheet(isPresented: $showLicences) {
            LicencesView().environmentObject(settings)
        }
    }

    /// A flat section: its heading, then its rows in one card (as the web's settings page).
    private func section<Content: View>(_ title: String, @ViewBuilder _ content: () -> Content) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(title)
                .font(.allo(13, .semibold))
                .foregroundColor(Pal.muted)
                .padding(.horizontal, 4)
            VStack(alignment: .leading, spacing: 16) {
                content()
            }
            .padding(16)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(Pal.surface, in: RoundedRectangle(cornerRadius: 18, style: .continuous))
        }
    }
}
