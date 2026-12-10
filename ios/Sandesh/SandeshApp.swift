import SwiftUI
import SandeshKit

@main
struct SandeshApp: App {
    @StateObject private var model = SettingsModel()
    // Which tab opens first. Normally "setup"; screenshots pass `-startTab try` or `-startTab settings`.
    @State private var tab = UserDefaults.standard.string(forKey: "startTab") ?? "setup"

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

    func rule(for sender: String) -> SenderRule? { settings.rule(for: sender) }

    /// Sets or clears (nil) the rule for everything from `sender`.
    func setRule(_ rule: SenderRule?, for sender: String) {
        let key = SenderKey.of(sender)
        guard !key.isEmpty else { return }
        settings.rules[key] = rule
    }
}
