import SwiftUI
import SandeshKit

@main
struct SandeshApp: App {
    @StateObject private var model = SettingsModel()
    // Which tab opens first. Normally "setup"; screenshots pass `-startTab try` or `-startTab settings`.
    @State private var tab = launchArgument("startTab") ?? "setup"

    var body: some Scene {
        WindowGroup {
            TabView(selection: $tab) {
                SetupView()
                    .tabItem { Label("Set up", systemImage: "checklist") }
                    .tag("setup")
                TryView()
                    .tabItem { Label("Try it", systemImage: "text.magnifyingglass") }
                    .tag("try")
                SettingsView()
                    .tabItem { Label("Settings", systemImage: "gearshape") }
                    .tag("settings")
            }
            .environmentObject(model)
        }
    }
}

/// The user's choices. Every change is saved straight away, where the filter reads it.
@MainActor
final class SettingsModel: ObservableObject {
    private let storage: SettingsStorage

    @Published var settings: FilterSettings {
        didSet { if settings != oldValue { storage.save(settings) } }
    }

    init(storage: SettingsStorage = SettingsStorage()) {
        self.storage = storage
        settings = storage.load()
    }

    /// False when the App Group isn't set up: choices then stay in the app and the filter can't see them.
    var isShared: Bool { storage.isShared }

    func rule(for sender: String) -> SenderRule? { settings.rule(for: sender) }
}

/// A `-name value` launch argument, used only by screenshot runs of debug builds.
func launchArgument(_ name: String) -> String? {
    #if DEBUG
    let args = ProcessInfo.processInfo.arguments
    if let i = args.firstIndex(of: "-\(name)"), i + 1 < args.count { return args[i + 1] }
    #endif
    return nil
}
