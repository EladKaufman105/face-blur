// Android's `ModalBottomSheet` for short questions and lists (rename, delete, remembered choices): a sheet as tall as its
// content, with the app's direction, language, theme and font (a sheet does not take them from its presenter).
import SwiftUI

private struct SheetHeightKey: PreferenceKey {
    static var defaultValue: CGFloat = 0
    static func reduce(value: inout CGFloat, nextValue: () -> CGFloat) { value = max(value, nextValue()) }
}

struct OnitBottomSheet<Content: View>: View {
    let settings: AppSettings
    @ViewBuilder let content: () -> Content
    @State private var height: CGFloat = 320

    var body: some View {
        ScrollView {
            content()
                .padding(.horizontal, 20)
                .padding(.top, 26)
                .padding(.bottom, 16)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(GeometryReader { g in Color.clear.preference(key: SheetHeightKey.self, value: g.size.height) })
        }
        .onPreferenceChange(SheetHeightKey.self) { if $0 > 0 { height = $0 } }
        .foregroundColor(Pal.text)
        .presentationDetents([.height(height), .large])
        .presentationCornerRadius(20)
        .presentationBackground(Pal.surface)
        .environment(\.layoutDirection, settings.layoutDirection)
        .environment(\.locale, settings.language.locale)
        .preferredColorScheme(settings.theme.colorScheme)
        .font(.allo(16))
    }
}
