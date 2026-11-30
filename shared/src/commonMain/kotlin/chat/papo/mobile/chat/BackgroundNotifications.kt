package chat.papo.mobile.chat

import chat.papo.mobile.data.ws.WsState
import chat.papo.mobile.security.AppPrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlin.time.Clock

/**
 * O serviço em primeiro plano da plataforma, que mantém o processo (e o tempo real) vivo com o app fora da tela. Só
 * executa: quem decide se ele deve rodar é [BackgroundNotifications]. No Android é o `BackgroundSyncService`.
 */
interface BackgroundService {
    /** Pede o serviço ao sistema. Falso se ele recusou na hora (início em segundo plano que o sistema não permite). */
    fun start(): Boolean

    /** Pede para o serviço parar e tira a notificação permanente. Sem efeito se ele não está de pé. */
    fun stop()

    /** Mostra o aviso comum "abra o app para voltar a receber notificações": o serviço não conseguiu subir sozinho. */
    fun showReopenNotice()

    fun clearReopenNotice()

    /** Solta o que o objeto da plataforma guarda (as tarefas dos avisos). O grafo, dono dele, a chama ao fechar; o serviço do sistema não é parado. */
    fun close()
}

/**
 * A isenção da otimização de bateria do sistema. Sem ela o Android pode cortar a rede com o aparelho parado e as
 * notificações atrasam até ele acordar. Nulo no [PlatformDeps][chat.papo.mobile.PlatformDeps] onde a plataforma não tem isso.
 */
interface BatteryExemption {
    /** O sistema não restringe o app agora. Muda quando [refresh] relê. */
    val exempt: StateFlow<Boolean>

    fun refresh()

    /** Abre o pedido do sistema para não restringir o app. Sem tela para ele, abre a lista das configurações de bateria. */
    fun request()
}

/** O que o segundo plano precisa do bloqueio e da sessão do app; o `AppGraph` o liga ao [chat.papo.mobile.security.AppLock]. */
interface BackgroundSession {
    /** O bloqueio do app está ligado: a chave só sai da guarda depois da biometria. */
    val lockEnabled: Boolean

    /** Há uma sessão aberta, a da tela ou a que ficou com a tela trancada. */
    val isOpen: Boolean

    /** Abre a sessão sem a pessoa (só com o bloqueio desligado, sem biometria) e diz se ficou aberta. */
    suspend fun openWithoutUser(): Boolean
}

/** O que fazer com o serviço diante do que se sabe agora. */
enum class ServicePlan { Start, Stop, Leave }

/**
 * O serviço sobe quando a opção está ligada, a permissão de notificar vale e há ao menos uma conta com sessão; para quando
 * qualquer dessas deixa de valer. [accounts] nulo é "sem sessão aberta" (o app ainda abre os dados, ou o bloqueio os fechou):
 * não se sabe nada das contas, então o serviço fica como está. O bloqueio do app não está aqui: ele não para o serviço.
 */
fun servicePlan(enabled: Boolean, accounts: Int?, permissionGranted: Boolean, running: Boolean): ServicePlan = when {
    !enabled || !permissionGranted -> if (running) ServicePlan.Stop else ServicePlan.Leave
    accounts == null -> ServicePlan.Leave
    accounts == 0 -> if (running) ServicePlan.Stop else ServicePlan.Leave
    else -> if (running) ServicePlan.Leave else ServicePlan.Start
}

/** O que fazer quando o aparelho reinicia ou o app é atualizado (`BOOT_COMPLETED` e `MY_PACKAGE_REPLACED`). */
enum class BootAction { Nothing, StartService, ShowReopenNotice }

/**
 * Com o bloqueio do app desligado a sessão abre sem a pessoa e o serviço volta sozinho. Com ele ligado a chave pede a
 * biometria, que ninguém dá no boot: o app avisa, em vez de fingir que está conectado.
 */
fun bootAction(enabled: Boolean, permissionGranted: Boolean, lockEnabled: Boolean): BootAction = when {
    !enabled || !permissionGranted -> BootAction.Nothing
    lockEnabled -> BootAction.ShowReopenNotice
    else -> BootAction.StartService
}

/** O tempo real desliga ao sair da tela, a não ser que haja chamada ou o serviço do segundo plano esteja de pé. */
fun pausesRealtimeInBackground(busy: Boolean, serviceRunning: Boolean): Boolean = !busy && !serviceRunning

/** A resposta do código comum ao serviço que acabou de subir. */
enum class ServiceVerdict { Keep, Stop }

/** A conexão em segundo plano, como a tela da opção a conta. Os instantes são milissegundos desde a época. */
sealed interface LinkStatus {
    /** Sem serviço de pé, ou sem conta para conectar. */
    data object Off : LinkStatus

    /** Todas as contas conectadas, desde [since]. */
    data class Connected(val since: Long) : LinkStatus

    /** Ao menos uma conta fora do ar, desde [since]. */
    data class Reconnecting(val since: Long) : LinkStatus
}

/**
 * O estado seguinte da conexão, a partir do estado do tempo real de cada conta ([states], nulo sem sessão aberta). Conta que
 * perdeu a sessão ([WsState.Unauthorized]) não conecta sozinha e fica de fora. O instante só muda quando o estado muda.
 */
fun nextLinkStatus(previous: LinkStatus, states: List<WsState>?, running: Boolean, now: Long): LinkStatus {
    val relevant = states.orEmpty().filter { it != WsState.Unauthorized }
    if (!running || relevant.isEmpty()) return LinkStatus.Off
    return if (relevant.all { it == WsState.Connected }) {
        if (previous is LinkStatus.Connected) previous else LinkStatus.Connected(now)
    } else {
        if (previous is LinkStatus.Reconnecting) previous else LinkStatus.Reconnecting(now)
    }
}

/**
 * A opção "Notificações em segundo plano": o app mantém o tempo real ligado com a tela apagada, num serviço em primeiro
 * plano, e monta as mesmas notificações que já monta com o app aberto. É o caminho de quem não tem push (servidor sem a
 * credencial do app, aparelho sem os serviços do Google). Desligada por padrão; guardada em [AppPrefs], porque não é dado
 * do usuário nem de uma conta.
 *
 * Aqui só ficam as decisões. A plataforma executa pelo [BackgroundService]. As conexões, a renovação da sessão e o ritmo
 * dos pedidos continuam sendo os do `PapoClient` e do `WsClient` (regras 15 e 16): ligar a opção não cria laço de consulta.
 *
 * Com a opção ligada o push fica suspenso em todas as contas (`PushRegistration`), porque a mesma mensagem apareceria duas
 * vezes, uma do Android e outra do app; ver [enabled]. Já o tempo real, o bloqueio do app e o serviço dependem de [running].
 */
class BackgroundNotifications(
    private val prefs: AppPrefs,
    private val service: BackgroundService,
    private val session: BackgroundSession,
    /** O estado do tempo real de cada conta com sessão aberta, um item por conta; nulo se não há sessão aberta. */
    private val links: Flow<List<WsState>?>,
    /** O app pode notificar. Sem isso o serviço não tem o que mostrar. */
    private val permissionGranted: StateFlow<Boolean>,
    private val scope: CoroutineScope,
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    private val _enabled = MutableStateFlow(prefs.getString(PREF_ENABLED)?.toBooleanStrictOrNull() == true)

    /** A opção está ligada. Só quem manda é a pessoa: nada a liga ou desliga sozinho. Com ela, o push das contas fica suspenso. */
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    private val _running = MutableStateFlow(false)

    /**
     * O serviço está de pé (ou acabou de ser pedido e o sistema aceitou). É o que mantém o tempo real em segundo plano e,
     * com o bloqueio do app ligado, a sessão na memória com a tela trancada.
     */
    val running: StateFlow<Boolean> = _running.asStateFlow()

    private val _status = MutableStateFlow<LinkStatus>(LinkStatus.Off)

    /** Conectado ou reconectando e desde quando, a partir do estado do tempo real que o app já acompanha (nenhuma sonda nova). */
    val status: StateFlow<LinkStatus> = _status.asStateFlow()

    /** As contas com sessão aberta na última leitura de [links]; nulo sem sessão aberta. */
    private var accounts: Int? = null
    private var started = false

    /** Começa a acompanhar as contas, a permissão e a conexão. Uma vez só; o dono é o [scope], que o cancela. */
    fun start() {
        if (started) return
        started = true
        scope.launch {
            combine(enabled, links, permissionGranted) { _, states, _ -> states }.collect { states ->
                accounts = states?.size
                reconcile()
            }
        }
        scope.launch {
            combine(links, running) { states, up -> states to up }.collect { (states, up) ->
                _status.value = nextLinkStatus(_status.value, states, up, now())
            }
        }
    }

    /** A pessoa ligou ou desligou a opção. Quem liga já conferiu a permissão de notificar. */
    fun setEnabled(on: Boolean) {
        if (on == _enabled.value) return
        prefs.putString(PREF_ENABLED, on.toString())
        _enabled.value = on
        if (!on) service.clearReopenNotice()
    }

    /** O app veio para a tela: o aviso de reabrir cumpriu o papel, e um serviço que o sistema não deixou subir tenta de novo. */
    fun onForeground() {
        service.clearReopenNotice()
        reconcile()
    }

    /**
     * `BOOT_COMPLETED` ou `MY_PACKAGE_REPLACED`. Sem a pessoa, só com o bloqueio desligado há como abrir os dados; com ele, só
     * um aviso. Roda no receptor, sem esperar: o serviço faz o resto em [onServiceStarted].
     */
    fun onBoot() {
        when (bootAction(_enabled.value, permissionGranted.value, session.lockEnabled)) {
            BootAction.Nothing -> Unit
            BootAction.ShowReopenNotice -> service.showReopenNotice()
            BootAction.StartService -> startService()
        }
    }

    /**
     * O serviço subiu (a pedido deste objeto, do receptor de boot ou do reinício do sistema depois de matar o processo). Sem
     * sessão aberta, o bloqueio desligado deixa abri-la aqui; com ele ligado, ou se não abrir, o serviço não tem o que fazer.
     */
    suspend fun onServiceStarted(): ServiceVerdict {
        if (!_enabled.value) return stopped()
        if (!session.isOpen) {
            if (session.lockEnabled || !session.openWithoutUser()) {
                service.showReopenNotice()
                return stopped()
            }
        }
        _running.value = true
        service.clearReopenNotice()
        return ServiceVerdict.Keep
    }

    /** O sistema não deixou o serviço entrar em primeiro plano (início em segundo plano, por exemplo). */
    fun onServiceRefused() {
        _running.value = false
        service.showReopenNotice()
    }

    /** O serviço acabou sem que este objeto o pedisse (o sistema o derrubou). */
    fun onServiceStopped() {
        _running.value = false
    }

    private fun stopped(): ServiceVerdict {
        _running.value = false
        return ServiceVerdict.Stop
    }

    private fun reconcile() {
        when (servicePlan(_enabled.value, accounts, permissionGranted.value, _running.value)) {
            ServicePlan.Start -> startService()
            ServicePlan.Stop -> {
                _running.value = false
                service.stop()
            }
            ServicePlan.Leave -> Unit
        }
    }

    private fun startService() {
        if (service.start()) {
            _running.value = true
        } else {
            service.showReopenNotice()
        }
    }

    private companion object {
        const val PREF_ENABLED = "notifications.background"
    }
}
