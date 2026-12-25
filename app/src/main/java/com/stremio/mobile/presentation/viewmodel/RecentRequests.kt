package com.stremio.mobile.presentation.viewmodel

/**
 * Catalog requests made a moment ago, so that the same one is not sent twice while the core starts
 * it. They are forgotten soon: the same catalog is empty again, and has to be asked for again, when
 * the account or its add-ons change.
 */
internal class RecentRequests(
    private val rememberMs: Long = 3_000,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    private val times = mutableMapOf<String, Long>()

    operator fun contains(request: String): Boolean = times[request]?.let { now() - it < rememberMs } == true

    fun add(request: String) {
        times[request] = now()
    }

    fun addAll(requests: Iterable<String>) = requests.forEach(::add)

    fun clear() = times.clear()
}
