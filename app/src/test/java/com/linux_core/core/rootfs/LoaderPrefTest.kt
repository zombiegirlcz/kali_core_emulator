package com.linux_core.core.rootfs

import org.junit.Assert.assertEquals
import org.junit.Test

class LoaderPrefTest {

    @Test fun `nh loader env hodnota`() {
        assertEquals("1", loaderEnvValue(true))
        assertEquals("0", loaderEnvValue(false))
    }

    @Test fun `loader klic sjednocuje docker varianty`() {
        assertEquals("docker", cpuPinKey("docker:alpine"))
        assertEquals("kali", cpuPinKey("kali"))
    }
}
