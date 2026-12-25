package com.stremio.mobile.server

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DeviceGpuTest {
    @Test
    fun `reads the load in the format of each maker`() {
        assertEquals(12.0, DeviceGpu.parseLoad("12 %\n")!!, 0.0)
        assertEquals(7.0, DeviceGpu.parseLoad("7")!!, 0.0)
        assertEquals(25.0, DeviceGpu.parseLoad(" 250000 1000000\n")!!, 0.0)
        assertEquals(0.0, DeviceGpu.parseLoad("0 0")!!, 0.0)
    }

    @Test
    fun `ignores what is not a load`() {
        assertNull(DeviceGpu.parseLoad(""))
        assertNull(DeviceGpu.parseLoad("850000000"))
        assertNull(DeviceGpu.parseLoad("1 2 3"))
    }
}
