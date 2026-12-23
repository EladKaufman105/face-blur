// How the batch shows up on the home screen: the entry button (hidden while a batch runs; the banner and the folders of
// results are the home screen's own, UI/HomeView.swift), and the screens (setup, queue and review) that open over the home screen.
import SwiftUI

/// "Several videos": under "Choose a video". Hidden while a batch runs (the banner is shown instead): a second batch is refused.
struct BatchEntryButton: View {
    let title: String
    @ObservedObject private var runner = BatchRunner.shared

    var body: some View {
        if !runner.isBusy {
            Button {
                runner.screen = .setup
            } label: {
                Label(title, systemImage: "square.stack")
                    .font(.allo(14, .semibold))
                    .foregroundColor(Pal.muted)
                    .frame(minHeight: 44)
                    .padding(.horizontal, 12)
            }
            .accessibilityIdentifier("home-batch")
        }
    }
}

/// Attaches the batch's screens to the home screen and gives the runner the app's store and status strip.
struct BatchHost: ViewModifier {
    let open: (ProjectRoute) -> Void
    @EnvironmentObject private var store: ProjectStore
    @EnvironmentObject private var tasks: TaskCenter
    @ObservedObject private var runner = BatchRunner.shared

    func body(content: Content) -> some View {
        content
            .onAppear { runner.attach(store: store, tasks: tasks) }
            .fullScreenCover(item: $runner.screen) { screen in
                Group {
                    switch screen {
                    case .setup:
                        BatchSetupView()
                    case .queue(let id):
                        BatchQueueView(batchID: id, onCheck: { pid in
                            runner.screen = nil
                            open(ProjectRoute(id: pid))
                        })
                    }
                }
                // The batch's screens cover the root's translation host: they have their own.
                .background(SubsTranslateHostSlot())
            }
    }
}

extension View {
    func batchHost(open: @escaping (ProjectRoute) -> Void) -> some View {
        modifier(BatchHost(open: open))
    }
}
