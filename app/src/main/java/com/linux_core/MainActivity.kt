package com.linux_core

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Paint
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.linux_core.core.docker.DockerImageRef
import com.linux_core.core.rootfs.DEFAULT_BOOT_MODE
import com.linux_core.core.rootfs.RemoteDistroScript
import com.linux_core.core.rootfs.RemoteRootfsCatalog
import com.linux_core.core.rootfs.RootfsManager
import com.linux_core.core.rootfs.loadBootMode
import com.linux_core.core.rootfs.loadCpuPin
import com.linux_core.core.rootfs.saveCpuPin
import com.linux_core.core.rootfs.saveBootMode
import com.linux_core.ui.components.BootModeChip
import com.linux_core.ui.components.CpuPinToggle
import com.linux_core.ui.terminal.TerminalActivity
import com.linux_core.ui.theme.NethunteraioperatorTheme
import com.linux_core.ui.vpn.VpnCenterScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.random.Random

private fun hasAllFilesAccess(context: Context): Boolean {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        Environment.isExternalStorageManager()
    } else {
        androidx.core.content.ContextCompat.checkSelfPermission(
            context,
            android.Manifest.permission.READ_EXTERNAL_STORAGE,
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
    }
}

private fun requestAllFilesAccess(context: Context) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        try {
            val intent =
                Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                    data = Uri.parse("package:${context.packageName}")
                }
            context.startActivity(intent)
        } catch (e: Exception) {
            val intent = Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
            context.startActivity(intent)
        }
    } else {
        if (context is ComponentActivity) {
            androidx.core.app.ActivityCompat.requestPermissions(
                context,
                arrayOf(
                    android.Manifest.permission.READ_EXTERNAL_STORAGE,
                    android.Manifest.permission.WRITE_EXTERNAL_STORAGE,
                ),
                1001,
            )
        }
    }
}

class MainActivity : ComponentActivity() {
    @Deprecated("Deprecated in Java")
    @Suppress("DEPRECATION")
    override fun onActivityResult(
        requestCode: Int,
        resultCode: Int,
        data: Intent?,
    ) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 24 && resultCode == RESULT_OK) {
            val intent =
                Intent(this, com.linux_core.core.vpn.VpnCaptureService::class.java).apply {
                    action = com.linux_core.core.vpn.VpnCaptureService.ACTION_START
                }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(intent)
            } else {
                startService(intent)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        com.linux_core.security.CertificateManager.init(applicationContext)
        com.linux_core.core.device.ImmersiveMode.enterImmersive(this)

        // Layout migration: ensure old paths are moved to nh/distro + usr/bin before any rootfs access
        com.linux_core.core.rootfs.RootfsManager.ensureMigrated(applicationContext)

        // Deploy host-side tools (proot/loader/boot/nano/rsync/sed/rg) into files/usr/bin
        // so boot and PRoot launcher are available immediately after app start.
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                com.linux_core.core.rootfs.ProotManager.setupProotEnvironment(applicationContext)
            } catch (e: Exception) {
                Log.w("MainActivity", "Early ProotManager setup failed", e)
            }
        }

        com.linux_core.core.device.ShortcutHelper.registerShortcuts(this)
        com.linux_core.core.vpn.VpnLogManager.initialize(applicationContext)

        // Resume the background cron session whenever the app is opened.
        // After a force-stop / system kill, Android won't redeliver
        // BOOT_COMPLETED or a START_STICKY restart until the user manually
        // launches the app — so on open we bring the headless cron (PRoot)
        // session back here too. BackgroundBoot deduplicates internally
        // (launching flag + backgroundBootSessionId), so a parallel
        // BOOT_COMPLETED / START_STICKY race can't spawn a duplicate.
        val prefs = getSharedPreferences("vpn_settings", Context.MODE_PRIVATE)
        if (prefs.getBoolean("boot_autostart", true) &&
            com.linux_core.core.terminal.TerminalService.backgroundBootSessionId == null
        ) {
            com.linux_core.core.terminal.BackgroundBoot.start(applicationContext)
        }

        setContent {
            NethunteraioperatorTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = Color(0xFF07080A), // Deep cyber black
                ) {
                    MainScreen()
                }
            }
        }
    }
}

@Composable
fun MatrixBackground() {
    var time by remember { mutableStateOf(0f) }
    var lastFrameTime by remember { mutableStateOf(0L) }
    var delta by remember { mutableStateOf(0f) }

    LaunchedEffect(Unit) {
        while (true) {
            withFrameNanos { frameTime ->
                if (lastFrameTime == 0L) {
                    lastFrameTime = frameTime
                }
                delta = (frameTime - lastFrameTime) / 1_000_000_000f
                lastFrameTime = frameTime
                time += delta
            }
        }
    }

    val drops =
        remember {
            val pool = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789$+-*/=%#&_<>[]~"
            Array(150) {
                object {
                    var x = (Random.nextFloat() - 0.5f) * 3000f
                    var y = (Random.nextFloat() - 0.5f) * 3000f
                    var z = Random.nextFloat() * 1500f
                    var speed = 300f + Random.nextFloat() * 400f
                    var chars = CharArray(10 + Random.nextInt(15)) { pool.random() }
                    var updateTimer = Random.nextFloat()
                }
            }
        }

    val textPaint =
        remember {
            Paint().apply {
                color = android.graphics.Color.parseColor("#00FF41")
                typeface = Typeface.MONOSPACE
                textAlign = Paint.Align.CENTER
            }
        }

    val whitePaint =
        remember {
            Paint().apply {
                color = android.graphics.Color.WHITE
                typeface = Typeface.MONOSPACE
                textAlign = Paint.Align.CENTER
            }
        }

    val pool = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789$+-*/=%#&_<>[]~"

    Canvas(
        modifier = Modifier.fillMaxSize(),
    ) {
        // Clear entire canvas first to prevent ghost text from previous frames
        drawRect(color = Color(0xFF07080A), size = size)

        val currentDelta = delta
        val cx = size.width / 2
        val cy = size.height / 2
        val fov = 600f
        val maxZ = 1500f
        val camZ = time * 250f // Camera moves forward through the Matrix

        drawIntoCanvas { canvas ->
            val nativeCanvas = canvas.nativeCanvas

            for (i in drops.indices) {
                val drop = drops[i]

                // Update falling y
                drop.y += drop.speed * currentDelta
                if (drop.y > 1500f) {
                    drop.y = -1500f
                    drop.x = (Random.nextFloat() - 0.5f) * 3000f
                }

                // Update characters randomly
                drop.updateTimer -= currentDelta
                if (drop.updateTimer <= 0f) {
                    drop.updateTimer = 0.05f + Random.nextFloat() * 0.1f
                    drop.chars[Random.nextInt(drop.chars.size)] = pool.random()
                }

                // Calculate relative Z for 3D camera movement
                val dz = ((drop.z - camZ) % maxZ + maxZ) % maxZ

                if (dz < 10f || dz > maxZ - 10f) continue // Too close or too far to render

                val scale = fov / dz
                val pFontSize = Math.round(36f * scale).toFloat().coerceIn(10f, 120f)
                textPaint.textSize = pFontSize
                whitePaint.textSize = pFontSize

                val px = cx + drop.x * scale

                // Only draw if roughly within horizontal screen bounds
                if (px < -200f || px > size.width + 200f) continue

                for (j in drop.chars.indices) {
                    val charY = drop.y - j * 45f // vertical spacing in world space
                    val pCharY = cy + charY * scale

                    // Skip characters outside vertical bounds
                    if (pCharY < -100f || pCharY > size.height + 100f) continue

                    val alpha = 255 - (j * 255 / drop.chars.size)

                    if (j == 0) {
                        whitePaint.alpha = 255
                        nativeCanvas.drawText(drop.chars[j].toString(), px, pCharY, whitePaint)
                    } else {
                        textPaint.alpha = alpha
                        nativeCanvas.drawText(drop.chars[j].toString(), px, pCharY, textPaint)
                    }
                }
            }
        }
    }
}

/** Tlačítko v liště tabů hlavní obrazovky. */
@Composable
private fun androidx.compose.foundation.layout.RowScope.CyberTab(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier =
            Modifier
                .weight(1f)
                .clip(RoundedCornerShape(8.dp))
                .background(if (selected) Color(0xFF008F11) else Color.Transparent)
                .clickable(onClick = onClick)
                .padding(vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (selected) Color.White else Color.Gray,
                modifier = Modifier.size(14.dp),
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = label,
                color = if (selected) Color.White else Color.Gray,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
            )
        }
    }
}

/**
 * Rozbalovací sekce v tabu SETTINGS. Stav (otevřeno/zavřeno) se pamatuje
 * v SharedPreferences "ui_prefs" pod [key]; defaultně zavřeno.
 */
@Composable
private fun CollapsibleSection(
    key: String,
    title: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("ui_prefs", Context.MODE_PRIVATE) }
    var expanded by remember { mutableStateOf(prefs.getBoolean(key, false)) }
    Column(modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0x990B0D13))
                    .border(
                        1.dp,
                        if (expanded) Color(0xFF00FF41) else Color(0xFF1E2026),
                        RoundedCornerShape(10.dp),
                    ).clickable {
                        expanded = !expanded
                        prefs.edit().putBoolean(key, expanded).apply()
                    }.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = icon,
                    contentDescription = title,
                    tint = if (expanded) Color(0xFF00FF41) else Color.Gray,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = title,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (expanded) Color.White else Color.Gray,
                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                )
            }
            Icon(
                imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                contentDescription = if (expanded) "Collapse" else "Expand",
                tint = Color.Gray,
                modifier = Modifier.size(18.dp),
            )
        }
        if (expanded) {
            Spacer(modifier = Modifier.height(8.dp))
            content()
        }
    }
}

@Composable
private fun SectionHint(text: String) {
    Text(
        text = text,
        fontSize = 11.sp,
        color = Color.Gray,
        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
        modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
    )
}


@Composable
fun MainScreen() {
    val context = LocalContext.current
    val sharedPrefs = remember { context.getSharedPreferences("vpn_settings", Context.MODE_PRIVATE) }
    var selectedDistro by remember { mutableStateOf(RootfsManager.DISTROS[0]) }
    var isExtracted by remember(selectedDistro) { mutableStateOf(RootfsManager.isRootfsExtracted(context, selectedDistro)) }
    var downloadProgress by remember { mutableStateOf(0) }
    var isDownloading by remember { mutableStateOf(false) }
    var statusText by remember { mutableStateOf("") }
    var downloadJob by remember { mutableStateOf<Job?>(null) }
    var mountStorage by remember { mutableStateOf(sharedPrefs.getBoolean("mount_storage", false)) }
    var bootAutostart by remember { mutableStateOf(sharedPrefs.getBoolean("boot_autostart", true)) }
    val bootModes = remember { mutableStateMapOf<String, String>() }
    fun bootModeFor(distroId: String): String = bootModes[distroId] ?: DEFAULT_BOOT_MODE

    // CPU pin per distro (ikona CPU v pravém horním rohu karty), boot: NH_CPU_PIN
    val cpuPins = remember { mutableStateMapOf<String, Boolean>() }

    fun setCpuPin(
        distroId: String,
        enabled: Boolean,
    ) {
        cpuPins[distroId] = enabled
        saveCpuPin(context, distroId, enabled)
        Toast
            .makeText(
                context,
                if (enabled) "CPU pin ON: 1 rychlé jádro (od dalšího bootu)" else "CPU pin OFF: všechna jádra (od dalšího bootu)",
                Toast.LENGTH_SHORT,
            ).show()
    }
    LaunchedEffect(Unit) {
        bootModes["kali"] = loadBootMode(context, "kali", DEFAULT_BOOT_MODE)
        bootModes["parrot"] = loadBootMode(context, "parrot", DEFAULT_BOOT_MODE)
        bootModes["docker"] = loadBootMode(context, "docker", DEFAULT_BOOT_MODE)
        for (id in listOf("kali", "parrot", "docker")) cpuPins[id] = loadCpuPin(context, id)
    }
    val scope = rememberCoroutineScope()

    var showRestoreDialog by remember { mutableStateOf(false) }
    var backupFiles by remember { mutableStateOf<List<File>>(emptyList()) }
    val restorePicker =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.OpenDocument(),
        ) { uri ->
            if (uri == null) return@rememberLauncherForActivityResult
            downloadJob =
                scope.launch {
                    isDownloading = true
                    try {
                        statusText = "Restoring from selected file..."
                        downloadProgress = 0
                        isExtracted = false
                        RootfsManager.restoreRootfs(context, uri, selectedDistro).collect { pair ->
                            downloadProgress = pair.first
                            statusText = pair.second
                        }
                        isExtracted = true
                        Toast.makeText(context, "Restore complete!", Toast.LENGTH_LONG).show()
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        isExtracted = RootfsManager.isRootfsExtracted(context, selectedDistro)
                        throw e
                    } catch (e: Exception) {
                        isExtracted = RootfsManager.isRootfsExtracted(context, selectedDistro)
                        Toast.makeText(context, "Restore failed: ${e.message}", Toast.LENGTH_LONG).show()
                    } finally {
                        isDownloading = false
                        statusText = ""
                        downloadProgress = 0
                    }
                }
        }

    // Docker Hub custom image support
    var customDockerImage by remember { mutableStateOf("") }
    var dockerImageRef by remember { mutableStateOf<DockerImageRef?>(null) }
    var isPullingDocker by remember { mutableStateOf(false) }
    var dockerPullProgress by remember { mutableStateOf(0) }
    var dockerPullStatus by remember { mutableStateOf("") }
    var selectedDockerDir by remember { mutableStateOf<String?>(null) }
    var isDockerMode by remember { mutableStateOf(false) }
    // ashell: host shell pod UID appky (bez PRootu) — volba v katalogu Docker/rootfs dialogu
    var isAshellMode by remember { mutableStateOf(false) }
    var showDockerDialog by remember { mutableStateOf(false) }
    var showBackupDialog by remember { mutableStateOf(false) }
    var activeSessions by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    // Seznam všech existujících Docker/OCI image dirů (pro výběr v UI)
    var dockerImageDirs by remember { mutableStateOf<List<String>>(emptyList()) }
    // Remote distro scripts from zombiegirlcz/ROOTFS-for-proot (daily quick-start)
    var remoteRootfsEntries by remember { mutableStateOf<List<RemoteDistroScript>>(emptyList()) }
    // Bump po smazání docker rootfs — isPulled se čte z disku, Compose o změně jinak neví.
    var dockerFsTick by remember { mutableStateOf(0) }
    var isLoadingRemoteCatalog by remember { mutableStateOf(false) }
    var remoteCatalogError by remember { mutableStateOf<String?>(null) }

    var hasStoragePermission by remember { mutableStateOf(hasAllFilesAccess(context)) }
    var currentTab by remember { mutableStateOf("home") }
    var activeSessionCount by remember { mutableStateOf(0) }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer =
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    hasStoragePermission = hasAllFilesAccess(context)
                    activeSessionCount = com.linux_core.core.terminal.TerminalService.sessions.size
                    // Skenovat existující Docker image adresáře (nový layout nh/distro/docker + legacy)
                    val filesDir = context.filesDir
                    val newDockerDir = File(filesDir, "nh/distro/docker")
                    val newDockerDirs =
                        if (newDockerDir.isDirectory) {
                            newDockerDir.listFiles()?.filter { it.isDirectory }
                                ?.map { "nh/distro/docker/${it.name}" } ?: emptyList()
                        } else {
                            emptyList()
                        }
                    val legacyDockerDirs =
                        filesDir.listFiles()
                            ?.filter { it.isDirectory && (it.name.startsWith("docker-") || it.name.startsWith("oci-")) }
                            ?.map { it.name }
                            ?: emptyList()
                    val dirs = (newDockerDirs + legacyDockerDirs).sortedDescending()
                    dockerImageDirs = dirs
                    if (!isAshellMode && selectedDockerDir == null && dirs.isNotEmpty()) {
                        selectedDockerDir = dirs.first()
                        isDockerMode = true
                    }
                    // Fetch latest distro scripts from zombiegirlcz/ROOTFS-for-proot
                    if (remoteRootfsEntries.isEmpty() && !isLoadingRemoteCatalog && remoteCatalogError == null) {
                        isLoadingRemoteCatalog = true
                        scope.launch {
                            try {
                                val entries = RemoteRootfsCatalog.fetchDistroScripts(context).first()
                                remoteRootfsEntries = entries
                            } catch (e: Exception) {
                                remoteCatalogError = e.message ?: "GitHub fetch failed"
                            } finally {
                                isLoadingRemoteCatalog = false
                            }
                        }
                    }
                }
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    DisposableEffect(Unit) {
        onDispose { downloadJob?.cancel() }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // 3D Matrix Background Layer
        MatrixBackground()

        // Content Layer
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(24.dp),
            verticalArrangement = Arrangement.Top,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Cyber Tab Selector
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(bottom = 20.dp)
                        .background(Color(0xE60D0E15), RoundedCornerShape(12.dp))
                        .border(1.dp, Color(0x3300FF41), RoundedCornerShape(12.dp))
                        .padding(4.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CyberTab("DISTROS", Icons.Default.Terminal, currentTab == "home") { currentTab = "home" }
                Spacer(modifier = Modifier.width(4.dp))
                CyberTab("VPN", Icons.Default.Shield, currentTab == "vpn_center") { currentTab = "vpn_center" }
                Spacer(modifier = Modifier.width(4.dp))
                CyberTab("ROOT", Icons.Default.Bolt, currentTab == "root") { currentTab = "root" }
                Spacer(modifier = Modifier.width(4.dp))
                CyberTab("SETTINGS", Icons.Default.Settings, currentTab == "settings") { currentTab = "settings" }
            }

            if (currentTab == "home") {
                val homeScrollState = rememberScrollState()
                Column(
                    modifier =
                        Modifier
                            .weight(1f, fill = false)
                            .verticalScroll(homeScrollState),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(bottom = 6.dp),
                    ) {
                        Box(
                            modifier =
                                Modifier
                                    .size(8.dp)
                                    .background(Color(0xFF00FF41), CircleShape),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "NETHUNTER // GUEST OS",
                            fontSize = 20.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = Color(0xFF00FF41),
                            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                        )
                    }
                    Text(
                        text = "SELECT ACTIVE LINUX ENVIRONMENT",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.Gray,
                        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                        modifier = Modifier.padding(bottom = 24.dp),
                    )

                    // Distro Selector Cards
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(bottom = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        RootfsManager.DISTROS.forEach { distro ->
                            val isSelected = !isDockerMode && !isAshellMode && (distro == selectedDistro)
                            val exists = RootfsManager.isRootfsExtracted(context, distro)
                            val activeColor = if (distro.id == "kali") Color(0xFF00B0FF) else Color(0xFF00FF9F)
                            val borderBrush =
                                if (isSelected) {
                                    Brush.horizontalGradient(
                                        colors =
                                            if (distro.id == "kali") {
                                                listOf(Color(0xFF0052D4), Color(0xFF4364F7), Color(0xFF00D2FF))
                                            } else {
                                                listOf(Color(0xFF11998E), Color(0xFF38EF7D), Color(0xFF00FF9F))
                                            },
                                    )
                                } else {
                                    Brush.horizontalGradient(colors = listOf(Color(0xFF1E2026), Color(0xFF1E2026)))
                                }

                            Card(
                                modifier =
                                    Modifier
                                        .weight(1f)
                                        .clickable(enabled = !isDownloading) {
                                            selectedDistro = distro
                                            isDockerMode = false
                                            isAshellMode = false
                                        },
                                shape = RoundedCornerShape(14.dp),
                                border = BorderStroke(if (isSelected) 2.dp else 1.dp, borderBrush),
                                colors =
                                    CardDefaults.cardColors(
                                        containerColor = if (isSelected) Color(0xF20F111A) else Color(0xE608090D),
                                    ),
                            ) {
                                Box(modifier = Modifier.fillMaxWidth()) {
                                    Column(
                                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                    ) {
                                        Box(
                                            modifier =
                                                Modifier
                                                    .size(54.dp)
                                                    .background(
                                                        if (isSelected) activeColor.copy(alpha = 0.15f) else Color(0xFF12131A),
                                                        CircleShape,
                                                    )
                                                    .border(
                                                        width = 1.dp,
                                                        color = if (isSelected) activeColor.copy(alpha = 0.5f) else Color(0xFF1E2026),
                                                        shape = CircleShape,
                                                    ),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                text = if (distro.id == "kali") "🐉" else "🦜",
                                                fontSize = 28.sp,
                                            )
                                        }
                                        Spacer(modifier = Modifier.height(12.dp))
                                        Text(
                                            text = distro.name,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = if (isSelected) Color.White else Color.LightGray,
                                            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                        )
                                        Spacer(modifier = Modifier.height(4.dp))
                                        Text(
                                            text = if (distro.id == "kali") "PenTesting Env" else "Privacy OS",
                                            fontSize = 9.sp,
                                            color = Color.Gray,
                                            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                        )
                                        Spacer(modifier = Modifier.height(8.dp))
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.Center,
                                        ) {
                                            Box(
                                                modifier =
                                                    Modifier
                                                        .size(6.dp)
                                                        .background(if (exists) Color(0xFF00FF66) else Color.DarkGray, CircleShape),
                                            )
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text(
                                                text = if (exists) "INSTALLED" else "NOT READY",
                                                fontSize = 9.sp,
                                                fontWeight = FontWeight.ExtraBold,
                                                color = if (exists) Color(0xFF00FF66) else Color.DarkGray,
                                                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                            )
                                        }
                                        Spacer(modifier = Modifier.height(8.dp))
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        ) {
                                            BootModeChip(
                                                label = "D",
                                                selected = bootModeFor(distro.id) == "D",
                                                onClick = {
                                                    bootModes[distro.id] = "D"
                                                    saveBootMode(context, distro.id, "D")
                                                },
                                            )
                                            BootModeChip(
                                                label = "I",
                                                selected = bootModeFor(distro.id) == "I",
                                                onClick = {
                                                    bootModes[distro.id] = "I"
                                                    saveBootMode(context, distro.id, "I")
                                                },
                                            )
                                            BootModeChip(
                                                label = "M",
                                                selected = bootModeFor(distro.id) == "M",
                                                onClick = {
                                                    bootModes[distro.id] = "M"
                                                    saveBootMode(context, distro.id, "M")
                                                },
                                            )
                                        }
                                    }
                                    CpuPinToggle(
                                        enabled = cpuPins[distro.id] == true,
                                        onToggle = { setCpuPin(distro.id, it) },
                                        modifier = Modifier.align(Alignment.TopEnd).padding(6.dp),
                                    )
                                }
                            }
                        }
                    }

                    // Docker Hub custom image card — 2nd row, centered
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(bottom = 20.dp),
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Spacer(modifier = Modifier.weight(0.5f))
                        Card(
                            modifier =
                                Modifier
                                    .weight(1f)
                                    .clickable(enabled = !isDownloading && !isPullingDocker) {
                                        showDockerDialog = true
                                    },
                            shape = RoundedCornerShape(14.dp),
                            border =
                                BorderStroke(
                                    if (isDockerMode || isAshellMode) 2.dp else 1.dp,
                                    if (isDockerMode || isAshellMode) {
                                        Brush.horizontalGradient(listOf(Color(0xFF00FF41), Color(0xFF00D2FF)))
                                    } else {
                                        Brush.horizontalGradient(colors = listOf(Color(0xFF1E2026), Color(0xFF1E2026)))
                                    },
                                ),
                            colors =
                                CardDefaults.cardColors(
                                    containerColor = if (isDockerMode || isAshellMode) Color(0xF20F111A) else Color(0xE608090D),
                                ),
                        ) {
                            Box(modifier = Modifier.fillMaxWidth()) {
                                Column(
                                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    Box(
                                        modifier =
                                            Modifier
                                                .size(54.dp)
                                                .background(
                                                    if (isDockerMode || isAshellMode) Color(0xFF00FF41).copy(alpha = 0.15f) else Color(0xFF12131A),
                                                    CircleShape,
                                                )
                                                .border(
                                                    width = 1.dp,
                                                    color = if (isDockerMode || isAshellMode) Color(0xFF00FF41).copy(alpha = 0.5f) else Color(0xFF1E2026),
                                                    shape = CircleShape,
                                                ),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Box(modifier = Modifier.size(28.dp), contentAlignment = Alignment.Center) {
                                            // Docker whale icon (text-based)
                                            Text(
                                                text = "🐳",
                                                fontSize = 24.sp,
                                            )
                                        }
                                    }
                                    Spacer(modifier = Modifier.height(12.dp))
                                    Text(
                                        text = "DOCKER HUB",
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (isDockerMode || isAshellMode) Color(0xFF00FF41) else Color.LightGray,
                                        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                    )
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = "Custom Image",
                                        fontSize = 9.sp,
                                        color = Color.Gray,
                                        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                    )
                                    Spacer(modifier = Modifier.height(8.dp))
                                    // Boot mode toggle for Docker
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        BootModeChip(
                                            label = "D",
                                            selected = bootModeFor("docker") == "D",
                                            onClick = {
                                                bootModes["docker"] = "D"
                                                saveBootMode(context, "docker", "D")
                                            },
                                        )
                                        BootModeChip(
                                            label = "I",
                                            selected = bootModeFor("docker") == "I",
                                            onClick = {
                                                bootModes["docker"] = "I"
                                                saveBootMode(context, "docker", "I")
                                            },
                                        )
                                        BootModeChip(
                                            label = "M",
                                            selected = bootModeFor("docker") == "M",
                                            onClick = {
                                                bootModes["docker"] = "M"
                                                saveBootMode(context, "docker", "M")
                                            },
                                        )
                                    }
                                }
                                CpuPinToggle(
                                    enabled = cpuPins["docker"] == true,
                                    onToggle = { setCpuPin("docker", it) },
                                    modifier = Modifier.align(Alignment.TopEnd).padding(6.dp),
                                )
                            }
                        }
                        Spacer(modifier = Modifier.weight(0.5f))
                    }

                    // Docker / rootfs image dialog — opens from the DOCKER HUB card,
                    // shows installed images + pull form in a separate window
                    if (showDockerDialog) {
                        androidx.compose.ui.window.Dialog(
                            onDismissRequest = { if (!isPullingDocker) showDockerDialog = false },
                            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
                        ) {
                            Card(
                                modifier =
                                    Modifier
                                        .fillMaxWidth(0.95f)
                                        .fillMaxHeight(0.85f),
                                shape = RoundedCornerShape(16.dp),
                                border = BorderStroke(1.dp, Color(0x3300FF41)),
                                colors = CardDefaults.cardColors(containerColor = Color(0xF20B0D13)),
                            ) {
                                Column(
                                    modifier =
                                        Modifier
                                            .fillMaxSize()
                                            .padding(16.dp)
                                            .verticalScroll(rememberScrollState()),
                                    verticalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    // Header + close
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = "DOCKER / ROOTFS IMAGES",
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = Color(0xFF00FF41),
                                            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                        )
                                        Text(
                                            text = "\u2715 CLOSE",
                                            modifier = Modifier.clickable(enabled = !isPullingDocker) { showDockerDialog = false },
                                            color = Color.Gray,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                        )
                                    }

                                    // Host shell (ashell) — escape z PRootu, shell pod UID appky
                                    Text(
                                        text = "HOST SHELL",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.LightGray,
                                        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                    )
                                    Row(
                                        modifier =
                                            Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(if (isAshellMode) Color(0x2600FF41) else Color(0xFF0D0E12))
                                                .border(
                                                    1.dp,
                                                    if (isAshellMode) Color(0xFF00FF41) else Color(0xFF1E2026),
                                                    RoundedCornerShape(8.dp),
                                                )
                                                .clickable(enabled = !isPullingDocker) {
                                                    isAshellMode = true
                                                    isDockerMode = false
                                                    selectedDockerDir = null
                                                    showDockerDialog = false
                                                }
                                                .padding(10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = if (isAshellMode) "\u25CF" else "\u25CB",
                                            color = if (isAshellMode) Color(0xFF00FF41) else Color.Gray,
                                            fontSize = 12.sp,
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "APP SHELL (ashell)",
                                                fontSize = 11.sp,
                                                color = Color.White,
                                                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                            )
                                            Text(
                                                text = "Host shell pod UID appky — /system/bin/sh bez PRootu",
                                                fontSize = 9.sp,
                                                color = Color.Gray,
                                                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                            )
                                        }
                                        Text(
                                            text = "SELECT",
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = Color(0xFF00FF41),
                                            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                        )
                                    }
                                    HorizontalDivider(
                                        modifier = Modifier.padding(vertical = 4.dp),
                                        color = Color(0x3300FF41),
                                    )

                                    // Installed images list
                                    Text(
                                        text = "INSTALLED IMAGES",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.LightGray,
                                        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                    )
                                    if (dockerImageDirs.isEmpty()) {
                                        Text(
                                            text = "No installed images yet \u2014 pull one below.",
                                            fontSize = 10.sp,
                                            color = Color.Gray,
                                            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                        )
                                    } else {
                                        Column(
                                            modifier = Modifier.fillMaxWidth(),
                                        ) {
                                            dockerImageDirs.forEach { dir ->
                                                val isSelected = dir == selectedDockerDir
                                                Row(
                                                    modifier =
                                                        Modifier
                                                            .fillMaxWidth()
                                                            .padding(vertical = 2.dp)
                                                            .clip(RoundedCornerShape(8.dp))
                                                            .background(if (isSelected) Color(0x2600FF41) else Color(0xFF0D0E12))
                                                            .border(
                                                                1.dp,
                                                                if (isSelected) Color(0xFF00FF41) else Color(0xFF1E2026),
                                                                RoundedCornerShape(8.dp),
                                                            )
                                                            .clickable {
                                                                selectedDockerDir = dir
                                                                isDockerMode = true
                                                                showDockerDialog = false
                                                            }
                                                            .padding(10.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                ) {
                                                    Text(
                                                        text = if (isSelected) "\u25CF" else "\u25CB",
                                                        color = if (isSelected) Color(0xFF00FF41) else Color.Gray,
                                                        fontSize = 12.sp,
                                                    )
                                                    Spacer(modifier = Modifier.width(8.dp))
                                                    Text(
                                                        text = dir.substringAfterLast("/"),
                                                        fontSize = 11.sp,
                                                        color = Color.White,
                                                        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    // Pull form
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(
                                            imageVector = Icons.Default.Cloud,
                                            contentDescription = "Docker",
                                            tint = Color(0xFF00FF41),
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = "PULL FROM DOCKER HUB",
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = Color(0xFF00FF41),
                                            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                        )
                                    }

                                    Text(
                                        text = "Enter a Docker Hub image reference (e.g. kali/security, myuser/app:v1.0, alpine@sha256:digest) or an https:// URL to a rootfs archive (.tar.gz / .tar.xz)",
                                        fontSize = 10.sp,
                                        color = Color.Gray,
                                        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                    )

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        OutlinedTextField(
                                            value = customDockerImage,
                                            onValueChange = { customDockerImage = it },
                                            placeholder = {
                                                Text(
                                                    "kali/security:latest | https://…rootfs.tar.xz",
                                                    color = Color.DarkGray,
                                                    fontSize = 11.sp,
                                                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                                )
                                            },
                                            singleLine = true,
                                            textStyle =
                                                TextStyle(
                                                    color = Color.White,
                                                    fontSize = 12.sp,
                                                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                                ),
                                            colors =
                                                OutlinedTextFieldDefaults.colors(
                                                    focusedBorderColor = Color(0xFF00FF41),
                                                    unfocusedBorderColor = Color(0xFF1E2026),
                                                    focusedContainerColor = Color(0xFF07080A),
                                                    unfocusedContainerColor = Color(0xFF07080A),
                                                ),
                                            modifier = Modifier.weight(1f),
                                            enabled = !isPullingDocker,
                                        )

                                        Button(
                                            onClick = {
                                                if (customDockerImage.isBlank()) {
                                                    Toast.makeText(context, "Enter a Docker image reference", Toast.LENGTH_SHORT).show()
                                                    return@Button
                                                }
                                                downloadJob?.cancel()
                                                // isPullingDocker=true (nastaveno uvnitř jobu) brání double-click,
                                                // cancel() zajišťuje že starý job neruší nový
                                                downloadJob =
                                                    scope.launch {
                                                        isPullingDocker = true
                                                        dockerPullProgress = 0
                                                        val rawInput = customDockerImage.trim()
                                                        val isWebUrl = rawInput.startsWith("http://") || rawInput.startsWith("https://")
                                                        val cleanFilePath = rawInput.removePrefix("file://")
                                                        val localFile = File(cleanFilePath)
                                                        val isLocalFile =
                                                            rawInput.startsWith("file://") ||
                                                                (rawInput.startsWith("/") && localFile.exists() && localFile.isFile)

                                                        dockerPullStatus =
                                                            when {
                                                                isLocalFile -> "Importing local archive…"
                                                                isWebUrl -> "Parsing URL…"
                                                                else -> "Parsing image reference…"
                                                            }
                                                        try {
                                                            if (isLocalFile) {
                                                                // Local file import (.tar.gz, .tgz, .tar.xz, .txz, .tar, .tar.bz2)
                                                                dockerPullStatus = "Importing ${localFile.name}…"
                                                                RootfsManager.importLocalRootfsFile(context, localFile).collect {
                                                                        (progress, status) ->
                                                                    dockerPullProgress = progress
                                                                    dockerPullStatus = status
                                                                    if (progress >= 100 && status.isNotEmpty() && File(status).exists()) {
                                                                        selectedDockerDir = File(status).relativeTo(context.filesDir).path
                                                                    }
                                                                }
                                                                Toast.makeText(
                                                                    context,
                                                                    "Local rootfs imported successfully!\nBoot from DOCKER HUB tab.",
                                                                    Toast.LENGTH_LONG,
                                                                ).show()
                                                            } else if (isWebUrl) {
                                                                // Web URL: stáhnout+extrahovat rootfs archive (HTTP/HTTPS)
                                                                dockerPullStatus = "Pulling rootfs from URL…"
                                                                RootfsManager.pullRootfsFromUrl(context, rawInput).collect {
                                                                        (progress, status) ->
                                                                    dockerPullProgress = progress
                                                                    dockerPullStatus = status
                                                                    if (progress >= 100 && status.isNotEmpty() && File(status).exists()) {
                                                                        selectedDockerDir = File(status).relativeTo(context.filesDir).path
                                                                    }
                                                                }
                                                                Toast.makeText(
                                                                    context,
                                                                    "Rootfs pulled from URL successfully!\nBoot from DOCKER HUB tab.",
                                                                    Toast.LENGTH_LONG,
                                                                ).show()
                                                            } else {
                                                                // Docker Hub image reference (image[:tag] or image@sha256:digest)
                                                                val ref = DockerImageRef.parse(rawInput)
                                                                dockerImageRef = ref
                                                                dockerPullStatus = "Pulling ${ref.fullName}:${ref.tag}…"
                                                                RootfsManager.pullDockerImage(context, ref).collect { (progress, status) ->
                                                                    dockerPullProgress = progress
                                                                    dockerPullStatus = status
                                                                    if (progress >= 100 && status.isNotEmpty() && File(status).exists()) {
                                                                        selectedDockerDir = File(status).relativeTo(context.filesDir).path
                                                                    }
                                                                }
                                                                Toast.makeText(
                                                                    context,
                                                                    "Docker image pulled successfully!\nBoot from DOCKER HUB tab.",
                                                                    Toast.LENGTH_LONG,
                                                                ).show()
                                                            }
                                                            isDockerMode = true
                                                            customDockerImage = ""
                                                            // refresh installed list + close dialog
                                                            val pulledDir = selectedDockerDir
                                                            if (pulledDir != null && pulledDir !in dockerImageDirs) {
                                                                dockerImageDirs = (dockerImageDirs + pulledDir).sortedDescending()
                                                            }
                                                            showDockerDialog = false
                                                        } catch (e: kotlinx.coroutines.CancellationException) {
                                                            dockerPullProgress = 0
                                                            dockerPullStatus = ""
                                                            throw e
                                                        } catch (e: Exception) {
                                                            dockerPullProgress = 0
                                                            dockerPullStatus = ""
                                                            val failPrefix =
                                                                when {
                                                                    isLocalFile -> "Local import failed"
                                                                    isWebUrl -> "URL pull failed"
                                                                    else -> "Docker pull failed"
                                                                }
                                                            Toast.makeText(context, "$failPrefix: ${e.message}", Toast.LENGTH_LONG).show()
                                                        } finally {
                                                            isPullingDocker = false
                                                        }
                                                    }
                                            },
                                            shape = RoundedCornerShape(8.dp),
                                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00FF41)),
                                            modifier = Modifier.height(44.dp),
                                            enabled = !isPullingDocker,
                                        ) {
                                            Text(
                                                text = if (isPullingDocker) "PULLING…" else "PULL",
                                                color = Color.Black,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 11.sp,
                                                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                            )
                                        }
                                    }

                                    if (isPullingDocker || dockerPullStatus.isNotEmpty()) {
                                        Box(
                                            modifier =
                                                Modifier
                                                    .fillMaxWidth()
                                                    .height(6.dp)
                                                    .background(Color(0xFF1E2026), RoundedCornerShape(3.dp)),
                                        ) {
                                            val fraction = if (dockerPullProgress > 0) dockerPullProgress / 100f else 0f
                                            Box(
                                                modifier =
                                                    Modifier
                                                        .fillMaxHeight()
                                                        .fillMaxWidth(fraction)
                                                        .background(
                                                            Brush.horizontalGradient(listOf(Color(0xFF00FF41), Color(0xFF00D2FF))),
                                                            RoundedCornerShape(3.dp),
                                                        ),
                                            )
                                        }
                                        Text(
                                            text = dockerPullStatus.ifEmpty { "Preparing…" },
                                            fontSize = 10.sp,
                                            color = Color(0xFF00FF41),
                                            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                        )
                                    }

                                    // ── Daily distro scripts from zombiegirlcz/ROOTFS-for-proot ──
                                    if (remoteRootfsEntries.isNotEmpty() || remoteCatalogError != null) {
                                        Spacer(modifier = Modifier.height(8.dp))
                                        HorizontalDivider(
                                            modifier = Modifier.padding(vertical = 4.dp),
                                            color = Color(0x3300FF41),
                                        )
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.padding(bottom = 4.dp),
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.CloudDownload,
                                                contentDescription = "Remote distros",
                                                tint = Color(0xFF00FF41),
                                                modifier = Modifier.size(16.dp),
                                            )
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Text(
                                                text = "DAILY DISTROS",
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = Color(0xFF00FF41),
                                                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                            )
                                            if (isLoadingRemoteCatalog) {
                                                Spacer(modifier = Modifier.width(8.dp))
                                                CircularProgressIndicator(
                                                    modifier = Modifier.size(14.dp),
                                                    strokeWidth = 2.dp,
                                                    color = Color(0xFF00FF41),
                                                )
                                            }
                                            Spacer(modifier = Modifier.weight(1f))
                                            Text(
                                                text = "${remoteRootfsEntries.size} scripts",
                                                fontSize = 9.sp,
                                                color = Color.Gray,
                                                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                            )
                                        }
                                        if (remoteCatalogError != null) {
                                            Text(
                                                text = "⚠ $remoteCatalogError",
                                                fontSize = 9.sp,
                                                color = Color(0xFFFFAA33),
                                                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                            )
                                        }
                                        val allRemote = remoteRootfsEntries
                                        if (allRemote.isNotEmpty()) {
                                            Column(
                                                modifier = Modifier.fillMaxWidth(),
                                                verticalArrangement = Arrangement.spacedBy(4.dp),
                                            ) {
                                                allRemote.forEach { entry ->
                                                    val isPulled =
                                                        dockerFsTick >= 0 &&
                                                        File(
                                                            context.filesDir,
                                                            "${RootfsManager.NH_DISTRO_DIR}/docker/${entry.slug}",
                                                        ).exists()
                                                    Row(
                                                        modifier =
                                                            Modifier
                                                                .fillMaxWidth()
                                                                .clip(RoundedCornerShape(6.dp))
                                                                .background(Color(0xFF0D0E12))
                                                                .border(1.dp, Color(0xFF1E2026), RoundedCornerShape(6.dp))
                                                                .padding(10.dp)
                                                                .clickable(enabled = !isDownloading && !isPullingDocker) {
                                                                    if (isPulled) {
                                                                        // Už stažené: vybrat a zavřít dialog (BOOT přes hlavní tlačítko)
                                                                        selectedDockerDir = "${RootfsManager.NH_DISTRO_DIR}/docker/${entry.slug}"
                                                                        isDockerMode = true
                                                                        showDockerDialog = false
                                                                    } else {
                                                                        downloadJob?.cancel()
                                                                        downloadJob =
                                                                            scope.launch {
                                                                                isPullingDocker = true
                                                                                dockerPullProgress = 0
                                                                                dockerPullStatus = "Pulling ${entry.distroName}..."
                                                                                try {
                                                                                    RootfsManager.pullRemoteDistroScript(
                                                                                        context,
                                                                                        entry,
                                                                                    ).collect {
                                                                                            (progress, status) ->
                                                                                        dockerPullProgress = progress
                                                                                        dockerPullStatus = status
                                                                                        if (progress >= 100 && status.isNotEmpty() &&
                                                                                            File(
                                                                                                status,
                                                                                            ).exists()
                                                                                        ) {
                                                                                            selectedDockerDir =
                                                                                                File(
                                                                                                    status,
                                                                                                ).relativeTo(context.filesDir).path
                                                                                        }
                                                                                    }
                                                                                    // refresh installed list (jinak se objeví až po ON_RESUME)
                                                                                    val pulledDir = selectedDockerDir
                                                                                    if (pulledDir != null && pulledDir !in dockerImageDirs) {
                                                                                        dockerImageDirs = (dockerImageDirs + pulledDir).sortedDescending()
                                                                                    }
                                                                                    isDockerMode = true
                                                                                    dockerFsTick++
                                                                                    Toast.makeText(
                                                                                        context,
                                                                                        "${entry.distroName} pulled successfully!\nBoot from DOCKER HUB tab.",
                                                                                        Toast.LENGTH_LONG,
                                                                                    ).show()
                                                                                } catch (e: Exception) {
                                                                                    Toast.makeText(
                                                                                        context,
                                                                                        "Pull failed: ${e.message}",
                                                                                        Toast.LENGTH_LONG,
                                                                                    ).show()
                                                                                } finally {
                                                                                    isPullingDocker = false
                                                                                    dockerPullProgress = 0
                                                                                    dockerPullStatus = ""
                                                                                }
                                                                            }
                                                                    }
                                                                },
                                                        verticalAlignment = Alignment.CenterVertically,
                                                    ) {
                                                        Text(
                                                            text = if (isPulled) "\u2713" else "\u25CB",
                                                            color = if (isPulled) Color(0xFF00FF66) else Color.Gray,
                                                            fontSize = 12.sp,
                                                        )
                                                        Spacer(modifier = Modifier.width(8.dp))
                                                        Column(modifier = Modifier.weight(1f)) {
                                                            Text(
                                                                text = entry.distroName,
                                                                fontSize = 11.sp,
                                                                color = Color.White,
                                                                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                                            )
                                                            Text(
                                                                text = "${entry.distroComment.ifEmpty { entry.scriptName }} · arch: ${entry.sizeHint}",
                                                                fontSize = 9.sp,
                                                                color = Color.Gray,
                                                                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                                            )
                                                        }
                                                        Text(
                                                            text = if (isPulled) "BOOT" else "RUN",
                                                            fontSize = 9.sp,
                                                            fontWeight = FontWeight.Bold,
                                                            color = if (isPulled) Color(0xFF00FF41) else Color(0xFF00FF41),
                                                            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                                        )
                                                        if (isPulled) {
                                                            Spacer(modifier = Modifier.width(10.dp))
                                                            Text(
                                                                text = "\u2715",
                                                                fontSize = 12.sp,
                                                                color = Color(0xFFFF5555),
                                                                modifier =
                                                                    Modifier.clickable(enabled = !isDownloading && !isPullingDocker) {
                                                                        scope.launch {
                                                                            val dir =
                                                                                File(
                                                                                    context.filesDir,
                                                                                    "${RootfsManager.NH_DISTRO_DIR}/docker/${entry.slug}",
                                                                                )
                                                                            val ok =
                                                                                kotlinx.coroutines.withContext(Dispatchers.IO) {
                                                                                    RootfsManager.deleteRootfsTree(context, dir)
                                                                                }
                                                                            val rel = dir.relativeTo(context.filesDir).path
                                                                            if (ok) dockerImageDirs = dockerImageDirs.filter { it != rel }
                                                                            if (ok && selectedDockerDir == rel) {
                                                                                selectedDockerDir = null
                                                                                isDockerMode = false
                                                                            }
                                                                            dockerFsTick++
                                                                            Toast.makeText(
                                                                                context,
                                                                                if (ok) "${entry.distroName} smazán" else "Smazání ${entry.distroName} selhalo (viz nethunter-log)",
                                                                                Toast.LENGTH_SHORT,
                                                                            ).show()
                                                                        }
                                                                    },
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                        if (allRemote.isEmpty() && !isLoadingRemoteCatalog) {
                                            Text(
                                                text = "No distro scripts available yet.",
                                                fontSize = 10.sp,
                                                color = Color.Gray,
                                                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                                modifier = Modifier.padding(vertical = 4.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Backup Manager dialog
                    if (showBackupDialog) {
                        androidx.compose.ui.window.Dialog(
                            onDismissRequest = { showBackupDialog = false },
                            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
                        ) {
                            com.linux_core.ui.backup.BackupManagerScreen(
                                onDismiss = { showBackupDialog = false },
                                onRestoreSelected = { backupFile ->
                                    showBackupDialog = false
                                    downloadJob =
                                        scope.launch {
                                            isDownloading = true
                                            statusText = "Restoring from ${backupFile.name}..."
                                            downloadProgress = 0
                                            try {
                                                RootfsManager.restoreRootfs(context, backupFile, selectedDistro).collect {
                                                        (progress, status) ->
                                                    downloadProgress = progress
                                                    statusText = status
                                                }
                                                isExtracted = true
                                                Toast.makeText(context, "Restore complete!", Toast.LENGTH_LONG).show()
                                            } catch (e: Exception) {
                                                isExtracted = RootfsManager.isRootfsExtracted(context, selectedDistro)
                                                Toast.makeText(context, "Restore failed: ${e.message}", Toast.LENGTH_LONG).show()
                                            } finally {
                                                isDownloading = false
                                                statusText = ""
                                                downloadProgress = 0
                                            }
                                        }
                                },
                            )
                        }
                    }

                    // Action Flow — isDownloading has HIGHEST priority
                    if (isDownloading) {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, Color(0xFF00FF41)),
                            colors = CardDefaults.cardColors(containerColor = Color(0xEE0C0E14)),
                        ) {
                            Column(
                                modifier = Modifier.padding(20.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(bottom = 12.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Download,
                                        contentDescription = "Downloading",
                                        tint = Color(0xFF00FF41),
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = statusText,
                                        color = Color.White,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                    )
                                }
                                Box(
                                    modifier =
                                        Modifier
                                            .fillMaxWidth()
                                            .height(6.dp)
                                            .background(Color(0xFF1E2026), RoundedCornerShape(3.dp)),
                                ) {
                                    val fraction = if (downloadProgress > 0) downloadProgress / 100f else 0f
                                    Box(
                                        modifier =
                                            Modifier
                                                .fillMaxHeight()
                                                .fillMaxWidth(fraction)
                                                .background(
                                                    Brush.horizontalGradient(listOf(Color(0xFF00FF41), Color(0xFF00D2FF))),
                                                    RoundedCornerShape(3.dp),
                                                ),
                                    )
                                }
                                Spacer(modifier = Modifier.height(8.dp))
                                Text(
                                    text = if (downloadProgress >= 0) "$downloadProgress%" else "…",
                                    color = Color(0xFF00FF41),
                                    fontSize = 20.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                )
                                Spacer(modifier = Modifier.height(14.dp))
                                Button(
                                    onClick = {
                                        downloadJob?.cancel()
                                        isDownloading = false
                                        statusText = ""
                                        downloadProgress = 0
                                        isExtracted = RootfsManager.isRootfsExtracted(context, selectedDistro)
                                    },
                                    shape = RoundedCornerShape(8.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF8F0011)),
                                    modifier = Modifier.fillMaxWidth().height(42.dp),
                                ) {
                                    Text(
                                        "ABORT OPERATION",
                                        color = Color.White,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 11.sp,
                                        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                    )
                                }
                            }
                        }
                    } else {
                        val canLaunchAshell = isAshellMode
                        val canLaunchDocker = !isAshellMode && isDockerMode && selectedDockerDir != null
                        val canLaunchDistro = !isAshellMode && !isDockerMode && isExtracted
                        if (canLaunchAshell || canLaunchDocker || canLaunchDistro) {
                            val activeBrandGradient =
                                if (canLaunchAshell) {
                                    Brush.horizontalGradient(listOf(Color(0xFF00FF41), Color(0xFF00D2FF)))
                                } else if (canLaunchDocker) {
                                    Brush.horizontalGradient(listOf(Color(0xFF00FF41), Color(0xFF00D2FF)))
                                } else if (selectedDistro.id == "kali") {
                                    Brush.horizontalGradient(listOf(Color(0xFF0052D4), Color(0xFF4364F7)))
                                } else {
                                    Brush.horizontalGradient(listOf(Color(0xFF11998E), Color(0xFF38EF7D)))
                                }

                            Button(
                                onClick = {
                                    val intent =
                                        if (canLaunchAshell) {
                                            // ashell: host shell pod UID appky, bez PRootu
                                            Intent(context, TerminalActivity::class.java).apply {
                                                putExtra("rootfsDirName", "ashell-host")
                                                putExtra("ashellMode", true)
                                            }
                                        } else {
                                            val rootfsDirName =
                                                if (canLaunchDocker) {
                                                    selectedDockerDir!!
                                                } else {
                                                    selectedDistro.rootfsDirName
                                                }
                                            Intent(context, TerminalActivity::class.java).apply {
                                                putExtra("rootfsDirName", rootfsDirName)
                                                putExtra("mountStorage", mountStorage)
                                                // Docker image: přeskočí bootstrap/entrypoint v ProotManager
                                                if (canLaunchDocker) {
                                                    putExtra("isDockerImage", true)
                                                }
                                            }
                                        }
                                    context.startActivity(intent)
                                },
                                shape = RoundedCornerShape(10.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = Color.Transparent),
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .height(52.dp)
                                        .background(activeBrandGradient, RoundedCornerShape(10.dp)),
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = Icons.Default.PlayArrow,
                                        contentDescription = "Launch",
                                        tint = Color.White,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text =
                                            if (canLaunchAshell) {
                                                "LAUNCH APP SHELL"
                                            } else if (canLaunchDocker) {
                                                "BOOT UP " + (dockerImageRef?.fullName ?: "DOCKER").uppercase()
                                            } else {
                                                "BOOT UP " + selectedDistro.name.uppercase()
                                            },
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 13.sp,
                                        color = Color.White,
                                        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                    )
                                }
                            }
                        } else {
                            Button(
                                onClick = {
                                    if (isDockerMode) {
                                        // Switch to Docker input and prompt user to enter image
                                        isDockerMode = true
                                        Toast.makeText(context, "Enter Docker Hub image reference above", Toast.LENGTH_SHORT).show()
                                    } else {
                                        downloadJob =
                                            scope.launch {
                                                isDownloading = true
                                                try {
                                                    statusText = "Downloading rootfs archive…"
                                                    RootfsManager.downloadRootfs(context, selectedDistro).collect { progress ->
                                                        downloadProgress = progress
                                                    }
                                                    downloadProgress = 0
                                                    statusText = "Extracting rootfs filesystem…"
                                                    RootfsManager.extractRootfs(context, selectedDistro).collect { progress ->
                                                        downloadProgress = progress
                                                    }
                                                    isExtracted = true
                                                    statusText = ""
                                                } catch (e: kotlinx.coroutines.CancellationException) {
                                                    downloadProgress = 0
                                                    statusText = ""
                                                    throw e
                                                } catch (e: Exception) {
                                                    Toast.makeText(
                                                        context,
                                                        "Installation failed: " + (e.message ?: "Unknown error"),
                                                        Toast.LENGTH_LONG,
                                                    ).show()
                                                } finally {
                                                    isDownloading = false
                                                }
                                            }
                                    }
                                },
                                shape = RoundedCornerShape(10.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = Color.Transparent),
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .height(52.dp)
                                        .background(
                                            Brush.horizontalGradient(listOf(Color(0xFF008F11), Color(0xFF00FF41))),
                                            RoundedCornerShape(10.dp),
                                        ),
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = Icons.Default.Download,
                                        contentDescription = "Install",
                                        tint = Color.Black,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text =
                                            if (isDockerMode) {
                                                "PULL DOCKER IMAGE"
                                            } else {
                                                "DEPLOY " + selectedDistro.name.uppercase()
                                            },
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 13.sp,
                                        color = Color.Black,
                                        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                    )
                                }
                            }
                        }
                    } // end else

                    Spacer(modifier = Modifier.height(16.dp))

                    // Active sessions
                    val sessionsDir = File(context.filesDir, "nh/sessions")
                    val sessionFiles = sessionsDir.listFiles { f -> f.extension == "pid" } ?: emptyArray()
                    val sessions =
                        sessionFiles.mapNotNull { pidFile ->
                            val distro = pidFile.nameWithoutExtension
                            val pid = pidFile.readText().trim()
                            val infoFile = File(sessionsDir, "$distro.info")
                            val info = if (infoFile.exists()) infoFile.readText().trim() else "unknown"
                            // Check if process is still alive
                            val alive =
                                try {
                                    val proc = Runtime.getRuntime().exec(arrayOf("kill", "-0", pid))
                                    proc.waitFor(1, java.util.concurrent.TimeUnit.SECONDS)
                                    proc.exitValue() == 0
                                } catch (e: Exception) {
                                    false
                                }

                            if (alive) distro to info else null
                        }

                    if (sessions.isNotEmpty()) {
                        Card(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 20.dp),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, Color(0x33FFA500)),
                            colors = CardDefaults.cardColors(containerColor = Color(0xE60B0D13)),
                        ) {
                            Column(modifier = Modifier.padding(16.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Box(
                                            modifier =
                                                Modifier
                                                    .size(36.dp)
                                                    .background(Color(0x1AFFA500), CircleShape)
                                                    .border(1.dp, Color(0x33FFA500), CircleShape),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.PlayArrow,
                                                contentDescription = "Active Sessions",
                                                tint = Color(0xFFFFA500),
                                                modifier = Modifier.size(18.dp),
                                            )
                                        }
                                        Spacer(modifier = Modifier.width(12.dp))
                                        Column {
                                            Text(
                                                text = "Active Sessions",
                                                color = Color.White,
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.Bold,
                                                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                            )
                                            Text(
                                                text = "${sessions.size} running",
                                                color = Color(0xFFFFA500),
                                                fontSize = 10.sp,
                                                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                            )
                                        }
                                    }
                                    androidx.compose.material3.IconButton(
                                        onClick = {
                                            sessions.forEach { (distro, _) ->
                                                try {
                                                    val proc =
                                                        Runtime.getRuntime().exec(
                                                            arrayOf(
                                                                "kill",
                                                                "-9",
                                                                context.filesDir.resolve("nh/sessions/$distro.pid").readText().trim(),
                                                            ),
                                                        )
                                                    proc.waitFor(2, java.util.concurrent.TimeUnit.SECONDS)
                                                } catch (e: Exception) {
                                                    // ignore
                                                }
                                            }
                                            sessionsDir.listFiles()?.forEach { it.delete() }
                                            // Re-read after cleanup
                                        },
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = "Kill All Sessions",
                                            tint = Color(0xFFFF3333),
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.height(8.dp))
                                sessions.forEach { (distro, info) ->
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier =
                                            Modifier
                                                .fillMaxWidth()
                                                .padding(vertical = 4.dp),
                                    ) {
                                        Text(
                                            text = distro,
                                            color = Color(0xFFFFA500),
                                            fontSize = 12.sp,
                                            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                            modifier = Modifier.weight(1f),
                                        )
                                        Text(
                                            text = info,
                                            color = Color.Gray,
                                            fontSize = 10.sp,
                                            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                        )
                                    }
                                }
                            }
                        }
                    }
                } // end Column (scrollable)
            } // end if(currentTab == "home")
            if (currentTab == "settings") {
                val settingsScrollState = rememberScrollState()
                Column(
                    modifier =
                        Modifier
                            .weight(1f, fill = false)
                            .verticalScroll(settingsScrollState),
                ) {
                    val settingsTarget =
                        if (isAshellMode) {
                            "app shell"
                        } else if (isDockerMode) {
                            selectedDockerDir?.substringAfterLast("/") ?: "docker"
                        } else {
                            selectedDistro.name
                        }
                    Text(
                        text = "SETTINGS // ${settingsTarget.uppercase()}",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.Gray,
                        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                        modifier = Modifier.padding(bottom = 16.dp),
                    )

                    CollapsibleSection("sec_storage", "STORAGE (/SDCARD)", Icons.Default.Storage) {
                        // Mount /sdcard storage card
                        Card(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 20.dp),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, Color(0x3300FF41)),
                            colors = CardDefaults.cardColors(containerColor = Color(0xE60B0D13)),
                        ) {
                            Row(
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .clickable(enabled = !isDownloading) {
                                            val nextState = !mountStorage
                                            if (nextState && !hasStoragePermission) {
                                                requestAllFilesAccess(context)
                                                // Nerovnávat mountStorage dokud není oprávnění potvrzeno —
                                                // lifecycle observer (ON_RESUME) aktualizuje hasStoragePermission
                                                return@clickable
                                            }
                                            mountStorage = nextState
                                            sharedPrefs.edit().putBoolean("mount_storage", nextState).apply()
                                        }
                                        .padding(16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Box(
                                        modifier =
                                            Modifier
                                                .size(36.dp)
                                                .background(Color(0x1A00FF41), CircleShape)
                                                .border(1.dp, Color(0x3300FF41), CircleShape),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Storage,
                                            contentDescription = "Storage",
                                            tint = Color(0xFF00FF41),
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Column {
                                        Text(
                                            text = "Shared Storage",
                                            color = Color.White,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Bold,
                                            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                        )
                                        Text(
                                            text = "/storage/self/primary → /sdcard, /mnt/sdcard, /storage/emulated/0 + SD karta/USB (mód D)",
                                            color = Color.Gray,
                                            fontSize = 10.sp,
                                            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                        )
                                        if (mountStorage && !hasStoragePermission) {
                                            Text(
                                                text = "Files Access Required (Tap to Grant)",
                                                color = Color(0xFFFF3333),
                                                fontSize = 9.sp,
                                                fontWeight = FontWeight.Bold,
                                                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                                modifier = Modifier.clickable { requestAllFilesAccess(context) },
                                            )
                                        }
                                    }
                                }
                                androidx.compose.material3.Switch(
                                    checked = mountStorage,
                                    onCheckedChange = { checked ->
                                        if (checked && !hasStoragePermission) {
                                            requestAllFilesAccess(context)
                                            // Nepovolit mount dokud uživatel nepotvrdí oprávnění
                                            return@Switch
                                        }
                                        mountStorage = checked
                                        sharedPrefs.edit().putBoolean("mount_storage", checked).apply()
                                    },
                                    colors =
                                        androidx.compose.material3.SwitchDefaults.colors(
                                            checkedThumbColor = Color(0xFF00FF41),
                                            checkedTrackColor = Color(0x6600FF41),
                                            uncheckedThumbColor = Color.Gray,
                                            uncheckedTrackColor = Color(0xFF1E2026),
                                        ),
                                )
                            }
                        }
                    }
                    CollapsibleSection("sec_autostart", "AUTO-START AFTER BOOT", Icons.Default.PlayArrow) {
                        // Background boot — cron automation (auto-start after reboot)
                        Card(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        val nextState = !bootAutostart
                                        bootAutostart = nextState
                                        sharedPrefs.edit().putBoolean("boot_autostart", nextState).apply()
                                    }
                                    .padding(0.dp),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, Color(0xFF333333)),
                            colors = CardDefaults.cardColors(containerColor = Color(0xEE0C0E14)),
                        ) {
                            Row(
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Box(
                                        modifier =
                                            Modifier
                                                .size(36.dp)
                                                .background(Color(0x1A00FF41), CircleShape)
                                                .border(1.dp, Color(0x3300FF41), CircleShape),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Refresh,
                                            contentDescription = "Boot",
                                            tint = Color(0xFF00FF41),
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Column {
                                        Text(
                                            text = "Auto-start po restartu",
                                            color = Color.White,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Bold,
                                            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                        )
                                        Text(
                                            text = "Spustí proot na pozadí (cron) po bootu zařízení",
                                            color = Color.Gray,
                                            fontSize = 10.sp,
                                            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                        )
                                    }
                                }
                                androidx.compose.material3.Switch(
                                    checked = bootAutostart,
                                    onCheckedChange = { checked ->
                                        bootAutostart = checked
                                        sharedPrefs.edit().putBoolean("boot_autostart", checked).apply()
                                    },
                                    colors =
                                        androidx.compose.material3.SwitchDefaults.colors(
                                            checkedThumbColor = Color(0xFF00FF41),
                                            checkedTrackColor = Color(0x6600FF41),
                                            uncheckedThumbColor = Color.Gray,
                                            uncheckedTrackColor = Color(0xFF1E2026),
                                        ),
                                )
                            }
                        }
                    }
                    CollapsibleSection("sec_backup", "BACKUP & RESTORE", Icons.Default.Backup) {
                        // Backup Manager card
                        Card(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 20.dp),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, Color(0x3300FF41)),
                            colors = CardDefaults.cardColors(containerColor = Color(0xE60B0D13)),
                        ) {
                            Row(
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .clickable(enabled = !isDownloading) {
                                            showBackupDialog = true
                                        }
                                        .padding(16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Box(
                                        modifier =
                                            Modifier
                                                .size(36.dp)
                                                .background(Color(0x1A00FF41), CircleShape)
                                                .border(1.dp, Color(0x3300FF41), CircleShape),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Backup,
                                            contentDescription = "Backup",
                                            tint = Color(0xFF00FF41),
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Column {
                                        Text(
                                            text = "Backup Manager",
                                            color = Color.White,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Bold,
                                            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                        )
                                        Text(
                                            text = "Restore / delete rootfs backups from nh/distro/backup/",
                                            color = Color.Gray,
                                            fontSize = 10.sp,
                                            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                        )
                                    }
                                }
                                Icon(
                                    imageVector = Icons.Default.FolderOpen,
                                    contentDescription = "Open Backup Manager",
                                    tint = Color(0xFF00FF41),
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    }
                    CollapsibleSection("sec_widgets", "1x1 WIDGET SHORTCUTS", Icons.Default.Android) {
                        if (isExtracted) {
                            // Custom 1x1 Script Launchers Card
                            var customCommandText by remember { mutableStateOf("") }
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, Color(0x3300FF41)),
                                colors = CardDefaults.cardColors(containerColor = Color(0x660B0D13)),
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.padding(bottom = 6.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Android,
                                            contentDescription = "Android Shortcut",
                                            tint = Color(0xFF00FF41),
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = "1x1 WIDGET SHORTCUTS",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = Color(0xFF00FF41),
                                            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                        )
                                    }
                                    Text(
                                        text = "Pin launch triggers directly to Android home screen",
                                        fontSize = 10.sp,
                                        color = Color.Gray,
                                        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                        modifier = Modifier.padding(bottom = 12.dp),
                                    )

                                    androidx.compose.material3.OutlinedTextField(
                                        value = customCommandText,
                                        onValueChange = { customCommandText = it },
                                        placeholder = {
                                            Text(
                                                "e.g. systemctl start nginx",
                                                color = Color.DarkGray,
                                                fontSize = 11.sp,
                                                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                            )
                                        },
                                        singleLine = true,
                                        leadingIcon = {
                                            Text(
                                                "$",
                                                color = Color(0xFF00FF41),
                                                fontWeight = FontWeight.Bold,
                                                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                                modifier = Modifier.padding(start = 8.dp),
                                            )
                                        },
                                        textStyle =
                                            androidx.compose.ui.text.TextStyle(
                                                color = Color.White,
                                                fontSize = 12.sp,
                                                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                            ),
                                        colors =
                                            androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                                                focusedBorderColor = Color(0xFF00FF41),
                                                unfocusedBorderColor = Color(0xFF1E2026),
                                                focusedContainerColor = Color(0xFF07080A),
                                                unfocusedContainerColor = Color(0xFF07080A),
                                            ),
                                        modifier =
                                            Modifier
                                                .fillMaxWidth()
                                                .padding(bottom = 12.dp),
                                    )

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Button(
                                            onClick = {
                                                val cmd = customCommandText.trim().ifEmpty { null }
                                                com.linux_core.core.device.ShortcutHelper.pinShortcut(context, "kali", cmd, mountStorage)
                                                Toast.makeText(context, "Requested Kali shortcut!", Toast.LENGTH_SHORT).show()
                                            },
                                            shape = RoundedCornerShape(6.dp),
                                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF161B22)),
                                            modifier =
                                                Modifier
                                                    .weight(1f)
                                                    .height(36.dp)
                                                    .border(1.dp, Color(0xFF30363D), RoundedCornerShape(6.dp)),
                                        ) {
                                            Text(
                                                "PIN KALI 1x1",
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = Color(0xFF00FF41),
                                                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                            )
                                        }

                                        Button(
                                            onClick = {
                                                val cmd = customCommandText.trim().ifEmpty { null }
                                                com.linux_core.core.device.ShortcutHelper.pinShortcut(context, "parrot", cmd, mountStorage)
                                                Toast.makeText(context, "Requested Parrot shortcut!", Toast.LENGTH_SHORT).show()
                                            },
                                            shape = RoundedCornerShape(6.dp),
                                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF161B22)),
                                            modifier =
                                                Modifier
                                                    .weight(1f)
                                                    .height(36.dp)
                                                    .border(1.dp, Color(0xFF30363D), RoundedCornerShape(6.dp)),
                                        ) {
                                            Text(
                                                "PIN PARROT 1x1",
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = Color(0xFF00FF41),
                                                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                            )
                                        }
                                    }
                                }
                            }
                        } // end if(isExtracted) widget
                        if (!isExtracted) {
                            SectionHint("Selected distro is not installed")
                        }
                    }
                    CollapsibleSection("sec_advanced", "ADVANCED GUEST MANAGEMENT", Icons.Default.Settings) {
                        if (isDownloading) {
                            SectionHint("Operation in progress…")
                        } else {
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, Color(0xFF1E2026)),
                                colors = CardDefaults.cardColors(containerColor = Color(0x990B0D13)),
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    val canManageDocker = !isAshellMode && isDockerMode && selectedDockerDir != null
                                    val canManageDistro = !isAshellMode && !isDockerMode && isExtracted

                                    if (canManageDocker || canManageDistro) {
                                        val isDocker = canManageDocker
                                        Button(
                                            onClick = {
                                                if (isDocker) {
                                                    // Remove Docker image
                                                    scope.launch {
                                                        try {
                                                            val dockerDir = File(context.filesDir, selectedDockerDir!!)
                                                            val ok =
                                                                kotlinx.coroutines.withContext(Dispatchers.IO) {
                                                                    RootfsManager.deleteRootfsTree(context, dockerDir)
                                                                }
                                                            dockerFsTick++
                                                            if (!ok) {
                                                                Toast.makeText(context, "Remove failed (viz nethunter-log)", Toast.LENGTH_SHORT).show()
                                                                return@launch
                                                            }
                                                            dockerImageDirs = dockerImageDirs.filter { it != selectedDockerDir }
                                                            selectedDockerDir = null
                                                            dockerImageRef = null
                                                            isDockerMode = false
                                                            Toast.makeText(context, "Docker image removed", Toast.LENGTH_SHORT).show()
                                                        } catch (e: Exception) {
                                                            Toast.makeText(
                                                                context,
                                                                "Remove failed: ${e.message}",
                                                                Toast.LENGTH_SHORT,
                                                            ).show()
                                                        }
                                                    }
                                                } else {
                                                    downloadJob =
                                                        scope.launch {
                                                            isDownloading = true
                                                            try {
                                                                val cacheDir = File(context.filesDir, selectedDistro.id)
                                                                val archiveFile = File(cacheDir, selectedDistro.tarFileName)

                                                                statusText = "Reinstalling: Deleting old files…"
                                                                val rootfsDir = File(context.filesDir, selectedDistro.rootfsDirName)
                                                                if (rootfsDir.exists()) {
                                                                    kotlinx.coroutines.withContext(Dispatchers.IO) {
                                                                        RootfsManager.deleteRootfsTree(context, rootfsDir)
                                                                    }
                                                                }
                                                                isExtracted = false
                                                                downloadProgress = 0

                                                                val hasArchive = archiveFile.exists() && archiveFile.length() > 0
                                                                if (!hasArchive) {
                                                                    statusText = "Reinstalling: Downloading rootfs archive…"
                                                                    RootfsManager.downloadRootfs(context, selectedDistro).collect {
                                                                            progress ->
                                                                        downloadProgress = progress
                                                                    }
                                                                    downloadProgress = 0
                                                                }

                                                                statusText = "Reinstalling: Extracting filesystem…"
                                                                RootfsManager.extractRootfs(context, selectedDistro).collect {
                                                                        progress ->
                                                                    downloadProgress = progress
                                                                }

                                                                isExtracted = true
                                                                statusText = ""
                                                                Toast.makeText(
                                                                    context,
                                                                    "Reinstallation complete!",
                                                                    Toast.LENGTH_LONG,
                                                                ).show()
                                                            } catch (e: kotlinx.coroutines.CancellationException) {
                                                                isExtracted = RootfsManager.isRootfsExtracted(context, selectedDistro)
                                                                throw e
                                                            } catch (e: Exception) {
                                                                isExtracted = RootfsManager.isRootfsExtracted(context, selectedDistro)
                                                                Toast.makeText(
                                                                    context,
                                                                    "Reinstallation failed: ${e.message}",
                                                                    Toast.LENGTH_LONG,
                                                                ).show()
                                                            } finally {
                                                                isDownloading = false
                                                                statusText = ""
                                                                downloadProgress = 0
                                                            }
                                                        }
                                                }
                                            },
                                            shape = RoundedCornerShape(6.dp),
                                            colors = ButtonDefaults.buttonColors(containerColor = Color(0x33FF3333)),
                                            modifier =
                                                Modifier
                                                    .fillMaxWidth()
                                                    .height(40.dp)
                                                    .border(1.dp, Color(0x66FF3333), RoundedCornerShape(6.dp)),
                                        ) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Icon(
                                                    if (isDocker) Icons.Default.Cloud else Icons.Default.Refresh,
                                                    contentDescription = if (isDocker) "Remove" else "Reinstall",
                                                    tint = Color(0xFFFF5555),
                                                    modifier = Modifier.size(14.dp),
                                                )
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text(
                                                    if (isDocker) "REMOVE DOCKER IMAGE" else "REINSTALL (DESTROY & REBUILD)",
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = Color(0xFFFF5555),
                                                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                                )
                                            }
                                        }
                                    } else {
                                        SectionHint("Selected distro is not installed")
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (currentTab == "vpn_center") {
                VpnCenterScreen(modifier = Modifier.weight(1f))
            } else if (currentTab == "root") {
                com.linux_core.ui.RootBridgeTab(modifier = Modifier.weight(1f))
            }
        }

        if (showRestoreDialog) {
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { showRestoreDialog = false },
                title = {
                    Text(
                        text = "SELECT BACKUP TO RESTORE",
                        color = Color(0xFF00FF41),
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                    )
                },
                text = {
                    if (backupFiles.isEmpty()) {
                        Box(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "No backup archives (.tar.gz) found in Downloads folder.",
                                color = Color.LightGray,
                                fontSize = 13.sp,
                                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                            )
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxWidth().height(250.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(backupFiles) { file ->
                                val sizeMb = file.length() / (1024f * 1024f)
                                val dateStr =
                                    try {
                                        val timestampPart = file.name.substringAfter("-backup-").substringBefore(".tar.gz")
                                        val date = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).parse(timestampPart)
                                        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(date!!)
                                    } catch (_: Exception) {
                                        val date = Date(file.lastModified())
                                        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(date)
                                    }

                                Card(
                                    modifier =
                                        Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                showRestoreDialog = false
                                                downloadJob =
                                                    scope.launch {
                                                        isDownloading = true
                                                        try {
                                                            statusText = "Starting restore..."
                                                            downloadProgress = 0
                                                            isExtracted = false

                                                            RootfsManager.restoreRootfs(
                                                                context,
                                                                file,
                                                                selectedDistro,
                                                            ).collect { (progress, status) ->
                                                                downloadProgress = progress
                                                                statusText = status
                                                            }

                                                            isExtracted = true
                                                            Toast.makeText(context, "Restore complete!", Toast.LENGTH_LONG).show()
                                                        } catch (e: kotlinx.coroutines.CancellationException) {
                                                            isExtracted = RootfsManager.isRootfsExtracted(context, selectedDistro)
                                                            throw e
                                                        } catch (e: Exception) {
                                                            isExtracted = RootfsManager.isRootfsExtracted(context, selectedDistro)
                                                            Toast.makeText(
                                                                context,
                                                                "Restore failed: ${e.message}",
                                                                Toast.LENGTH_LONG,
                                                            ).show()
                                                        } finally {
                                                            isDownloading = false
                                                            statusText = ""
                                                            downloadProgress = 0
                                                        }
                                                    }
                                            },
                                    colors = CardDefaults.cardColors(containerColor = Color(0xFF1E2026)),
                                    border = BorderStroke(1.dp, Color(0x3300FF41)),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = file.name,
                                                color = Color.White,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold,
                                                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                                maxLines = 1,
                                            )
                                            Spacer(modifier = Modifier.height(4.dp))
                                            Text(
                                                text = "$dateStr | ${String.format("%.1f MB", sizeMb)}",
                                                color = Color.Gray,
                                                fontSize = 10.sp,
                                                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                            )
                                        }
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = "RESTORE",
                                            color = Color(0xFF00FF41),
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 11.sp,
                                            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                        )
                                    }
                                }
                            }
                        }
                    }
                },
                confirmButton = {},
                dismissButton = {
                    Button(
                        onClick = { showRestoreDialog = false },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xCC1E2026)),
                    ) {
                        Text("Close", color = Color.White)
                    }
                },
                containerColor = Color(0xFF0C0E14),
                shape = RoundedCornerShape(12.dp),
            )
        }

        // Active Session Shortcut Button (Hamburger)
        if (activeSessionCount > 0) {
            IconButton(
                onClick = {
                    val intent = Intent(context, TerminalActivity::class.java)
                    context.startActivity(intent)
                },
                modifier =
                    Modifier
                        .align(Alignment.TopStart)
                        .padding(12.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.Menu,
                    contentDescription = "Active Terminal",
                    tint = Color(0xFF00FF41),
                )
            }
        }
    }
}
