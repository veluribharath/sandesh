import IdentityLookup
import SandeshKit

/// Apple Messages asks this extension about each SMS from a sender who isn't in Contacts.
///
/// Privacy: the answer is worked out here, on the phone, with Sandesh's own rules. The extension
/// never defers to a server (Info.plist names no server URL), and
/// it keeps no copy of the message. iOS doesn't let a filter extension write files or open
/// network connections anyway.
final class MessageFilterExtension: ILMessageFilterExtension {}

extension MessageFilterExtension: ILMessageFilterQueryHandling, ILMessageFilterCapabilitiesQueryHandling {
    func handle(
        _ capabilitiesQueryRequest: ILMessageFilterCapabilitiesQueryRequest,
        context: ILMessageFilterExtensionContext,
        completion: @escaping (ILMessageFilterCapabilitiesQueryResponse) -> Void
    ) {
        // The sub-folders Messages shows under Transactions and Promotions.
        let response = ILMessageFilterCapabilitiesQueryResponse()
        response.transactionalSubActions = TransactionKind.allCases.map(\.subAction)
        response.promotionalSubActions = PromotionKind.allCases.map(\.subAction)
        completion(response)
    }

    func handle(
        _ queryRequest: ILMessageFilterQueryRequest,
        context: ILMessageFilterExtensionContext,
        completion: @escaping (ILMessageFilterQueryResponse) -> Void
    ) {
        let decision = MessageSorter.decide(
            sender: queryRequest.sender,
            body: queryRequest.messageBody,
            settings: SettingsStorage().load()
        )
        let response = ILMessageFilterQueryResponse()
        response.action = decision.folder.action
        response.subAction = decision.folder.subAction
        completion(response)
    }
}

extension MessageFolder {
    var action: ILMessageFilterAction {
        switch self {
        case .unsorted: return .allow
        case .iosDefault: return .none
        case .transactions: return .transaction
        case .promotions: return .promotion
        case .junk: return .junk
        }
    }

    var subAction: ILMessageFilterSubAction {
        switch self {
        case let .transactions(kind): return kind.subAction
        case let .promotions(kind): return kind.subAction
        case .unsorted, .iosDefault, .junk: return .none
        }
    }
}

extension TransactionKind {
    var subAction: ILMessageFilterSubAction {
        switch self {
        case .others: return .transactionalOthers
        case .finance: return .transactionalFinance
        case .orders: return .transactionalOrders
        case .reminders: return .transactionalReminders
        case .health: return .transactionalHealth
        case .weather: return .transactionalWeather
        case .carrier: return .transactionalCarrier
        case .rewards: return .transactionalRewards
        case .publicServices: return .transactionalPublicServices
        }
    }
}

extension PromotionKind {
    var subAction: ILMessageFilterSubAction {
        switch self {
        case .others: return .promotionalOthers
        case .offers: return .promotionalOffers
        case .coupons: return .promotionalCoupons
        }
    }
}
