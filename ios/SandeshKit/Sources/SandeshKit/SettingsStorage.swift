import Foundation

/// Saves `FilterSettings` where both the app and the message filter can read them: the App
/// Group's shared UserDefaults. The filter only ever reads.
public struct SettingsStorage {
    /// Must match the App Group in both targets' entitlements (see ios/project.yml).
    public static let appGroup = "group.app.sandesh.ios"
    static let key = "filterSettings.v1"

    private let defaults: UserDefaults
    /// False when the App Group isn't available and settings fell back to the app's own defaults,
    /// which the filter can't read. The app warns about it in Settings.
    public let isShared: Bool

    /// The App Group's defaults. Falls back to the app's own defaults when the App Group isn't set
    /// up (e.g. a build signed without it), so the app still works; the filter then uses the
    /// built-in defaults, and `isShared` is false.
    public init() {
        if Self.appGroupAvailable, let group = UserDefaults(suiteName: Self.appGroup) {
            defaults = group
            isShared = true
        } else {
            defaults = .standard
            isShared = false
        }
    }

    /// For tests: these defaults, counted as shared.
    public init(defaults: UserDefaults) {
        self.defaults = defaults
        isShared = true
    }

    /// `UserDefaults(suiteName:)` succeeds even without the App Group entitlement, so on iPhone
    /// also check that the group's shared folder exists.
    private static var appGroupAvailable: Bool {
        #if os(iOS)
        return FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: appGroup) != nil
        #else
        return true
        #endif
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
