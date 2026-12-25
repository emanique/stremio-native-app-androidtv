package com.stremio.mobile.auth

import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Login with a code, for devices without a browser or a keyboard: the person opens the link on a
 * phone or computer where the account is already in use, whatever way it was created.
 */
object LinkLogin {
    private const val API_URL = "https://link.stremio.com/api"

    data class Link(val code: String, val url: String, val qrCodeUrl: String)

    suspend fun create(): Link? = parseLink(get("$API_URL/create?type=Create"))

    /** The key of the account, or null while the code was not accepted yet. */
    suspend fun readAuthKey(code: String): String? = parseAuthKey(get("$API_URL/read?type=Read&code=$code"))

    fun parseLink(body: String): Link? {
        val result = JSONObject(body).optJSONObject("result") ?: return null
        val code = result.optString("code")
        val url = result.optString("link")
        return if (code.isBlank() || url.isBlank()) null else Link(code, url, result.optString("qrcode"))
    }

    fun parseAuthKey(body: String): String? =
        JSONObject(body).optJSONObject("result")?.optString("authKey")?.takeIf { it.isNotBlank() }

    private suspend fun get(url: String): String = withContext(Dispatchers.IO) {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 10_000
        connection.readTimeout = 10_000
        try {
            connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }
}
