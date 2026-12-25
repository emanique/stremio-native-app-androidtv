package com.stremio.mobile.auth

import java.net.HttpURLConnection
import java.net.URL
import java.security.SecureRandom
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

/**
 * Facebook login in the browser, as stremio-web does it: open [loginUrl] with a random state and
 * poll strem.io until the credentials for that state are available. Unlike the Facebook SDK, it
 * does not depend on the signing key of the APK.
 */
object FacebookBrowserLogin {
    private const val STREMIO_URL = "https://www.strem.io"
    private const val POLL_INTERVAL_MS = 1_500L
    private const val TIMEOUT_MS = 5 * 60_000L

    data class Credentials(val email: String, val loginToken: String)

    fun newState(): String {
        val bytes = ByteArray(16)
        SecureRandom().nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    fun loginUrl(state: String): String = "$STREMIO_URL/login-fb/$state"

    /** Returns null when the login was not completed in time. */
    suspend fun awaitCredentials(state: String): Credentials? = withTimeoutOrNull(TIMEOUT_MS) {
        var credentials: Credentials? = null
        while (credentials == null) {
            delay(POLL_INTERVAL_MS)
            credentials = try {
                fetchCredentials(state)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null // not ready yet, or no network for a moment
            }
        }
        credentials
    }

    private suspend fun fetchCredentials(state: String): Credentials? = withContext(Dispatchers.IO) {
        val connection = URL("$STREMIO_URL/login-fb-get-acc/$state").openConnection() as HttpURLConnection
        connection.connectTimeout = 10_000
        connection.readTimeout = 10_000
        try {
            if (connection.responseCode !in 200..299) return@withContext null
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            val user = JSONObject(body).optJSONObject("user") ?: return@withContext null
            val email = user.optString("email")
            val token = user.optString("fbLoginToken")
            if (email.isBlank() || token.isBlank()) null else Credentials(email, token)
        } finally {
            connection.disconnect()
        }
    }
}
