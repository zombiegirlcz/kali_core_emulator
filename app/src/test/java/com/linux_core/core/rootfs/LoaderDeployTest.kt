package com.linux_core.core.rootfs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LoaderDeployTest {

    @Test
    fun `aarch64 nasazuje proot-real a symlink na loader`() {
        assertEquals("proot-real", prootTargetName("aarch64"))
        assertTrue(usesLoaderSymlink("aarch64"))
    }

    @Test
    fun `ostatni ABI zustavaji na proot`() {
        for (abi in listOf("arm", "i686", "x86_64")) {
            assertEquals("proot", prootTargetName(abi))
            assertFalse(usesLoaderSymlink(abi))
        }
    }
}
