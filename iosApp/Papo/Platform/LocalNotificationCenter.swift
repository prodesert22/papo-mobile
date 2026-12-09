import Foundation
import Shared
import UIKit
import UserNotifications

/// As notificações locais do app (`UNUserNotificationCenter`) para o `IosSystemNotifier` do Kotlin. O toque numa notificação
/// vai para a fila de pedidos do grafo (`notificationOpens`), que a tela principal atende quando o app está destravado; os
/// botões "Responder" e "Marcar como lido" chegam ao mesmo despachante que o Android usa, pela `IosNotificationBridge`.
///
/// O que o iOS deixa fazer: o app não recebe push e fica suspenso em segundo plano, então só se notifica o que a sessão aberta
/// recebe e os botões só agem enquanto o sistema deixa o processo rodar. Com o bloqueio do app ligado os botões trazem o app para
/// a frente (categorias `.unlock`) e a ação espera a sessão abrir, como a activity de ações do Android com o app bloqueado.
final class LocalNotificationCenter: NSObject, LocalNotifications, UNUserNotificationCenterDelegate {
    /// A instância do app, para a raiz ligá-la ao grafo (`attach`); ela nasce antes do grafo, que a recebe pronta.
    static weak var current: LocalNotificationCenter?

    private let center = UNUserNotificationCenter.current()
    private var status: UNAuthorizationStatus = .notDetermined
    private weak var graph: AppGraph?
    private var lockEnabled = false
    private var lockSubscription: FlowSubscription?
    /// O que espera o grafo existir (um toque que abriu o app a frio chega antes de a raiz ligá-lo).
    private var waiting: [(AppGraph) -> Void] = []
    /// A última notificação de cada fio, só na memória, para repô-la se uma ação não agiu.
    private var lastContent: [String: UNNotificationContent] = [:]

    private enum Category {
        static let reply = "papo.message"
        static let read = "papo.message.read"
        static let replyUnlock = "papo.message.unlock"
        static let readUnlock = "papo.message.read.unlock"
        static let unlockSuffix = ".unlock"
    }

    private enum Action {
        static let markRead = "papo.action.markRead"
        static let reply = "papo.action.reply"
    }

    override init() {
        super.init()
        center.delegate = self
        registerCategories()
        readStatus()
        LocalNotificationCenter.current = self
    }

    private func readStatus() {
        center.getNotificationSettings { [weak self] settings in
            self?.status = settings.authorizationStatus
        }
    }

    /// Liga o centro ao grafo: a escolha de conteúdo e o bloqueio, os pedidos e as ações, e o selo do ícone. Uma vez só, na thread
    /// principal; o que chegou antes (um toque que abriu o app) roda agora.
    func attach(graph: AppGraph) {
        guard self.graph == nil else { return }
        self.graph = graph
        lockEnabled = Kt.bool(graph.lock.lockEnabled.value)
        lockSubscription = Flows.shared.watch(flow: graph.lock.lockEnabled) { [weak self] value in
            guard let self else { return }
            let enabled = Kt.bool(value)
            let turnedOn = enabled && !self.lockEnabled
            self.lockEnabled = enabled
            // Notificações de antes de o bloqueio ligar passam a trazer o app para a frente.
            if turnedOn { self.moveActionsToUnlock() }
        }
        IosNotificationBridge.shared.attach(graph: graph) { [weak self] count in
            self?.center.setBadgeCount(count.intValue)
        }
        let pending = waiting
        waiting = []
        for work in pending { work(graph) }
    }

    private func withGraph(_ work: @escaping (AppGraph) -> Void) {
        if let graph { work(graph) } else { waiting.append(work) }
    }

    // MARK: - LocalNotifications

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
        approximate: Bool,
        sound: Bool,
        canReply: Bool,
        hideContent: Bool
    ) {
        // Na thread principal: o estado do aparelho (bloqueado ou não) e a ordem com `remove` dependem dela.
        DispatchQueue.main.async { [weak self] in
            guard let self else { return }
            let content = self.compose(
                title: title,
                subtitle: subtitle,
                body: body,
                userInfo: [
                    "accountId": accountId,
                    "conversationId": conversationId,
                    "messageId": messageId,
                    "createdAt": createdAt,
                    "approximate": approximate,
                ],
                threadId: threadId,
                sound: sound,
                canReply: canReply,
                hideContent: hideContent
            )
            self.lastContent[threadId] = content
            // Um pedido por conversa: a mensagem nova substitui a anterior do mesmo fio, como a notificação agrupada do Android.
            self.center.add(UNNotificationRequest(identifier: threadId, content: content, trigger: nil))
        }
    }

    /// Monta a notificação com o que "Conteúdo nas notificações" permite: tudo, o aviso genérico só com o aparelho bloqueado, ou o
    /// aviso genérico sempre. A conta também pode esconder a prévia ([hideContent]), e então vale "sempre".
    private func compose(
        title: String,
        subtitle: String?,
        body: String,
        userInfo: [String: Any],
        threadId: String,
        sound: Bool,
        canReply: Bool,
        hideContent: Bool
    ) -> UNNotificationContent {
        let choice = NotificationContentChoice.current(graph: graph)
        let always = hideContent || choice == .hideAlways
        // O iOS não deixa esconder só na tela de bloqueio depois de a notificação entrar: com o aparelho bloqueado agora, o aviso já
        // sai genérico; com ele aberto, a categoria traz o texto no lugar para quando a prévia do sistema estiver desligada.
        let generic = always || (choice == .hideOnLockScreen && !UIApplication.shared.isProtectedDataAvailable)
        let content = UNMutableNotificationContent()
        if generic {
            content.title = L("app_name")
            content.body = L("notif_hidden_text")
        } else {
            content.title = title
            if let subtitle { content.subtitle = subtitle }
            content.body = body
        }
        content.threadIdentifier = threadId
        content.userInfo = userInfo
        content.sound = sound ? .default : nil
        // Uma troca que só atualiza (ou a conta sem som) entra na lista sem acender a tela.
        if !sound { content.interruptionLevel = .passive }
        // "Responder" só com permissão certa de enviar e com o conteúdo à mostra (`offersReply` do Android).
        let reply = canReply && !always
        if lockEnabled {
            content.categoryIdentifier = reply ? Category.replyUnlock : Category.readUnlock
        } else {
            content.categoryIdentifier = reply ? Category.reply : Category.read
        }
        return content
    }

    func remove(prefix: String) {
        DispatchQueue.main.async { [weak self] in
            guard let self else { return }
            let stale = self.lastContent.keys.filter { $0 == prefix || $0.hasPrefix(prefix) }
            for key in stale { self.lastContent[key] = nil }
            self.center.getDeliveredNotifications { [weak self] delivered in
                let ids = delivered.map(\.request.identifier).filter { $0 == prefix || $0.hasPrefix(prefix) }
                self?.center.removeDeliveredNotifications(withIdentifiers: ids)
            }
            self.center.removePendingNotificationRequests(withIdentifiers: [prefix])
        }
    }

    func restore(threadId: String) {
        DispatchQueue.main.async { [weak self] in
            guard let self, let last = self.lastContent[threadId], let copy = last.mutableCopy() as? UNMutableNotificationContent else { return }
            copy.sound = nil
            copy.interruptionLevel = .passive
            self.center.add(UNNotificationRequest(identifier: threadId, content: copy, trigger: nil))
        }
    }

    func moveActionsToUnlock() {
        DispatchQueue.main.async { [weak self] in
            guard let self else { return }
            self.center.getDeliveredNotifications { [weak self] delivered in
                for note in delivered {
                    let content = note.request.content
                    let target: String
                    switch content.categoryIdentifier {
                    case Category.reply: target = Category.replyUnlock
                    case Category.read: target = Category.readUnlock
                    default: continue
                    }
                    guard let copy = content.mutableCopy() as? UNMutableNotificationContent else { continue }
                    copy.categoryIdentifier = target
                    copy.sound = nil
                    copy.interruptionLevel = .passive
                    self?.center.add(UNNotificationRequest(identifier: note.request.identifier, content: copy, trigger: nil))
                }
            }
        }
    }

    // MARK: - Categorias

    /// As quatro formas da notificação de uma conversa: com ou sem "Responder", e com os botões agindo sozinhos ou trazendo o app
    /// para a frente (`.foreground`, com o bloqueio do app ligado). Todas pedem o aparelho desbloqueado (`.authenticationRequired`).
    private func registerCategories() {
        func buttons(foreground: Bool, reply: Bool) -> [UNNotificationAction] {
            var options: UNNotificationActionOptions = [.authenticationRequired]
            if foreground { options.insert(.foreground) }
            let read = UNNotificationAction(identifier: Action.markRead, title: L("notif_action_mark_read"), options: options)
            guard reply else { return [read] }
            let answer = UNTextInputNotificationAction(
                identifier: Action.reply,
                title: L("notif_action_reply"),
                options: options,
                textInputButtonTitle: L("notif_action_reply"),
                textInputPlaceholder: ""
            )
            return [answer, read]
        }
        func category(_ identifier: String, foreground: Bool, reply: Bool) -> UNNotificationCategory {
            UNNotificationCategory(
                identifier: identifier,
                actions: buttons(foreground: foreground, reply: reply),
                intentIdentifiers: [],
                hiddenPreviewsBodyPlaceholder: L("notif_hidden_text"),
                options: []
            )
        }
        center.setNotificationCategories([
            category(Category.reply, foreground: false, reply: true),
            category(Category.read, foreground: false, reply: false),
            category(Category.replyUnlock, foreground: true, reply: true),
            category(Category.readUnlock, foreground: true, reply: false),
        ])
    }

    // MARK: - UNUserNotificationCenterDelegate

    /// Com o app aberto a notificação também aparece: o despacho comum já não notifica a conversa que está na tela. A que só
    /// atualiza a lista (`.passive`) não ganha faixa.
    func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        willPresent notification: UNNotification,
        withCompletionHandler completionHandler: @escaping (UNNotificationPresentationOptions) -> Void
    ) {
        if notification.request.content.interruptionLevel == .passive {
            completionHandler([.list])
        } else {
            completionHandler([.banner, .list, .sound])
        }
    }

    func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        didReceive response: UNNotificationResponse,
        withCompletionHandler completionHandler: @escaping () -> Void
    ) {
        let content = response.notification.request.content
        let info = content.userInfo
        let identifier = response.actionIdentifier
        let foreground = content.categoryIdentifier.hasSuffix(Category.unlockSuffix)
        let text = (response as? UNTextInputNotificationResponse)?.userText
        DispatchQueue.main.async { [weak self] in
            guard let self else {
                completionHandler()
                return
            }
            self.handle(identifier: identifier, info: info, text: text, foreground: foreground, completion: completionHandler)
        }
    }

    private func handle(identifier: String, info: [AnyHashable: Any], text: String?, foreground: Bool, completion: @escaping () -> Void) {
        let accountId = info["accountId"] as? String
        let conversationId = info["conversationId"] as? String
        let messageId = info["messageId"] as? String
        let createdAt = info["createdAt"] as? String
        let approximate = (info["approximate"] as? Bool) ?? false
        switch identifier {
        case Action.markRead:
            withGraph { graph in
                if foreground {
                    _ = IosNotificationBridge.shared.holdMarkRead(
                        graph: graph, accountId: accountId, conversationId: conversationId,
                        messageId: messageId, createdAt: createdAt, approximate: approximate
                    )
                    completion()
                } else {
                    self.inBackground { finish in
                        IosNotificationBridge.shared.markRead(
                            graph: graph, accountId: accountId, conversationId: conversationId,
                            messageId: messageId, createdAt: createdAt, approximate: approximate
                        ) { _ in
                            finish()
                            completion()
                        }
                    }
                }
            }
        case Action.reply:
            withGraph { graph in
                if foreground {
                    _ = IosNotificationBridge.shared.holdReply(graph: graph, accountId: accountId, conversationId: conversationId, text: text)
                    completion()
                } else {
                    self.inBackground { finish in
                        IosNotificationBridge.shared.reply(graph: graph, accountId: accountId, conversationId: conversationId, text: text) { _ in
                            finish()
                            completion()
                        }
                    }
                }
            }
        case UNNotificationDefaultActionIdentifier:
            // O toque na própria notificação: a conversa abre quando o app estiver destravado (a fila é do grafo).
            withGraph { graph in
                _ = IosNotificationBridge.shared.open(
                    graph: graph, accountId: accountId, conversationId: conversationId,
                    messageId: messageId, createdAt: createdAt, approximate: approximate
                )
                completion()
            }
        default:
            completion()
        }
    }

    /// Segura o processo enquanto a ação roda: o iOS o suspenderia assim que o botão fosse atendido.
    private func inBackground(_ work: (_ finish: @escaping () -> Void) -> Void) {
        var task = UIBackgroundTaskIdentifier.invalid
        let finish: () -> Void = {
            if task != .invalid {
                UIApplication.shared.endBackgroundTask(task)
                task = .invalid
            }
        }
        task = UIApplication.shared.beginBackgroundTask(withName: "papo.notification.action", expirationHandler: finish)
        work(finish)
    }
}

/// A escolha de "Conteúdo nas notificações" (o `NotificationContent` do Kotlin) como a lê quem monta a notificação. Sem o grafo ainda
/// não se sabe, e o aviso sai genérico.
enum NotificationContentChoice {
    case show, hideOnLockScreen, hideAlways

    static func current(graph: AppGraph?) -> NotificationContentChoice {
        guard let graph, let value = graph.notificationPrivacy.content.value as? NotificationContent else { return .hideAlways }
        if value == NotificationContent.hidealways { return .hideAlways }
        if value == NotificationContent.hideonlockscreen { return .hideOnLockScreen }
        return .show
    }
}
