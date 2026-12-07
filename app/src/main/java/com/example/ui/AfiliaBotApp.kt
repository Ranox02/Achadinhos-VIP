package com.example.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Insights
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.BuildConfig
import com.example.R
import com.example.auth.AuthBlockStore
import com.example.auth.AuthPreferences
import com.example.auth.AuthSessionGuard
import com.example.auth.applyColdStartPersistencePolicy
import com.example.auth.signOut
import com.example.data.ai.GeminiPromoAssistant
import com.example.data.local.LocalSecretsStore
import com.example.data.model.TrackedProduct
import com.example.data.network.ShopeeAffiliateService
import com.example.data.network.WhatsAppDispatcher
import com.example.data.network.WhatsAppShareTriggerBus
import com.example.data.repository.AffiliateBotRepository
import com.example.data.update.AppUpdateInfo
import com.example.ui.components.AddEditProductSheet
import com.example.ui.components.AppUpdateDialog
import com.example.ui.components.GreenApiActions
import com.example.ui.screens.AdminHubScreen
import com.example.ui.screens.AuthScreen
import com.example.ui.screens.ChatScreen
import com.example.ui.screens.DashboardScreen
import com.example.ui.screens.LogsScreen
import com.example.ui.screens.PerformanceScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.viewmodel.BotDashboardViewModel
import com.example.ui.viewmodel.PromoChatViewModel
import com.example.worker.BotWorkScheduler
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

const val ROUTE_RADAR = "radar"
const val ROUTE_ANALYTICS = "analytics"
const val ROUTE_LOGS = "logs"
const val ROUTE_CHAT = "chat"
const val ROUTE_SETTINGS = "settings"
const val ROUTE_ADMIN_HUB = "admin_hub"

private data class NavDestinationItem(
    val route: String,
    val labelRes: Int,
    val icon: ImageVector,
    val tag: String
)

private fun FirebaseAuth.authStateFlow(): Flow<FirebaseUser?> = callbackFlow {
    val listener = FirebaseAuth.AuthStateListener { auth ->
        trySend(auth.currentUser)
    }
    addAuthStateListener(listener)
    awaitClose { removeAuthStateListener(listener) }
}

@Composable
fun AppNavigation(auth: FirebaseAuth = Firebase.auth) {
    val context = LocalContext.current

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            applyColdStartPersistencePolicy(context)
            if (auth.currentUser == null) {
                AuthBlockStore.restoreSavedAccountsIfMissing(context)
            }
        }
    }

    val currentUser by auth.authStateFlow()
        .collectAsStateWithLifecycle(initialValue = auth.currentUser)
    val user = currentUser

    if (user == null) {
        AuthScreen(onAuthSuccess = {})
    } else {
        val resolvedEmail = remember(user.uid, user.email) {
            user.email?.takeIf { it.isNotBlank() }
                ?: user.providerData.firstOrNull { !it.email.isNullOrBlank() }?.email
                ?: AuthPreferences.getSavedAccount(context)?.email.orEmpty()
        }
        val resolvedName = remember(user.uid, user.displayName) {
            user.displayName?.takeIf { it.isNotBlank() }
                ?: user.providerData.firstOrNull { !it.displayName.isNullOrBlank() }?.displayName
                ?: AuthPreferences.getSavedAccount(context)?.name.orEmpty()
        }

        LaunchedEffect(user.uid, resolvedEmail, resolvedName) {
            withContext(Dispatchers.IO) {
                if (AuthPreferences.isRememberAccountEnabled(context)) {
                    AuthPreferences.saveAccount(context, resolvedName, resolvedEmail)
                }
            }
        }
        key(user.uid) {
            AfiliaBotShell(
                currentUserId = user.uid,
                userEmail = resolvedEmail,
                userName = resolvedName
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AfiliaBotShell(
    currentUserId: String,
    userEmail: String,
    userName: String
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }
    val snackbarHostState = remember { SnackbarHostState() }
    val navController = rememberNavController()

    val geminiAssistant = remember(currentUserId) { GeminiPromoAssistant() }

    val dashboardViewModel: BotDashboardViewModel = viewModel(
        key = "dash_$currentUserId",
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY])
                val dbId = app.getString(R.string.firestore_database_id)
                val db = FirebaseFirestore.getInstance(dbId)
                val updateManager = com.example.data.update.AppUpdateManager(db)
                BotDashboardViewModel(
                    repository = AffiliateBotRepository(db),
                    secretsStore = LocalSecretsStore(app),
                    shopeeService = ShopeeAffiliateService(),
                    whatsAppDispatcher = WhatsAppDispatcher(),
                    geminiAssistant = geminiAssistant,
                    appUpdateManager = updateManager,
                    currentUserId = currentUserId
                )
            }
        }
    )

    val chatViewModel: PromoChatViewModel = viewModel(
        key = "chat_$currentUserId",
        factory = viewModelFactory {
            initializer {
                PromoChatViewModel(geminiAssistant = geminiAssistant)
            }
        }
    )

    LaunchedEffect(currentUserId) {
        dashboardViewModel.startAutoLoop(context.applicationContext)
    }

    LaunchedEffect(dashboardViewModel) {
        dashboardViewModel.messages.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    val pendingShareOffer by WhatsAppShareTriggerBus.pendingOffer.collectAsStateWithLifecycle()
    LaunchedEffect(pendingShareOffer, currentUserId) {
        val offer = pendingShareOffer ?: return@LaunchedEffect
        WhatsAppShareTriggerBus.consume(offer)
        dashboardViewModel.dispatchCapturedIntentOffer(context, offer)
    }

    val botConfigState by dashboardViewModel.botConfigState.collectAsStateWithLifecycle()
    val productsState by dashboardViewModel.productsState.collectAsStateWithLifecycle()
    val logsState by dashboardViewModel.logsState.collectAsStateWithLifecycle()
    val secrets by dashboardViewModel.secrets.collectAsStateWithLifecycle()
    val urlLookup by dashboardViewModel.urlLookup.collectAsStateWithLifecycle()
    val isScanning by dashboardViewModel.isScanning.collectAsStateWithLifecycle()
    val isReplenishingReserve by dashboardViewModel.isReplenishingReserve.collectAsStateWithLifecycle()
    val isSyncingMetrics by dashboardViewModel.isSyncingMetrics.collectAsStateWithLifecycle()
    val aiGeneratingId by dashboardViewModel.aiGeneratingProductId.collectAsStateWithLifecycle()
    val discoverySettings by dashboardViewModel.discoverySettings.collectAsStateWithLifecycle()
    val discoveryState by dashboardViewModel.discoveryState.collectAsStateWithLifecycle()
    val latestAppUpdate by dashboardViewModel.latestAppUpdate.collectAsStateWithLifecycle()
    val managedApps by dashboardViewModel.managedApps.collectAsStateWithLifecycle()
    val isDownloadingUpdate by dashboardViewModel.isDownloadingUpdate.collectAsStateWithLifecycle()
    val installingAppId by dashboardViewModel.installingAppId.collectAsStateWithLifecycle()
    val downloadProgress by dashboardViewModel.downloadProgress.collectAsStateWithLifecycle()
    val isPublishingUpdate by dashboardViewModel.isPublishingUpdate.collectAsStateWithLifecycle()
    val isFetchingGitHub by dashboardViewModel.isFetchingGitHub.collectAsStateWithLifecycle()
    val isUploadingApk by dashboardViewModel.isUploadingApk.collectAsStateWithLifecycle()
    val uploadApkProgress by dashboardViewModel.uploadApkProgress.collectAsStateWithLifecycle()
    val cloudStorageError by dashboardViewModel.cloudStorageError.collectAsStateWithLifecycle()

    val chatMessages by chatViewModel.messages.collectAsStateWithLifecycle()
    val isChatSending by chatViewModel.isSending.collectAsStateWithLifecycle()

    var showProductSheet by remember { mutableStateOf(false) }
    var editingProduct by remember { mutableStateOf<TrackedProduct?>(null) }
    var showQuickHelp by remember { mutableStateOf(false) }
    var dismissedUpdateVersionCode by remember { mutableStateOf<Long?>(null) }

    val isAdmin = remember(userEmail) { AppUpdateInfo.isAdmin(userEmail) }
    val navItems = remember(isAdmin) {
        buildList {
            add(NavDestinationItem(ROUTE_RADAR, R.string.nav_radar, Icons.Filled.Radar, "nav_radar"))
            add(NavDestinationItem(ROUTE_ANALYTICS, R.string.nav_analytics, Icons.Filled.Insights, "nav_analytics"))
            add(NavDestinationItem(ROUTE_LOGS, R.string.nav_logs, Icons.Filled.History, "nav_logs"))
            add(NavDestinationItem(ROUTE_CHAT, R.string.nav_chat, Icons.Filled.AutoAwesome, "nav_chat"))
            add(NavDestinationItem(ROUTE_SETTINGS, R.string.nav_settings, Icons.Filled.Settings, "nav_settings"))
            if (isAdmin) {
                add(NavDestinationItem(ROUTE_ADMIN_HUB, R.string.nav_admin_hub, Icons.Filled.AdminPanelSettings, "nav_admin_hub"))
            }
        }
    }

    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route ?: ROUTE_RADAR

    val navigateTo: (String) -> Unit = { route ->
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    LaunchedEffect(isAdmin, currentRoute) {
        if (!isAdmin && currentRoute == ROUTE_ADMIN_HUB) {
            navigateTo(ROUTE_RADAR)
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        Row(modifier = Modifier.fillMaxSize()) {
            if (useRail) {
                NavigationRail {
                    navItems.forEach { item ->
                        val label = stringResource(id = item.labelRes)
                        NavigationRailItem(
                            selected = currentRoute == item.route,
                            onClick = { navigateTo(item.route) },
                            icon = { Icon(item.icon, contentDescription = label) },
                            label = { Text(label) },
                            modifier = Modifier.testTag(item.tag)
                        )
                    }
                }
            }

            Scaffold(
                modifier = Modifier.weight(1f),
                snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
                topBar = {
                    if (currentRoute != ROUTE_CHAT) {
                        val subtitle = when (currentRoute) {
                            ROUTE_RADAR -> "Acompanhe ofertas e envie no WhatsApp"
                            ROUTE_ANALYTICS -> "Cliques, compras e lucro estimado"
                            ROUTE_LOGS -> "Comprovantes de mensagens enviadas"
                            ROUTE_SETTINGS -> "Seu ID Shopee e envio no WhatsApp"
                            ROUTE_ADMIN_HUB -> "Central exclusiva de atualizações em 2 cliques"
                            else -> ""
                        }
                        CenterAlignedTopAppBar(
                            title = {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(
                                        text = stringResource(id = R.string.app_name),
                                        style = MaterialTheme.typography.titleLarge
                                    )
                                    if (subtitle.isNotBlank()) {
                                        Text(
                                            text = subtitle,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            },
                            actions = {
                                IconButton(
                                    onClick = { showQuickHelp = true },
                                    modifier = Modifier.testTag("quick_help_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.HelpOutline,
                                        contentDescription = "Como usar o app"
                                    )
                                }
                            }
                        )
                    }
                },
                floatingActionButton = {
                    if (currentRoute == ROUTE_RADAR) {
                        ExtendedFloatingActionButton(
                            onClick = {
                                editingProduct = null
                                dashboardViewModel.clearUrlLookup()
                                showProductSheet = true
                            },
                            icon = {
                                Icon(
                                    imageVector = Icons.Filled.Add,
                                    contentDescription = null
                                )
                            },
                            text = {
                                Text(stringResource(id = R.string.add_product))
                            },
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.testTag("add_product_fab")
                        )
                    }
                },
                bottomBar = {
                    if (!useRail) {
                        NavigationBar {
                            navItems.forEach { item ->
                                val label = stringResource(id = item.labelRes)
                                NavigationBarItem(
                                    selected = currentRoute == item.route,
                                    onClick = { navigateTo(item.route) },
                                    icon = { Icon(item.icon, contentDescription = label) },
                                    label = {
                                        Text(
                                            text = label,
                                            maxLines = 1,
                                            softWrap = false,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    },
                                    modifier = Modifier.testTag(item.tag)
                                )
                            }
                        }
                    }
                }
            ) { innerPadding ->
                NavHost(
                    navController = navController,
                    startDestination = ROUTE_RADAR,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    composable(ROUTE_RADAR) {
                        val activeConfig = (botConfigState as? com.example.data.model.UiState.Success)?.data
                        val hasShopeeApi = activeConfig != null && (
                            (activeConfig.shopeeAppId.isNotBlank() && secrets.shopeeAppSecret.isNotBlank()) ||
                                (activeConfig.shopeeAppId2.isNotBlank() && secrets.shopeeAppSecret2.isNotBlank())
                            )
                        val hasAccount2 = activeConfig?.hasAccount2Configured(secrets.shopeeAppSecret2) == true
                        DashboardScreen(
                            botConfigState = botConfigState,
                            productsState = productsState,
                            logsState = logsState,
                            isScanning = isScanning,
                            isReplenishingReserve = isReplenishingReserve,
                            aiGeneratingProductId = aiGeneratingId,
                            discoverySettings = discoverySettings,
                            discoveryState = discoveryState,
                            hasShopeeApiConfigured = hasShopeeApi,
                            hasAccount2Configured = hasAccount2,
                            onToggleBot = { dashboardViewModel.toggleBotEnabled(context.applicationContext, it) },
                            onScanNow = { dashboardViewModel.runManualScanNow(context) },
                            onToggleAutoDiscover = { dashboardViewModel.updateDiscoverySettings(enabled = it) },
                            onDiscoveryKeywordChange = { dashboardViewModel.updateDiscoverySettings(keyword = it) },
                            onDiscoveryKeyword2Change = { dashboardViewModel.updateDiscoverySettings(keyword2 = it) },
                            onDiscoverySortChange = { dashboardViewModel.updateDiscoverySettings(sortMode = it) },
                            onReplenishReserveNow = { dashboardViewModel.fillOfferReservesNow() },
                            onDiscoverOffersNow = { dashboardViewModel.discoverShopeeOffersNow() },
                            onAddDiscoveredOffer = { dashboardViewModel.addDiscoveredOfferToRadar(it) },
                            onSendDiscoveredOffer = { dashboardViewModel.sendDiscoveredOfferToWhatsApp(context, it) },
                            onAddProductClick = {
                                editingProduct = null
                                dashboardViewModel.clearUrlLookup()
                                showProductSheet = true
                            },
                            onEditProduct = { product ->
                                editingProduct = product
                                dashboardViewModel.clearUrlLookup()
                                showProductSheet = true
                            },
                            onDeleteProduct = { dashboardViewModel.deleteProduct(it) },
                            onToggleAutoSend = { dashboardViewModel.toggleProductAutoSend(it) },
                            onSendWhatsApp = { dashboardViewModel.sendProductToWhatsApp(context, it) },
                            onGenerateAiCopy = { dashboardViewModel.generateAiCopyForProduct(it) },
                            onAskGeminiAboutProduct = { product ->
                                chatViewModel.askAboutProduct(product)
                                navigateTo(ROUTE_CHAT)
                            },
                            onOpenSettings = { navigateTo(ROUTE_SETTINGS) }
                        )
                    }

                    composable(ROUTE_ANALYTICS) {
                        PerformanceScreen(
                            productsState = productsState,
                            isSyncing = isSyncingMetrics,
                            onSyncShopee = { dashboardViewModel.syncShopeeConversions() },
                            onRegisterLinkClick = { product ->
                                dashboardViewModel.registerLinkClick(product.id)
                            },
                            onUpdateMetrics = { productId, clicks, purchases, earnedProfit ->
                                dashboardViewModel.updateProductMetrics(
                                    productId = productId,
                                    clicksCount = clicks,
                                    purchasesCount = purchases,
                                    earnedProfit = earnedProfit
                                )
                            },
                            onOpenRadar = { navigateTo(ROUTE_RADAR) }
                        )
                    }

                    composable(ROUTE_LOGS) {
                        LogsScreen(
                            logsState = logsState,
                            onClearLogs = { dashboardViewModel.clearLogs() },
                            onShowMessage = { msg ->
                                scope.launch { snackbarHostState.showSnackbar(msg) }
                            }
                        )
                    }

                    composable(ROUTE_CHAT) {
                        ChatScreen(
                            messages = chatMessages,
                            isSending = isChatSending,
                            onSendMessage = { chatViewModel.sendMessage(it) },
                            onResetChat = { chatViewModel.resetConversation() },
                            onShowToast = { msg ->
                                scope.launch { snackbarHostState.showSnackbar(msg) }
                            }
                        )
                    }

                    composable(ROUTE_SETTINGS) {
                        SettingsScreen(
                            botConfigState = botConfigState,
                            secrets = secrets,
                            userEmail = userEmail,
                            userName = userName,
                            onSaveSettings = { cfg, appSecret, appSecret2, wppToken, webhookProvider, webhookInstanceId, webhookAuthToken ->
                                dashboardViewModel.saveSettings(
                                    appContext = context.applicationContext,
                                    config = cfg,
                                    shopeeAppSecret = appSecret,
                                    shopeeAppSecret2 = appSecret2,
                                    whatsappAccessToken = wppToken,
                                    webhookProvider = webhookProvider,
                                    webhookInstanceId = webhookInstanceId,
                                    webhookAuthToken = webhookAuthToken
                                )
                            },
                            onSignOut = {
                                BotWorkScheduler.syncScheduleAsync(
                                    context.applicationContext,
                                    enabled = false,
                                    intervalMinutes = com.example.data.model.BotConfig.DEFAULT_NEW_CHIP_MINUTES
                                )
                                signOut(
                                    context = context,
                                    credentialManager = credentialManager,
                                    scope = scope,
                                    forgetSavedAccount = false
                                )
                            },
                            onSwitchAccount = {
                                BotWorkScheduler.syncScheduleAsync(
                                    context.applicationContext,
                                    enabled = false,
                                    intervalMinutes = com.example.data.model.BotConfig.DEFAULT_NEW_CHIP_MINUTES
                                )
                                signOut(
                                    context = context,
                                    credentialManager = credentialManager,
                                    scope = scope,
                                    forgetSavedAccount = false,
                                    clearCredentialAutoSelect = true
                                )
                            },
                            onShowMessage = { msg ->
                                scope.launch { snackbarHostState.showSnackbar(msg) }
                            },
                            onTestWebhook = { url, recipient, provider, instanceId, authToken, cb ->
                                dashboardViewModel.testWebhookConnection(url, recipient, provider, instanceId, authToken, cb)
                            },
                            onTestIntentShare = { recipient ->
                                dashboardViewModel.testWhatsAppIntentShare(context, recipient)
                            },
                            greenApiActions = remember(dashboardViewModel) {
                                GreenApiActions(
                                    onCheckStatus = { url, instanceId, token, cb ->
                                        dashboardViewModel.checkGreenApiStatus(url, instanceId, token, cb)
                                    },
                                    onFetchQrCode = { url, instanceId, token, cb ->
                                        dashboardViewModel.fetchGreenApiQrCode(url, instanceId, token, cb)
                                    },
                                    onRequestAuthCode = { url, instanceId, token, phone, cb ->
                                        dashboardViewModel.requestGreenApiAuthCode(url, instanceId, token, phone, cb)
                                    },
                                    onFetchChats = { url, instanceId, token, cb ->
                                        dashboardViewModel.fetchGreenApiChats(url, instanceId, token, cb)
                                    }
                                )
                            },
                            latestAppUpdate = latestAppUpdate,
                            managedApps = managedApps,
                            isDownloadingUpdate = isDownloadingUpdate,
                            installingAppId = installingAppId,
                            downloadProgress = downloadProgress,
                            onDownloadAndInstall = { updateInfo ->
                                dashboardViewModel.downloadAndInstallUpdate(context, updateInfo)
                            },
                            onInstallManagedApp = { app ->
                                dashboardViewModel.installManagedApp(context, app)
                            },
                            onCheckUpdateManually = {
                                dashboardViewModel.checkForUpdateManually(BuildConfig.VERSION_CODE.toLong())
                            },
                            onOpenAdminHub = if (isAdmin) {
                                { navigateTo(ROUTE_ADMIN_HUB) }
                            } else null
                        )
                    }

                    composable(ROUTE_ADMIN_HUB) {
                        AdminHubScreen(
                            userEmail = userEmail,
                            latestAppUpdate = latestAppUpdate,
                            managedApps = managedApps,
                            isPublishing = isPublishingUpdate,
                            isFetchingGitHub = isFetchingGitHub,
                            isUploadingApk = isUploadingApk,
                            uploadApkProgress = uploadApkProgress,
                            cloudStorageError = cloudStorageError,
                            onDismissCloudStorageError = {
                                dashboardViewModel.clearCloudStorageError()
                            },
                            onQuickBumpMainApp = { overrideUrl, overrideNotes, mandatory ->
                                dashboardViewModel.quickBumpMainAppUpdate(
                                    adminEmail = userEmail,
                                    overrideApkUrl = overrideUrl,
                                    overrideChangelog = overrideNotes,
                                    isMandatory = mandatory
                                )
                            },
                            onPublishMainAppCustom = { versionCode, versionName, apkUrl, changelog, isMandatory ->
                                dashboardViewModel.publishAppUpdate(
                                    versionCode = versionCode,
                                    versionName = versionName,
                                    apkUrl = apkUrl,
                                    changelog = changelog,
                                    isMandatory = isMandatory,
                                    adminEmail = userEmail
                                )
                            },
                            onSaveManagedApp = { appId, appName, packageName, versionCode, versionName, apkUrl, changelog, isMandatory ->
                                dashboardViewModel.saveManagedApp(
                                    appId = appId,
                                    appName = appName,
                                    packageName = packageName,
                                    versionCode = versionCode,
                                    versionName = versionName,
                                    apkUrl = apkUrl,
                                    changelog = changelog,
                                    isMandatory = isMandatory,
                                    adminEmail = userEmail
                                )
                            },
                            onQuickBumpManagedApp = { app, overrideUrl, overrideNotes ->
                                dashboardViewModel.quickBumpManagedApp(
                                    app = app,
                                    adminEmail = userEmail,
                                    overrideApkUrl = overrideUrl,
                                    overrideChangelog = overrideNotes
                                )
                            },
                            onDeleteManagedApp = { appId ->
                                dashboardViewModel.deleteManagedApp(appId, userEmail)
                            },
                            onFetchGitHubRelease = { repoInput, onSuccess ->
                                dashboardViewModel.fetchGitHubLatestApk(
                                    repoInput = repoInput,
                                    onSuccess = onSuccess
                                )
                            },
                            onInspectPickedApk = { uri, onSuccess ->
                                dashboardViewModel.inspectPickedApkFile(
                                    context = context,
                                    uri = uri,
                                    onResult = onSuccess
                                )
                            },
                            onUploadApkToCloud = { cachedFilePath, pkgName, verCode, verName, onUploaded ->
                                dashboardViewModel.uploadApkToFirebaseCloud(
                                    context = context,
                                    adminEmail = userEmail,
                                    cachedApkPath = cachedFilePath,
                                    packageName = pkgName,
                                    versionCode = verCode,
                                    versionName = verName,
                                    onUploaded = onUploaded
                                )
                            },
                            onShareApkToCloud = { cachedFilePath ->
                                dashboardViewModel.shareApkToCloud(context, cachedFilePath)
                            },
                            onShowMessage = { msg ->
                                scope.launch { snackbarHostState.showSnackbar(msg) }
                            }
                        )
                    }
                }
            }
        }
    }

    if (showProductSheet) {
        AddEditProductSheet(
            editingProduct = editingProduct,
            urlLookupState = urlLookup,
            onAnalyzeUrl = { dashboardViewModel.resolveShopeeUrl(it) },
            onBuildAffiliatePreview = { dashboardViewModel.buildAffiliateUrlPreview(it) },
            onDismiss = {
                showProductSheet = false
                editingProduct = null
                dashboardViewModel.clearUrlLookup()
            },
            onSave = { existingId, title, url, affUrl, imgUrl, cat, cur, orig, target, comm, autoSend, paused ->
                dashboardViewModel.saveProduct(
                    existingId = existingId,
                    title = title,
                    productUrl = url,
                    affiliateUrl = affUrl,
                    imageUrl = imgUrl,
                    category = cat,
                    currentPrice = cur,
                    originalPrice = orig,
                    targetPrice = target,
                    commissionPercent = comm,
                    autoSend = autoSend,
                    paused = paused
                )
            }
        )
    }

    if (showQuickHelp) {
        QuickHelpDialog(onDismiss = { showQuickHelp = false })
    }
}

@Composable
private fun QuickHelpDialog(onDismiss: () -> Unit) {
    val steps = listOf(
        "1. Coloque seu ID Shopee" to "Na aba Configurar, digite apenas o número do seu ID de Afiliado Shopee e escolha como quer mandar no WhatsApp.",
        "2. Cole o link do produto" to "Copie o link de qualquer item no app da Shopee, toque em + Novo Produto e clique em Colar Link. Os dados vêm sozinhos.",
        "3. Defina o preço desejado" to "Escolha o valor alvo (ou toque em -10%, -20%). Quando o preço cair ou bater o desconto, o robô avisa.",
        "4. Envie e acompanhe os lucros" to "Toque em Texto IA e Enviar WhatsApp. Na aba Lucros você vê cliques, compras e comissão estimada."
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "Como usar o Achadinhos VIP",
                style = MaterialTheme.typography.titleLarge
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                steps.forEachIndexed { idx, (title, desc) ->
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            shape = CircleShape,
                            modifier = Modifier.size(26.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxSize(),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${idx + 1}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = title.substringAfter(". "),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = desc,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onDismiss,
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text("Entendi")
            }
        }
    )
}

