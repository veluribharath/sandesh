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
                Section {
                    Toggle("Leave codes unsorted", isOn: $model.settings.otpsInMainList)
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
                            HStack {
                                Text(SenderKey.label(entry.id))
                                Spacer()
                                Text(entry.rule.title).foregroundStyle(.secondary)
                            }
                            .accessibilityElement(children: .combine)
                        }
                        .onDelete { offsets in
                            let keys = offsets.map { sortedRules[$0].id }
                            keys.forEach { model.settings.rules[$0] = nil }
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

    private var sortedRules: [RuleEntry] {
        model.settings.rules
            .map { RuleEntry(id: $0.key, rule: $0.value) }
            .sorted { SenderKey.label($0.id) < SenderKey.label($1.id) }
    }
}

private struct RuleEntry: Identifiable {
    let id: String
    let rule: SenderRule
}
