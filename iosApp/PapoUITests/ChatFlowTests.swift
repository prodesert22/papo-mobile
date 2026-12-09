import XCTest

/// O caminho principal do app contra o backend falso (tools/dev/fake_papo.py com FAKE_PERMISSIONS=demo e o
/// iosApp/scripts/seed_fake.py): entrar num servidor `http://`, abrir um canal, ver a imagem semeada, escrever e enviar.
/// Guarda uma captura de cada passo, no tema do simulador (a CI roda uma vez no claro e outra no escuro).
/// Só o backend falso: isto não prova a integração com um servidor Papo de verdade.
final class ChatFlowTests: XCTestCase {
    private var app: XCUIApplication!
    private var appearance = "claro"

    override func setUp() {
        continueAfterFailure = false
        app = XCUIApplication()
        appearance = UITraitCollection.current.userInterfaceStyle == .dark ? "escuro" : "claro"
    }

    func testSignInOpenChannelAndSend() {
        let server = ProcessInfo.processInfo.environment["PAPO_SERVER"] ?? "http://127.0.0.1:8099"
        app.launch()

        let address = element("addServer.address")
        XCTAssertTrue(address.waitForExistence(timeout: 60), "a tela de entrar não apareceu")
        shot("01-endereco")
        address.tap()
        address.typeText(server)
        element("addServer.find").tap()

        let accept = element("addServer.acceptInsecure")
        XCTAssertTrue(accept.waitForExistence(timeout: 30), "o aviso de http:// não apareceu")
        shot("02-aviso-http")
        accept.tap()

        let username = element("addServer.username")
        XCTAssertTrue(username.waitForExistence(timeout: 30))
        username.tap()
        username.typeText("dona")
        let password = element("addServer.password")
        password.tap()
        password.typeText("Senha@000")
        shot("03-entrar")
        element("addServer.submit").tap()

        // Sem última conversa, o app abre sozinho o primeiro canal de texto (`papo`), como no Android: a lista só aparece
        // se isso não acontecer, e aí o teste abre o canal pelo nome.
        // O identificador de um NavigationLink dentro de uma List não chega à célula: o canal se acha pelo nome.
        let channel = text("papo")
        let composer = element("chat.composer")
        let arrived = NSPredicate { _, _ in composer.exists || channel.exists }
        XCTAssertEqual(XCTWaiter().wait(for: [XCTNSPredicateExpectation(predicate: arrived, object: nil)], timeout: 60), .completed,
                       "nem a lista de canais nem a conversa apareceram")
        // O iOS oferece guardar a senha depois de entrar; o pedido cobre a tela e engoliria os toques.
        dismissSavePassword()
        shot("04-inicio")
        // O texto fica dentro do botão da linha e não recebe toque sozinho: toca a tela onde ele está.
        // O pedido de guardar a senha some com uma animação que ainda engole toques: toca de novo se a conversa não abriu.
        for _ in 0..<3 where !composer.waitForExistence(timeout: 10) {
            guard channel.exists else { continue }
            channel.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap()
        }
        XCTAssertTrue(composer.waitForExistence(timeout: 20), "a conversa não abriu")
        // A mensagem que o seed_fake.py mandou, com o negrito do Markdown já aplicado.
        XCTAssertTrue(text("Foto do mural novo").waitForExistence(timeout: 30), "a mensagem semeada não apareceu")
        sleep(3)
        shot("05-conversa")

        // A gravação de voz em Opus/WebM que o seed_fake.py mandou toca dentro da mensagem.
        let audio = element("audio.toggle")
        XCTAssertTrue(audio.waitForExistence(timeout: 20), "o cartão de áudio não apareceu")
        reveal(audio)
        audio.tap()
        sleep(4)
        shot("05b-audio")
        audio.tap()

        // O vídeo toca na própria mensagem.
        let video = element("attachment.video")
        XCTAssertTrue(video.waitForExistence(timeout: 20), "o vídeo não apareceu")
        // O ▶ toca o vídeo na mensagem; o resto da caixa abre a tela cheia.
        let play = element("attachment.play")
        reveal(play)
        play.tap()
        sleep(4)
        shot("05c-video")

        composer.tap()
        composer.typeText("Olá do iPhone")
        shot("06-teclado")
        element("chat.send").tap()
        XCTAssertTrue(text("Olá do iPhone").waitForExistence(timeout: 30), "a mensagem enviada não apareceu")
        sleep(2)
        shot("07-enviada")

        element("chat.emoji").tap()
        XCTAssertTrue(text("Smileys & emotion").waitForExistence(timeout: 15) || app.searchFields.firstMatch.waitForExistence(timeout: 5),
                      "o seletor de emoji não abriu")
        sleep(1)
        shot("07b-emoji")
        closeSheet()

        // A menção: "@bi" sugere a Bia, e o toque completa o nome no campo.
        composer.tap()
        composer.typeText("Oi @bi")
        let suggestion = element("suggestion.user")
        XCTAssertTrue(suggestion.waitForExistence(timeout: 10), "a sugestão de menção não apareceu")
        shot("07c-mencao")
        suggestion.tap()
        sleep(1)
        shot("07d-mencao-escolhida")
        element("chat.send").tap()
        sleep(2)

        // Os membros do canal e os ajustes dele.
        element("chat.members").tap()
        XCTAssertTrue(app.searchFields.firstMatch.waitForExistence(timeout: 10), "a lista de membros não abriu")
        sleep(1)
        shot("07e-membros")
        closeSheet()
        element("chat.settings").tap()
        sleep(2)
        shot("07f-ajustes-canal")
        closeSheet()

        // De volta à tela principal, que o app pulou ao abrir a conversa sozinho.
        app.navigationBars.buttons.element(boundBy: 0).tap()
        let settings = element("home.settings")
        XCTAssertTrue(settings.waitForExistence(timeout: 10))
        sleep(1)
        shot("07g-inicio")
        settings.tap()
        XCTAssertTrue(element("settings.lock").waitForExistence(timeout: 10))
        shot("08-ajustes")

        // Os ajustes passam da altura da tela e a lista é preguiçosa: o que está abaixo só existe depois de rolar.
        let editProfile = element("settings.editProfile")
        scrollDown(to: editProfile)
        XCTAssertTrue(editProfile.exists, "o item de editar o perfil não apareceu nos ajustes")
        shot("08a-ajustes-conta")
        editProfile.tap()
        XCTAssertTrue(element("editProfile.save").waitForExistence(timeout: 20), "a edição do perfil não abriu")
        sleep(2)
        shot("08b-editar-perfil")
        closeSheet()

        // As licenças ficam no fim.
        let licenses = element("settings.licenses")
        scrollDown(to: licenses)
        XCTAssertTrue(licenses.exists, "o item das licenças não apareceu nos ajustes")
        shot("08c-ajustes-fim")
        licenses.tap()
        XCTAssertTrue(text("SIL Open Font License 1.1").waitForExistence(timeout: 10), "a tela de licenças não abriu")
        shot("09-licencas")
    }

    /// Fecha o "Salvar senha?" do sistema, se ele aparecer (no app ou no SpringBoard).
    private func dismissSavePassword() {
        let springboard = XCUIApplication(bundleIdentifier: "com.apple.springboard")
        for _ in 0..<10 {
            for owner in [app!, springboard] {
                let notNow = owner.buttons.matching(NSPredicate(format: "label IN %@", ["Not Now", "Agora Não", "Agora não", "Ahora no"])).firstMatch
                if notNow.exists {
                    notNow.tap()
                    return
                }
            }
            sleep(1)
        }
    }

    /// Rola a conversa para cima até [element] receber toque.
    private func reveal(_ element: XCUIElement) {
        // A lista é preguiçosa: passou do ponto, o elemento sai da árvore e a rolagem volta no outro sentido.
        let list = app.scrollViews["chat.messages"].firstMatch
        let target = list.exists ? list : app.windows.firstMatch
        for _ in 0..<8 {
            if element.exists && element.isHittable { return }
            if element.exists {
                target.swipeDown(velocity: .slow)
            } else {
                target.swipeUp(velocity: .slow)
            }
            sleep(1)
        }
    }

    /// Rola a tela para baixo, devagar para não passar do ponto, até [element] receber toque.
    private func scrollDown(to element: XCUIElement, swipes: Int = 20) {
        for _ in 0..<swipes where !(element.exists && element.isHittable) {
            app.swipeUp(velocity: .slow)
            sleep(1)
        }
    }

    /// Fecha a folha que está na frente pelo botão "Fechar" dela.
    private func closeSheet() {
        // Com uma folha sobre outra há dois "Fechar": o da frente é o último que recebe toque.
        let closes = app.buttons.matching(NSPredicate(format: "label IN %@", ["Close", "Fechar", "Cerrar"]))
        _ = closes.firstMatch.waitForExistence(timeout: 5)
        if let close = closes.allElementsBoundByIndex.reversed().first(where: { $0.isHittable }) {
            close.tap()
        }
        sleep(1)
    }

    private func element(_ id: String) -> XCUIElement {
        app.descendants(matching: .any)[id].firstMatch
    }

    /// Um texto na tela, seja qual for o tipo de elemento que a acessibilidade dá a ele.
    private func text(_ label: String) -> XCUIElement {
        app.descendants(matching: .any).matching(NSPredicate(format: "label == %@", label)).firstMatch
    }

    private func shot(_ name: String) {
        let attachment = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        attachment.name = "\(name)-\(appearance)"
        attachment.lifetime = .keepAlways
        add(attachment)
    }
}
