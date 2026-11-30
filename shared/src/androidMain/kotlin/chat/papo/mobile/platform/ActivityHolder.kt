package chat.papo.mobile.platform

import androidx.fragment.app.FragmentActivity
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicInteger

/** Activity em primeiro plano, necessária para mostrar pedidos do sistema (biometria, permissões). */
class ActivityHolder {
    private var ref: WeakReference<FragmentActivity>? = null

    /** A activity que estava na frente antes de [ref] (a das ações de notificação abre por cima da principal, que segue viva). */
    private var below: WeakReference<FragmentActivity>? = null

    val current: FragmentActivity? get() = ref?.get()

    /**
     * Quantos pedidos ao sistema (permissão, captura de tela) abriram uma tela por cima do app e ainda não voltaram. No Android 11
     * essa tela dispara `onUserLeaveHint` como se a pessoa tivesse saído do app, e a janela flutuante não pode abrir por isso.
     */
    val requestsInFlight = AtomicInteger()

    fun attach(activity: FragmentActivity) {
        if (ref?.get() !== activity) below = ref
        ref = WeakReference(activity)
    }

    /** Solta [activity]; se era a atual, a que estava embaixo volta a ser (a activity das ações sai e a principal continua aberta). */
    fun detach(activity: FragmentActivity) {
        if (below?.get() === activity) below = null
        if (ref?.get() === activity) {
            ref = below
            below = null
        }
    }
}
