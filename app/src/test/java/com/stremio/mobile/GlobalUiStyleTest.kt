package com.stremio.mobile

import com.stremio.mobile.data.model.GlobalUiStyle
import org.junit.Assert.assertEquals
import org.junit.Test

class GlobalUiStyleTest {
    @Test
    fun televisionAlwaysUsesTheRemoteControlStyle() {
        listOf(null, "classic", "modern", "tv").forEach {
            assertEquals(GlobalUiStyle.TV, GlobalUiStyle.resolve(it, isTelevision = true))
        }
    }

    @Test
    fun otherDevicesKeepTheirChoice() {
        assertEquals("classic", GlobalUiStyle.resolve(null, isTelevision = false))
        assertEquals("modern", GlobalUiStyle.resolve("modern", isTelevision = false))
        assertEquals("tv", GlobalUiStyle.resolve("tv", isTelevision = false))
    }
}
