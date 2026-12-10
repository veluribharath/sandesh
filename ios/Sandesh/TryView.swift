import SwiftUI
import SandeshKit

/// Paste a sender and a message to see which folder Sandesh would put it in, and why.
struct TryView: View {
    @EnvironmentObject private var model: SettingsModel
    @State private var sender = ""
    @State private var message = ""
    @FocusState private var focused: Bool

    private var decision: FilterDecision? {
        guard !sender.trimmingCharacters(in: .whitespaces).isEmpty || !message.isEmpty else { return nil }
        return MessageSorter.decide(sender: sender, body: message, settings: model.settings)
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    TextField("Sender, like AX-HDFCBK-S", text: $sender)
                        .textInputAutocapitalization(.characters)
                        .autocorrectionDisabled()
                        .focused($focused)
                    TextField("Message", text: $message, axis: .vertical)
                        .lineLimit(3...8)
                        .focused($focused)
                } header: {
                    Text("Message")
                } footer: {
                    Text("Copy a text from Messages and paste it here. Nothing you type leaves the phone.")
                }

                Section("Examples") {
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack {
                            ForEach(Sample.all) { sample in
                                Button(sample.title) {
                                    sender = sample.sender
                                    message = sample.body
                                    focused = false
                                }
                                .buttonStyle(.bordered)
                            }
                        }
                        .padding(.vertical, 4)
                    }
                }

                if let decision {
                    Section("Goes to") {
                        ResultRow(decision: decision)
                    }
                    if FilterSettings.canHaveRule(sender) {
                        Section {
                            Picker("Always put \(SenderKey.label(SenderKey.of(sender))) in", selection: ruleBinding) {
                                Text("Sandesh decides").tag(SenderRule?.none)
                                ForEach(SenderRule.allCases) { rule in
                                    Text(rule.title).tag(SenderRule?.some(rule))
                                }
                            }
                        } footer: {
                            Text(ruleFooter)
                        }
                    }
                    Section {
                        Button("Clear", role: .destructive) {
                            sender = ""
                            message = ""
                        }
                    }
                }
            }
            .navigationTitle("Try it")
            .onAppear {
                // Screenshots pass `-trySample Bank` to start with an example filled in (debug only).
                if sender.isEmpty, message.isEmpty,
                   let name = launchArgument("trySample"),
                   let sample = Sample.all.first(where: { $0.title == name }) {
                    sender = sample.sender
                    message = sample.body
                }
            }
            .toolbar {
                ToolbarItemGroup(placement: .keyboard) {
                    Spacer()
                    Button("Done") { focused = false }
                }
            }
        }
    }

    /// Whether the rules alone (no choice of yours) see this message as a code.
    private var looksLikeCode: Bool { Classifier.classify(sender, message) == .otp }

    private var ruleBinding: Binding<SenderRule?> {
        Binding(
            get: { model.rule(for: sender) },
            set: { model.settings.setRule($0, for: sender, wasCode: looksLikeCode) }
        )
    }

    private var ruleFooter: String {
        let key = SenderKey.of(sender)
        if model.rule(for: sender) == .junk { return "Everything from this sender goes to Junk." }
        if model.settings.notCodeSenders.contains(key) {
            return "You told Sandesh this sender's messages aren't codes, so your choice covers them too."
        }
        if looksLikeCode && model.rule(for: sender) == nil {
            return "This looks like a code. If it isn't, pick a folder and Sandesh will stop treating this sender's messages as codes."
        }
        return model.settings.leaveCodesUnsorted
            ? "Codes from this sender are still left unsorted, unless you pick Junk."
            : "Codes from this sender still go to Transactions, unless you pick Junk."
    }
}

private struct ResultRow: View {
    let decision: FilterDecision

    var body: some View {
        HStack(alignment: .top, spacing: 12) {
            Image(systemName: symbol)
                .font(.title2)
                .foregroundStyle(color)
                .frame(width: 34)
                .accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 4) {
                Text(decision.folder.title).font(.title3.weight(.semibold))
                Text(decision.reason).foregroundStyle(.secondary)
            }
        }
        .padding(.vertical, 4)
        .accessibilityElement(children: .combine)
    }

    private var symbol: String {
        switch decision.folder {
        case .unsorted: return "key"
        case .iosDefault: return "person"
        case .transactions: return "indianrupeesign.circle"
        case .promotions: return "tag"
        case .junk: return "xmark.shield"
        }
    }

    private var color: Color {
        switch decision.folder {
        case .junk: return .red
        case .promotions: return .orange
        default: return .accentColor
        }
    }
}

/// Made-up examples, one per folder. Names and numbers are fictional.
private struct Sample: Identifiable {
    let title: String
    let sender: String
    let body: String
    var id: String { title }

    static let all = [
        Sample(title: "Bank", sender: "AX-EXBANK-S", body: "Rs.499.00 debited from A/c XX1234 to VPA shop@upi on 05-12-26. UPI Ref 431298765012."),
        Sample(title: "Code", sender: "VM-EXBANK-T", body: "482913 is your OTP for login. Valid for 5 minutes. Do not share it with anyone."),
        Sample(title: "Delivery", sender: "BZ-EXSHOP-S", body: "Your order #4471 has been shipped and will be delivered tomorrow."),
        Sample(title: "Bill", sender: "AX-EXCARD-S", body: "Your credit card bill of Rs 5,400 is due on 12 Dec. Pay on time to avoid charges."),
        Sample(title: "Offer", sender: "VK-EXSHOP-P", body: "Big sale this weekend! Flat 50% off on everything. Shop now."),
        Sample(title: "Scam", sender: "+910000000000", body: "Dear customer, your bank account will be blocked today. Update your KYC now: http://kyc-update.xyz"),
        Sample(title: "Friend", sender: "+910000000001", body: "Reached home, call me when free"),
    ]
}
