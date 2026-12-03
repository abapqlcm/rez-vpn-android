/*
 * REZ VPN - Copyright (C) 2026 REZ
 *
 * This program is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the
 * Free Software Foundation; either version 2 of the License, or (at your
 * option) any later version.  See <http://www.fsf.org/copyleft/gpl.txt>.
 */
package org.strongswan.android.rez

import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.animateFloatAsState
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import org.strongswan.android.BuildConfig
import org.strongswan.android.rez.data.ConnState
import org.strongswan.android.rez.data.VpnRepository
import org.strongswan.android.rez.data.Subscriptions
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import org.strongswan.android.rez.globe.GlobeLayer
import org.strongswan.android.rez.globe.GlobeMode
import org.strongswan.android.rez.ui.ActionRow
import org.strongswan.android.rez.ui.HomeScreen
import org.strongswan.android.rez.ui.RezColors
import org.strongswan.android.rez.ui.RezDialog
import org.strongswan.android.rez.ui.RezTextField
import org.strongswan.android.rez.ui.RezIcon
import org.strongswan.android.rez.ui.RezIcons
import org.strongswan.android.rez.ui.RezTheme
import org.strongswan.android.rez.ui.RezScreenBackground
import org.strongswan.android.rez.ui.RezSnack
import org.strongswan.android.rez.ui.RezSnackHost
import org.strongswan.android.rez.update.ReleaseInfo
import org.strongswan.android.rez.update.UpdateActivity
import org.strongswan.android.rez.update.Updates
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalView
import android.view.HapticFeedbackConstants
import org.strongswan.android.rez.ui.RoutesScreen
import org.strongswan.android.rez.ui.SettingsScreen
import org.strongswan.android.rez.ui.rezText
import org.strongswan.android.ui.VpnProfileImportActivity
import java.io.File

/** Import entry points (same flows as strongSwan: file, QR, link, manual) */
class ImportActions(
    val openFile: () -> Unit,
    val scanQr: () -> Unit,
    val enterLink: () -> Unit,
    val addManual: () -> Unit
)

/**
 * REZ VPN main screen: Kotlin + Jetpack Compose UI on top of the unchanged
 * strongSwan VPN core.  The orbit globe is an OpenGL ES layer behind the UI.
 */
/** debug builds only: globe preview of the connected state (see RezActivity.onCreate) */
private var previewConnected = false

class RezActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)
        VpnRepository.init(applicationContext)
        Subscriptions.init(applicationContext)
        /* debug builds only: "adb shell am start ... --ez rez_preview_connected true"
           renders the globe in its connected look (screenshots without a server) */
        previewConnected = BuildConfig.DEBUG && intent?.getBooleanExtra("rez_preview_connected", false) == true
        setContent { RezTheme { RezApp() } }
    }
}

private enum class Tab(val label: String) { HOME("Home"), ROUTES("Routes"), SETTINGS("Settings") }

fun startImport(context: Context, uri: Uri, grant: Boolean = false) {
    val intent = Intent(context, VpnProfileImportActivity::class.java)
    intent.action = Intent.ACTION_VIEW
    intent.data = uri
    if (grant) intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(intent)
}

@Composable
fun RezApp() {
    val context = LocalContext.current
    val state by VpnRepository.state.collectAsState()
    var tab by rememberSaveable { mutableIntStateOf(Tab.HOME.ordinal) }
    var slot by remember { mutableStateOf(Rect.Zero) }
    var showImport by remember { mutableStateOf(false) }
    var showLink by remember { mutableStateOf(false) }
    /* user setting; Battery Saver and "Remove animations" also switch the globe to low power */
    var lowPower by remember { mutableStateOf(VpnRepository.lowPowerAnimation) }
    var systemLow by remember { mutableStateOf(isPowerSave(context) || animationsOff(context)) }
    DisposableEffect(context) {
        val receiver = object : android.content.BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                systemLow = isPowerSave(context) || animationsOff(context)
            }
        }
        androidx.core.content.ContextCompat.registerReceiver(
            context, receiver, android.content.IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),
            androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED
        )
        onDispose { context.unregisterReceiver(receiver) }
    }

    /* only measure latency while the UI is visible */
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_START -> {
                    systemLow = isPowerSave(context) || animationsOff(context)
                    VpnRepository.setUiVisible(true)
                    VpnRepository.reloadProfiles()
                }
                Lifecycle.Event.ON_STOP -> VpnRepository.setUiVisible(false)
                else -> {}
            }
        }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs) }
    }

    /* 1.4.1: short haptic tick when the tunnel is up, a double one on errors */
    val view = LocalView.current
    var lastConn by remember { mutableStateOf(state.conn) }
    LaunchedEffect(state.conn) {
        if (state.conn != lastConn) {
            when (state.conn) {
                ConnState.CONNECTED -> view.performHapticFeedback(
                    if (android.os.Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.LONG_PRESS
                )
                ConnState.ERROR -> view.performHapticFeedback(
                    if (android.os.Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.REJECT else HapticFeedbackConstants.LONG_PRESS
                )
                else -> {}
            }
            lastConn = state.conn
        }
    }

    /* 1.4.1: update check on launch (once per new version) + periodic check */
    var offer by remember { mutableStateOf<ReleaseInfo?>(null) }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        /* rezTest build: no update checks (the release APK is another package) */
        if (BuildConfig.REZ_UPDATES) Updates.schedule(context)
        if (android.os.Build.VERSION.SDK_INT >= 33 && !Updates.askedNotifications(context) &&
            androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            Updates.markAskedNotifications(context)
            notifLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }
        if (!BuildConfig.REZ_UPDATES) return@LaunchedEffect
        val info = runCatching { Updates.fetchLatest() }.getOrNull()
        if (info != null && Updates.isNewer(info.version) && Updates.lastAnnounced(context) != info.version) offer = info
    }

    val fileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) startImport(context, uri)
    }
    val qrLauncher = rememberLauncherForActivityResult(ScanContract()) { result ->
        val text = result.contents ?: return@rememberLauncherForActivityResult
        handleQr(context, text.trim())
    }
    val actions = remember {
        ImportActions(
            openFile = { showImport = false; fileLauncher.launch(arrayOf("*/*")) },
            scanQr = {
                showImport = false
                qrLauncher.launch(
                    ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                        .setPrompt("Scan a REZ VPN profile QR code").setBeepEnabled(false)
                        .setOrientationLocked(false)
                )
            },
            enterLink = { showImport = false; showLink = true },
            addManual = {
                showImport = false
                context.startActivity(Intent(context, RezManualProfileActivity::class.java))
            }
        )
    }

    BackHandler(enabled = showImport || tab != Tab.HOME.ordinal) {
        if (showImport) showImport = false else tab = Tab.HOME.ordinal
    }

    Box(Modifier.fillMaxSize()) {
        /* layer 1-15: the globe (OpenGL), kept alive across tabs so it never restarts */
        val loc = state.profile?.location
        GlobeLayer(
            modifier = Modifier.fillMaxSize(),
            mode = if (previewConnected) GlobeMode.CONNECTED else when (state.conn) {
                ConnState.CONNECTING -> GlobeMode.CONNECTING
                ConnState.CONNECTED -> GlobeMode.CONNECTED
                ConnState.DISCONNECTING -> GlobeMode.DISCONNECTING
                ConnState.ERROR -> GlobeMode.ERROR
                else -> GlobeMode.IDLE
            },
            serverLat = loc?.lat ?: Double.NaN,
            serverLon = loc?.lon ?: Double.NaN,
            slot = slot,
            active = tab == Tab.HOME.ordinal,
            lowPower = lowPower || systemLow
        )

        /* 1.4.1 fix: one opaque backdrop over the globe for Routes and Settings.
           It stays solid while those two tabs cross-fade, so the paused globe
           never ghosts through a half transparent screen. */
        val backdrop by animateFloatAsState(
            targetValue = if (tab == Tab.HOME.ordinal) 0f else 1f,
            animationSpec = tween(if (tab == Tab.HOME.ordinal) 220 else 200, easing = FastOutSlowInEasing),
            label = "backdrop"
        )
        if (backdrop > 0f) {
            RezScreenBackground(Modifier.graphicsLayer { alpha = backdrop }) {}
        }

        /* edge to edge (1.4.1): every tab paints its own background behind the
           status bar; only Home lets the globe show through */
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                AnimatedContent(
                    targetState = tab,
                    transitionSpec = {
                        val dir = if (targetState > initialState) 1 else -1
                        (fadeIn(tween(260, delayMillis = 40)) + slideInHorizontally(tween(320, easing = FastOutSlowInEasing)) { dir * it / 10 }) togetherWith
                            (fadeOut(tween(180)) + slideOutHorizontally(tween(320, easing = FastOutSlowInEasing)) { -dir * it / 14 })
                    },
                    label = "tabs"
                ) { t ->
                    when (t) {
                        Tab.HOME.ordinal -> Box(Modifier.fillMaxSize().statusBarsPadding()) {
                            HomeScreen(
                                state,
                                onGlobeSlot = { slot = it },
                                onOpenSettings = { tab = Tab.SETTINGS.ordinal },
                                onOpenRoutes = { tab = Tab.ROUTES.ordinal },
                                onImport = { showImport = true }
                            )
                        }
                        else -> RezScreenBackground {
                            Box(Modifier.fillMaxSize().statusBarsPadding()) {
                                when (t) {
                                    Tab.ROUTES.ordinal -> RoutesScreen(state, actions)
                                    else -> SettingsScreen(lowPower) {
                                        lowPower = it
                                        VpnRepository.lowPowerAnimation = it
                                    }
                                }
                            }
                        }
                    }
                }
                RezSnackHost(Modifier.align(Alignment.BottomCenter))
            }
            BottomNav(tab) { tab = it }
        }

        /* import sheet */
        AnimatedVisibility(showImport, enter = fadeIn(), exit = fadeOut()) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color(0x99000410))
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { showImport = false }
            )
        }
        AnimatedVisibility(
            showImport,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = slideInVertically { it },
            exit = slideOutVertically { it }
        ) {
            ImportSheet(actions)
        }
    }

    offer?.let { info ->
        RezDialog(
            title = "Update available",
            onDismiss = { Updates.markAnnounced(context, info.version); offer = null },
            confirmText = "Update",
            dismissText = "Later",
            onConfirm = {
                Updates.markAnnounced(context, info.version)
                offer = null
                context.startActivity(Intent(context, UpdateActivity::class.java).putExtra(UpdateActivity.EXTRA_START, true))
            }
        ) {
            BasicText(
                "REZ VPN ${info.version} is ready. You have ${Updates.current}. It downloads inside the app and installs over this version, your profiles stay.",
                style = rezText(13.5f, color = RezColors.Muted2)
            )
        }
    }

    if (showLink) {
        var url by remember { mutableStateOf("") }
        var error by remember { mutableStateOf<String?>(null) }
        var working by remember { mutableStateOf(false) }
        val scope = rememberCoroutineScope()
        RezDialog(
            title = "Subscription link",
            onDismiss = { if (!working) showLink = false },
            confirmText = if (working) "Adding\u2026" else "Add",
            onConfirm = {
                val u = Uri.parse(url.trim())
                if ((u.scheme == "https" || u.scheme == "http") && !u.host.isNullOrEmpty()) {
                    working = true
                    error = null
                    scope.launch {
                        when (val r = Subscriptions.add(url.trim())) {
                            is Subscriptions.Result.Ok -> {
                                showLink = false
                                tab = Tab.ROUTES.ordinal
                                RezSnack.show(org.strongswan.android.rez.ui.updateSummary(r))
                            }
                            is Subscriptions.Result.NeedsImportScreen -> {
                                /* certificate profiles need the interactive import */
                                showLink = false
                                startImport(context, Uri.parse(r.url))
                            }
                            is Subscriptions.Result.Failed -> error = r.message
                        }
                        working = false
                    }
                } else {
                    error = "Enter an http(s) link"
                }
            },
            confirmEnabled = url.isNotBlank() && !working
        ) {
            BasicText(
                "Paste your subscription link from your VPN provider. Its profiles are listed under it in Routes and can be updated from the link at any time.",
                style = rezText(13f, color = RezColors.Muted)
            )
            Spacer(Modifier.height(14.dp))
            RezTextField(
                url, { url = it; error = null }, "Link",
                icon = RezIcons.Link, placeholder = "https://", error = error,
                keyboardType = androidx.compose.ui.text.input.KeyboardType.Uri
            )
        }
    }
}

private fun isPowerSave(context: Context): Boolean =
    (context.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isPowerSaveMode == true

/** developer option / accessibility "Remove animations" */
private fun animationsOff(context: Context): Boolean = try {
    android.provider.Settings.Global.getFloat(context.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
} catch (e: Exception) {
    false
}

/** QR content: a link to a profile, or the .sswan JSON itself */
private fun handleQr(context: Context, text: String) {
    val uri = Uri.parse(text)
    when {
        uri.scheme == "https" || uri.scheme == "http" -> startImport(context, uri)
        text.startsWith("{") -> {
            try {
                val dir = File(context.cacheDir, "qr").apply { mkdirs() }
                val file = File(dir, "profile.sswan")
                file.writeText(text)
                val content = FileProvider.getUriForFile(context, context.packageName + ".files", file)
                startImport(context, content, grant = true)
            } catch (e: Exception) {
                RezSnack.show("Could not read the QR profile", error = true)
            }
        }
        else -> RezSnack.show("This QR code is not a VPN profile", error = true)
    }
}

@Composable
private fun ImportSheet(actions: ImportActions) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp))
            .background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color(0xFF0B1E38), Color(0xFF061426))))
            .border(1.dp, Color(0x4050AAFF), RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { }
            .navigationBarsPadding()
            .padding(top = 12.dp, bottom = 16.dp)
    ) {
        Box(
            Modifier
                .align(Alignment.CenterHorizontally)
                .size(width = 40.dp, height = 4.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(Color(0x40FFFFFF))
        )
        BasicText("Import VPN profile", style = rezText(17f, FontWeight.Medium), modifier = Modifier.padding(start = 20.dp, top = 16.dp))
        BasicText(
            "Profiles come from your VPN provider as a file, QR code or link.",
            style = rezText(11.5f, color = RezColors.Muted),
            modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 8.dp)
        )
        ActionRow(RezIcons.File, "Import file", null, actions.openFile)
        ActionRow(RezIcons.Qr, "Scan QR code", null, actions.scanQr)
        ActionRow(RezIcons.Link, "Subscription link", null, actions.enterLink)
        ActionRow(RezIcons.Plus, "Add manually", null, actions.addManual)
    }
}

@Composable
private fun BottomNav(tab: Int, onSelect: (Int) -> Unit) {
    Column(Modifier.fillMaxWidth().background(Color(0xD9030A16))) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(RezColors.Line))
        Row(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .height(72.dp)
                .padding(top = 10.dp)
        ) {
            NavItem(RezIcons.Home, Tab.HOME, tab, onSelect, Modifier.weight(1f))
            NavItem(RezIcons.Routes, Tab.ROUTES, tab, onSelect, Modifier.weight(1f))
            NavItem(RezIcons.Settings, Tab.SETTINGS, tab, onSelect, Modifier.weight(1f))
        }
    }
}

@Composable
private fun NavItem(icon: ImageVector, t: Tab, current: Int, onSelect: (Int) -> Unit, modifier: Modifier) {
    val on = current == t.ordinal
    val color = if (on) RezColors.Teal else RezColors.Muted
    Column(
        modifier
            .semantics { selected = on; contentDescription = t.label }
            .clickable(role = Role.Tab) { onSelect(t.ordinal) },
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        RezIcon(icon, color, 22.dp)
        Spacer(Modifier.height(4.dp))
        BasicText(t.label, style = rezText(10.5f, color = color))
        Spacer(Modifier.height(5.dp))
        Box(
            Modifier
                .size(width = 30.dp, height = 2.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(if (on) RezColors.Teal else Color.Transparent)
        )
    }
}
