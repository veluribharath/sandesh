import Foundation

/// Saves `FilterSettings` where both the app and the message filter can read them: the App
/// Group's shared UserDefaults. The filter only ever reads.
public struct SettingsStorage {
    /// Must match the App Group in both targets' entitlements (see ios/project.yml).
    public static let appGroup = "group.app.sandesh.ios"
    static let key = "filterSettings.v1"

    private let defaults: UserDefaults

    /// Falls back to the app's own defaults when the App Group isn't set up (e.g. unsigned builds),
    /// so the app still works; the filter then uses the built-in defaults.
    public init(defaults: UserDefaults? = UserDefaults(suiteName: SettingsStorage.appGroup)) {
        self.defaults = defaults ?? .standard
    }

    public func load() -> FilterSettings {
        guard let data = defaults.data(forKey: Self.key),
              let settings = try? JSONDecoder().decode(FilterSettings.self, from: data)
        else { return FilterSettings() }
        return settings
    }

    public func save(_ settings: FilterSettings) {
        if let data = try? JSONEncoder().encode(settings) { defaults.set(data, forKey: Self.key) }
    }
}
