package lk.vidsaver.app

import android.net.Uri
import java.net.HttpURLConnection
import java.net.URL

object Links {
    private val urlRegex = Regex("""https?://[^\s<>"']+""")

    /** Finds the link inside shared or pasted text. */
    fun find(text: String?): String? =
        text?.let { urlRegex.find(it)?.value?.trimEnd('.', ',', ')', ']') }

    private fun on(link: String, vararg sites: String): Boolean {
        val host = Uri.parse(link).host.orEmpty().lowercase()
        return sites.any { host == it || host.endsWith(".$it") }
    }

    fun isFacebook(link: String) = on(link, "facebook.com", "fb.watch", "fb.com")

    fun isYouTube(link: String) = on(link, "youtube.com", "youtu.be")

    /**
     * Facebook's "Share" button gives short links (facebook.com/share/..., fb.watch/...).
     * Follow them to the real video link. Any problem: keep the link we were given.
     */
    fun resolve(link: String): String {
        val host = Uri.parse(link).host.orEmpty()
        val short = host.endsWith("fb.watch") ||
            (host.endsWith("facebook.com") && link.contains("/share/"))
        if (!short) return link
        return try {
            var current = link
            for (i in 0 until 6) {
                val c = URL(current).openConnection() as HttpURLConnection
                c.instanceFollowRedirects = false
                c.connectTimeout = 15000
                c.readTimeout = 15000
                c.setRequestProperty("User-Agent", UA)
                val next = try {
                    if (c.responseCode in 300..399) c.getHeaderField("Location") else null
                } finally {
                    c.disconnect()
                } ?: break
                val full = URL(URL(current), next).toString()
                if (full.contains("/login")) {
                    // The real address is kept in "next" when Facebook shows a login page
                    current = Uri.parse(full).getQueryParameter("next") ?: current
                    break
                }
                current = full
            }
            if (current.startsWith("https://")) current else link
        } catch (e: Exception) {
            link
        }
    }

    private const val UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
}
