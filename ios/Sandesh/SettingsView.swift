import SwiftUI
import SandeshKit

struct SettingsView: View {
    @EnvironmentObject private var model: SettingsModel

    private var version: String {
        let info = Bundle.main.infoDictionary
        let short = info?["CFBundleShortVersionString"] as? String ?? "?"
        let build = info?["CFBundleVersion"] as? String ?? "?"
        return "\(short) (\(build))"
    }

    var body: some View {
        NavigationStack {
            Form {
                if !model.isShared {
                    Section {
                        Label {
                            Text("The filter can't see these settings, so it uses the defaults. Turn on the App Group \(SettingsStorage.appGroup) for both Sandesh targets in Xcode, then reinstall.")
                        } icon: {
                            Image(systemName: "exclamationmark.triangle.fill").foregroundStyle(.orange)
                        }
                    }
                }

                Section {
                    Toggle("Leave codes unsorted", isOn: $model.settings.leaveCodesUnsorted)
                    Toggle("Send scam texts to Junk", isOn: $model.settings.junkScams)
                    Toggle("Sort offers into Promotions", isOn: $model.settings.sortPromotions)
                } footer: {
                    Text("Unsorted codes show where iOS puts texts from unknown senders: the main list, or Unknown Senders if you screen them. Turn this off to put codes in Transactions instead. Changes apply to new messages.")
                }

                Section {
                    if model.settings.rules.isEmpty {
                        Text("None yet. In Try it, paste a message and choose where its sender should always go.")
                            .foregroundStyle(.secondary)
                    } else {
                        ForEach(sortedRules) { entry in
                            Picker(selection: ruleBinding(entry.id)) {
                                ForEach(SenderRule.allCases) { rule in
                                    Text(rule.title).tag(rule)
                                }
                            } label: {
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(SenderKey.label(entry.id))
                                    // Two headers can share a name ("HDFC Bank"), so show which one.
                                    if let caption = caption(for: entry) {
                                        Text(caption).font(.caption).foregroundStyle(.secondary)
                                    }
                                }
                            }
                            .pickerStyle(.menu)
                        }
                        .onDelete { offsets in
                            let keys = offsets.map { sortedRules[$0].id }
                            keys.forEach { model.settings.removeRule(key: $0) }
                        }
                    }
                } header: {
                    Text("Your sender choices")
                } footer: {
                    if !model.settings.rules.isEmpty { Text("Swipe left to remove one.") }
                }

                Section("Privacy") {
                    Label("Sorting happens on this iPhone", systemImage: "iphone")
                    Label("No internet: messages are never sent anywhere", systemImage: "wifi.slash")
                    Label("Nothing is saved: Sandesh only sees each text while sorting it", systemImage: "lock")
                }

                Section {
                    LabeledContent("Version", value: version)
                }
            }
            .navigationTitle("Settings")
        }
    }

    private func ruleBinding(_ key: String) -> Binding<SenderRule> {
        Binding(
            get: { model.settings.rules[key] ?? .personal },
            set: { model.settings.changeRule(key: key, to: $0) }
        )
    }

    /// The header when two senders share a name ("HDFCBK"), and whether codes follow the rule too.
    private func caption(for entry: RuleEntry) -> String? {
        var parts: [String] = []
        if let header = SenderKey.header(entry.id), header != SenderKey.label(entry.id) { parts.append(header) }
        if model.settings.notCodeSenders.contains(entry.id) { parts.append("Codes included") }
        return parts.isEmpty ? nil : parts.joined(separator: " · ")
    }

    private var sortedRules: [RuleEntry] {
        model.settings.rules
            .map { RuleEntry(id: $0.key, rule: $0.value) }
            .sorted { (SenderKey.label($0.id), $0.id) < (SenderKey.label($1.id), $1.id) }
    }
}

private struct RuleEntry: Identifiable {
    let id: String
    let rule: SenderRule
}
