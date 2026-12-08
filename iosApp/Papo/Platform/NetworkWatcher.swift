import Foundation
import Network
import Shared

/// Acompanha a rede pelo `NWPathMonitor` e conta ao `IosNetworkMonitor` do Kotlin, que decide o download automático. Um
/// Wi-Fi caro ou com o modo de dados reduzido conta como dados móveis, como no Android.
final class NetworkWatcher {
    private let monitor = NWPathMonitor()

    init(target: IosNetworkMonitor) {
        monitor.pathUpdateHandler = { path in
            let unmetered = path.usesInterfaceType(.wifi) || path.usesInterfaceType(.wiredEthernet)
            let wifi = unmetered && !path.isExpensive && !path.isConstrained
            DispatchQueue.main.async { target.update(wifi: wifi) }
        }
        monitor.start(queue: DispatchQueue(label: "chat.papo.mobile.network"))
    }

    deinit {
        monitor.cancel()
    }
}
