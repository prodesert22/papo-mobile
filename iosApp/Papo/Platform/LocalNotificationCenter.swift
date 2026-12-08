import Foundation
import Shared
import UIKit
import UserNotifications

/// As notificações locais do app (`UNUserNotificationCenter`) para o `IosSystemNotifier` do Kotlin. O toque numa notificação
/// avisa a tela pela `Notification.Name.papoOpenConversation`, com a conta, a conversa e a mensagem.
final class LocalNotificationCenter: NSObject, LocalNotifications, UNUserNotificationCenterDelegate {
    private let center = UNUserNotificationCenter.current()
    private var status: UNAuthorizationStatus = .notDetermined

    override init() {
        super.init()
        center.delegate = self
        readStatus()
    }

    private func readStatus() {
        center.getNotificationSettings { [weak self] settings in
            self?.status = settings.authorizationStatus
        }
    }

    func isAuthorized() -> Bool {
        readStatus()
        return status == .authorized || status == .provisional || status == .ephemeral
    }

    func canRequest() -> Bool { status == .notDetermined }

    func request(completion: @escaping (KotlinBoolean) -> Void) {
        center.requestAuthorization(options: [.alert, .sound, .badge]) { [weak self] granted, _ in
            self?.readStatus()
            DispatchQueue.main.async { completion(KotlinBoolean(bool: granted)) }
        }
    }

    func openSettings() {
        DispatchQueue.main.async {
            let address = UIApplication.openNotificationSettingsURLString
            if let url = URL(string: address) { UIApplication.shared.open(url) }
        }
    }

    func post(
        threadId: String,
        title: String,
        subtitle: String?,
        body: String,
        accountId: String,
        conversationId: String,
        messageId: String,
        createdAt: String,
        sound: Bool
    ) {
        let content = UNMutableNotificationContent()
        content.title = title
        if let subtitle { content.subtitle = subtitle }
        content.body = body
        content.threadIdentifier = threadId
        content.sound = sound ? .default : nil
        content.userInfo = [
            "accountId": accountId,
            "conversationId": conversationId,
            "messageId": messageId,
            "createdAt": createdAt,
        ]
        // Um pedido por conversa: a mensagem nova substitui a anterior do mesmo fio, como a notificação agrupada do Android.
        center.add(UNNotificationRequest(identifier: threadId, content: content, trigger: nil))
    }

    func remove(prefix: String) {
        center.getDeliveredNotifications { [weak self] delivered in
            let ids = delivered.map(\.request.identifier).filter { $0 == prefix || $0.hasPrefix(prefix) }
            self?.center.removeDeliveredNotifications(withIdentifiers: ids)
        }
        center.removePendingNotificationRequests(withIdentifiers: [prefix])
    }

    // MARK: - UNUserNotificationCenterDelegate

    /// Com o app aberto a notificação também aparece: o despacho comum já não notifica a conversa que está na tela.
    func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        willPresent notification: UNNotification,
        withCompletionHandler completionHandler: @escaping (UNNotificationPresentationOptions) -> Void
    ) {
        completionHandler([.banner, .list, .sound])
    }

    func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        didReceive response: UNNotificationResponse,
        withCompletionHandler completionHandler: @escaping () -> Void
    ) {
        let info = response.notification.request.content.userInfo
        DispatchQueue.main.async {
            NotificationCenter.default.post(name: .papoOpenConversation, object: nil, userInfo: info)
            completionHandler()
        }
    }
}

extension Notification.Name {
    /// Abrir uma conversa pedida de fora da tela (o toque numa notificação).
    static let papoOpenConversation = Notification.Name("papo.openConversation")
}
