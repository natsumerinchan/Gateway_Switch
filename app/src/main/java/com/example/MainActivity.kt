package com.example

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Router
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.BackgroundMonitorHelper
import com.example.data.ThemeMode
import com.example.ui.AppTab
import com.example.ui.MainUiState
import com.example.ui.MainViewModel
import com.example.ui.components.ConfirmActionDialog
import com.example.ui.components.NoRootWarningDialog
import com.example.ui.components.RandomMacWarningDialog
import com.example.ui.components.ScriptPreviewDialog
import com.example.ui.screens.AboutScreen
import com.example.ui.screens.LogsScreen
import com.example.ui.screens.ProfileEditorScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.SwitchboardScreen
import com.example.ui.screens.ToolsScreen
import com.example.ui.theme.GatewaySwitchTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val state by viewModel.uiState.collectAsStateWithLifecycle()
            val darkTheme = when (state.themeMode) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            GatewaySwitchTheme(darkTheme = darkTheme) {
                val snackbarHostState = remember { SnackbarHostState() }
                val context = LocalContext.current
                val scope = rememberCoroutineScope()

                val lifecycleOwner = LocalLifecycleOwner.current
                DisposableEffect(lifecycleOwner) {
                    val observer = LifecycleEventObserver { _, event ->
                        if (event == Lifecycle.Event.ON_RESUME) {
                            viewModel.onAppResumed()
                        }
                    }
                    lifecycleOwner.lifecycle.addObserver(observer)
                    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
                }

                LaunchedEffect(Unit) {
                    viewModel.toastMessage.collect { msg ->
                        snackbarHostState.showSnackbar(msg)
                    }
                }

                val copyText: (String) -> Unit = { text ->
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("gateway_script", text))
                    scope.launch {
                        snackbarHostState.showSnackbar(context.getString(R.string.msg_copied))
                    }
                }

                GatewaySwitchApp(
                    state = state,
                    snackbarHostState = snackbarHostState,
                    viewModel = viewModel,
                    onCopyText = copyText,
                )
            }
        }
    }
}

private data class NavDestination(
    val tab: AppTab,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String,
)

private val NAV_DESTINATIONS = listOf(
    NavDestination(
        tab = AppTab.SWITCHBOARD,
        labelRes = R.string.nav_switchboard,
        selectedIcon = Icons.Filled.Router,
        unselectedIcon = Icons.Outlined.Router,
        testTag = "nav_switchboard",
    ),
    NavDestination(
        tab = AppTab.LOGS,
        labelRes = R.string.nav_logs,
        selectedIcon = Icons.Filled.History,
        unselectedIcon = Icons.Outlined.History,
        testTag = "nav_logs",
    ),
    NavDestination(
        tab = AppTab.TOOLS,
        labelRes = R.string.nav_tools,
        selectedIcon = Icons.Filled.Build,
        unselectedIcon = Icons.Outlined.Build,
        testTag = "nav_tools",
    ),
    NavDestination(
        tab = AppTab.SETTINGS,
        labelRes = R.string.nav_settings,
        selectedIcon = Icons.Filled.Settings,
        unselectedIcon = Icons.Outlined.Settings,
        testTag = "nav_settings",
    ),
)

@Composable
private fun GatewaySwitchApp(
    state: MainUiState,
    snackbarHostState: SnackbarHostState,
    viewModel: MainViewModel,
    onCopyText: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        viewModel.refreshBackgroundStatus()
        if (!granted) {
            scope.launch {
                snackbarHostState.showSnackbar(context.getString(R.string.tools_bg_notify_denied))
            }
        }
    }

    val openSettingsOrNotify: (List<Intent>) -> Unit = { intents ->
        val opened = BackgroundMonitorHelper.openFirstResolvableIntent(context, intents)
        if (!opened) {
            scope.launch {
                snackbarHostState.showSnackbar(context.getString(R.string.tools_bg_open_settings_failed))
            }
        }
    }
    val openWifiSettings: () -> Unit = {
        openSettingsOrNotify(
            listOf(
                Intent(Settings.ACTION_WIFI_SETTINGS),
                Intent(Settings.ACTION_WIRELESS_SETTINGS),
            ),
        )
    }

    val editingProfile = state.editingProfile
    if (editingProfile != null) {
        ProfileEditorScreen(
            initial = editingProfile,
            availableInterfaces = state.interfaces,
            currentSnapshot = state.activeSnapshot,
            currentWifiSsid = state.currentWifiSsid,
            showBackgroundKeepAliveHint = !state.isIgnoringBatteryOptimizations || !state.backgroundWifiMonitorEnabled,
            onOpenKeepAliveSettings = {
                viewModel.closeEditor()
                viewModel.selectTab(AppTab.SETTINGS)
            },
            onSave = viewModel::saveProfile,
            onPreviewScript = viewModel::previewProfileScript,
            onCancel = viewModel::closeEditor,
        )
    } else {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val useRail = maxWidth >= 720.dp

            Scaffold(
                contentWindowInsets = WindowInsets.safeDrawing,
                containerColor = MaterialTheme.colorScheme.background,
                snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
                bottomBar = {
                    if (!useRail) {
                        NavigationBar(
                            containerColor = MaterialTheme.colorScheme.surface,
                            tonalElevation = 2.dp,
                            windowInsets = WindowInsets.navigationBars,
                        ) {
                            NAV_DESTINATIONS.forEach { dest ->
                                val selected = state.currentTab == dest.tab
                                val label = stringResource(dest.labelRes)
                                NavigationBarItem(
                                    selected = selected,
                                    onClick = { viewModel.selectTab(dest.tab) },
                                    icon = {
                                        Icon(
                                            imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                            contentDescription = label,
                                        )
                                    },
                                    label = { Text(label) },
                                    modifier = Modifier.testTag(dest.testTag),
                                )
                            }
                        }
                    }
                },
            ) { innerPadding ->
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                ) {
                    if (useRail) {
                        NavigationRail(
                            modifier = Modifier
                                .fillMaxHeight()
                                .windowInsetsPadding(WindowInsets.navigationBars),
                            containerColor = MaterialTheme.colorScheme.surface,
                        ) {
                            Spacer(Modifier.height(16.dp))
                            NAV_DESTINATIONS.forEach { dest ->
                                val selected = state.currentTab == dest.tab
                                val label = stringResource(dest.labelRes)
                                NavigationRailItem(
                                    selected = selected,
                                    onClick = { viewModel.selectTab(dest.tab) },
                                    icon = {
                                        Icon(
                                            imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                            contentDescription = label,
                                        )
                                    },
                                    label = { Text(label) },
                                    modifier = Modifier.testTag(dest.testTag),
                                )
                            }
                        }
                    }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                        contentAlignment = Alignment.TopCenter,
                    ) {
                        val contentModifier = Modifier
                            .fillMaxSize()
                            .widthIn(max = 760.dp)

                        when (state.currentTab) {
                            AppTab.SWITCHBOARD -> SwitchboardScreen(
                                state = state,
                                onCheckRoot = viewModel::checkRootAndRefresh,
                                onRefreshNetwork = { viewModel.refreshNetwork(fetchPublicIp = true) },
                                onRefreshPublicIps = viewModel::refreshPublicIps,
                                onSelectInterface = viewModel::selectInterface,
                                onSaveCurrentAsProfile = { viewModel.openNewProfileEditor(fromCurrentNetwork = true) },
                                onCreateNewProfile = { viewModel.openNewProfileEditor(fromCurrentNetwork = false) },
                                onRestoreDhcp = viewModel::requestRestoreDhcp,
                                onApplyProfile = viewModel::applyProfile,
                                onEditProfile = viewModel::openEditProfileEditor,
                                onDuplicateProfile = viewModel::duplicateProfile,
                                onDeleteProfile = viewModel::requestDeleteProfile,
                                onPreviewScript = viewModel::previewProfileScript,
                                onOpenWifiSettings = openWifiSettings,
                                modifier = contentModifier,
                            )

                            AppTab.LOGS -> LogsScreen(
                                logs = state.logs,
                                onCopyText = onCopyText,
                                onClearLogs = viewModel::clearLogs,
                                modifier = contentModifier,
                            )

                            AppTab.TOOLS -> ToolsScreen(
                                state = state,
                                onCheckRoot = viewModel::checkRootAndRefresh,
                                onRestoreDhcp = viewModel::requestRestoreDhcp,
                                onPreviewDhcpScript = viewModel::previewDhcpScript,
                                onPingTest = viewModel::testGatewayConnectivity,
                                onRunWebAccessCheck = viewModel::runWebAccessCheck,
                                onRunNslookup = viewModel::runNslookup,
                                onRunTraceroute = viewModel::runTraceroute,
                                onDumpRoutes = viewModel::dumpSystemRoutes,
                                onCopyText = onCopyText,
                                modifier = contentModifier,
                            )

                            AppTab.SETTINGS -> {
                                if (state.showAboutSubpage) {
                                    AboutScreen(
                                        onBack = viewModel::closeAbout,
                                        modifier = contentModifier,
                                    )
                                } else {
                                    SettingsScreen(
                                        state = state,
                                        onSelectThemeMode = viewModel::setThemeMode,
                                        onToggleAutoConfig = viewModel::setAutoConfigEnabled,
                                        onRestoreSavedVpn = viewModel::restoreSavedVpnNow,
                                        onClearSavedVpn = viewModel::clearSavedVpnState,
                                        onUpdateNotificationDisplayConfig = viewModel::updateNotificationDisplayConfig,
                                        onToggleBackgroundMonitor = { enabled ->
                                            if (enabled &&
                                                BackgroundMonitorHelper.isNotificationPermissionRequired() &&
                                                !BackgroundMonitorHelper.hasNotificationPermission(context)
                                            ) {
                                                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                            }
                                            viewModel.setBackgroundWifiMonitorEnabled(enabled)
                                        },
                                        onRequestBatteryOptimization = {
                                            openSettingsOrNotify(BackgroundMonitorHelper.createBatteryOptimizationIntents(context))
                                        },
                                        onRequestNotificationPermission = {
                                            if (BackgroundMonitorHelper.isNotificationPermissionRequired() &&
                                                !BackgroundMonitorHelper.hasNotificationPermission(context)
                                            ) {
                                                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                            } else {
                                                openSettingsOrNotify(
                                                    listOf(
                                                        BackgroundMonitorHelper.createNotificationSettingsIntent(context),
                                                        BackgroundMonitorHelper.createAppDetailsIntent(context),
                                                    ),
                                                )
                                            }
                                        },
                                        onOpenAutoStartSettings = {
                                            openSettingsOrNotify(BackgroundMonitorHelper.createAutoStartIntents(context))
                                        },
                                        onOpenAppDetails = {
                                            openSettingsOrNotify(listOf(BackgroundMonitorHelper.createAppDetailsIntent(context)))
                                        },
                                        onToggleAutoApplyOnBoot = viewModel::setAutoApplyOnBoot,
                                        onSelectBootDelay = viewModel::setBootDelaySeconds,
                                        onPreviewBootScript = viewModel::previewBootScript,
                                        onViewBootLog = viewModel::viewBootLog,
                                        onCheckKernelCapabilities = viewModel::checkKernelCapabilities,
                                        onOpenAbout = viewModel::openAbout,
                                        modifier = contentModifier,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Shared dialogs (available both from main tabs and profile editor)
    state.scriptPreview?.let { preview ->
        ScriptPreviewDialog(
            title = preview.title,
            script = preview.script,
            onCopy = { onCopyText(preview.script) },
            onDismiss = viewModel::dismissScriptPreview,
        )
    }

    state.pendingDeleteProfile?.let { target ->
        ConfirmActionDialog(
            title = stringResource(R.string.dialog_delete_title),
            message = stringResource(R.string.dialog_delete_message, target.name),
            confirmText = stringResource(R.string.action_delete),
            isDestructive = true,
            onConfirm = viewModel::confirmDeleteProfile,
            onDismiss = viewModel::dismissDeleteDialog,
        )
    }

    if (state.showDhcpConfirmDialog) {
        ConfirmActionDialog(
            title = stringResource(R.string.dialog_dhcp_title),
            message = stringResource(R.string.dialog_dhcp_message, state.selectedInterfaceName),
            confirmText = stringResource(R.string.action_confirm),
            onConfirm = viewModel::confirmRestoreDhcp,
            onDismiss = viewModel::dismissDhcpDialog,
        )
    }

    if (state.showNoRootDialog) {
        NoRootWarningDialog(
            onRecheck = viewModel::checkRootAndRefresh,
            onDismiss = viewModel::dismissNoRootDialog,
        )
    }

    if (state.showRandomMacDialog) {
        RandomMacWarningDialog(
            macAddress = state.randomMacDialogAddress,
            onOpenWifiSettings = openWifiSettings,
            onRecheck = viewModel::checkRootAndRefresh,
            onDismiss = viewModel::dismissRandomMacDialog,
        )
    }
}
