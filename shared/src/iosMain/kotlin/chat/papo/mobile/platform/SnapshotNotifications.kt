package chat.papo.mobile.platform

import androidx.compose.runtime.snapshots.Snapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlin.concurrent.AtomicInt

/**
 * O que o `GlobalSnapshotManager` do Compose faz quando há interface do Compose na tela: avisa os observadores dos estados do
 * Compose de cada escrita fora de uma composição. As telas do iOS são SwiftUI, mas alguns ViewModels guardam estado do
 * Compose (o `TextFieldState` do rascunho no `ChatViewModel`); sem estes avisos o `snapshotFlow` que a ponte usa nunca
 * emitiria. Liga uma vez, na montagem do grafo, e vive o processo inteiro.
 */
internal object SnapshotNotifications {
    private val started = AtomicInt(0)
    private val scheduled = AtomicInt(0)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    fun start() {
        if (!started.compareAndSet(0, 1)) return
        Snapshot.registerGlobalWriteObserver {
            // Várias escritas seguidas viram um aviso só, na próxima volta da thread principal.
            if (scheduled.compareAndSet(0, 1)) {
                scope.launch {
                    scheduled.value = 0
                    Snapshot.sendApplyNotifications()
                }
            }
        }
    }
}
