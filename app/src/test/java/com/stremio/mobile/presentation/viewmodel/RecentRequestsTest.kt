package com.stremio.mobile.presentation.viewmodel

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecentRequestsTest {
    @Test
    fun `a request can be made again when the account changes later`() {
        var time = 0L
        val requests = RecentRequests(rememberMs = 3_000, now = { time })
        assertFalse("catalog" in requests)
        requests.addAll(listOf("catalog"))
        time = 2_999
        assertTrue("catalog" in requests)
        time = 3_000
        assertFalse("catalog" in requests)
    }
}
