package chat.papo.mobile.platform

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import chat.papo.mobile.media.NetworkKind
import chat.papo.mobile.media.NetworkMonitor
import chat.papo.mobile.media.networkKind
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * A rede padrão do aparelho, pelo `ConnectivityManager` (a permissão `ACCESS_NETWORK_STATE` já está no manifesto). Acompanha
 * a rede pelo callback da rede padrão, que vale o processo inteiro: o dono é o grafo do app, que vive com ele. Com uma VPN, as
 * capacidades são as da rede por baixo dela (o Android repassa o custo e o roaming).
 */
internal class AndroidNetworkMonitor(context: Context) : NetworkMonitor {
    private val connectivity = context.applicationContext.getSystemService(ConnectivityManager::class.java)
    private val _kind = MutableStateFlow(classify(connectivity?.let { it.getNetworkCapabilities(it.activeNetwork) }))
    override val kind: StateFlow<NetworkKind> = _kind.asStateFlow()

    init {
        // Sem o serviço do sistema (não acontece num aparelho comum) a rede fica como a primeira leitura disse.
        connectivity?.registerDefaultNetworkCallback(
            object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                    _kind.value = classify(capabilities)
                }

                override fun onLost(network: Network) {
                    _kind.value = classify(null)
                }
            },
        )
    }

    private fun classify(capabilities: NetworkCapabilities?): NetworkKind = networkKind(
        connected = capabilities != null,
        notMetered = capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == true,
        cellular = capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true,
        roaming = capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_ROAMING) == false,
    )
}
