package chat.papo.mobile.update

import chat.papo.mobile.core.ProjectRepository
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** O APK da versão nova para este aparelho: [url] é montado pelo app, e [size] e [sha256] (hex minúsculo) vêm do manifesto assinado. */
data class UpdateApk(val url: String, val size: Long, val sha256: String)

/** As notas curtas de uma versão, por idioma: o conteúdo de um arquivo de `update-notes/`. */
data class UpdateNotes(private val byLanguage: Map<String, List<String>>) {
    /** As notas em [language] (`pt`, `en`, `es`); sem elas, em português, o idioma padrão do app. São texto puro (regra 6). */
    fun inLanguage(language: String): List<String> = byLanguage[language] ?: byLanguage[DEFAULT_LANGUAGE].orEmpty()

    companion object {
        private const val DEFAULT_LANGUAGE = "pt"

        /** As notas de [json], o arquivo que a compilação pôs no app; null se não há nada legível nele. */
        fun parse(json: String): UpdateNotes? = try {
            UpdateNotes(Wire.decodeFromString<Map<String, List<String>>>(json)).takeIf { it.inLanguage(DEFAULT_LANGUAGE).isNotEmpty() }
        } catch (_: IllegalArgumentException) { // a SerializationException é uma delas
            null
        }
    }
}

/** Uma versão nova que o app pode instalar: os dados dela já foram conferidos (assinatura, pacote e versão). */
data class UpdateOffer(val version: String, val apk: UpdateApk, val notes: UpdateNotes)

/**
 * Lê o `update.json` de [version], que o `tools/release.py` escreve. Só se chama depois de a assinatura dele conferir; ainda
 * assim o conteúdo precisa ser desta versão ([version]), deste pacote ([packageName]) e mais novo que a compilação instalada
 * ([installedCode]): um manifesto legítimo de outra versão, reaproveitado, não serve para voltar a uma versão antiga.
 *
 * Lança [UpdateException]: [UpdateProblem.Untrusted] para o que não confere e [UpdateProblem.Incompatible] se não há APK para
 * as arquiteturas do aparelho ([abis], da preferida para a menos) nem o universal.
 */
internal fun parseUpdateManifest(
    data: ByteArray,
    version: String,
    packageName: String,
    installedCode: Long,
    abis: List<String>,
): UpdateOffer {
    val manifest = try {
        Wire.decodeFromString(ManifestDto.serializer(), data.decodeToString())
    } catch (_: IllegalArgumentException) { // a SerializationException é uma delas
        throw UpdateException(UpdateProblem.Untrusted)
    }
    val valid = manifest.packageName == packageName && manifest.version == version && manifest.versionCode > installedCode
    if (!valid) throw UpdateException(UpdateProblem.Untrusted)
    val abi = (abis + UNIVERSAL).firstOrNull { it in manifest.apks } ?: throw UpdateException(UpdateProblem.Incompatible)
    val apk = manifest.apks.getValue(abi)
    val validApk = apk.size in 1..MAX_APK_BYTES && apk.sha256.length == SHA256_HEX && apk.sha256.all { it in '0'..'9' || it in 'a'..'f' }
    if (!validApk) throw UpdateException(UpdateProblem.Untrusted)
    return UpdateOffer(version, UpdateApk(updateFileUrl(version, "papo-mobile-$version-$abi.apk"), apk.size, apk.sha256), UpdateNotes(manifest.notes))
}

/** O endereço de um arquivo da release de [version], que já está no formato de versão (nada de fora entra no caminho). */
internal fun updateFileUrl(version: String, name: String): String = "${ProjectRepository.DOWNLOADS_URL}/v$version/$name"

/**
 * Se um pedido do atualizador pode ir a [url]: `https`, sem credencial nem porta, e só para os downloads deste repositório ou
 * para os servidores de arquivos do GitHub (`*.githubusercontent.com`), para onde ele redireciona. Não repara o texto: o que
 * foge da regra é recusado.
 */
internal fun isTrustedDownloadUrl(url: String): Boolean {
    if (!url.startsWith(HTTPS) || url.length > MAX_URL || !url.all { it.code in 0x21..0x7E && it != '\\' }) return false
    if (url.startsWith("${ProjectRepository.DOWNLOADS_URL}/")) {
        val path = url.removePrefix("${ProjectRepository.DOWNLOADS_URL}/")
        return path.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it in "-._/" } && path.split('/').none { it == "." || it == ".." }
    }
    val host = url.removePrefix(HTTPS).takeWhile { it != '/' && it != '?' && it != '#' }
    return host.endsWith(FILES_DOMAIN) && host.length > FILES_DOMAIN.length && host.all { it in 'a'..'z' || it in '0'..'9' || it == '-' || it == '.' }
}

@Serializable
private class ManifestDto(
    @SerialName("package") val packageName: String,
    val version: String,
    val versionCode: Long,
    val apks: Map<String, ApkDto>,
    val notes: Map<String, List<String>>,
)

@Serializable
private class ApkDto(val size: Long, val sha256: String)

private val Wire = Json { ignoreUnknownKeys = true }

private const val UNIVERSAL = "universal"
private const val SHA256_HEX = 64
private const val HTTPS = "https://"
private const val FILES_DOMAIN = ".githubusercontent.com"

/** Os endereços assinados que o GitHub devolve têm cerca de 1000 caracteres. */
private const val MAX_URL = 4096

/** O APK universal tem cerca de 66 MB; o teto só impede que um número absurdo reserve o armazenamento do aparelho. */
private const val MAX_APK_BYTES = 300L * 1024 * 1024
