package chat.papo.mobile.core

/**
 * Uma versão do app no formato do `papo.version`: `X.Y.Z` com `-beta.N` opcional. A ordem é a de `tools/release.py`
 * (`Version.order`): a final vem depois de qualquer beta do mesmo número, e o beta mais alto depois do mais baixo.
 */
data class AppVersion(val major: Int, val minor: Int, val patch: Int, val beta: Int? = null) : Comparable<AppVersion> {
    val isBeta: Boolean get() = beta != null

    override fun compareTo(other: AppVersion): Int =
        compareValuesBy(this, other, { it.major }, { it.minor }, { it.patch }, { if (it.isBeta) 0 else 1 }, { it.beta ?: 0 })

    override fun toString(): String = "$major.$minor.$patch" + (beta?.let { "-beta.$it" } ?: "")

    companion object {
        private val Format = Regex("""v?([0-9]+)\.([0-9]+)\.([0-9]+)(?:-beta\.([0-9]+))?""")

        /** Os limites do `versionCode` do `tools/release.py`: minor e patch vão até 99, e o beta de 1 a 98. */
        private const val MAX_PART = 99
        private const val MAX_BETA = 98

        /**
         * [text] como versão, ou null se está fora do formato. Aceita um `v` na frente (é como a tag da release se escreve).
         * Não apara espaços nem aceita nada além do formato, porque o texto pode vir de fora do app.
         */
        fun parse(text: String): AppVersion? {
            val match = Format.matchEntire(text) ?: return null
            val major = match.groupValues[1].toIntOrNull() ?: return null
            val minor = match.groupValues[2].toIntOrNull()?.takeIf { it <= MAX_PART } ?: return null
            val patch = match.groupValues[3].toIntOrNull()?.takeIf { it <= MAX_PART } ?: return null
            val betaText = match.groups[4]?.value ?: return AppVersion(major, minor, patch)
            val beta = betaText.toIntOrNull()?.takeIf { it in 1..MAX_BETA } ?: return null
            return AppVersion(major, minor, patch, beta)
        }
    }
}
