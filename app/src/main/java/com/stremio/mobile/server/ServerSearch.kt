package com.stremio.mobile.server

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** [url] is https when the server has a certificate and that address works from here. */
data class FoundServer(val name: String, val version: String, val ip: String, val url: String)

/**
 * Looks for central servers on the local network: every address of the networks this device is on
 * is asked for /dashboard.json, which only our server has. The server built into the apps listens
 * on the device itself only, so it is never found.
 */
object ServerSearch {
    private const val HTTP_PORT = 11470
    private const val HTTPS_PORT = 12470
    private const val CONNECT_TIMEOUT_MS = 1_200
    private const val ANSWER_TIMEOUT_MS = 8_000
    private const val PARALLEL = 128

    suspend fun search(context: Context): List<FoundServer> {
        val addresses = withContext(Dispatchers.IO) { candidates(ownAddresses(context)) }
        return coroutineScope {
            val io = Dispatchers.IO.limitedParallelism(PARALLEL)
            addresses.map { ip -> async(io) { ask(ip) } }.awaitAll().filterNotNull()
        }
    }

    /** The addresses to ask: the /24 around each private address of this device. */
    fun candidates(own: List<String>): List<String> =
        own.map { it.substringBeforeLast('.') }.distinct().flatMap { net -> (1..254).map { "$net.$it" } }

    fun httpsUrl(ip: String, domain: String) = "https://${ip.replace('.', '-')}.$domain:$HTTPS_PORT"

    /** True when [url] is a server at [ip], by its number or by its certificate name. */
    fun isAt(url: String, ip: String): Boolean {
        val host = runCatching { URI(url).host }.getOrNull() ?: return false
        return host == ip || host.startsWith(ip.replace('.', '-') + ".")
    }

    /**
     * The address to use for a server that was found: the one already in the list, the selected
     * first, unless it is a plain one and the server now offers https.
     */
    fun addressFor(server: FoundServer, selection: ServerSelection): String =
        (listOf(selection.selected) + selection.servers).firstOrNull {
            isAt(it, server.ip) && (it.startsWith("https://") || !server.url.startsWith("https://"))
        } ?: server.url

    /** Only Wi-Fi and cable: the mobile network also gives private addresses. */
    @Suppress("DEPRECATION")
    private fun ownAddresses(context: Context): List<String> {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return emptyList()
        return manager.allNetworks
            .filter { network ->
                val capabilities = manager.getNetworkCapabilities(network)
                capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true ||
                    capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true
            }
            .flatMap { manager.getLinkProperties(it)?.linkAddresses.orEmpty() }
            .map { it.address }
            .filter { it is Inet4Address && it.isSiteLocalAddress }
            .mapNotNull { it.hostAddress }
    }

    private fun ask(ip: String): FoundServer? = runCatching {
        Socket().use { it.connect(InetSocketAddress(ip, HTTP_PORT), CONNECT_TIMEOUT_MS) }
        val answer = JSONObject(get("http://$ip:$HTTP_PORT/dashboard.json"))
        if (!answer.has("cache")) return null
        val server = answer.getJSONObject("server")
        val domain = server.optString("httpsDomain").takeUnless { it.isEmpty() || server.isNull("httpsDomain") }
        // Some routers refuse names that lead to a local address: the plain address then.
        val secure = domain?.let { httpsUrl(ip, it) }?.takeIf { runCatching { get("$it/heartbeat") }.isSuccess }
        FoundServer(
            name = server.optString("name").takeUnless { it.isEmpty() || server.isNull("name") } ?: ip,
            version = server.getString("version"),
            ip = ip,
            url = secure ?: "http://$ip:$HTTP_PORT",
        )
    }.getOrNull()

    private fun get(url: String): String {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = ANSWER_TIMEOUT_MS
        connection.readTimeout = ANSWER_TIMEOUT_MS
        connection.useCaches = false
        try {
            check(connection.responseCode == 200)
            return connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }
}
