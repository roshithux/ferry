package app.ferry

import android.Manifest
import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Icon as GraphicsIcon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        Ferry.startService(this)
        setContent {
            FerryTheme {
                SystemBarIcons(this)
                FerryScreen()
            }
        }
    }
}

/** Dark icons on the light theme, light icons on the dark one. */
@Composable
private fun SystemBarIcons(activity: ComponentActivity) {
    val dark = FerryColors.isDark
    DisposableEffect(dark) {
        val transparent = android.graphics.Color.TRANSPARENT
        val style = if (dark) SystemBarStyle.dark(transparent) else SystemBarStyle.light(transparent, transparent)
        activity.enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
        onDispose {}
    }
}

private const val SEARCH_RETRY_MS = 15_000L

/**
 * One screen, after the Figma design: large title and menu button, a big rounded panel
 * (the QR scanner until paired, then the Mac with its send buttons), and Recent below.
 */
@Composable
private fun FerryScreen() {
    val context = LocalContext.current
    val paired by Ferry.paired.collectAsStateWithLifecycle()
    val macs by Ferry.macs.collectAsStateWithLifecycle()
    val reachable by Ferry.macReachable.collectAsStateWithLifecycle()
    val checking by Ferry.checkingMac.collectAsStateWithLifecycle()

    // Pairing state, shared by the scanner and the menu's "Pair without camera".
    var scannedLink by remember { mutableStateOf<PairingLink?>(null) }
    var codePairing by remember { mutableStateOf<Pair<MacService, String>?>(null) }
    var pairError by remember { mutableStateOf<String?>(null) }
    var scanAttempt by remember { mutableIntStateOf(0) }

    // Coming back to the app: search again if a Mac is missing. A found paired Mac needs nothing.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        Ferry.checkMacSoon()
        if (!Ferry.macReachable.value) Ferry.discovery?.refresh()
    }

    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    // Unpaired with no Mac found yet: keep searching, so the "Pair without camera" list fills in.
    val searching = paired == null && macs.isEmpty()
    LaunchedEffect(searching) {
        while (searching) {
            delay(SEARCH_RETRY_MS)
            Ferry.discovery?.refresh()
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(FerryColors.background)
            .windowInsetsPadding(WindowInsets.statusBars)
    ) {
        LargeTitleBar("Ferry") {
            MenuButton(
                mac = paired,
                macs = macs.values.sortedBy { it.name },
                onPickMac = { mac ->
                    pairError = null
                    codePairing = mac to (1000..9999).random().toString()
                },
            )
        }
        HomeList(
            mac = paired,
            online = reachable,
            checking = checking,
            pairError = pairError,
            scanAttempt = scanAttempt,
            onScanned = { link ->
                pairError = null
                scannedLink = link
            },
        )
    }

    scannedLink?.let { link ->
        LaunchedEffect(link) {
            try {
                Ferry.pair(link)
            } catch (e: Exception) {
                pairError = e.message ?: "Pairing didn't finish. Please try again."
                scanAttempt++
            }
            scannedLink = null
        }
        AlertDialog(
            shape = FerryShapes.dialog,
            onDismissRequest = {},
            title = { Text("Pairing with ${link.name}") },
            text = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(12.dp))
                    Text("Connecting over Wi-Fi…")
                }
            },
            confirmButton = {},
        )
    }

    codePairing?.let { (mac, code) ->
        LaunchedEffect(mac.id, code) {
            try {
                Ferry.pair(mac, code)
            } catch (e: Exception) {
                pairError = e.message ?: "Pairing didn't finish. Please try again."
            }
            codePairing = null
        }
        AlertDialog(
            shape = FerryShapes.dialog,
            onDismissRequest = {},
            title = { Text("Confirm on your Mac") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Click Allow on ${mac.name}. It shows this code:")
                    Text(code, fontSize = 36.sp, fontWeight = FontWeight.Bold, letterSpacing = 8.sp)
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { codePairing = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun HomeList(
    mac: PairedMac?,
    online: Boolean,
    checking: Boolean,
    pairError: String?,
    scanAttempt: Int,
    onScanned: (PairingLink) -> Unit,
) {
    val context = LocalContext.current
    val activity by Ferry.activity.collectAsStateWithLifecycle()
    var recentOpen by rememberSaveable { mutableStateOf(true) }
    var batteryRestricted by remember { mutableStateOf(isBatteryRestricted(context)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { batteryRestricted = isBatteryRestricted(context) }

    LazyColumn(
        contentPadding = PaddingValues(bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 24.dp),
    ) {
        item {
            if (mac == null) {
                FerryPanel(Modifier.height(FerrySpacing.panelHeight)) {
                    // A new scanner after a failed attempt, so the same code can be read again.
                    key(scanAttempt) { ScannerPanel(onScanned) }
                }
            } else {
                FerryPanel { MacPanel(mac, online, checking) }
            }
        }

        if (mac == null && pairError != null) {
            item {
                Spacer(Modifier.height(12.dp))
                FerryNotice(pairError, isError = true)
            }
        }
        if (mac != null && batteryRestricted) {
            item {
                Spacer(Modifier.height(12.dp))
                FerryNotice(
                    "Android may stop Ferry in the background, so the Mac can't send to this phone.",
                    action = "Allow background" to { requestBatteryExemption(context) },
                )
            }
        }

        item {
            Spacer(Modifier.height(FerrySpacing.sectionTop))
            SectionHeaderRow("Recent", expanded = recentOpen, onToggle = { recentOpen = !recentOpen })
        }
        if (recentOpen) {
            if (activity.isEmpty()) {
                item {
                    Text(
                        if (mac == null) "Files and clipboard items you send or receive will show up here once you pair with your Mac."
                        else "Nothing sent yet. Send your clipboard or a file to ${mac.name}, or share to Ferry from any app.",
                        style = FerryType.subheadline,
                        color = FerryColors.secondaryLabel,
                        modifier = Modifier.padding(horizontal = FerrySpacing.screen, vertical = 8.dp),
                    )
                }
            }
            itemsIndexed(activity, key = { _, item -> item.time.toString() + item.title }) { index, item ->
                val tapLabel = when {
                    item.uri != null -> "Open"
                    item.text != null -> "Copy again"
                    else -> null
                }
                RecentRow(
                    title = item.title,
                    detail = item.detail,
                    incoming = item.incoming,
                    showDivider = index < activity.lastIndex,
                    onClickLabel = tapLabel,
                    onClick = tapLabel?.let { { Ferry.open(context, item) } },
                )
            }
        }
    }
}

/** The camera, live inside the panel until a Mac's QR code is read. */
@Composable
private fun ScannerPanel(onScanned: (PairingLink) -> Unit) {
    var hint by remember { mutableStateOf<String?>(null) }
    Box(Modifier.fillMaxSize()) {
        QrScanner(
            onScan = { text ->
                val link = PairingLink.parse(text)
                if (link != null) onScanned(link) else hint = "That's not a Ferry code. Scan the one in Ferry's window on the Mac."
            },
            modifier = Modifier.fillMaxSize(),
            cornerRadius = FerrySpacing.panelRadius,
        )
        Text(
            hint ?: "Scan the QR code in Ferry on your Mac",
            style = FerryType.footnote,
            color = Color.White,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0x99000000))))
                .padding(start = 20.dp, end = 20.dp, top = 28.dp, bottom = 18.dp),
        )
    }
}

/** The paired Mac: name, whether it's on this Wi-Fi, send buttons and transfers. */
@Composable
private fun MacPanel(mac: PairedMac, online: Boolean, checking: Boolean) {
    val context = LocalContext.current
    val busy by Ferry.busy.collectAsStateWithLifecycle()
    val transfers by Ferry.transfers.collectAsStateWithLifecycle()
    val pickFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            val label = if (uris.size == 1) "File sent to ${mac.name}" else "${uris.size} files sent to ${mac.name}"
            Ferry.sendInBackground(label) { uris.forEach { Ferry.sendUri(it) } }
        }
    }

    // A file on its way proves the Mac is here, even between checks.
    val connected = online || transfers.isNotEmpty()
    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(FerryColors.avatar),
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(R.drawable.ic_computer), contentDescription = null, tint = FerryColors.label, modifier = Modifier.size(24.dp))
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(mac.name, style = FerryType.headline, color = FerryColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    when {
                        connected -> "● Connected"
                        checking -> "Looking for it…"
                        else -> "○ Not reachable"
                    },
                    style = FerryType.footnote,
                    color = FerryColors.secondaryLabel,
                )
            }
        }
        // Only offer to send while the Mac answers; otherwise say how to get it back.
        if (connected) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CapsuleButton("Send clipboard", prominent = true, modifier = Modifier.weight(1f)) { Ferry.sendClipboard(context) }
                CapsuleButton("Send files", prominent = false, modifier = Modifier.weight(1f)) { pickFiles.launch(arrayOf("*/*")) }
            }
        } else if (!checking) {
            Text(
                "Open Ferry on ${mac.name} and connect both to the same Wi-Fi. They reconnect by themselves.",
                style = FerryType.subheadline,
                color = FerryColors.secondaryLabel,
            )
        }
        transfers.forEach { TransferRow(it) }
        busy?.takeIf { transfers.isEmpty() }?.let { label ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text(label, style = FerryType.footnote, color = FerryColors.secondaryLabel)
            }
        }
    }
}

/** The round button at the top right, with Ferry's menu. */
@Composable
private fun MenuButton(mac: PairedMac?, macs: List<MacService>, onPickMac: (MacService) -> Unit) {
    val context = LocalContext.current
    var open by remember { mutableStateOf(false) }
    var showTips by remember { mutableStateOf(false) }
    var showMacs by remember { mutableStateOf(false) }
    val theme by Ferry.theme.collectAsStateWithLifecycle()
    var themeOpen by remember { mutableStateOf(false) }
    Box {
        GlassMenuButton(contentDescription = "More options") {
            themeOpen = false
            open = true
        }
        FerryMenu(expanded = open, onDismiss = { open = false }) {
            if (mac == null) {
                FerryMenuItem("Pair without camera", Icons.Outlined.Search) {
                    open = false
                    showMacs = true
                }
            }
            FerryMenuItem("Quicker ways to send", Icons.Outlined.Info) {
                open = false
                showTips = true
            }
            if (Build.VERSION.SDK_INT >= 33) {
                FerryMenuItem("Add Quick Settings tile", Icons.Outlined.Add) {
                    open = false
                    requestTile(context)
                }
            }
            FerryMenuSeparator()
            FerryMenuSubmenu("Theme", value = theme.label, open = themeOpen, onToggle = { themeOpen = !themeOpen }) {
                ThemeChoice.entries.forEach { choice ->
                    FerryMenuItem(choice.label, checked = theme == choice) {
                        open = false
                        Ferry.setTheme(choice)
                    }
                }
            }
            if (mac != null) {
                FerryMenuSeparator()
                FerryMenuItem("Unpair ${mac.name}", Icons.Outlined.Delete, destructive = true) {
                    open = false
                    Ferry.unpair()
                }
            }
        }
    }
    if (showTips) QuickerWaysDialog(onDismiss = { showTips = false })
    if (showMacs) {
        PickMacDialog(
            macs = macs,
            onPick = {
                showMacs = false
                onPickMac(it)
            },
            onDismiss = { showMacs = false },
        )
    }
}

/** Fallback when the camera can't be used, and for Macs running an older Ferry. */
@Composable
private fun PickMacDialog(macs: List<MacService>, onPick: (MacService) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
            shape = FerryShapes.dialog,
        onDismissRequest = onDismiss,
        title = { Text("Pair without camera") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (macs.isEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 8.dp)) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(12.dp))
                        Text("Looking for Macs on this Wi-Fi…", color = FerryColors.secondaryLabel)
                    }
                } else {
                    Text("Pick your Mac, then click Allow on it.", color = FerryColors.secondaryLabel)
                    macs.forEach { mac ->
                        TextButton(onClick = { onPick(mac) }, modifier = Modifier.fillMaxWidth()) {
                            Text(mac.name, modifier = Modifier.fillMaxWidth(), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun QuickerWaysDialog(onDismiss: () -> Unit) {
    AlertDialog(
            shape = FerryShapes.dialog,
        onDismissRequest = onDismiss,
        title = { Text("Quicker ways to send") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Shortcut(Icons.Filled.Share, "Share any file or link, then pick Ferry.")
                Shortcut(Icons.Filled.Send, "Tap “Send clipboard” in Ferry's notification.")
                Shortcut(
                    painterResource(R.drawable.ic_clipboard_send),
                    if (Build.VERSION.SDK_INT >= 33) "Add the “Send clipboard” Quick Settings tile from this menu."
                    else "Add the “Send clipboard” tile when you edit Quick Settings.",
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

@Composable
private fun Shortcut(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp), tint = FerryColors.accent)
        Spacer(Modifier.width(12.dp))
        Text(text, style = FerryType.subheadline)
    }
}

@Composable
private fun Shortcut(icon: androidx.compose.ui.graphics.painter.Painter, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp), tint = FerryColors.accent)
        Spacer(Modifier.width(12.dp))
        Text(text, style = FerryType.subheadline)
    }
}

// Actions

private fun isBatteryRestricted(context: Context) =
    !context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)

@Suppress("BatteryLife")
private fun requestBatteryExemption(context: Context) {
    context.startActivity(
        Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))
    )
}

private fun requestTile(context: Context) {
    if (Build.VERSION.SDK_INT < 33) return
    context.getSystemService(StatusBarManager::class.java).requestAddTileService(
        ComponentName(context, ClipboardTileService::class.java),
        "Send clipboard",
        GraphicsIcon.createWithResource(context, R.drawable.ic_clipboard_send),
        context.mainExecutor,
    ) { result ->
        if (result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED) Ferry.toast("The tile is already in Quick Settings.")
    }
}
