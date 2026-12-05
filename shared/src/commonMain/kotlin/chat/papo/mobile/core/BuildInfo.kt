package chat.papo.mobile.core

/**
 * A compilação instalada: [versionName] é o `papo.version` (`X.Y.Z`, com `-beta.N` opcional), [versionCode] o número que
 * o Android compara nas atualizações e [debuggable] diz se é uma compilação de desenvolvimento. [klipyApiKey] é a chave da API
 * da KLIPY que a compilação trouxe (vazia sem ela, e então não há busca de GIFs e figurinhas); nunca vai para logs.
 */
data class BuildInfo(
    val versionName: String = "",
    val versionCode: Long = 0,
    val debuggable: Boolean = false,
    val klipyApiKey: String = "",
) {
    // A chave não aparece no texto do objeto (logs, mensagens de erro).
    override fun toString(): String = "BuildInfo(versionName=$versionName, versionCode=$versionCode, debuggable=$debuggable)"
}
