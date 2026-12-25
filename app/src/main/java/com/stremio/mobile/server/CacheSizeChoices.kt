package com.stremio.mobile.server

import java.util.Locale

/** The cache sizes offered for the server inside the device, in bytes. */
object CacheSizeChoices {
    private const val GB = 1024.0 * 1024 * 1024
    const val DEFAULT = 8 * GB
    private val sizes = listOf(0.0, 2 * GB, 5 * GB, DEFAULT, 10 * GB, 20 * GB)

    /** The size the server has is always one of them: on a small disk it chooses another number of GB. */
    fun including(current: Double): List<Pair<Double, String>> =
        (sizes + current).distinct().sorted().map { it to label(it) }

    private fun label(size: Double): String =
        if (size == 0.0) "Disabled" else String.format(Locale.US, "%.1f", size / GB).removeSuffix(".0") + " GB"
}
