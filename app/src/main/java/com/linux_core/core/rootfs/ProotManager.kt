package com.linux_core.core.rootfs

import android.content.Context
import android.os.Process
import android.util.Log
import com.linux_core.core.UsbFdExporter
import com.linux_core.core.terminal.ShellDaemonClient
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.Paths
import java.security.MessageDigest

class ProotConfig(
    val command: Array<String>,
    val cwd: String,
    val env: Array<String>,
    val prootPath: String,
    val rootfsDir: String,
)

/**
 * Jméno cíle, kam se nasadí reálná static proot binárka pro dané ABI.
 * Na aarch64 jde o "proot-real" — "proot" je tam symlink na elf_loader
 * (viz [usesLoaderSymlink]), takže reálná binárka nesmí sedět na stejné
 * cestě (jinak by elf_loader fallback na reálný proot rekurzivně volal
 * sám sebe přes symlink).
 */
internal fun prootTargetName(suffix: String): String = if (suffix == "aarch64") "proot-real" else "proot"

/**
 * Jen na aarch64 je `elf_loader` hotový a `$PREFIX/bin/proot` je tam
 * symlink na něj (argv[0] autodetekce "proot" → proot-cli emulace).
 * Ostatní ABI (arm, i686, x86_64) zůstávají na dnešním chování.
 */
internal fun usesLoaderSymlink(suffix: String): Boolean = suffix == "aarch64"

object ProotManager {
    private const val TAG = "ProotManager"
    private const val NL = "\n" // Force Unix line endings

    // (findSu/SU_PATHS removed: com.linux_core and com.kali.aiassistant declare
    // the same android:sharedUserId and are signed with the same key, so they
    // already share a Linux UID. The guest therefore launches as the app UID
    // with PRoot `-0` fake-root and binds /data/user/0/com.kali.aiassistant
    // directly -- no host root (su -c) needed. PRoot bind mounts run inside the
    // app's own mount namespace and do not require CAP_SYS_ADMIN.)

    // Host-side usr tools (sed/rsync/nano/rg + libncursesw + zkill) — verze deploye.
    // Bumpnout při změně binárek v assets: staré verze se pak smažou a
    // nasadí znovu. 2026-08-11: přechod glibc → Bionic (rseq/SIGSYS fix).
    // 2026-08-14: layout-20260814-2 — redeploy celého toolchainu vč. proot/loader + zkill.
    // 2026-09-29: + elf_loader + ltmux (glibc tmux z rootfs pro `ashell --tmux`).
    private const val USR_TOOLS_VERSION = "layout-20260929-1"

    /**
     * Načte `/.nh/manifest` docker image (KEY=VALUE po řádcích, `#` komentáře).
     * Opakované klíče (NH_ENV, NH_BIND) čte až boot; tady stačí první hodnota.
     */
    private fun readRootfsManifest(rootfsDir: File): Map<String, String> {
        val f = File(rootfsDir, ".nh/manifest")
        if (!f.isFile) return emptyMap()
        val out = mutableMapOf<String, String>()
        try {
            f.readLines().forEach { raw ->
                val line = raw.trim()
                if (line.isEmpty() || line.startsWith("#") || !line.contains('=')) return@forEach
                val key = line.substringBefore('=').trim()
                val value = line.substringAfter('=').trim().removeSurrounding("\"")
                out.putIfAbsent(key, value)
            }
        } catch (e: Exception) {
            Log.w(TAG, "readRootfsManifest: ${e.message}")
        }
        return out
    }

    /** Jméno guest účtu, který nese reálné uid aplikace (com.linux_core). */
    const val APP_USER_NAME = "nh"

    /**
     * Přemapuje obsah /etc/passwd tak, aby:
     *  - `root` zůstal `0:0` (PRoot `-0` fake-root potřebuje `getpwuid(0)=root`,
     *    jinak zsh: "can't drop privileges"),
     *  - existoval právě JEDEN účet nesoucí uid aplikace: [APP_USER_NAME]
     *    (aby app-vlastněné soubory i session běžící pod reálným uid appky měly
     *    korektní jméno, ne číslo),
     *  - všechny ostatní účty měly ROZLIŠITELNÁ uid — jinak nejde přepínat
     *    uživatele: když mají všichni stejné uid, `getpwuid()` vrátí první shodu
     *    (= `daemon`), takže `su <kdokoli>` skončí jako "daemon".
     *
     * Čistá funkce (String→String) kvůli unit testu. Validní, unikátní uid se
     * zachovají (čerstvý rootfs tak zůstane beze změny: daemon=1, …, kali=1000);
     * kolidující (např. po staré vadné verzi, kdy se VŠE slilo na uid appky)
     * se přealokují na volné hodnoty. [interactiveUser] (distro uživatel)
     * dostane přednostně uid 1000.
     */
    fun remapPasswdContent(
        content: String,
        appUid: Int,
        appGid: Int,
        interactiveUser: String?,
    ): String {
        val used = mutableSetOf(0, appUid)
        var nextFree = 30000
        fun alloc(): Int {
            while (nextFree in used || nextFree == appUid) nextFree++
            used.add(nextFree)
            return nextFree++
        }
        var hasApp = false
        val lines = content.split("\n")
        val out = ArrayList<String>(lines.size + 1)
        for (line in lines) {
            if (line.isBlank() || line.startsWith("#")) {
                out.add(line)
                continue
            }
            val parts = line.split(":").toMutableList()
            if (parts.size < 7) {
                out.add(line)
                continue
            }
            val name = parts[0]
            val id =
                when {
                    name == "root" -> 0
                    name == APP_USER_NAME -> {
                        hasApp = true
                        appUid
                    }
                    else -> {
                        val cur = parts[2].toIntOrNull()
                        when {
                            name == interactiveUser && 1000 !in used && 1000 != appUid -> {
                                used.add(1000)
                                1000
                            }
                            cur != null && cur != 0 && cur != appUid && cur !in used -> {
                                used.add(cur)
                                cur
                            }
                            else -> alloc()
                        }
                    }
                }
            // gid = uid (per-user private group; pro root pak 0, pro nh appGid)
            val gid = if (name == APP_USER_NAME) appGid else id
            parts[2] = id.toString()
            parts[3] = gid.toString()
            out.add(parts.joinToString(":"))
        }
        if (!hasApp) {
            out.add("$APP_USER_NAME:x:$appUid:$appGid:NetHunter App:/root:/bin/bash")
        }
        return out.joinToString("\n")
    }

    /**
     * Obdoba [remapPasswdContent] pro /etc/group (formát `name:passwd:gid:members`).
     * Zajišťuje group [APP_USER_NAME] s gid appky a rozlišitelné gid u ostatních.
     */
    fun remapGroupContent(
        content: String,
        appGid: Int,
        interactiveUser: String?,
    ): String {
        val used = mutableSetOf(0, appGid)
        var nextFree = 30000
        fun alloc(): Int {
            while (nextFree in used || nextFree == appGid) nextFree++
            used.add(nextFree)
            return nextFree++
        }
        var hasApp = false
        val lines = content.split("\n")
        val out = ArrayList<String>(lines.size + 1)
        for (line in lines) {
            if (line.isBlank() || line.startsWith("#")) {
                out.add(line)
                continue
            }
            val parts = line.split(":").toMutableList()
            if (parts.size < 3) {
                out.add(line)
                continue
            }
            val name = parts[0]
            val gid =
                when {
                    name == "root" -> 0
                    name == APP_USER_NAME -> {
                        hasApp = true
                        appGid
                    }
                    else -> {
                        val cur = parts[2].toIntOrNull()
                        when {
                            name == interactiveUser && 1000 !in used && 1000 != appGid -> {
                                used.add(1000)
                                1000
                            }
                            cur != null && cur != 0 && cur != appGid && cur !in used -> {
                                used.add(cur)
                                cur
                            }
                            else -> alloc()
                        }
                    }
                }
            parts[2] = gid.toString()
            out.add(parts.joinToString(":"))
        }
        if (!hasApp) out.add("$APP_USER_NAME:x:$appGid:")
        return out.joinToString("\n")
    }

    /**
     * Doplní /etc/shadow o řádek pro [APP_USER_NAME] (zamčené heslo), pokud chybí.
     * Číselná pole NEMĚNÍ — ve shadow je `parts[2]` počet dní od poslední změny
     * hesla, NE uid (starý kód ho mylně přepisoval na uid appky).
     */
    fun ensureShadowUser(content: String): String {
        val lines = content.split("\n")
        if (lines.any { it.startsWith("$APP_USER_NAME:") }) return content
        val trimmed = content.trimEnd('\n')
        val prefix = if (trimmed.isEmpty()) "" else trimmed + "\n"
        return prefix + "$APP_USER_NAME:!:19000:0:99999:7:::"
    }

    fun setupProotEnvironment(
        context: Context,
        rootfsDirName: String = "nh/distro/kali",
        mountStorage: Boolean = false,
        customCommand: String? = null,
        hasRoot: Boolean = false,
        isDockerImage: Boolean = false,
        bootMode: String = DEFAULT_BOOT_MODE, // D=default (full), I=isolated, M=minimal
    ): ProotConfig {
        val rootDir = context.filesDir
        val rootfsDir = File(rootDir, rootfsDirName)
        val homeDir = File(rootfsDir, "root")
        val tmpDir = File(rootDir, "tmp")

        // Host-side nástroje (mimo proot) pro kontext com.linux_core: adresáře
        // files/usr/{bin,lib} musí existovat PŘED deployem binárek z assets
        // (aplikace sem nasadí host nástroje). Vytváříme je zde (fáze deploy,
        // spouští se při každém startu kontejneru) — idempotentně.
        //
        // USR_TOOLS_VERSION: version-gate — staré glibc buildy (rseq → SIGSYS
        // na hostu) se musí při bumpu smazat a nasadit znovu (Bionic). Bez
        // tohohle by deploy-only-if-missing nechal na zařízení navždy rozbité
        // binárky i po APK updatu. usr/lib drží jen případné host-side .so
        // (aktuálně prázdné).
        val hostPrefixBinDir = File(rootDir, "usr/bin")
        val hostPrefixLibDir = File(rootDir, "usr/lib")
        hostPrefixBinDir.mkdirs()
        hostPrefixLibDir.mkdirs()
        deployDir(context, "usr/bin", File(rootDir, "usr/bin"), executable = true, version = USR_TOOLS_VERSION)
        deployDir(context, "usr/lib", File(rootDir, "usr/lib"), executable = false, version = USR_TOOLS_VERSION)
        // Bionic zsh (+ ncurses, terminfo, pluginy) a ~/.zshrc pro host shell. Musí běžet
        // PO deployDir: version gate tam usr/bin i usr/lib maže, zsh se pak nasadí znovu.
        deployZshHost(context, rootDir)

        // Static proot/loader do usr/bin (kanonické jméno pro boot skript Fáze 2)
        val suffix = detectArchSuffix()
        deployArchBinaries(context, suffix)

        // Cleanup legacy linux-x11 (libXlorie.so z Termux-X11 + wrapper skript).
        // Byl to JNI knihovna bez main, nesel spustit samostatne; desktop jede
        // na Xvfb. Na starych instalacich ale zustal v usr/{bin,lib} (~20 MB).
        removeLegacyLinuxX11(hostPrefixBinDir, hostPrefixLibDir)

        // Migrace layoutu: staré cesty (kali-arm64, filesDir/bin) → nh/distro + usr/bin
        RootfsManager.ensureMigrated(context)

        // Manifest docker image z ROOTFS-for-proot (/.nh/manifest). Docker image
        // nejsou Debian: bez NH_INTEGRATION=full do nich nenasazujeme debianí
        // bootstrap/entrypoint/zshrc/profil (přepisovaly entrypoint skriptu
        // a na apk/pacman/xbps distrech nemohly fungovat).
        val manifest = if (isDockerImage) readRootfsManifest(rootfsDir) else emptyMap()
        val appIntegration = !isDockerImage || manifest["NH_INTEGRATION"] == "full"
        val isMusl = manifest["NH_LIBC"] == "musl"

        // Docker image: jen mount pointy. Vytváření bin/lib/... by na image
        // s absolutními symlinky (bin -> /usr/bin) sahalo přes symlink na host.
        val criticalDirs =
            if (isDockerImage) {
                listOf("dev", "proc", "sys", "tmp", "root")
            } else {
                listOf(
                    "system",
                    "dev",
                    "proc",
                    "sys",
                    "tmp",
                    "root",
                    "sdcard",
                    "bin",
                    "usr/bin",
                    "usr/sbin",
                    "sbin",
                    "lib",
                    "lib64",
                    "usr/lib",
                    "etc",
                    "dev/bus/usb",
                )
            }
        for (dirName in criticalDirs) {
            val dir = File(rootfsDir, dirName)
            if (!dir.exists()) dir.mkdirs()
            dir.setReadable(true, false)
            dir.setWritable(true, false)
            dir.setExecutable(true, false)
        }

        if (!homeDir.exists()) homeDir.mkdirs()
        if (!tmpDir.exists()) tmpDir.mkdirs()

        updateResolvConf(context, rootfsDir)

        val setupDoneFile = File(homeDir, ".setup_done")
        val distroId =
            when {
                isDockerImage -> "docker:${rootfsDirName.substringAfterLast("/")}"
                rootfsDirName.contains("parrot") -> "parrot"
                else -> "kali"
            }

        /**
         * Vytvoří fake sysdata a shm adresáře pro daný distro (proot-distro style).
         * Boot skript je následně binduje do /proc a /dev/shm.
         */
        fun setupFakeSysdata(
            context: Context,
            rootfsDir: File,
            distroId: String,
        ) {
            val sysdataDir = File(context.filesDir, "nh/sysdata/$distroId")
            val shmDir = File(context.filesDir, "nh/shm/$distroId")
            sysdataDir.mkdirs()
            shmDir.mkdirs()

            // Fake /proc files (Android blocks/limits these)
            File(sysdataDir, "loadavg").writeText("0.0 0 0 0 0\n")
            File(sysdataDir, "stat").writeText("cpu  0 0 0 0 0 0 0 0 0 0\n")
            File(sysdataDir, "uptime").writeText("${System.currentTimeMillis() / 1000} 0\n")
            File(sysdataDir, "vmstat").writeText("")

            // Fake /proc/sys/* directory structure
            File(sysdataDir, "sysctl/net").mkdirs()
            File(sysdataDir, "sysctl/kernel").mkdirs()
            File(sysdataDir, "sysctl/fs").mkdirs()

            Log.i(TAG, "Prepared sysdata/shm: $sysdataDir $shmDir")
        }

        /**
         * Opraví běžné rootfs permission/problémy:
         * - /etc je adresář (ne symlink)
         * - resolv.conf, hosts jsou čitelné/zapisovatelné
         * - passwd/group/shadow jsou writable (pro UID/GID fixupy)
         */
        fun fixRootfsPermissions(
            context: Context,
            rootfsDir: File,
        ) {
            val etcDir = File(rootfsDir, "etc")
            if (!etcDir.exists()) {
                etcDir.mkdirs()
                return
            }

            // Ensure /etc is a directory (not a symlink)
            if (Files.isSymbolicLink(etcDir.toPath())) {
                Log.w(TAG, "/etc is a symlink, removing and recreating as directory")
                etcDir.delete()
                etcDir.mkdirs()
            }

            // Fix resolv.conf
            val resolvConf = File(etcDir, "resolv.conf")
            if (resolvConf.exists()) {
                resolvConf.setReadable(true, false)
                resolvConf.setWritable(true, false)
            }

            // Fix hosts
            val hosts = File(etcDir, "hosts")
            if (hosts.exists()) {
                hosts.setReadable(true, false)
                hosts.setWritable(true, false)
            }

            // Ensure passwd/group/shadow are writable (for UID/GID fixup)
            for (name in listOf("passwd", "group", "shadow", "gshadow")) {
                val f = File(etcDir, name)
                if (f.exists()) {
                    f.setReadable(true, false)
                    f.setWritable(true, false)
                }
            }

            Log.i(TAG, "Fixed rootfs permissions: resolv.conf, hosts, passwd/group")
        }

        /**
         * Sjednotí identitu guest účtů s hostem (com.linux_core) bez slévání uid:
         * právě jeden účet ([APP_USER_NAME]) nese reálné uid aplikace, root zůstává
         * 0:0 a ostatní účty mají rozlišitelná uid, takže `su <uživatel>` přepne
         * na správného uživatele a app-vlastněné soubory mají jméno, ne číslo.
         * Vlastní transformaci dělají čisté funkce [remapPasswdContent] /
         * [remapGroupContent] / [ensureShadowUser] (viz jejich unit testy).
         */
        fun fixUidGidMapping(
            context: Context,
            rootfsDir: File,
        ) {
            val appUid = android.os.Process.myUid()
            val appGid = appUid
            val etcDir = File(rootfsDir, "etc")
            if (!etcDir.exists()) return
            // Docker image nebootstrapuje debianí účet → žádný interaktivní uživatel.
            val interactiveUser = if (distroId.startsWith("docker:")) null else distroId

            fun rewrite(name: String, transform: (String) -> String) {
                val f = File(etcDir, name)
                if (!f.exists()) return
                try {
                    val raw = f.readText()
                    if (raw.isBlank()) return
                    var fixed = transform(raw)
                    if (!fixed.endsWith("\n")) fixed += NL
                    f.writeText(fixed)
                    f.setReadable(true, false)
                    f.setWritable(true, false)
                } catch (e: Exception) {
                    Log.w(TAG, "fixUidGid $name: ${e.message}")
                }
            }

            rewrite("passwd") { remapPasswdContent(it, appUid, appGid, interactiveUser) }
            rewrite("group") { remapGroupContent(it, appGid, interactiveUser) }
            rewrite("shadow") { ensureShadowUser(it) }

            Log.i(TAG, "UID/GID mapping fixed: appUid=$appUid, interactiveUser=$interactiveUser, appUser=$APP_USER_NAME")
        }

        // Fáze 2: sysdata/shm + rootfs permission fixupy
        setupFakeSysdata(context, rootfsDir, distroId)
        fixRootfsPermissions(context, rootfsDir)
        fixUidGidMapping(context, rootfsDir)

        File(homeDir, ".hushlogin").apply { if (!exists()) createNewFile() }

        if (appIntegration) deployZshrc(context, rootfsDir, distroId)

        // VZDY vytvorime .bootstrap_required pokud .setup_done neexistuje
        // (stary .setup_done z nekompletniho bootstrapu nesmi blokovat dalsi pokus)
        if (appIntegration && !setupDoneFile.exists()) {
            val bootstrapRequired = File(homeDir, ".bootstrap_required")
            try {
                if (!bootstrapRequired.exists()) {
                    bootstrapRequired.createNewFile()
                    Log.i(TAG, "Fresh install detected, created .bootstrap_required")
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to create bootstrap sentinel: ${e.message}")
            }
            setupDoneFile.delete()
        }

        if (appIntegration) {
            createMasterScript(homeDir, distroId, hasRoot)
            createEntrypointScript(context, homeDir)
        }
        deployVpnHelpDocument(context, homeDir)
        if (appIntegration) deployWelcomeProfile(context, rootfsDir, distroId)
        val userHomeDir = File(rootfsDir, "home/$distroId")
        if (userHomeDir.exists()) {
            deployVpnHelpDocument(context, userHomeDir)
        }
        deployApiScripts(context, rootfsDir)
        if (appIntegration) deployShareHook(rootfsDir)

        if (!isMusl) fixLdLinuxSymlinks(context, rootfsDir)
        // Marker aktivního distra — su_daemon re-entry (boot -- cmd) ho čte,
        // když NH_DISTRO env není nastavený.
        val nhDir = File(rootDir, "nh")
        if (!nhDir.exists()) nhDir.mkdirs()
        // nh/share: prompt snapshoty guest proměnné SHARE (sdílení odkazů).
        // Guest do nich píše přes bind app data dir; `files/ipc` ani
        // `files/share` nejdou použít — mají na zařízení mód 000.
        File(nhDir, "share").mkdirs()
        try {
            File(nhDir, ".active_distro").writeText(distroId)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to write .active_distro: ${e.message}")
        }

        // Env proměnné pro boot skript (mount options, extra bindy)
        val rootPrefs = context.getSharedPreferences("root_settings", Context.MODE_PRIVATE)
        // Extra bindy jdou na nativní cesty (guest vidí hostitelskou cestu 1:1).
        // Bind, který boot v daném módu už přidal (např. /system v D), boot
        // vynechá v dedupe_binds. /dev a /sys jsou bindnuté vždy, takže
        // /dev/bus/usb ani /sys/class/bluetooth samostatný bind nepotřebují.
        val extraMounts =
            buildString {
                if (rootPrefs.getBoolean("bind_system", true)) append(" -b /system")
                if (rootPrefs.getBoolean("bind_vendor", false)) append(" -b /vendor")
                if (rootPrefs.getBoolean("bind_tmp", false)) append(" -b /data/local/tmp")
                // Gadget g2 ovládání: configfs musí být v guestu vidět pod sudo
                // (su_daemon re-entry) na stejné cestě jako na hostu, aby skripty
                // modulu custom_usb_g2_setup fungovaly bez úprav.
                if (rootPrefs.getBoolean("bind_usb", true) && File("/config/usb_gadget").exists()) {
                    append(" -b /config/usb_gadget")
                }
                if (rootPrefs.getBoolean("bind_bluetooth", false)) append(" -b /data/misc/bluetooth")
                if (rootPrefs.getBoolean("bind_app", true)) append(" -b /data/user/0/com.linux_core")
                if (rootPrefs.getBoolean("bind_aiapp", false)) append(" -b /data/user/0/com.kali.aiassistant")
                // /data is only readable under real root (DAC + SELinux), so this
                // mount is useful inside a sudo session (su_daemon re-entry), not
                // in the plain app-UID session. Docker (Termux) image má vlastní
                // /data/data/com.termux v rootfs — nativní bind /data by ho zakryl.
                if (rootPrefs.getBoolean("bind_data", false) && !isDockerImage) append(" -b /data")
            }

        val (nhIsolated, nhMinimal) = bootModeFlags(bootMode)
        val mountStorageFlag = if (mountStorage) "1" else "0"
        val fakeSysFlag = if (rootPrefs.getBoolean("bind_fake_sys", true)) "1" else "0"
        val sharedTmp = rootPrefs.getBoolean("shared_tmp", false)
        // CPU pin (ikona CPU na kartě distra): boot přišpendlí proot + guest na
        // jedno rychlé jádro — ptrace výměna na jednom jádru je 3–5× rychlejší.
        val cpuPinFlag = if (loadCpuPin(context, distroId)) "1" else "0"
        // Manuální override jádra (`nh cpu core <N>`) — null = automatika
        // (boot spočítá cpu_pick_core() sám). Nastavená hodnota jde do
        // NH_CPU_PIN_CORE, kterou `cpu_pin_apply()` v boot skriptu čte jako
        // prioritní před vlastní heuristikou.
        val cpuPinCore = loadCpuPinCore(context, distroId)
        // Per-distro volba elf_loader vs. proot-real (NH_LOADER, Task 4/5):
        // unset = loader zapnutý, "0" = opt-out na proot-real.
        val loaderFlag = loaderEnvValue(loadLoaderEnabled(context, distroId))

        // `sudo` inside the guest is handled by su_daemon, which exec()s this
        // same boot script under real root. That child inherits only the
        // daemon's environment, so it never sees the variables built below.
        // Persisting them lets boot reconstruct the session settings for the
        // sudo path (see the NH_ENV_FROM_APP guard in the boot script).
        try {
            File(nhDir, "root_env").writeText(
                buildString {
                    append("# generated by ProotManager from root_settings - do not edit\n")
                    append("NH_ISOLATED='").append(nhIsolated).append("'\n")
                    append("NH_MINIMAL='").append(nhMinimal).append("'\n")
                    append("NH_FAKE_SYS='").append(fakeSysFlag).append("'\n")
                    append("NH_MOUNT_STORAGE='").append(mountStorageFlag).append("'\n")
                    append("NH_SHARED_TMP='").append(if (sharedTmp) "1" else "0").append("'\n")
                    append("NH_CPU_PIN='").append(cpuPinFlag).append("'\n")
                    if (cpuPinCore != null) {
                        append("NH_CPU_PIN_CORE='").append(cpuPinCore).append("'\n")
                    }
                    // LX_PROOT_BIN se NEpíše — boot si ji dopočítá z $PREFIX sám.
                    append("NH_LOADER='").append(loaderFlag).append("'\n")
                    append("NH_EXTRA_MOUNTS='").append(extraMounts.replace("'", "'\\''")).append("'\n")
                }
            )
        } catch (e: Exception) {
            Log.w(TAG, "Failed to write root_env: ${e.message}")
        }

        val envVars =
            mutableListOf(
                "NH_MOUNT_STORAGE=$mountStorageFlag",
                "NH_EXTRA_MOUNTS=$extraMounts",
                "NH_DISTRO=$distroId",
                "NH_ISOLATED=$nhIsolated",
                "NH_MINIMAL=$nhMinimal",
                // NH_FAKE_SYS=0 -> guest sees the real /proc + /sys (Frida et al.)
                "NH_FAKE_SYS=$fakeSysFlag",
                "NH_BOOT_MODE=$bootMode",
                "NH_CPU_PIN=$cpuPinFlag",
                "NH_LOADER=$loaderFlag",
                // The variables above are authoritative for this session, so
                // boot must not fall back to nh/root_env.
                "NH_ENV_FROM_APP=1",
            )
        if (cpuPinCore != null) {
            envVars.add("NH_CPU_PIN_CORE=$cpuPinCore")
        }
        // DEFAULT (neizolovaný) mód: předej Android env z host procesu, aby v guestu
        // fungovaly bionic binárky (linker64, ART) a nástroje čtoucí
        // ANDROID_ROOT/DATA (viz docs/proot-cmd-mod.md, sekce DEFAULT).
        if (nhIsolated == "0") {
            envVars.addAll(androidHostEnv())
        }

        // Příkaz: boot <distro> [-- <customCommand>]
        // Docker: boot docker <imageName>
        val bootScript = File(rootDir, "usr/bin/boot")
        val fullCommand = mutableListOf("/system/bin/sh", bootScript.absolutePath)
        if (sharedTmp) fullCommand.add("--shared-tmp")
        if (isDockerImage) {
            fullCommand.add("docker")
            // rootfsDirName = "nh/distro/docker/<imageName>"
            val imageName = rootfsDirName.substringAfterLast("/")
            if (imageName.isNotEmpty() && imageName != "docker") {
                fullCommand.add(imageName)
            }
        } else {
            fullCommand.add(distroId)
        }
        if (!customCommand.isNullOrEmpty()) {
            fullCommand.add(customCommand)
        }

        val prootBin = File(context.filesDir, "usr/bin/proot")
        // Cross-app bind (bind_aiapp): com.linux_core and com.kali.aiassistant
        // share a UID via android:sharedUserId, so the app already has access to
        // that data dir and PRoot binds it inside the app's mount namespace --
        // NO host root (su -c) needed. The guest stays in the app UID (PRoot `-0`
        // fake-root). If the bind source is ever inaccessible, PRoot warns
        // ("can't sanitize binding") and continues without it.
        val finalCommand = fullCommand
        return ProotConfig(
            command = finalCommand.toTypedArray(),
            cwd = rootDir.absolutePath,
            env = envVars.toTypedArray(),
            prootPath = prootBin.absolutePath,
            rootfsDir = rootfsDir.absolutePath,
        )
    }

    /**
     * Rozbalí `assets/zsh.tgz` (bionic zsh 5.9, ncurses, terminfo, pluginy; cesty v archivu
     * jsou `data/user/0/com.linux_core/files/...`) do filesDir a nasadí náš host zshrc
     * z `assets/zshrc.host`. **Uživatelův `~/.zshrc` se NEPŘEPISUJE** — náš obsah jde vedle
     * do `~/.zshrc.temp` a při každé reálné změně přibude řádek do `~/changelog.zshrc`.
     * Marker `usr/.zsh_host` drží md5 archivu; když chybí `usr/bin/zsh`
     * (např. wipe z deployDir), rozbalí se znovu. @Synchronized: setupProotEnvironment
     * běží souběžně z více vláken; bez zámku se dvě extrakce prali o tytéž symlinky.
     */
    @Synchronized
    private fun deployZshHost(
        context: Context,
        rootDir: File,
    ) {
        try {
            val hash = assetMd5(context, "zsh.tgz")
            val marker = File(rootDir, "usr/.zsh_host")
            val zsh = File(rootDir, "usr/bin/zsh")
            val upToDate = zsh.exists() && marker.exists() && marker.readText().trim() == hash
            if (!upToDate) {
                val prefix = "data/user/0/com.linux_core/files/"
                val rootCanon = rootDir.canonicalPath + File.separator
                var files = 0
                TarArchiveInputStream(
                    GzipCompressorInputStream(BufferedInputStream(context.assets.open("zsh.tgz"))),
                ).use { tar ->
                    while (true) {
                        val e = tar.nextEntry ?: break
                        val name = e.name.removePrefix("./")
                        if (!name.startsWith(prefix)) continue
                        val rel = name.removePrefix(prefix).trimEnd('/')
                        if (rel.isEmpty()) continue
                        val target = File(rootDir, rel)
                        if (!target.absoluteFile.normalize().path.startsWith(rootCanon)) continue
                        when {
                            e.isDirectory -> target.mkdirs()
                            e.isSymbolicLink -> {
                                target.parentFile?.mkdirs()
                                Files.deleteIfExists(target.toPath())
                                Files.createSymbolicLink(target.toPath(), Paths.get(e.linkName))
                            }
                            e.isLink -> {
                                val src = File(rootDir, e.linkName.removePrefix("./").removePrefix(prefix))
                                if (src.isFile) {
                                    target.parentFile?.mkdirs()
                                    Files.copy(src.toPath(), target.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
                                }
                            }
                            else -> {
                                target.parentFile?.mkdirs()
                                Files.deleteIfExists(target.toPath())
                                target.outputStream().use { tar.copyTo(it) }
                                target.setReadable(true, false)
                                target.setExecutable((e.mode and 0b001_001_001) != 0, false)
                                files++
                            }
                        }
                    }
                }
                marker.writeText(hash)
                Log.i(TAG, "deployZshHost: rozbaleno $files souborů (zsh.tgz $hash)")
            }
            deployHostZshrcTemp(context, rootDir)
        } catch (e: Exception) {
            Log.e(TAG, "deployZshHost failed: ${e.message}")
        }
    }

    /**
     * Nasadí náš host zshrc (`assets/zshrc.host`) **vedle** uživatelova rc jako `~/.zshrc.temp`,
     * takže se uživatelův `~/.zshrc` nikdy nepřepíše (uživatel si `.zshrc.temp` může sám
     * sourcovat nebo mergnout). Jen když se obsah reálně změní (md5), přepíše se `.zshrc.temp`
     * a přibude řádek do `~/changelog.zshrc` (append-only, komentářové řádky — neškodné i kdyby
     * je něco sourcnulo).
     */
    private fun deployHostZshrcTemp(
        context: Context,
        rootDir: File,
    ) {
        val tempRc = File(rootDir, ".zshrc.temp")
        val newHash = assetMd5(context, "zshrc.host")
        val curHash = if (tempRc.exists() && tempRc.length() > 0L) fileMd5(tempRc) else ""
        if (curHash == newHash) {
            Log.i(TAG, "deployHostZshrcTemp: .zshrc.temp beze změny (md5=$newHash)")
            return
        }
        tempRc.delete()
        context.assets.open("zshrc.host").use { input ->
            tempRc.outputStream().use { output -> input.copyTo(output) }
        }
        tempRc.setReadable(true, false)
        val ts = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US).format(java.util.Date())
        File(rootDir, "changelog.zshrc").appendText(
            "# $ts  nasazen ~/.zshrc.temp (md5=$newHash, ${tempRc.length()} B) — uzivateluv ~/.zshrc nedotcen\n",
        )
        Log.i(TAG, "deployHostZshrcTemp: .zshrc.temp aktualizován (md5=$newHash), changelog.zshrc doplněn")
    }

    private fun deployDir(
        context: Context,
        assetDir: String,
        targetDir: File,
        executable: Boolean,
        version: String = "",
    ) {
        val names =
            try {
                context.assets.list(assetDir)
            } catch (e: Exception) {
                null
            }
        val hasAssets = !names.isNullOrEmpty()

        // Version gate: při změně verze host nástrojů smaž staré binárky, i když
        // existují (jinak by deploy-only-if-missing nechal na zařízení navždy
        // staré glibc/rseq rozbité verze). Marker .version se píše i pro prázdné
        // assetDir (usr/lib) — staré soubory se tak taky uklidí.
        if (version.isNotEmpty()) {
            val marker = File(targetDir, ".version")
            val current = if (marker.exists()) marker.readText().trim() else ""
            if (current != version) {
                Log.i(TAG, "deployDir $assetDir: version '$current' -> '$version' — wiping $targetDir")
                targetDir.deleteRecursively()
                targetDir.mkdirs()
            }
        }
        if (!hasAssets) return

        for (name in names) {
            // proot/loader artefakty v assets/usr/bin se nasazuji cilene
            // (deployArchBinaries -> $PREFIX/bin/{proot,loader}). Genericky
            // deployDir by je zbytecne kopiroval i pod arch jmenem (~2 MB navic).
            if (name.startsWith("proot-static-") || name.startsWith("loader-static-")) {
                continue
            }
            val target = File(targetDir, name)
            try {
                if (name == "elf_loader") {
                    deployDevOverridable(context, "$assetDir/$name", target, executable)
                } else {
                    deployIfChanged(context, "$assetDir/$name", target, executable)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to deploy host tool $assetDir/$name: ${e.message}")
            }
        }
        if (version.isNotEmpty()) {
            File(targetDir, ".version").writeText(version)
        }
    }

    private fun assetMd5(
        context: Context,
        assetPath: String,
    ): String {
        val md = MessageDigest.getInstance("MD5")
        context.assets.open(assetPath).use { input ->
            val buffer = ByteArray(8192)
            var read: Int
            while (input.read(buffer).also { read = it } >= 0) {
                md.update(buffer, 0, read)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /** MD5 souboru na disku (protějšek assetMd5 pro nasazený cíl). */
    private fun fileMd5(file: File): String {
        val md = MessageDigest.getInstance("MD5")
        file.inputStream().use { input ->
            val buffer = ByteArray(8192)
            var read: Int
            while (input.read(buffer).also { read = it } >= 0) {
                md.update(buffer, 0, read)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /**
     * Deploy asset only if its content differs from what is already deployed.
     * Hash se počítá z ASSETU i z CÍLE na disku — binárka je sama sobě
     * podpisem, žádný sidecar `<target>.md5` se neukládá. Případný legacy
     * sidecar z dřívějška se při deployi uklidí.
     */
    /**
     * Nasazení pro binárky, které uživatel při vývoji ručně nahrazuje (elf_loader):
     * `deployIfChanged` by testovací verzi při každém startu přepsal assetem. Tady si
     * pamatujeme md5 naposledy nasazeného assetu (`.<jméno>.md5` vedle binárky) a
     * přepíšeme jen když APK přinese JINÝ asset (nebo binárka či marker chybí).
     * Ručně nakopírovaná verze tak přežije restarty i reinstalaci APK se stejným assetem.
     */
    private fun deployDevOverridable(
        context: Context,
        assetPath: String,
        target: File,
        executable: Boolean,
    ) {
        val assetHash = assetMd5(context, assetPath)
        val marker = File(target.parentFile, ".${target.name}.md5")
        val deployed = if (marker.exists()) marker.readText().trim() else ""
        if (target.exists() && target.length() > 0L && deployed == assetHash) {
            if (executable) target.setExecutable(true, false)
            Log.i(TAG, "Keep $target (asset beze změny, případná ruční verze zůstává)")
            return
        }
        deployIfChanged(context, assetPath, target, executable)
        marker.writeText(assetHash)
    }

    private fun deployIfChanged(
        context: Context,
        assetPath: String,
        target: File,
        executable: Boolean = false,
    ) {
        val newHash = assetMd5(context, assetPath)
        val currentHash =
            if (target.exists() && target.length() > 0L) {
                fileMd5(target)
            } else {
                ""
            }

        // Legacy cleanup: staré sidecar soubory `<target>.md5`.
        File(target.absolutePath + ".md5").takeIf { it.exists() }?.delete()

        if (currentHash == newHash) {
            if (executable) target.setExecutable(true, false)
            Log.i(TAG, "Skip $target (hash unchanged)")
            return
        }

        target.delete()
        context.assets.open(assetPath).use { input ->
            target.outputStream().use { output -> input.copyTo(output) }
        }
        if (executable) target.setExecutable(true, false)
        target.setReadable(true, false)
        Log.i(TAG, "Deployed $target ($assetPath, md5=$newHash, ${target.length()} B)")
    }

    /**
     * Detekce architektury podle Build.SUPPORTED_ABIS (spolehlivější než
     * odvozování z názvu rootfs adresáře, který se mění s novým layoutem).
     */
    private fun detectArchSuffix(): String =
        when {
            android.os.Build.SUPPORTED_ABIS.any { it == "arm64-v8a" } -> "aarch64"
            android.os.Build.SUPPORTED_ABIS.any { it == "armeabi-v7a" } -> "arm"
            android.os.Build.SUPPORTED_ABIS.any { it == "x86_64" } -> "x86_64"
            else -> "i686"
        }

    /**
     * Android env z host procesu (+ fallback cesty) — jen pro DEFAULT mód.
     * Bionic binárky (linker64/ART) potřebují ANDROID_ROOT/DATA
     * a spol.; app proces je má, ale PTY session dostává jen [ProotConfig.env],
     * takže je musíme předat explicitně.
     */
    private fun androidHostEnv(): List<String> {
        val fallbacks =
            mapOf(
                "ANDROID_ROOT" to "/system",
                "ANDROID_DATA" to "/data",
                "ANDROID_ART_ROOT" to "/apex/com.android.art",
                "ANDROID_I18N_ROOT" to "/apex/com.android.i18n",
                "ANDROID_TZDATA_ROOT" to "/apex/com.android.tzdata",
                "EXTERNAL_STORAGE" to "/sdcard",
            )
        val out = mutableListOf<String>()
        for ((key, fb) in fallbacks) {
            val v = System.getenv(key) ?: fb
            if (v.isNotEmpty()) out.add("$key=$v")
        }
        // Classpath jen když ho host má (jinak by guest dostal prázdno).
        for (key in listOf("BOOTCLASSPATH", "DEX2OATBOOTCLASSPATH")) {
            System.getenv(key)?.takeIf { it.isNotEmpty() }?.let { out.add("$key=$it") }
        }
        return out
    }

    /**
     * Odstrani pozustatky mrtveho linux-x11 (libXlorie.so + wrapper skript)
     * z host prefixu. Bezpecne: soubory uz nejsou v assets a nikdo je nespousti.
     */
    private fun removeLegacyLinuxX11(
        usrBin: File,
        usrLib: File,
    ) {
        val legacy =
            listOf(
                File(usrBin, "linux-x11"),
                File(usrBin, "linux-x11.md5"),
                File(usrLib, "linux-x11"),
                File(usrLib, "linux-x11.md5"),
            )
        for (f in legacy) {
            if (f.exists()) {
                val n = f.length()
                if (f.delete()) {
                    Log.i(TAG, "Removed legacy linux-x11 artifact: ${f.absolutePath} ($n B)")
                } else {
                    Log.w(TAG, "Failed to remove legacy linux-x11: ${f.absolutePath}")
                }
            }
        }
    }

    /**
     * Deploy arch-specific binarek do usr/bin.
     * Jen STATICKE buildy: assets/usr/bin/proot-static-$suffix a
     * assets/usr/bin/loader-static-$suffix (layout 2026-09-18).
     * Dynamicke fallbacky (proot-$suffix, loader-$suffix, libtalloc-$suffix.so)
     * byly odstraneny z repa 2026-09-08 a talloc je do proot-static slinkovan
     * staticky (libtalloc.a, viz tools/modal_build.py).
     *
     * Deploy je HASH-GATED (`deployIfChanged`): hash assetu vs. hash cile na
     * disku (zadny sidecar `.md5`). Existence-only check by po APK updatu
     * nechal na zarizeni navzdy starou binarku.
     */
    private fun deployArchBinaries(
        context: Context,
        suffix: String,
    ) {
        val usrBin = File(context.filesDir, "usr/bin")
        usrBin.mkdirs()

        val realTargetName = prootTargetName(suffix)
        deployArchAsset(context, "usr/bin/proot-static-$suffix", File(usrBin, realTargetName))
        deployArchAsset(context, "usr/bin/loader-static-$suffix", File(usrBin, "loader"))

        if (usesLoaderSymlink(suffix)) {
            deployProotLoaderSymlink(usrBin)
        }
    }

    /**
     * Nasadí `$PREFIX/bin/proot` jako symlink na `elf_loader` (aarch64).
     * `elf_loader` musí v tomto okamžiku už existovat — `deployDir("usr/bin")`
     * ho nasazuje dřív (viz [setupProotEnvironment]).
     *
     * Idempotentní migrace: na zařízeních s předchozí verzí APK na téhle cestě
     * leží reálná proot binárka (regulérní soubor). Při KAŽDÉM startu ověříme,
     * že `proot` je symlink mířící na `elf_loader` — pokud ne (regulérní
     * soubor, nebo symlink jinam), cíl smažeme a vytvoříme znovu.
     * `Os.symlink` na existující cestu skončí EEXIST, proto se maže předem.
     *
     * Pokud symlink selže (nepodporovaný FS, EPERM, ...), zalogujeme a
     * nasadíme reálný proot i jako `proot` — appka má jet dnešním (pomalejším,
     * ale funkčním) chováním, ne skončit bez proot binárky vůbec.
     */
    private fun deployProotLoaderSymlink(usrBin: File) {
        val prootLink = File(usrBin, "proot")
        val loaderTarget = File(usrBin, "elf_loader")

        val alreadyOk =
            try {
                val currentTarget = android.system.Os.readlink(prootLink.absolutePath)
                prootLink.exists() && currentTarget == loaderTarget.name
            } catch (_: Exception) {
                false
            }
        if (alreadyOk) {
            Log.d(TAG, "proot symlink -> elf_loader uz existuje, nic nedelam")
            return
        }

        if (prootLink.exists() || isSymlink(prootLink)) {
            if (!prootLink.delete()) {
                Log.w(TAG, "deployProotLoaderSymlink: nepodarilo se smazat stary ${prootLink.absolutePath}")
            }
        }

        try {
            android.system.Os.symlink(loaderTarget.name, prootLink.absolutePath)
            Log.i(TAG, "Nasazen symlink ${prootLink.absolutePath} -> ${loaderTarget.name}")
        } catch (e: Exception) {
            Log.e(TAG, "deployProotLoaderSymlink: symlink selhal (${e.message}), fallback na realny proot i jako 'proot'", e)
            val realProot = File(usrBin, "proot-real")
            try {
                realProot.copyTo(prootLink, overwrite = true)
                prootLink.setExecutable(true, false)
                prootLink.setReadable(true, false)
            } catch (copyEx: Exception) {
                Log.e(TAG, "deployProotLoaderSymlink: i fallback kopie selhala: ${copyEx.message}", copyEx)
            }
        }
    }

    /** True, pokud [file] existuje jako symlink (i rozbity, mimo cil). */
    private fun isSymlink(file: File): Boolean =
        try {
            val path = file.toPath()
            Files.isSymbolicLink(path)
        } catch (_: Exception) {
            false
        }

    /**
     * Nasadí jeden arch asset (proot/loader), pokud se jeho md5 liší od
     * naposledy nasazeného. Chybějící asset pro dané ABI jen zaloguje a
     * ponechá, co už na zařízení je.
     */
    private fun deployArchAsset(
        context: Context,
        asset: String,
        target: File,
    ) {
        val assetExists =
            try {
                context.assets.open(asset).close()
                true
            } catch (_: Exception) {
                false
            }
        if (!assetExists) {
            if (target.exists() && target.length() > 0L) {
                target.setExecutable(true, false)
                Log.d(TAG, "deployArchBinaries: asset $asset nedostupny - ponechavam ${target.name}")
            } else {
                Log.e(TAG, "deployArchBinaries: zadny kandidat pro ${target.name} ($asset) neexistuje!")
            }
            return
        }
        deployIfChanged(context, asset, target, executable = true)
    }

    private fun updateResolvConf(
        context: Context,
        rootfsDir: File,
    ) {
        try {
            val etcDir = File(rootfsDir, "etc")
            if (!etcDir.exists()) etcDir.mkdirs()
            val resolvConf = File(etcDir, "resolv.conf")

            val dnsList = mutableListOf<String>()
            val connectivityManager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
            if (connectivityManager != null) {
                val activeNetwork = connectivityManager.activeNetwork
                if (activeNetwork != null) {
                    val linkProperties = connectivityManager.getLinkProperties(activeNetwork)
                    if (linkProperties != null) {
                        for (dns in linkProperties.dnsServers) {
                            val ip = dns.hostAddress
                            if (!ip.isNullOrEmpty() && !ip.contains(":")) {
                                dnsList.add(ip)
                            }
                        }
                    }
                }
            }

            // DNS sítě umí na dotazy z guestu vracet REFUSED (ověřeno 2026-10-12:
            // apt/apk/xbps „Temporary failure resolving“), proto vždy fallback.
            // glibc i musl při REFUSED/timeoutu zkusí další server; glibc čte
            // jen první 3 (MAXNS) → 1 síťový + 2 záložní.
            val sharedPrefs = context.getSharedPreferences("vpn_settings", Context.MODE_PRIVATE)
            val customDns = sharedPrefs.getString("vpn_dns", "8.8.8.8") ?: "8.8.8.8"
            val servers =
                (dnsList.take(1) + listOf(customDns, "8.8.8.8", "1.1.1.1"))
                    .filter { it.isNotBlank() }
                    .distinct()
                    .take(3)

            val content = servers.joinToString("\n") { "nameserver $it" } + "\n"
            // Symlink (Ubuntu: -> ../run/systemd/resolve/stub-resolv.conf) by
            // writeText následoval do neexistující cesty → guest bez DNS.
            if (java.nio.file.Files.isSymbolicLink(resolvConf.toPath())) resolvConf.delete()
            resolvConf.writeText(content)
            resolvConf.setReadable(true, false)
            resolvConf.setWritable(true, false)
            Log.i(TAG, "Dynamically updated resolv.conf with DNS servers: $servers")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to update resolv.conf: ${e.message}")
        }
    }

    /**
     * Shell snippet: UTF-8 locale self-heal (generate if missing + set for all
     * login shells). Idempotent — locale GEN bezi jen jednou (sentinel), zatímco
     * /etc/default/locale + /etc/profile.d/nethunter-locale.sh se dotáhnou vždy,
     * aby bash/zsh login shell dostaly LANG/LC_CTYPE=C.UTF-8 (POSIX fallback pryč).
     */
    private fun buildLocaleFix(): String =
        buildString {
            appendLine("# === [NetHunter] UTF-8 locale fix ===")
            appendLine("mkdir -p /etc /etc/profile.d")
            appendLine("if [ ! -f /etc/.nethunter_locale_done ]; then")
            appendLine("    if [ -f /etc/locale.gen ]; then")
            appendLine("        grep -q 'C.UTF-8' /etc/locale.gen 2>/dev/null || printf 'C.UTF-8 UTF-8\\n' >> /etc/locale.gen")
            appendLine("        grep -q 'en_US.UTF-8' /etc/locale.gen 2>/dev/null || printf 'en_US.UTF-8 UTF-8\\n' >> /etc/locale.gen")
            appendLine("    else")
            appendLine("        printf 'C.UTF-8 UTF-8\\nen_US.UTF-8 UTF-8\\n' > /etc/locale.gen 2>/dev/null || true")
            appendLine("    fi")
            appendLine("    if command -v locale-gen >/dev/null 2>&1; then")
            appendLine("        locale-gen C.UTF-8 en_US.UTF-8 >/dev/null 2>&1 || true")
            appendLine("    elif command -v localedef >/dev/null 2>&1; then")
            appendLine("        localedef -i C -f UTF-8 C.UTF-8 >/dev/null 2>&1 || true")
            appendLine("        localedef -i en_US -f UTF-8 en_US.UTF-8 >/dev/null 2>&1 || true")
            appendLine("    fi")
            appendLine("    touch /etc/.nethunter_locale_done 2>/dev/null || true")
            appendLine("fi")
            appendLine("# /etc/default/locale doplnit jen pokud chybi/je prazdne (neresetujem uzivatelovo nastaveni)")
            appendLine("if [ ! -s /etc/default/locale ] || ! grep -q '^LANG=' /etc/default/locale 2>/dev/null; then")
            appendLine("    if command -v update-locale >/dev/null 2>&1; then")
            appendLine("        update-locale LANG=C.UTF-8 LC_CTYPE=C.UTF-8 >/dev/null 2>&1 || true")
            appendLine("    else")
            appendLine("        printf 'LANG=C.UTF-8\\nLC_CTYPE=C.UTF-8\\n' > /etc/default/locale 2>/dev/null || true")
            appendLine("    fi")
            appendLine("fi")
            appendLine("cat > /etc/profile.d/nethunter-locale.sh << 'NLOC_EOF'")
            appendLine("# NetHunter: UTF-8 locale pro vsechny login shelly (bash/zsh/sh)")
            appendLine("export LANG=C.UTF-8")
            appendLine("export LC_CTYPE=C.UTF-8")
            appendLine("NLOC_EOF")
            appendLine("chmod 644 /etc/profile.d/nethunter-locale.sh 2>/dev/null || true")
            appendLine("export LANG=C.UTF-8")
            appendLine("export LC_CTYPE=C.UTF-8")
        }

    /**
     * Shell snippet: smaze automaticky nastavene (uzivateli nezname) hesla
     * (root + distro user) a zajisti zapisovatelny /etc/shadow, aby `passwd`
     * slo nastavit nove heslo. Deletion bezi JEN jednou (sentinel), aby se
     * uzivatelovo pozdeji zvolene heslo pri kazde session nesmazalo.
     * Misto setuid `passwd` (PRoot/fake-root ho rozbiji -> "System error")
     * se password hash vymaze primo pres sed do /etc/shadow.
     * @param users prostorkem oddeleny seznam uzivatelu (null = root kali parrot)
     */
    private fun buildPasswordFix(users: String?): String =
        buildString {
            appendLine("# === [NetHunter] Password fix: smazat auto-hesla + zapisovatelny /etc/shadow ===")
            appendLine("chmod 600 /etc/shadow /etc/gshadow 2>/dev/null || true")
            appendLine("chmod 644 /etc/passwd /etc/group 2>/dev/null || true")
            appendLine("if [ ! -f /etc/.nethunter_password_reset_done ]; then")
            appendLine("    for u in ${users ?: "root kali parrot"}; do")
            appendLine("        if id \"\$u\" >/dev/null 2>&1; then")
            appendLine(
                "            awk -F: -v u=\"\$u\" 'BEGIN{OFS=\":\"} $1==u{$2=\"\"} {print}' /etc/shadow > /tmp/.nh_shadow 2>/dev/null && cat /tmp/.nh_shadow > /etc/shadow 2>/dev/null; rm -f /tmp/.nh_shadow",
            )
            appendLine("        fi")
            appendLine("    done")
            appendLine("    touch /etc/.nethunter_password_reset_done 2>/dev/null || true")
            appendLine("fi")
        }

    private fun createMasterScript(
        homeDir: File,
        distroId: String,
        hasRoot: Boolean,
    ) {
        val masterFile = File(homeDir, "bootstrap.sh")
        val script =
            StringBuilder().apply {
                append("#!/bin/bash").append(NL)
                append("export PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin").append(NL)
                append("export TMPDIR=/tmp").append(NL)
                append("export DEBIAN_FRONTEND=noninteractive").append(NL)
                append("export DEBCONF_NOWARNINGS=yes").append(NL)
                append(buildLocaleFix()).append(NL)
                append("echo '[*] BOOTSTRAP STARTING...'").append(NL)
                append("rm -f /var/lib/dpkg/lock* /var/cache/apt/archives/lock /var/lib/apt/lists/lock 2>/dev/null || true").append(NL)
                append("chmod 777 /var/cache/apt/archives/partial 2>/dev/null || true").append(NL)
                append("# Self-heal dpkg stavu: po reinstalaci/chybe muze byt /var/lib/dpkg").append(NL)
                append("# nepripsatelny (status-old: Permission denied). PRoot fake-root mapuje root->appUID,").append(NL)
                append("# takze staci zajistit vlastnika + owner-write.").append(NL)
                append(
                    "chown root:root /var/lib/dpkg /var/lib/dpkg/status /var/lib/dpkg/status-old /var/lib/dpkg/available /var/lib/dpkg/diversions /var/lib/dpkg/statoverride 2>/dev/null || true",
                ).append(NL)
                append(
                    "chmod u+rw /var/lib/dpkg/status* /var/lib/dpkg/available /var/lib/dpkg/diversions /var/lib/dpkg/statoverride 2>/dev/null || true",
                ).append(NL)
                append("# DNS resolv.conf is dynamically managed by host app").append(NL)
                append("# Base ParrotOS /usr/bin/perl is a directory, breaking debconf Perl shebang.").append(NL)
                append("# Replace confmodule with dummy no-op shell functions during bootstrap.").append(NL)
                append("if [ -f /usr/share/debconf/confmodule ] && [ ! -f /usr/share/debconf/confmodule.bak ]; then").append(NL)
                append("  cp /usr/share/debconf/confmodule /usr/share/debconf/confmodule.bak").append(NL)
                append("  cat > /usr/share/debconf/confmodule << 'ENDCONF'").append(NL)
                append("db_version() { return 0; }").append(NL)
                append("db_input() { return 0; }").append(NL)
                append("db_go() { return 0; }").append(NL)
                append("db_get() { RET=''; return 0; }").append(NL)
                append("db_set() { return 0; }").append(NL)
                append("db_subst() { return 0; }").append(NL)
                append("db_fset() { return 0; }").append(NL)
                append("db_reset() { return 0; }").append(NL)
                append("db_stop() { return 0; }").append(NL)
                append("db_metaget() { return 0; }").append(NL)
                append("db_register() { return 0; }").append(NL)
                append("db_purge() { return 0; }").append(NL)
                append("ENDCONF").append(NL)
                append("  echo '[*] Replaced debconf confmodule with dummy (no Perl needed)'").append(NL)
                append("fi").append(NL)

                if (distroId == "kali") {
                    append(
                        "echo 'deb [trusted=yes] https://kali.download/kali kali-rolling main contrib non-free non-free-firmware' > /etc/apt/sources.list",
                    ).append(NL)
                } else {
                    append(
                        "echo 'deb [trusted=yes] https://deb.parrot.sh/parrot parrot main contrib non-free' > /etc/apt/sources.list",
                    ).append(NL)
                    append("mkdir -p /etc/apt/trusted.gpg.d").append(NL)
                    append("if command -v curl >/dev/null 2>&1; then").append(NL)
                    append(
                        "  curl -sSL -o /etc/apt/trusted.gpg.d/parrot-archive-key.asc https://archive.parrotsec.org/parrot/misc/archive.gpg 2>/dev/null || true",
                    ).append(NL)
                    append("elif command -v wget >/dev/null 2>&1; then").append(NL)
                    append(
                        "  wget -qO /etc/apt/trusted.gpg.d/parrot-archive-key.asc https://archive.parrotsec.org/parrot/misc/archive.gpg 2>/dev/null || true",
                    ).append(NL)
                    append("fi").append(NL)
                }

                if (!hasRoot) {
                    append(
                        "for cmd in systemctl service update-rc.d invoke-rc.d dpkg-preconfigure setcap sysctl udevadm modprobe dmidecode systemd-detect-virt resolvconf dpkg-realpath systemd-sysusers systemd-tmpfiles journalctl; do",
                    ).append(NL)
                    append("  for prefix in /usr/sbin /sbin /usr/bin /bin; do").append(NL)
                    append("    path=\"\$prefix/\$cmd\"").append(NL)
                    append("    dpkg-divert --add --local --rename --divert \"\$path.distrib\" \"\$path\" 2>/dev/null || true").append(NL)
                    append("    ln -sf /bin/true \"\$path\" 2>/dev/null || true").append(NL)
                    append("  done").append(NL)
                    append("done").append(NL)
                }

                append("mkdir -p /etc/dpkg/dpkg.cfg.d").append(NL)
                append("echo 'force-unsafe-io' > /etc/dpkg/dpkg.cfg.d/force-unsafe-io").append(NL)
                append("mkdir -p /etc/apt/apt.conf.d").append(NL)
                append("echo 'DPkg::options { \"--force-unsafe-io\"; };' > /etc/apt/apt.conf.d/force-unsafe-io").append(NL)

                append("apt update 2>&1 || true").append(NL)
                append("# Fix /lib64 -> usr/lib64 before usrmerge, otherwise base-files preinst fails").append(NL)
                append("if [ -d /lib64 ] && [ -d /usr/lib64 ]; then").append(NL)
                append("  if cmp -s /lib64/ld-linux-aarch64.so.1 /usr/lib64/ld-linux-aarch64.so.1 2>/dev/null; then").append(NL)
                append("    rm /lib64/ld-linux-aarch64.so.1 2>/dev/null").append(NL)
                append("    rmdir /lib64 2>/dev/null").append(NL)
                append("    ln -sf usr/lib64 /lib64").append(NL)
                append("    echo '[*] Fixed /lib64 -> usr/lib64 symlink'").append(NL)
                append("  fi").append(NL)
                append("fi").append(NL)
                append("echo '[*] Installing core packages...'").append(NL)
                append("BOOTSTRAP_CORE_OK=0").append(NL)
                append(
                    "if apt install -y --allow-unauthenticated usrmerge perl zsh zsh-syntax-highlighting zsh-autosuggestions curl git sudo python3 python3-pip dropbear dropbear-bin 2>&1; then",
                ).append(NL)
                append("  BOOTSTRAP_CORE_OK=1").append(NL)
                append("  echo '[*] Core packages installed OK'").append(NL)
                append("else").append(NL)
                append("  echo '[!] WARNING: apt install failed — bootstrap bude zopakovan pri pristim startu'").append(NL)
                append("fi").append(NL)
                // Restore debconf confmodule (real Perl now installed, debconf should work)

                append("if [ -f /usr/share/debconf/confmodule.bak ] && [ ! -f /usr/share/debconf/confmodule ]; then").append(NL)
                append("  mv /usr/share/debconf/confmodule.bak /usr/share/debconf/confmodule").append(NL)
                append("  echo '[*] Restored debconf confmodule'").append(NL)
                append("fi").append(NL)
                append("echo '[*] Fixing any half-configured packages...'").append(NL)
                append("if dpkg --configure -a 2>&1; then").append(NL)
                append("  BOOTSTRAP_CORE_OK=1").append(NL)
                append("else").append(NL)
                append("  BOOTSTRAP_CORE_OK=0").append(NL)
                append("  echo '[!] WARNING: dpkg --configure -a failed — bootstrap bude zopakovan pri pristim startu'").append(NL)
                append("fi").append(NL)
                append("SHELL_BIN=/bin/bash").append(NL)
                append(
                    "if command -v zsh >/dev/null 2>&1; then SHELL_BIN=/usr/bin/zsh; echo '[*] zsh installed OK'; else echo '[!] WARNING: zsh install failed, using bash fallback'; fi",
                ).append(NL)
                append("echo '[*] Installing Python packages (requests, scapy)...'").append(NL)
                append("# Try pip3 first, fall back to python3 -m pip, with break-system-packages detection").append(NL)
                append("PIP_CMD=\"\"").append(NL)
                append("if command -v pip3 >/dev/null 2>&1; then").append(NL)
                append("  PIP_CMD=pip3").append(NL)
                append("elif command -v python3 >/dev/null 2>&1 && python3 -m pip --version >/dev/null 2>&1; then").append(NL)
                append("  PIP_CMD=\"python3 -m pip\"").append(NL)
                append("fi").append(NL)
                append("if [ -n \"\$PIP_CMD\" ]; then").append(NL)
                append("  if \$PIP_CMD install --help 2>&1 | grep -q break-system-packages; then").append(NL)
                append("    \$PIP_CMD install --break-system-packages requests scapy 2>&1 || true").append(NL)
                append("  else").append(NL)
                append("    PIP_REQUIRE_VIRTUALENV=false \$PIP_CMD install requests scapy 2>&1 || true").append(NL)
                append("  fi").append(NL)
                append("else").append(NL)
                append("  echo '[!] WARNING: pip not found, skipping Python packages'").append(NL)
                append("fi").append(NL)

                val defaultUser = distroId
                append("id -u $defaultUser &>/dev/null || useradd -m -s \"\$SHELL_BIN\" $defaultUser 2>/dev/null || true").append(NL)
                append(buildPasswordFix(null)).append(NL)
                append("usermod -aG sudo $defaultUser 2>/dev/null || true").append(NL)
                append("mkdir -p /etc/sudoers.d").append(NL)
                append("echo '$defaultUser ALL=(ALL:ALL) NOPASSWD: ALL' > /etc/sudoers.d/$defaultUser").append(NL)
                append("chmod 0440 /etc/sudoers.d/$defaultUser").append(NL)

                append("echo '[*] Restoring clean NetHunter Zshrc configurations...'").append(NL)
                append("[ -f /etc/skel/.zshrc.nethunter ] && cp /etc/skel/.zshrc.nethunter /etc/skel/.zshrc").append(NL)
                append("[ -f /root/.zshrc.nethunter ] && cp /root/.zshrc.nethunter /root/.zshrc").append(NL)
                append(
                    "[ -f /etc/skel/.zshrc.nethunter ] && [ -d /home/$defaultUser ] && cp /etc/skel/.zshrc.nethunter /home/$defaultUser/.zshrc",
                ).append(NL)
                append("chown -R $defaultUser:$defaultUser /home/$defaultUser/.zshrc 2>/dev/null || true").append(NL)

                append("chsh -s \"\$SHELL_BIN\" root 2>/dev/null || true").append(NL)
                append("if [ \"\$BOOTSTRAP_CORE_OK\" = 1 ]; then").append(NL)
                append("  touch /root/.setup_done").append(NL)
                append("  echo '[+] BOOTSTRAP COMPLETE'").append(NL)
                append("else").append(NL)
                append("  echo '[!] BOOTSTRAP FAILED — .setup_done NEVYTVOREN, bootstrap se zopakuje pri pristim startu'").append(NL)
                append("  exit 1").append(NL)
                append("fi").append(NL)
            }.toString()
        masterFile.writeText(script)
        masterFile.setExecutable(true, false)
    }

    /**
     * Nasadí entrypoint.sh z assetu (`assets/entrypoint.sh`) do rootfs `homeDir`.
     * Skript je statický — locale fix, password fix i DNS (`printf`, ne `echo -e`) jsou
     * inlinované přímo v assetu, aby ProotManager nedržel stovky řádků shellu v Kotlinu.
     * (Ekvivalent `buildLocaleFix()`/`buildPasswordFix(null)`, které dál používá jen
     * `createMasterScript`.)
     */
    private fun createEntrypointScript(
        context: Context,
        homeDir: File,
    ) {
        val entryFile = File(homeDir, "entrypoint.sh")
        try {
            context.assets.open("entrypoint.sh").use { input ->
                entryFile.outputStream().use { output -> input.copyTo(output) }
            }
            entryFile.setExecutable(true, false)
            entryFile.setReadable(true, false)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to deploy entrypoint.sh from asset: ${e.message}")
        }
    }

    private fun fixLdLinuxSymlinks(
        context: Context,
        rootfsDir: File,
    ) {
        // talloc se do rootfs nekopiruje: proot-static je slinkovany staticky
        // s libtalloc.a (viz tools/modal_build.py, kontrola "still links
        // libtalloc dynamically"), takze zadny libtalloc.so.2 za behu neni
        // potreba. Puvodni talloc kopie (z jniLibs ery) byl mrtvy kod.
        // Fix bash/sh symlinks
        val paths = listOf("bin/sh", "bin/bash")
        for (relPath in paths) {
            val linkFile = File(rootfsDir, relPath)
            if (linkFile.exists() && Files.isSymbolicLink(linkFile.toPath())) {
                try {
                    val target = android.system.Os.readlink(linkFile.absolutePath)
                    val resolvedFile =
                        if (target.startsWith(
                                "/",
                            )
                        ) {
                            File(rootfsDir, target.substring(1)).canonicalFile
                        } else {
                            File(linkFile.parentFile, target).canonicalFile
                        }
                    if (resolvedFile.exists() && resolvedFile.isFile) {
                        linkFile.delete()
                        resolvedFile.copyTo(linkFile)
                        linkFile.setExecutable(true, false)
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "fixLdLinuxSymlinks failed for $relPath: ${e.message}")
                }
            }
        }
    }

    /**
     * `/etc/profile.d/nethunter-share.sh` — hook pro bash/sh login shelly,
     * který publikuje guest proměnnou `SHARE` appce (zsh má ekvivalent přímo
     * v `assets/zshrc.<distro>`).
     *
     * Appka (`ShareReceiverActivity`) spustí program z `SHARE` se sdíleným
     * odkazem jako argumentem. `/proc/<pid>/environ` je ale snapshot z
     * `execve()`, takže `export SHARE=…` v už běžícím shellu by nebyl vidět —
     * hook proto při každé ZMĚNĚ `SHARE`/`$PWD` zapíše stav do
     * `$NH_SHARE_DIR/$$`. Jen shell builtiny (`printf`), žádný fork ani
     * exec na prompt → nepřidává SELinux audit záznamy (viz AGENTS.md §13).
     *
     * Cílem je `filesDir/nh/share` viděná přes bind app data dir (pref
     * `bind_app`, default on). Když bind chybí, hook nic nedělá a appka spadne
     * na sken `/proc/<pid>/environ` (`ShareTargetResolver`).
     */
    private fun deployShareHook(rootfsDir: File) {
        val dir = File(rootfsDir, "etc/profile.d")
        try {
            if (!dir.exists()) dir.mkdirs()
            val target = File(dir, "nethunter-share.sh")
            val body =
                buildString {
                    appendLine("# NetHunter: publikuje \$SHARE appce (sdílení odkazů z Androidu)")
                    appendLine("# export SHARE=\"yt-dlp -P ~/dl\"  → sdílený odkaz spustí tenhle příkaz")
                    appendLine("nh_share_sync() {")
                    appendLine("    [ -n \"\$SHARE\" ] || return 0")
                    appendLine("    _nh_s=\"\$SHARE|\$PWD\"")
                    appendLine("    [ \"\$_nh_s\" = \"\$NH_SHARE_LAST\" ] && return 0")
                    appendLine("    if [ -z \"\$NH_SHARE_DIR\" ]; then")
                    appendLine("        for _nh_c in /data/data/com.linux_core/files/nh/share \\")
                    appendLine("                     /data/user/0/com.linux_core/files/nh/share; do")
                    appendLine("            [ -d \"\$_nh_c\" ] && { NH_SHARE_DIR=\"\$_nh_c\"; break; }")
                    appendLine("        done")
                    appendLine("    fi")
                    appendLine("    _nh_d=\"\$NH_SHARE_DIR\"")
                    appendLine("    [ -n \"\$_nh_d\" ] && [ -d \"\$_nh_d\" ] || return 0")
                    appendLine("    printf 'pid=%s\\ncwd=%s\\ncmd=%s\\ndistro=%s\\nsession=%s\\n' \\")
                    appendLine("        \"\$\$\" \"\$PWD\" \"\$SHARE\" \"\${NH_DISTRO:-}\" \"\${NETHUNTER_SESSION_ID:-}\" \\")
                    appendLine("        > \"\$_nh_d/\$\$\" 2>/dev/null && NH_SHARE_LAST=\"\$_nh_s\"")
                    appendLine("}")
                    appendLine("case \"\$PROMPT_COMMAND\" in")
                    appendLine("    *nh_share_sync*) ;;")
                    appendLine("    \"\") PROMPT_COMMAND=\"nh_share_sync\" ;;")
                    appendLine("    *) PROMPT_COMMAND=\"\$PROMPT_COMMAND; nh_share_sync\" ;;")
                    appendLine("esac")
                }
            // Jen při reálné změně — zbytečný zápis při každém startu session
            // je I/O na UFS, který se vyplatí nedělat (viz AGENTS.md §13).
            if (!target.exists() || target.readText() != body) {
                target.writeText(body)
                target.setReadable(true, false)
                Log.i(TAG, "deployShareHook: /etc/profile.d/nethunter-share.sh nasazen")
            }
        } catch (e: Exception) {
            Log.w(TAG, "deployShareHook failed: ${e.message}")
        }
    }

    private fun deployApiScripts(
        context: Context,
        rootfsDir: File,
    ) {
        val binDir = File(rootfsDir, "usr/local/bin")
        if (!binDir.exists()) binDir.mkdirs()

        val NL = "\n"

        val scripts =
            mapOf(
                "apt" to
                    buildString {
                        appendLine("#!/bin/sh")
                        appendLine("# NetHunter AI Operator APT Wrapper")
                        appendLine("export DEBIAN_FRONTEND=noninteractive")
                        appendLine("# Fix debconf syntax error if present")
                        appendLine("if [ -f /usr/share/debconf/confmodule ] && [ ! -f /usr/share/debconf/confmodule.bak ]; then")
                        appendLine("  cp /usr/share/debconf/confmodule /usr/share/debconf/confmodule.bak")
                        appendLine("  cat > /usr/share/debconf/confmodule << 'ENDCONF'")
                        appendLine("#!/bin/sh")
                        appendLine("RET=''")
                        appendLine("eval \"\$RET\"=\"")
                        appendLine("ENDCONF")
                        appendLine("fi")
                        appendLine("# Reinforce diversions for systemd tools if missing")
                        appendLine("for cmd in systemd-sysusers systemd-tmpfiles journalctl systemctl; do")
                        appendLine("  if [ -f /usr/bin/\$cmd ] && [ ! -L /usr/bin/\$cmd ]; then")
                        appendLine("    dpkg-divert --add --local --rename --divert /usr/bin/\$cmd.distrib /usr/bin/\$cmd 2>/dev/null")
                        appendLine("    ln -sf /bin/true /usr/bin/\$cmd 2>/dev/null")
                        appendLine("  fi")
                        appendLine("done")
                        appendLine("# Restore debconf confmodule if backup exists")
                        appendLine("if [ -f /usr/share/debconf/confmodule.bak ] && [ ! -f /usr/share/debconf/confmodule ]; then")
                        appendLine("  mv /usr/share/debconf/confmodule.bak /usr/share/debconf/confmodule")
                        appendLine("fi")
                        appendLine("# Fix half-configured packages")
                        appendLine("dpkg --configure -a 2>&1 || true")
                        appendLine("# Run real apt")
                        appendLine("exec /usr/bin/apt \"\$@\"")
                    },
                "apt-get" to
                    buildString {
                        appendLine("#!/bin/sh")
                        appendLine("# NetHunter AI Operator APT-GET Wrapper")
                        appendLine("export DEBIAN_FRONTEND=noninteractive")
                        appendLine("# Fix debconf syntax error if present")
                        appendLine("if [ -f /usr/share/debconf/confmodule ] && [ ! -f /usr/share/debconf/confmodule.bak ]; then")
                        appendLine("  cp /usr/share/debconf/confmodule /usr/share/debconf/confmodule.bak")
                        appendLine("  cat > /usr/share/debconf/confmodule << 'ENDCONF'")
                        appendLine("#!/bin/sh")
                        appendLine("RET=''")
                        appendLine("eval \"\$RET\"=\"")
                        appendLine("ENDCONF")
                        appendLine("fi")
                        appendLine("# Reinforce diversions for systemd tools if missing")
                        appendLine("for cmd in systemd-sysusers systemd-tmpfiles journalctl systemctl; do")
                        appendLine("  if [ -f /usr/bin/\$cmd ] && [ ! -L /usr/bin/\$cmd ]; then")
                        appendLine("    dpkg-divert --add --local --rename --divert /usr/bin/\$cmd.distrib /usr/bin/\$cmd 2>/dev/null")
                        appendLine("    ln -sf /bin/true /usr/bin/\$cmd 2>/dev/null")
                        appendLine("  fi")
                        appendLine("done")
                        appendLine("# Restore debconf confmodule if backup exists")
                        appendLine("if [ -f /usr/share/debconf/confmodule.bak ] && [ ! -f /usr/share/debconf/confmodule ]; then")
                        appendLine("  mv /usr/share/debconf/confmodule.bak /usr/share/debconf/confmodule")
                        appendLine("fi")
                        appendLine("# Fix half-configured packages")
                        appendLine("dpkg --configure -a 2>&1 || true")
                        appendLine("# Run real apt-get")
                        appendLine("exec /usr/bin/apt-get \"\$@\"")
                    },
                "vpn-bypass" to
                    StringBuilder().apply {
                        append("#!/bin/sh").append(NL)
                        append("if [ \$# -eq 0 ]; then").append(NL)
                        append("  echo \"Usage: vpn-bypass <command> [arguments...]\"").append(NL)
                        append("  exit 1").append(NL)
                        append("fi").append(NL)
                        append("export http_proxy=http://127.0.0.1:13339").append(NL)
                        append("export https_proxy=http://127.0.0.1:13339").append(NL)
                        append("export all_proxy=http://127.0.0.1:13339").append(NL)
                        append("export HTTP_PROXY=http://127.0.0.1:13339").append(NL)
                        append("export HTTPS_PROXY=http://127.0.0.1:13339").append(NL)
                        append("export ALL_PROXY=http://127.0.0.1:13339").append(NL)
                        append("echo \"[*] Executing in VPN bypass mode: \$@\"").append(NL)
                        append("exec \"\$@\"").append(NL)
                    }.toString(),
                "terminalmap" to
                    buildString {
                        appendLine("#!/system/bin/sh")
                        appendLine("# terminalmap wrapper — explicitní ld-linux + LD_LIBRARY_PATH pro glibc")
                        appendLine("# Proot nasazuje loader jako ld-linux fallback, ale pro glibc binary")
                        appendLine("# potřebujeme skutečný dynamic linker z rootfs.")
                        appendLine("")
                        appendLine("# Hledat ld-linux v rootfs (Kali/Parrot ho má v /lib/aarch64-linux-gnu/)")
                        appendLine(
                            "for ld in \"/lib/ld-linux-aarch64.so.1\" \"/lib64/ld-linux-aarch64.so.1\" \"/lib/aarch64-linux-gnu/ld-linux-aarch64.so.1\"; do",
                        )
                        appendLine("    if [ -x \"\$ld\" ]; then")
                        appendLine("        LDR=\"\$ld\"")
                        appendLine("        break")
                        appendLine("    fi")
                        appendLine("done")
                        appendLine("")
                        appendLine("BIN=\"/usr/local/bin/terminalmap.bin\"")
                        appendLine("[ ! -f \"\$BIN\" ] && BIN=\"/usr/bin/terminalmap\"")
                        appendLine("if [ -z \"\$LDR\" ] || [ ! -f \"\$BIN\" ]; then")
                        appendLine("    echo \"[-] terminalmap: binary or dynamic linker not found\" >&2")
                        appendLine("    exit 1")
                        appendLine("fi")
                        appendLine("")
                        appendLine("# LD_LIBRARY_PATH: rootfs lib (terminalmap je glibc dynamicky)")
                        appendLine(
                            "export LD_LIBRARY_PATH=\"/lib:/lib/aarch64-linux-gnu:/usr/lib:/usr/lib/aarch64-linux-gnu\"",
                        )
                        appendLine("exec \"\$LDR\" \"\$BIN\" \"\$@\"")
                    },
                "dcheck" to
                    StringBuilder().apply {
                        append("#!/bin/sh").append(NL)
                        append("if [ \$# -eq 0 ]; then").append(NL)
                        append("  echo \"Usage: dcheck <command> [arguments...]\"").append(NL)
                        append("  exit 1").append(NL)
                        append("fi").append(NL)
                        append("export http_proxy=http://127.0.0.1:13339").append(NL)
                        append("export https_proxy=http://127.0.0.1:13339").append(NL)
                        append("export all_proxy=http://127.0.0.1:13339").append(NL)
                        append("export HTTP_PROXY=http://127.0.0.1:13339").append(NL)
                        append("export HTTPS_PROXY=http://127.0.0.1:13339").append(NL)
                        append("export ALL_PROXY=http://127.0.0.1:13339").append(NL)
                        append("echo \"[*] Executing in VPN bypass mode (dcheck): \$@\"").append(NL)
                        append("exec \"\$@\"").append(NL)
                    }.toString(),
            )

        for ((name, content) in scripts) {
            val scriptFile = File(binDir, name)
            try {
                if (scriptFile.exists() && scriptFile.length() == content.length.toLong()) {
                    continue
                }
                scriptFile.writeText(content)
                scriptFile.setExecutable(true, false)
                scriptFile.setReadable(true, false)
                scriptFile.setWritable(true, false)
            } catch (e: Exception) {
                Log.e("ProotManager", "Failed to deploy API script $name: \${e.message}")
            }
        }

        // Deploy unified nh CLI from asset
        val nhFile = File(binDir, "nh")
        try {
            context.assets.open("nh").use { input ->
                nhFile.outputStream().use { output -> input.copyTo(output) }
            }
            nhFile.setExecutable(true, false)
            nhFile.setReadable(true, false)
            nhFile.setWritable(true, false)
            Log.i(TAG, "Deployed unified nh CLI (${nhFile.length()} bytes)")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to deploy nh CLI: ${e.message}")
        }

        // Deploy ashell escape script from asset
        val ashellFile = File(binDir, "ashell")
        try {
            context.assets.open("ashell").use { input ->
                ashellFile.outputStream().use { output -> input.copyTo(output) }
            }
            ashellFile.setExecutable(true, false)
            ashellFile.setReadable(true, false)
            ashellFile.setWritable(true, false)
            Log.i(TAG, "Deployed ashell escape script (${ashellFile.length()} bytes)")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to deploy ashell: ${e.message}")
        }

        // Deploy su/sudo UNIX socket IPC bridge
        deploySuBridge(context, rootfsDir)

        // Deploy shell_daemon (persistentní uid 2000 daemon) + jeho token
        deployShellDaemon(context)

        // Create backward-compat symlinks pointing to nh
        val compatNames =
            listOf(
                // nethunter-* compatibility
                "nethunter", // full name alias
                "nethunter-battery-status",
                "nethunter-toast",
                "nethunter-vibrate",
                "nethunter-tts-speak",
                "nethunter-clipboard-get",
                "nethunter-clipboard-set",
                "nethunter-notification",
                "nethunter-wifi-connectioninfo",
                "nethunter-wifi-control",
                "nethunter-cellinfo",
                "nethunter-location",
                "nethunter-map",
                "nethunter-terminalmap",
                "nethunter-battery-optimize",
                "nethunter-device-admin",
                "nethunter-volume",
                "nethunter-torch",
                "nethunter-log",
                "nethunter-speech-input",
                "nethunter-notifications-active",
                "nethunter-apps-usage",
                "nethunter-accessibility-hierarchy",
                "nethunter-fix-postinst",
                "nethunter-desktop",
                "nethunter-api",
                // VPN compatibility
                "vpn-cli",
                "vpn-on",
                "vpn-off",
                "vpn-bypass",
                "ignore-vpn",
                // old standalone
                "nethunter-agent-cli",
            )
        for (name in compatNames) {
            try {
                val link = File(binDir, name)
                if (!link.exists()) {
                    java.nio.file.Files.createSymbolicLink(link.toPath(), nhFile.toPath())
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed to create symlink $name: ${e.message}")
            }
        }

        val assetsToDeploy =
            listOf(
                // terminalmap: ELF se nasazuje jako .bin; wrapper skript
                // /usr/local/bin/terminalmap ho spouští přes rootfs ld-linux.
                // (Dřív obojí na 'terminalmap' → binárka přepsala wrapper a
                //  glibc ELF pod bionic bez ld-linux spadl.)
                "usr/bin/terminalmap" to "terminalmap.bin",
                "usr/bin/ifconfig" to "ifconfig",
                "scripts/vpn-log-viewer.py" to "vpn-log-viewer.py",
                "usb_bridge" to "usb_bridge",
                "usbtool" to "usbtool",
            )
        // Starý python agent (port 13338) nahradila appka Kali AI Assistant —
        // uklidit dříve nasazené kopie v guestu.
        for (stale in listOf("nethunter_agent.py", "ai-agent.py")) {
            try { File(binDir, stale).delete() } catch (_: Exception) {}
        }
        for ((assetName, targetName) in assetsToDeploy) {
            val destFile = File(binDir, targetName)
            try {
                context.assets.open(assetName).use { input ->
                    destFile.outputStream().use { output ->
                        input.copyTo(output)
                    }
                }
                destFile.setExecutable(true, false)
                destFile.setReadable(true, false)
                destFile.setWritable(true, true)    // jen vlastník (dříve world-writable)
                Log.i("ProotManager", "Successfully deployed guest helper: $targetName")
            } catch (e: Exception) {
                Log.e("ProotManager", "Failed to deploy P2P/AI asset script $targetName: ${e.message}")
            }
        }

        // Initialize USB bridge: create socket path INSIDE rootfs tmp
        // so it's visible from PRoot as /tmp/usb_bridge.sock
        val usbBridgeSocket = File(rootfsDir, "tmp/usb_bridge.sock")
        try {
            val parent = usbBridgeSocket.parentFile
            if (parent != null && !parent.exists()) parent.mkdirs()
            // Ensure the socket doesn't exist (bind will create it)
            usbBridgeSocket.delete()
            // Start the UDS server on this path (runs in app process)
            UsbFdExporter.start(usbBridgeSocket.absolutePath)
            Log.i(TAG, "USB bridge UDS configured at ${usbBridgeSocket.absolutePath}")
        } catch (e: Exception) {
            Log.w(TAG, "USB bridge UDS setup skipped: ${e.message}")
        }
    }

    /**
     * Deploy su_daemon host binary and su_wrapper guest binary for UNIX-socket privilege escalation.
     */
    private fun deploySuBridge(
        context: Context,
        rootfsDir: File,
    ) {
        // 0. Host ipc dir MUST exist BEFORE the PRoot container starts —
        //    boot script binds $FILES_DIR/ipc to /run/host_ipc. If the dir is
        //    created only later (in startDaemon), the bind is a dead mountpoint
        //    and the guest never sees the daemon socket.
        try {
            val hostIpcDir = File(context.filesDir, "ipc")
            if (!hostIpcDir.exists()) hostIpcDir.mkdirs()
            Log.i(TAG, "Ensured host ipc dir: ${hostIpcDir.absolutePath}")
        } catch (e: Exception) {
            Log.w(TAG, "Failed to create host ipc dir: ${e.message}")
        }

        val binDir = File(rootfsDir, "usr/local/bin")
        if (!binDir.exists()) binDir.mkdirs()

        // 1. Deploy su_wrapper to guest /usr/local/bin/su_wrapper
        var wrapperTarget: File? = null
        try {
            val wrapperTargetLocal = File(binDir, "su_wrapper")
            // Hash-gated deploy (asset MD5 vs. deployed MD5). Size-only comparison
            // missed rebuilt binaries of equal length (e.g. NDK r27d vs r28 — both
            // ~2.2 MB) and silently kept a stale, unexecutable wrapper in place.
            val wrapperNewHash = assetMd5(context, "su_wrapper")
            val wrapperCurHash =
                if (wrapperTargetLocal.exists() && wrapperTargetLocal.length() > 0L) {
                    fileMd5(wrapperTargetLocal)
                } else {
                    ""
                }
            val shouldDeploy = wrapperCurHash != wrapperNewHash
            if (shouldDeploy) {
                context.assets.open("su_wrapper").use { input ->
                    wrapperTargetLocal.outputStream().use { output -> input.copyTo(output) }
                }
                wrapperTargetLocal.setExecutable(true, false)
                wrapperTargetLocal.setReadable(true, false)
                Log.i(TAG, "Deployed su_wrapper binary (md5=$wrapperNewHash, ${wrapperTargetLocal.length()} bytes)")
            } else {
                Log.i(TAG, "Skip su_wrapper (hash unchanged: $wrapperNewHash)")
            }
            wrapperTarget = wrapperTargetLocal
        } catch (e: Exception) {
            Log.w(TAG, "su_wrapper asset not available: ${e.message}")
        }

        // 2. Install wrapper as /usr/local/bin/su and /usr/local/bin/sudo
        //    (symlinks to su_wrapper) so that 'sudo' / 'su' in the guest go
        //    through the daemon. Rename the original binaries to .orig so the
        //    wrapper can fall back when the daemon socket is unreachable.
        if (wrapperTarget != null && wrapperTarget!!.exists()) {
            val usrBin = File(rootfsDir, "usr/bin")
            for (name in listOf("su", "sudo")) {
                // 2a. Rename original if present. Musí to být idempotentní PŘI
                // KAŽDÉM startu, ne jen "poprvé" (!origBackup.exists()) — apt
                // umí `sudo`/`su` kdykoliv přeinstalovat jako závislost něčeho
                // jiného, čímž tiše obnoví /usr/bin/sudo a "odstíní" náš
                // wrapper (PATH ho najde dřív než /usr/local/bin/sudo). Bez
                // opětovného přejmenování při každém boot pak `sudo <cmd>`
                // běží pod fake-root PRootem bez skutečné eskalace — vypadá
                // to jako úspěch, ale na hostitelsky vlastněných cestách
                // (`/data/app`, …) selže s Permission denied. Přepiš `.orig`
                // vždy znovu, když `origBin` existuje (no-op, pokud už byl
                // přejmenovaný — pak origBin.exists() == false).
                val origBin = File(usrBin, name)
                val origBackup = File(usrBin, "$name.orig")
                if (origBin.exists()) {
                    try {
                        if (origBackup.exists()) origBackup.delete()
                        val ok = origBin.renameTo(origBackup)
                        Log.i(TAG, "Renamed /usr/bin/$name -> /usr/bin/$name.orig (ok=$ok)")
                    } catch (e: Exception) {
                        Log.w(TAG, "Failed to rename /usr/bin/$name: ${e.message}")
                    }
                }
                // Also handle /bin/su (Kali keeps su in /bin too)
                val binSu = File(rootfsDir, "bin/$name")
                val binSuBackup = File(rootfsDir, "bin/$name.orig")
                if (binSu.exists()) {
                    try {
                        if (binSuBackup.exists()) binSuBackup.delete()
                        val ok = binSu.renameTo(binSuBackup)
                        Log.i(TAG, "Renamed /bin/$name -> /bin/$name.orig (ok=$ok)")
                    } catch (e: Exception) {
                        Log.w(TAG, "Failed to rename /bin/$name: ${e.message}")
                    }
                }

                // 2b. Symlink wrapper into /usr/local/bin/$name
                val wrapperLink = File(binDir, name)
                try {
                    if (wrapperLink.exists()) wrapperLink.delete()
                    // Create symlink relative: su_wrapper
                    val created =
                        Runtime.getRuntime().exec(
                            arrayOf(
                                "/system/bin/ln",
                                "-s",
                                File(binDir, "su_wrapper").absolutePath,
                                wrapperLink.absolutePath,
                            ),
                        ).waitFor() == 0
                    if (created) {
                        Log.i(TAG, "Symlinked /usr/local/bin/$name -> su_wrapper")
                    } else {
                        // Fallback: copy the binary
                        wrapperTarget!!.copyTo(wrapperLink, overwrite = true)
                        wrapperLink.setExecutable(true, false)
                        Log.i(TAG, "Copied wrapper as /usr/local/bin/$name")
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to install /usr/local/bin/$name: ${e.message}")
                }
            }
        }

        // 3. Deploy su_daemon do usr/bin (host toolchain), ne do rootu filesDir.
        try {
            val daemonTarget = File(context.filesDir, "usr/bin/su_daemon")
            daemonTarget.parentFile?.mkdirs()
            // Migrace: ukliď starou binárku z rootu filesDir.
            File(context.filesDir, "su_daemon").takeIf { it.exists() }?.delete()
            // Hash-gated deploy (asset MD5 vs. deployed MD5) — see su_wrapper above.
            val daemonNewHash = assetMd5(context, "usr/bin/su_daemon")
            val daemonCurHash =
                if (daemonTarget.exists() && daemonTarget.length() > 0L) {
                    fileMd5(daemonTarget)
                } else {
                    ""
                }
            val shouldDeploy = daemonCurHash != daemonNewHash
            if (shouldDeploy) {
                context.assets.open("usr/bin/su_daemon").use { input ->
                    daemonTarget.outputStream().use { output -> input.copyTo(output) }
                }
                daemonTarget.setExecutable(true, false)
                daemonTarget.setReadable(true, false)
                Log.i(TAG, "Deployed su_daemon binary to host (md5=$daemonNewHash, ${daemonTarget.length()} bytes)")
            } else {
                Log.i(TAG, "Skip su_daemon (hash unchanged: $daemonNewHash)")
            }
        } catch (e: Exception) {
            Log.w(TAG, "su_daemon asset not available: ${e.message}")
        }
    }

    /**
     * Zajisti token pro `shell_daemon` v `nativeLibraryDir/libtoken.so`.
     * Binarka i token lezi v nativeLibraryDir (jniLibs + useLegacyPackaging),
     * takze je odtud precte a spusti `adb shell` (uid 2000). Zadny bind,
     * zadny filesDir — nahrazuje puvodni Shizuku server (odstranen 2026-09-19).
     */
    private fun deployShellDaemon(context: Context) {
        try {
            ShellDaemonClient.ensureToken(context)
            Log.i(TAG, "shell_daemon token ready: ${ShellDaemonClient.tokenFile(context).absolutePath}")
        } catch (e: Exception) {
            Log.w(TAG, "shell_daemon token deploy failed: ${e.message}")
        }
    }

    private fun deployZshrc(
        context: Context,
        rootfsDir: File,
        distroId: String,
    ) {
        val assetName = "zshrc.$distroId"
        val zshrcContent =
            try {
                context.assets.open(assetName).use { input ->
                    input.bufferedReader().use { it.readText() }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to read zshrc asset $assetName: ${e.message}")
                return
            }.replace("\r\n", "\n").replace("\r", "\n")

        // 1. Write to /etc/skel
        val skelDir = File(rootfsDir, "etc/skel")
        if (!skelDir.exists()) skelDir.mkdirs()
        File(skelDir, ".zshrc.nethunter").writeText(zshrcContent)
        val skelZshrc = File(skelDir, ".zshrc")
        if (!skelZshrc.exists()) {
            skelZshrc.writeText(zshrcContent)
        }

        // 2. Write to /root
        val rootHome = File(rootfsDir, "root")
        if (!rootHome.exists()) rootHome.mkdirs()
        File(rootHome, ".zshrc.nethunter").writeText(zshrcContent)
        val rootZshrc = File(rootHome, ".zshrc")
        if (!rootZshrc.exists()) {
            rootZshrc.writeText(zshrcContent)
        }

        // 3. Write to /home/$distroId (skip gracefully if home dir doesn't exist yet — bootstrap.sh handles first-time)
        try {
            val userHome = File(rootfsDir, "home/$distroId")
            val homeParent = userHome.parentFile
            if (homeParent != null && !homeParent.exists()) homeParent.mkdirs()
            if (!userHome.exists()) userHome.mkdirs()
            if (userHome.exists()) {
                File(userHome, ".zshrc.nethunter").writeText(zshrcContent)
                val userZshrc = File(userHome, ".zshrc")
                if (!userZshrc.exists()) {
                    userZshrc.writeText(zshrcContent)
                }
            } else {
                Log.w(TAG, "deployZshrc: /home/$distroId doesn't exist, will be handled by bootstrap.sh")
            }
        } catch (e: Exception) {
            Log.w(TAG, "deployZshrc: /home/$distroId write skipped (${e.message}), will be handled by bootstrap.sh")
        }
    }

    private fun deployVpnHelpDocument(
        context: Context,
        targetDir: File,
    ) {
        val helpFile = File(targetDir, "nethunter_docs.md")
        // Dokumentace se čte z assets/nethunter_docs.md (editace bez rekompilace
        // Kotlin zdrojáku; stačí obnovit asset a restartovat kontejner).
        val content: String? =
            try {
                context.assets.open("nethunter_docs.md").use { input ->
                    input.readBytes().toString(Charsets.UTF_8)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to read nethunter_docs.md from assets: ${e.message}")
                null
            }
        if (content == null) return
        try {
            helpFile.writeText(content)
            helpFile.setReadable(true, false)
            Log.i(TAG, "Created comprehensive manual at: ${helpFile.absolutePath}")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to write nethunter_docs.md: ${e.message}")
        }
    }

    private fun deployWelcomeProfile(
        context: Context,
        rootfsDir: File,
        distroId: String,
    ) {
        val profileDir = File(rootfsDir, "etc/profile.d")
        if (!profileDir.exists()) profileDir.mkdirs()

        val isParrot = distroId == "parrot"

        val profileScript =
            buildString {
                appendLine("#!/bin/sh")
                appendLine("# NetHunter AI Operator - Welcome (shown once per session)")
                appendLine("SENTINEL=\$HOME/.nethunter_welcome_shown")
                appendLine("if [ -f \"\$SENTINEL\" ]; then return 0 2>/dev/null || exit 0; fi")
                appendLine("touch \"\$SENTINEL\" 2>/dev/null")
                appendLine()

                // Text a barvy jsou v assetu motd-kali / motd-parrot (nasazuje se do
                // /etc/motd-<distro>) — jediný zdroj pravdy, žádná druhá kopie
                // nápovědy v Kotlinu.
                val motdName = if (isParrot) "motd-parrot" else "motd-kali"
                appendLine("echo \"\"")
                appendLine("[ -f /etc/$motdName ] && cat /etc/$motdName")
                appendLine("echo \"\"")
                appendLine("echo \"  \\033[0;90m     github.com/zombiegirlcz/kali_core_emulator\\033[0m\"")
                appendLine("echo \"\"")
            }

        val welcomeFile = File(profileDir, "nethunter-welcome.sh")
        try {
            welcomeFile.writeText(profileScript)
            welcomeFile.setExecutable(true, false)
            welcomeFile.setReadable(true, false)
            Log.i(TAG, "Deployed welcome profile: ${welcomeFile.absolutePath}")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to write nethunter-welcome.sh: ${e.message}")
        }

        val motdDir = File(rootfsDir, "etc")
        if (!motdDir.exists()) motdDir.mkdirs()

        // Deploy MOTD assets to guest /etc/
        context.assets.open("motd-kali").use { src -> File(motdDir, "motd-kali").outputStream().use { dst -> src.copyTo(dst) } }
        context.assets.open("motd-parrot").use { src -> File(motdDir, "motd-parrot").outputStream().use { dst -> src.copyTo(dst) } }

        val motd = StringBuilder()
        motd.append(NL)

        // Banner (logo + quick-help) je KOMPLETNE v assetu motd-kali / motd-parrot,
        // VCETNE ANSI barev (generuje tools/colorize_motd.py): logo kali 1;34
        // (modra) / parrot 1;33 (zluta), oddelovace 1;36, sekce 📡 1;32 s prikazy
        // 0;32, ostatni sekce 1;33 s prikazy 0;33, paticka 0;90.
        // Kotlin obsah jen zkopiruje 1:1 (zadne dalsi obarvovani - jinak by se
        // barvy zdvojily a prvni radek by mel dva ESC prefixy).
        val motdAsset = if (isParrot) "etc/motd-parrot" else "etc/motd-kali"
        motd.append(File(rootfsDir, motdAsset).readText())
        motd.append(NL)

        try {
            File(motdDir, "motd").writeText(motd.toString())
            Log.i(TAG, "Deployed /etc/motd for $distroId")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to write /etc/motd: ${e.message}")
        }
    }
}