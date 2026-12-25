package com.stremio.mobile.server

import org.junit.Assert.assertEquals
import org.junit.Test

class CacheSizeChoicesTest {
    @Test
    fun aSizeOfTheListIsNotRepeated() {
        assertEquals(
            listOf("Disabled", "2 GB", "5 GB", "8 GB", "10 GB", "20 GB"),
            CacheSizeChoices.including(8589934592.0).map { it.second },
        )
    }

    @Test
    fun anotherSizeOfTheServerIsShownInOrder() {
        assertEquals(
            listOf("Disabled", "2 GB", "3 GB", "5 GB", "8 GB", "10 GB", "20 GB"),
            CacheSizeChoices.including(3221225472.0).map { it.second },
        )
    }
}
