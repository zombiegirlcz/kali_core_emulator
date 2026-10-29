package com.linux_core.core.rootfs

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class BootLoaderScriptTest {
    private val boot = File("src/main/assets/usr/bin/boot").readText()

    @Test fun `boot predava LX_PROOT_BIN do guest_env`() =
        assertTrue("LX_PROOT_BIN chybí v guest_env — loader by rekurzivně volal sám sebe",
            boot.contains("LX_PROOT_BIN="))

    @Test fun `boot ma opt-out NH_LOADER`() =
        assertTrue(boot.contains("NH_LOADER"))

    @Test fun `boot_docker vynucuje realny proot`() =
        assertTrue("docker image loader own-loadnout neumí",
            Regex("""boot_docker\(\) \{[\s\S]{0,2000}?proot-real""").containsMatchIn(boot))

    @Test fun `boot zapina L2 jen na fakeroot ceste`() =
        assertTrue(boot.contains("ELF_LOADER_L2"))

    @Test fun `boot testuje glibc rootfs konkretni cestou`() =
        assertTrue(boot.contains("usr/lib/aarch64-linux-gnu/libc.so.6"))
}
