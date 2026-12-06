package chat.papo.mobile.platform

import chat.papo.mobile.security.AppPrefs
import platform.Foundation.NSUserDefaults

/**
 * Preferências não sigilosas (as mesmas do `papo.prefs` do Android) num domínio próprio do `NSUserDefaults`. Nada de conta,
 * sessão ou conteúdo passa por aqui: isso mora no banco cifrado.
 */
class IosPrefs(suite: String = "papo.prefs") : AppPrefs {
    private val defaults = NSUserDefaults(suiteName = suite)

    override fun getString(key: String): String? = defaults.stringForKey(key)

    override fun putString(key: String, value: String?) {
        if (value == null) defaults.removeObjectForKey(key) else defaults.setObject(value, forKey = key)
    }
}
