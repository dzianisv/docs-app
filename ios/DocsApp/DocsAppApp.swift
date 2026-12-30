import SwiftUI

@main
struct DocsAppApp: App {
    @StateObject private var store = LibraryStore()
    @Environment(\.scenePhase) private var scenePhase

    var body: some Scene {
        WindowGroup {
            ContentView()
                .environmentObject(store)
                .preferredColorScheme(.light)
                .onAppear {
                    ProcessingQueue.shared.attach(store: store)
                    #if DEBUG
                    let args = ProcessInfo.processInfo.arguments
                    if args.contains("-resetStore") {
                        SampleData.wipe(store: store)
                    }
                    if args.contains("-seedSample") {
                        SampleData.seed(store: store)
                    }
                    #endif
                    store.importSharedInbox()
                    // Resume anything that never got processed
                    // (e.g. the app was closed mid-queue).
                    for item in store.pendingItems where item.confidence == 0 && item.source != "sample" {
                        ProcessingQueue.shared.enqueue(item.relativePath)
                    }
                }
                .onChange(of: scenePhase) { phase in
                    if phase == .active { store.importSharedInbox() }
                }
        }
    }
}
