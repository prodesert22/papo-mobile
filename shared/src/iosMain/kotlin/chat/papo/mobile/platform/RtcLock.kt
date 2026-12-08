package chat.papo.mobile.platform

import platform.Foundation.NSRecursiveLock

/**
 * A trava do motor de chamadas do iOS. Os eventos do libwebrtc e do AVAudioSession chegam em threads do sistema, e os pedidos do
 * [chat.papo.mobile.voice.CallController] em threads de corrotina: o que os dois mexem (fila de candidatos, ganhos, saídas) passa
 * por aqui. É recursiva porque aplicar uma saída ou um ganho chama o Swift, que pode responder com outro evento na mesma thread.
 */
internal class RtcLock {
    private val lock = NSRecursiveLock()

    inline fun <T> withLock(block: () -> T): T {
        lock.lock()
        try {
            return block()
        } finally {
            lock.unlock()
        }
    }
}
