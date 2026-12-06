import Shared

/// O texto de um `UiError` do Kotlin, como `UiError.text()` no Compose.
func errorText(_ error: UiError) -> String {
    switch error {
    case let server as UiErrorServer:
        return server.message
    case is UiErrorNotPapo:
        return L("error_not_papo")
    case is UiErrorDmBlocked:
        return L("error_dm_blocked")
    case let url as UiErrorUrl:
        switch url.problem {
        case ServerUrlProblem.empty: return L("error_url_empty")
        case ServerUrlProblem.scheme: return L("error_url_scheme")
        case ServerUrlProblem.host: return L("error_url_host")
        case ServerUrlProblem.port: return L("error_url_port")
        case ServerUrlProblem.credentials: return L("error_url_credentials")
        default: return L("error_url_path")
        }
    default:
        return L("error_network")
    }
}
