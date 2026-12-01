package chat.papo.mobile.core

/**
 * O repositório do projeto no GitHub, num lugar só: a tela Sobre abre os endereços dele, e a consulta de nova versão e a
 * atualização leem as releases dele. Quem faz um fork troca [OWNER] e [NAME] aqui.
 */
object ProjectRepository {
    const val OWNER = "prodesert22"
    const val NAME = "papo-mobile"

    /** A página do repositório. */
    const val WEB_URL = "https://github.com/$OWNER/$NAME"

    /** A página com todas as versões. */
    const val RELEASES_URL = "$WEB_URL/releases"

    /** De onde se baixam os arquivos de cada release (`/vX.Y.Z/arquivo`). */
    const val DOWNLOADS_URL = "$RELEASES_URL/download"

    /** A última release final (a API não devolve rascunho nem pré-lançamento). */
    const val LATEST_RELEASE_API = "https://api.github.com/repos/$OWNER/$NAME/releases/latest"
}
