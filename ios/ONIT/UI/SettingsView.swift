import SwiftUI

private struct LicenceEntry: Identifiable {
    let id: String
    let name: String
    let licence: String
    let holder: String
}

struct SettingsView: View {
    @EnvironmentObject private var settings: AppSettings
    @Environment(\.dismiss) private var dismiss

    private let models: [LicenceEntry] = [
        LicenceEntry(id: "retinaface", name: "RetinaFace (MobileNetV2)", licence: "MIT",
                     holder: "Copyright (c) 2024 Yakhyokhuja Valikhujaev · github.com/yakhyo/retinaface-pytorch"),
        LicenceEntry(id: "yunet", name: "YuNet (OpenCV Zoo)", licence: "MIT",
                     holder: "Copyright (c) 2020 Shiqi Yu · github.com/opencv/opencv_zoo")
    ]
    private let libraries: [LicenceEntry] = [
        LicenceEntry(id: "coreml", name: "Core ML (Apple)", licence: "Apple",
                     holder: "The face models run with Apple's Core ML, part of iOS")
    ]
    private let fonts: [LicenceEntry] = [
        LicenceEntry(id: "allo", name: "Allo Hebrew", licence: "OFL-1.1",
                     holder: "Copyright 2026 Josh Puckett (joshpuckett.me). Portions Copyright (c) 2016 The Inter Project Authors (github.com/rsms/inter)")
    ]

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
                        DisclosureGroup {
                            VStack(alignment: .leading, spacing: 14) {
                                Text(settings.t(.licencesIntro))
                                    .font(.allo(13))
                                    .foregroundColor(Pal.muted)
                                licenceGroup(settings.t(.licModels), models)
                                licenceGroup(settings.t(.licLibraries), libraries)
                                licenceGroup(settings.t(.licFonts), fonts)
                            }
                            .padding(.top, 8)
                        } label: {
                            Text(settings.t(.licencesTitle)).font(.allo(16, .semibold))
                        }
                        .tint(Pal.muted)
                        .accessibilityIdentifier("settings-licences")
                    }
                }
                .padding(20)
            }
        }
        .foregroundColor(Pal.text)
        .background(Pal.bg.ignoresSafeArea())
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

    private func licenceGroup(_ title: String, _ items: [LicenceEntry]) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(title)
                .font(.allo(12, .medium))
                .foregroundColor(Pal.muted)
            ForEach(items) { e in
                VStack(alignment: .leading, spacing: 2) {
                    HStack {
                        Text(e.name).font(.allo(14, .medium))
                        Spacer()
                        Text(e.licence)
                            .font(.allo(12))
                            .foregroundColor(Pal.muted)
                            .environment(\.layoutDirection, .leftToRight)
                    }
                    Text(e.holder)
                        .font(.allo(11))
                        .foregroundColor(Pal.muted)
                        .environment(\.layoutDirection, .leftToRight)
                        .frame(maxWidth: .infinity, alignment: .leading)
                }
                .padding(.vertical, 4)
            }
        }
    }
}
