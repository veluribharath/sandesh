import SwiftUI
import UIKit

/// How to switch the filter on, and what it can and can't do on iPhone.
struct SetupView: View {
    private let iosVersion = ProcessInfo.processInfo.operatingSystemVersion.majorVersion

    var body: some View {
        NavigationStack {
            List {
                Section {
                    VStack(alignment: .leading, spacing: 8) {
                        Text("Sandesh sorts texts from banks, shops and other unknown senders into folders in the Messages app.")
                        Text("Everything happens on this iPhone. Sandesh never sends your messages anywhere.")
                            .foregroundStyle(.secondary)
                    }
                    .padding(.vertical, 4)
                }

                Section("Switch it on") {
                    ForEach(Array(steps.enumerated()), id: \.offset) { index, step in
                        StepRow(number: index + 1, text: step)
                    }
                    if iosVersion >= 26 {
                        Button {
                            open("messages://")
                        } label: {
                            Label("Open Messages", systemImage: "message")
                        }
                    } else {
                        Button {
                            open(UIApplication.openSettingsURLString)
                        } label: {
                            Label("Open Settings", systemImage: "gear")
                        }
                    }
                }

                Section("Get alerts for bank messages") {
                    Text("In Settings › Apps › Messages › Unknown Senders › Allow Notifications, turn on Transactions. Turn on Promotions too if you want alerts for offers.")
                }

                Section("Where messages go") {
                    FolderRow(symbol: "indianrupeesign.circle", title: "Transactions",
                              text: "Bank and UPI alerts, orders, bills, recharges. Split into Finance, Orders, Reminders and more.")
                    FolderRow(symbol: "tag", title: "Promotions",
                              text: "Offers, sales and coupons.")
                    FolderRow(symbol: "key", title: "Codes (OTPs)",
                              text: "Not sorted, so they show where iOS puts texts from unknown senders. iOS also shows the code above the keyboard so you can fill it in.")
                    FolderRow(symbol: "xmark.shield", title: "Junk",
                              text: "Scam texts: fake KYC, electricity-cut threats, prizes, loan apps.")
                    FolderRow(symbol: "person", title: "Everything else",
                              text: "Left to iOS, like texts from people.")
                }

                Section("What iPhone doesn't allow") {
                    Text("Apple only lets Sandesh sort texts from senders who aren't in your Contacts. It can't show your messages inside Sandesh, build a spending summary, or add a Copy button to notifications. The Android version of Sandesh can.")
                        .foregroundStyle(.secondary)
                }
            }
            .navigationTitle("Sandesh")
        }
    }

    private var steps: [String] {
        if iosVersion >= 26 {
            return [
                "Open the Messages app.",
                "Tap the Filters button at the top.",
                "Tap Manage Filtering, then Text Message Filter.",
                "Turn on Text Message Filter, then turn on Sandesh.",
            ]
        }
        let messages = iosVersion >= 18 ? "Settings › Apps › Messages" : "Settings › Messages"
        return [
            "Open \(messages).",
            "Turn on Filter Unknown Senders.",
            "Tap Unknown & Spam, then under SMS Filtering choose Sandesh.",
        ]
    }

    private func open(_ string: String) {
        if let url = URL(string: string) { UIApplication.shared.open(url) }
    }
}

private struct StepRow: View {
    let number: Int
    let text: String

    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: 12) {
            Text("\(number)")
                .font(.headline)
                .foregroundStyle(.white)
                .frame(width: 30, height: 30)
                .background(Circle().fill(Color.accentColor))
                .accessibilityHidden(true)
            Text(text)
        }
        .padding(.vertical, 2)
        .accessibilityElement(children: .combine)
        .accessibilityLabel("Step \(number). \(text)")
    }
}

private struct FolderRow: View {
    let symbol: String
    let title: String
    let text: String

    var body: some View {
        HStack(alignment: .top, spacing: 12) {
            Image(systemName: symbol)
                .font(.title3)
                .foregroundStyle(Color.accentColor)
                .frame(width: 30)
                .accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 2) {
                Text(title).font(.headline)
                Text(text).foregroundStyle(.secondary)
            }
        }
        .padding(.vertical, 2)
        .accessibilityElement(children: .combine)
    }
}
