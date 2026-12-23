// The one dialog and confirmation, as Android's AlertDialog: the app's card, font and buttons, laid out in the
// language's direction with the buttons at the end of the row, the dismiss one before the confirming one. It is
// presented over whatever is on top (also over a sheet), in place of the system `.alert`.
import SwiftUI
import UIKit

struct OnitDialogButton {
    enum Role { case normal, cancel, destructive }
    var title: String
    var role: Role = .normal
    var action: () -> Void = {}
}

struct OnitDialogField {
    var placeholder: String
    var text: Binding<String>
}

extension View {
    func onitDialog(_ title: String, isPresented: Binding<Bool>, message: String? = nil,
                    field: OnitDialogField? = nil, buttons: [OnitDialogButton]) -> some View {
        // The dismiss button first: the row reads dismiss, then confirm (Android's order).
        let ordered = buttons.filter { $0.role == .cancel } + buttons.filter { $0.role != .cancel }
        return background(
            OnitDialogPresenter(isPresented: isPresented, shown: isPresented.wrappedValue, title: title, message: message, field: field, buttons: ordered)
                .frame(width: 0, height: 0)
                .accessibilityHidden(true)
        )
    }
}

private struct OnitDialogPresenter: UIViewRepresentable {
    @Binding var isPresented: Bool
    /// The value, read where the modifier is built, so a change of it updates this view.
    let shown: Bool
    let title: String
    let message: String?
    let field: OnitDialogField?
    let buttons: [OnitDialogButton]

    func makeCoordinator() -> Coordinator { Coordinator() }

    func makeUIView(context: Context) -> UIView {
        let v = UIView()
        v.isUserInteractionEnabled = false
        return v
    }

    func updateUIView(_ view: UIView, context: Context) {
        let c = context.coordinator
        c.parent = self
        c.anchor = view
        c.direction = context.environment.layoutDirection
        c.locale = context.environment.locale
        c.style = context.environment.colorScheme == .dark ? .dark : .light
        c.refresh()
    }

    static func dismantleUIView(_ view: UIView, coordinator: Coordinator) {
        coordinator.drop()
    }

    final class Coordinator {
        var parent: OnitDialogPresenter?
        weak var anchor: UIView?
        var direction: LayoutDirection = .leftToRight
        var locale = Locale.current
        var style: UIUserInterfaceStyle = .dark
        private var host: UIHostingController<AnyView>?
        private var closing = false
        private var waiting = false

        func refresh() {
            guard let p = parent else { return }
            if closing { return }
            if p.isPresented {
                if let h = host {
                    h.rootView = root()
                } else if !waiting {
                    waiting = true
                    present(tries: 50)
                }
            } else {
                drop()
            }
        }

        func drop() {
            guard let h = host, !closing else { return }
            host = nil
            h.dismiss(animated: true)
        }

        /// Waits for the screen to be able to present (a menu or a sheet may still be closing).
        private func present(tries: Int) {
            DispatchQueue.main.asyncAfter(deadline: .now() + (tries == 50 ? 0 : 0.1)) { [weak self] in
                guard let self = self, let p = self.parent else { return }
                guard p.isPresented, self.host == nil else { self.waiting = false; return }
                // A full screen cover takes the views under it out of the window: the key window then.
                let window = self.anchor?.window ?? UIApplication.shared.connectedScenes
                    .compactMap { ($0 as? UIWindowScene)?.keyWindow }.first
                var top = window?.rootViewController
                while let next = top?.presentedViewController, !next.isBeingDismissed { top = next }
                guard let from = top, from.presentedViewController == nil, !from.isBeingDismissed else {
                    if tries > 0 { self.present(tries: tries - 1) } else { self.waiting = false }
                    return
                }
                let h = UIHostingController(rootView: self.root())
                h.view.backgroundColor = .clear
                h.view.accessibilityViewIsModal = true
                h.modalPresentationStyle = .overFullScreen
                h.modalTransitionStyle = .crossDissolve
                h.overrideUserInterfaceStyle = self.style
                self.host = h
                self.waiting = false
                from.present(h, animated: true)
            }
        }

        private func root() -> AnyView {
            guard let p = parent else { return AnyView(EmptyView()) }
            return AnyView(
                OnitDialogView(title: p.title, message: p.message, field: p.field, buttons: p.buttons) { [weak self] i in
                    self?.tap(i)
                }
                .environment(\.layoutDirection, direction)
                .environment(\.locale, locale)
            )
        }

        private func tap(_ index: Int) {
            guard !closing, let h = host else { return }
            closing = true
            // The dialog is gone before the action runs: an action may present a sheet of its own.
            h.dismiss(animated: true) { [weak self] in
                guard let self = self else { return }
                self.host = nil
                if let p = self.parent, index < p.buttons.count {
                    p.buttons[index].action()
                    p.isPresented = false
                }
                self.closing = false
            }
        }
    }
}

private struct OnitDialogView: View {
    let title: String
    let message: String?
    let field: OnitDialogField?
    let buttons: [OnitDialogButton]
    let tap: (Int) -> Void

    @State var draft = ""
    @FocusState var typing: Bool

    var body: some View {
        ZStack {
            Color.black.opacity(0.55).ignoresSafeArea()
            VStack(alignment: .leading, spacing: 16) {
                Text(title)
                    .font(.allo(message == nil ? 18 : 22, .bold, relativeTo: .title3))
                    .fixedSize(horizontal: false, vertical: true)
                    .accessibilityAddTraits(.isHeader)
                if let m = message, !m.isEmpty {
                    ViewThatFits(in: .vertical) {
                        messageText(m)
                        ScrollView { messageText(m) }
                    }
                }
                if let f = field {
                    TextField(f.placeholder, text: $draft)
                        .focused($typing)
                        .onitField(focused: typing)
                        .onAppear { draft = f.text.wrappedValue }
                        .onChange(of: draft) { _, new in f.text.wrappedValue = new }
                }
                ViewThatFits(in: .horizontal) {
                    HStack(spacing: 4) {
                        Spacer(minLength: 0)
                        ForEach(buttons.indices, id: \.self) { i in button(i) }
                    }
                    // No room in one row: the confirming button on top, as Android.
                    VStack(alignment: .trailing, spacing: 4) {
                        ForEach(buttons.indices.reversed(), id: \.self) { i in button(i) }
                    }
                    .frame(maxWidth: .infinity, alignment: .trailing)
                }
            }
            .padding(24)
            .frame(maxWidth: 360, alignment: .leading)
            .background(Pal.surface2, in: RoundedRectangle(cornerRadius: 20, style: .continuous))
            .padding(24)
        }
        .foregroundColor(Pal.text)
    }

    private func messageText(_ m: String) -> some View {
        Text(m)
            .font(.allo(14))
            .foregroundColor(Pal.muted)
            .frame(maxWidth: .infinity, alignment: .leading)
            .fixedSize(horizontal: false, vertical: true)
    }

    private func button(_ i: Int) -> some View {
        Button { tap(i) } label: {
            Text(buttons[i].title).lineLimit(1).fixedSize()
        }
        .buttonStyle(OnitTextButtonStyle(color: buttons[i].role == .destructive ? Pal.danger : Pal.primary))
    }
}
