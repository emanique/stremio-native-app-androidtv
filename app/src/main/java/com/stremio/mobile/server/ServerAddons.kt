package com.stremio.mobile.server

/**
 * The add-ons a streaming server brings with it. They belong to the account, which other devices
 * use with other servers, so the ones of a server that is not in use here are only left out of
 * this device: they come back as soon as that server is selected again.
 */
object ServerAddons {
    val PATHS = listOf("myplaylist/manifest.json", "central-subtitles/manifest.json")

    /** True when [transportUrl] is an add-on of a server other than [selected]. */
    fun isOfAnotherServer(transportUrl: String?, selected: String = ServerSelectionStore.current): Boolean {
        val path = PATHS.firstOrNull { transportUrl?.endsWith("/$it") == true } ?: return false
        return ServerSelectionStore.normalize(transportUrl!!.removeSuffix(path)) != selected
    }
}
