// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.keyboard.emoji

import android.content.Context
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.Log
import helium314.keyboard.latin.utils.prefs
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Minimal Klipy GIF client (https://api.klipy.com/api/v1/<key>/gifs/...). Blocking, call from a background thread. */
object GifClient {
    private const val TAG = "GifClient"

    class Gif(val id: String, val previewUrl: String, val sendUrl: String, val width: Int, val height: Int, val slug: String)

    @JvmStatic
    fun apiKey(context: Context): String = context.prefs().getString(Settings.PREF_GIF_API_KEY, "")?.trim() ?: ""

    /** Throws on network/parse errors. Empty [query] gives trending. */
    fun fetch(key: String, query: String?, perPage: Int = 30): List<Gif> {
        val q = query?.trim().orEmpty()
        val base = "https://api.klipy.com/api/v1/${URLEncoder.encode(key, "UTF-8")}/gifs/"
        val url = if (q.isEmpty()) "${base}trending?customer_id=tsboard&per_page=$perPage"
            else "${base}search?customer_id=tsboard&per_page=$perPage&q=${URLEncoder.encode(q, "UTF-8")}"
        val body = String(download(url) ?: throw IllegalStateException("no response"))
        val root = JSONObject(body)
        if (root.has("result") && !root.optBoolean("result", true)) throw IllegalStateException(root.optString("message", "request rejected"))
        val dataObj = root.optJSONObject("data") ?: return emptyList()
        val arr = dataObj.optJSONArray("data") ?: return emptyList()
        val out = ArrayList<Gif>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val file = o.optJSONObject("file") ?: o.optJSONObject("files") ?: continue
            val preview = pick(file, listOf("sm", "xs", "md"), listOf("webp", "gif")) ?: continue
            val send = pick(file, listOf("md", "sm", "hd"), listOf("gif")) ?: continue
            out.add(Gif(
                o.opt("id")?.toString() ?: preview.first, preview.first, send.first,
                preview.second, preview.third, o.optString("slug")
            ))
        }
        return out
    }

    private fun pick(file: JSONObject, sizes: List<String>, formats: List<String>): Triple<String, Int, Int>? {
        for (s in sizes) {
            val size = file.optJSONObject(s) ?: continue
            for (f in formats) {
                val fmt = size.optJSONObject(f) ?: continue
                val url = fmt.optString("url")
                if (url.isNotEmpty()) return Triple(url, fmt.optInt("width", 100), fmt.optInt("height", 100))
            }
        }
        return null
    }

    fun download(url: String): ByteArray? {
        var conn: HttpURLConnection? = null
        return try {
            conn = URL(url).openConnection() as HttpURLConnection
            conn.connectTimeout = 8000
            conn.readTimeout = 12000
            conn.setRequestProperty("Accept", "*/*")
            if (conn.responseCode !in 200..299) {
                Log.w(TAG, "HTTP ${conn.responseCode} for $url")
                if (url.contains("/gifs/")) throw IllegalStateException("HTTP ${conn.responseCode}")
                null
            } else conn.inputStream.use { it.readBytes() }
        } finally {
            conn?.disconnect()
        }
    }
}
