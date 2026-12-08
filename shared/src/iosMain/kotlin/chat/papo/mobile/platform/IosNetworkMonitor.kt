package chat.papo.mobile.platform

import chat.papo.mobile.media.NetworkKind
import chat.papo.mobile.media.NetworkMonitor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * A rede atual para o download automático, alimentada pelo `NWPathMonitor` do Swift. O iOS não diz se o celular está em
 * roaming: dados móveis contam como [NetworkKind.Mobile], e um Wi-Fi caro ou limitado (o "modo de dados reduzido") também,
 * como no Android.
 */
class IosNetworkMonitor : NetworkMonitor {
    private val _kind = MutableStateFlow(NetworkKind.WiFi)
    override val kind: StateFlow<NetworkKind> = _kind.asStateFlow()

    /** O caminho de rede mudou: [wifi] quando sai por Wi-Fi (ou cabo) sem ser caro nem limitado. */
    fun update(wifi: Boolean) {
        _kind.value = if (wifi) NetworkKind.WiFi else NetworkKind.Mobile
    }
}
