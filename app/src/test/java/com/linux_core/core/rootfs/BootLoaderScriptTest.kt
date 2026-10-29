package com.linux_core.core.rootfs

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class BootLoaderScriptTest {
    private val boot = File("src/main/assets/usr/bin/boot").readText()

    // Tělo guest_env() — ne libovolné místo ve skriptu (pick_proot() taky
    // zmiňuje LX_PROOT_BIN, ale propagace do guestu se děje jen tady).
    private val guestEnvBody =
        Regex("""guest_env\(\) \{[\s\S]{0,4000}?\n\}""").find(boot)?.value
            ?: error("guest_env() tělo nenalezeno v boot skriptu")

    @Test fun `boot predava LX_PROOT_BIN do guest_env`() =
        assertTrue("LX_PROOT_BIN chybí v guest_env — loader by rekurzivně volal sám sebe",
            guestEnvBody.contains("LX_PROOT_BIN="))

    @Test fun `boot ma opt-out NH_LOADER`() =
        assertTrue(boot.contains("NH_LOADER"))

    @Test fun `boot_docker vynucuje realny proot`() =
        assertTrue("docker image loader own-loadnout neumí",
            Regex("""boot_docker\(\) \{[\s\S]{0,2000}?proot-real""").containsMatchIn(boot))

    @Test fun `boot zapina L2 jen na fakeroot ceste`() =
        assertTrue(guestEnvBody.contains("ELF_LOADER_L2"))

    @Test fun `boot testuje glibc rootfs konkretni cestou`() =
        assertTrue(boot.contains("usr/lib/aarch64-linux-gnu/libc.so.6"))

    @Test fun `pick_proot odmita symlink na loader bez proot-real`() {
        val pickProotBody =
            Regex("""pick_proot\(\) \{[\s\S]{0,3000}?\n\}""").find(boot)?.value
                ?: error("pick_proot() tělo nenalezeno v boot skriptu")
        assertTrue(
            "pick_proot() musí stat-level rozlišit symlink (elf_loader) od reálné binárky, " +
                "jinak chybějící proot-real + proot=symlink vede k LX_PROOT_BIN na loaderu " +
                "a nekonečné rekurzi",
            pickProotBody.contains("-L \"\$PREFIX/bin/proot\""),
        )
        assertTrue(
            "chybějící proot-real se symlinkem na loader musí selhat hlasitě (exit 1), ne tiše spadnout na loader",
            pickProotBody.contains("exit 1"),
        )
    }
}
