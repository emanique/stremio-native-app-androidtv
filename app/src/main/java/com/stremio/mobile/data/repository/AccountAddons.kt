package com.stremio.mobile.data.repository

import com.stremio.mobile.server.ServerAddons
import org.json.JSONObject

/**
 * The rules for the add-ons of an account. Only the person removes an add-on. The ones that come
 * and go by themselves are those of the streaming server ([ServerAddons]), and a sub-profile gets
 * the ones of the main account.
 */
internal object AccountAddons {
    /**
     * [own] is what the open account has, [main] what the main account has when the open one is a
     * sub-profile, and [server] the add-ons of the server in use, which replace the same ones of
     * any other server.
     */
    fun merge(own: List<JSONObject>, main: List<JSONObject>?, server: List<JSONObject>): List<JSONObject> {
        val all = (main.orEmpty().filter { serverPath(it) == null } + own).distinctBy { url(it) }
        val replaced = server.mapNotNull(::serverPath).toSet()
        return all.filter { serverPath(it) !in replaced } + server
    }

    /** The order does not matter: it is not worth writing to the account. */
    fun same(a: List<JSONObject>, b: List<JSONObject>): Boolean =
        a.size == b.size && a.map(::version).toSet() == b.map(::version).toSet()

    private fun url(addon: JSONObject) = addon.optString("transportUrl")

    private fun serverPath(addon: JSONObject) = ServerAddons.PATHS.firstOrNull { url(addon).endsWith("/$it") }

    private fun version(addon: JSONObject) = url(addon) to addon.optJSONObject("manifest")?.optString("version")
}
