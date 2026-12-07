package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Publish
import androidx.compose.material.icons.filled.RocketLaunch
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.data.network.UrlSecurityValidator
import com.example.data.update.AppUpdateInfo
import com.example.data.update.GitHubLatestApkRelease
import com.example.data.update.LocalApkMetadata
import com.example.data.update.ManagedAppRelease

private const val DEFAULT_GITHUB_REPO = "Ranox02/Achadinhos-VIP"

private fun resolveGitHubRepoUrls(input: String): Pair<String, String> {
    val parsed = AppUpdateInfo.parseGitHubRepo(input)
    val slug = if (parsed != null) "${parsed.first}/${parsed.second}" else DEFAULT_GITHUB_REPO
    return "https://github.com/$slug/releases" to "https://github.com/$slug/actions"
}

@Composable
fun AdminHubScreen(
    userEmail: String,
    latestAppUpdate: AppUpdateInfo?,
    managedApps: List<ManagedAppRelease>,
    isPublishing: Boolean,
    isFetchingGitHub: Boolean,
    onQuickBumpMainApp: (overrideApkUrl: String?, overrideChangelog: String?, isMandatory: Boolean?) -> Unit,
    onPublishMainAppCustom: (versionCode: Long, versionName: String, apkUrl: String, changelog: String, isMandatory: Boolean) -> Unit,
    onSaveManagedApp: (
        appId: String?,
        appName: String,
        packageName: String,
        versionCode: Long,
        versionName: String,
        apkUrl: String,
        changelog: String,
        isMandatory: Boolean
    ) -> Unit,
    onQuickBumpManagedApp: (ManagedAppRelease, overrideApkUrl: String?, overrideChangelog: String?) -> Unit,
    onDeleteManagedApp: (String) -> Unit,
    onFetchGitHubRelease: (repoInput: String, onSuccess: (GitHubLatestApkRelease) -> Unit) -> Unit,
    onInspectPickedApk: (uri: Uri, onSuccess: (LocalApkMetadata) -> Unit) -> Unit,
    onShareApkToCloud: (cachedFilePath: String?) -> Unit,
    isUploadingApk: Boolean = false,
    uploadApkProgress: Float = 0f,
    cloudStorageError: String? = null,
    onDismissCloudStorageError: () -> Unit = {},
    onUploadApkToCloud: (cachedFilePath: String?, packageName: String, versionCode: Long, versionName: String, onUploaded: (String) -> Unit) -> Unit = { _, _, _, _, _ -> },
    onShowMessage: (String) -> Unit
) {
    if (!AppUpdateInfo.isAdmin(userEmail)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                imageVector = Icons.Filled.Lock,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(48.dp)
            )
            Spacer(modifier = Modifier.size(12.dp))
            Text(
                text = "Acesso exclusivo do Administrador",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.size(6.dp))
            Text(
                text = "Esta aba é liberada apenas para a conta verificada do administrador.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
        return
    }

    val clipboard = LocalClipboardManager.current
    val uriHandler = LocalUriHandler.current

    val nextMainCode = remember(latestAppUpdate?.versionCode) {
        maxOf(BuildConfig.VERSION_CODE.toLong(), latestAppUpdate?.versionCode ?: 1L) + 1L
    }
    val nextMainName = remember(latestAppUpdate?.versionName, nextMainCode) {
        AppUpdateInfo.bumpVersionName(latestAppUpdate?.versionName, nextMainCode)
    }

    val hasSavedMainUrl = !latestAppUpdate?.apkUrl.isNullOrBlank()
    var showMainEditor by remember(hasSavedMainUrl) { mutableStateOf(!hasSavedMainUrl) }
    var mainApkOrRepoInput by remember(latestAppUpdate?.apkUrl) {
        mutableStateOf(latestAppUpdate?.apkUrl?.takeIf { it.isNotBlank() } ?: DEFAULT_GITHUB_REPO)
    }
    var mainVersionCode by remember(nextMainCode) { mutableStateOf(nextMainCode.toString()) }
    var mainVersionName by remember(nextMainName) { mutableStateOf(nextMainName) }
    var mainChangelog by remember { mutableStateOf("") }
    var mainIsMandatory by remember(latestAppUpdate?.isMandatory) {
        mutableStateOf(latestAppUpdate?.isMandatory ?: false)
    }
    var showMainVersionExtras by remember { mutableStateOf(false) }

    var showConfirmQuickMainDialog by remember { mutableStateOf(false) }
    var quickMainOverrideUrl by remember { mutableStateOf("") }
    var quickBumpTarget by remember { mutableStateOf<ManagedAppRelease?>(null) }
    var quickBumpOverrideUrl by remember { mutableStateOf("") }
    var quickBumpOverrideNotes by remember { mutableStateOf("") }

    var showAppEditorDialog by remember { mutableStateOf(false) }
    var editingApp by remember { mutableStateOf<ManagedAppRelease?>(null) }
    var deleteTarget by remember { mutableStateOf<ManagedAppRelease?>(null) }

    var pickedMainApkPath by remember { mutableStateOf<String?>(null) }

    val mainApkPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            onInspectPickedApk(uri) { meta ->
                mainVersionCode = maxOf(nextMainCode, meta.versionCode).toString()
                mainVersionName = meta.versionName
                pickedMainApkPath = meta.cachedFilePath
                onShowMessage("APK selecionado: ${meta.appName} v${meta.versionName}")
            }
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("admin_hub_list"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Header + 3-Step Quick Explanation (Answers "why Drive is empty")
        item {
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f)
                ),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.primary
                        ) {
                            Icon(
                                imageVector = Icons.Filled.AdminPanelSettings,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier
                                    .padding(8.dp)
                                    .size(22.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Central ADM Simplificada",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.VerifiedUser,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = userEmail,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.78f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "Central de Atualização via GitHub (100% Grátis):",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "• Envie o projeto para o GitHub e o GitHub Actions compila o .apk sozinho na nuvem e já publica em Releases. Depois toque em \"Buscar do GitHub\" abaixo e libere para todos!",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    val (releasesWebUrl, actionsWebUrl) = remember(mainApkOrRepoInput) {
                        resolveGitHubRepoUrls(mainApkOrRepoInput)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { uriHandler.openUri(releasesWebUrl) },
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("admin_hub_open_github")
                        ) {
                            Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Abrir Releases", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }

                        OutlinedButton(
                            onClick = { uriHandler.openUri(actionsWebUrl) },
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("admin_hub_open_github_actions")
                        ) {
                            Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Abrir Actions", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }

        // Section 1: Achadinhos VIP (Main App)
        item {
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.RocketLaunch,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Achadinhos VIP (App Principal)",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = if (latestAppUpdate != null) {
                                    "No ar: v${latestAppUpdate.versionName} (Build ${latestAppUpdate.versionCode})"
                                } else {
                                    "Instalado: v${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE})"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    if (hasSavedMainUrl) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Link,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = latestAppUpdate?.apkUrl.orEmpty(),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }

                        Button(
                            onClick = {
                                quickMainOverrideUrl = ""
                                showConfirmQuickMainDialog = true
                            },
                            enabled = !isPublishing,
                            shape = RoundedCornerShape(14.dp),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 52.dp)
                                .testTag("admin_hub_quick_bump_main")
                        ) {
                            if (isPublishing) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Liberando atualização...")
                            } else {
                                Icon(
                                    imageVector = Icons.Filled.Bolt,
                                    contentDescription = null,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "Atualizar Todos para v$nextMainName (2 Cliques)",
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }

                        val savedGitHubRepo = remember(latestAppUpdate?.apkUrl) {
                            AppUpdateInfo.parseGitHubRepo(latestAppUpdate?.apkUrl.orEmpty())
                        }
                        if (savedGitHubRepo != null) {
                            OutlinedButton(
                                onClick = {
                                    onFetchGitHubRelease("${savedGitHubRepo.first}/${savedGitHubRepo.second}") { release ->
                                        mainApkOrRepoInput = release.apkUrl
                                        mainVersionName = release.versionName
                                        if (release.releaseNotes.isNotBlank()) {
                                            mainChangelog = release.releaseNotes
                                        }
                                        val nextCode = maxOf(
                                            BuildConfig.VERSION_CODE.toLong(),
                                            latestAppUpdate?.versionCode ?: 1L
                                        ) + 1L
                                        onPublishMainAppCustom(
                                            nextCode,
                                            release.versionName,
                                            release.apkUrl,
                                            release.releaseNotes.ifBlank { "Nova versão v${release.versionName} disponível." },
                                            latestAppUpdate?.isMandatory ?: false
                                        )
                                    }
                                },
                                enabled = !isFetchingGitHub && !isPublishing,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("admin_hub_sync_github_main")
                            ) {
                                if (isFetchingGitHub) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("Buscando Release no GitHub...")
                                } else {
                                    Icon(Icons.Filled.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("Puxar Novo Release do GitHub e Atualizar")
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clickable { showMainEditor = !showMainEditor }
                            .padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (hasSavedMainUrl) {
                                "Configurar repositório ou link do GitHub"
                            } else {
                                "Configurar atualização via GitHub Releases"
                            },
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.weight(1f)
                        )
                        Icon(
                            imageVector = if (showMainEditor) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }

                    AnimatedVisibility(visible = showMainEditor) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedTextField(
                                value = mainApkOrRepoInput,
                                onValueChange = { mainApkOrRepoInput = it },
                                label = { Text("Repositório ou link do Release no GitHub") },
                                placeholder = { Text("Ex: $DEFAULT_GITHUB_REPO") },
                                supportingText = {
                                    Text("O repositório precisa ser Público e ter um Release publicado com o .apk anexado em Assets.")
                                },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("admin_hub_main_url_input")
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        val clipText = clipboard.getText()?.text.orEmpty().trim()
                                        if (clipText.isBlank()) {
                                            onShowMessage("Copie primeiro usuario/repositorio ou link do GitHub e toque aqui.")
                                        } else {
                                            val looksLikeRepoOnly = AppUpdateInfo.parseGitHubRepo(clipText) != null &&
                                                !clipText.substringBefore('?').substringBefore('#').endsWith(".apk", ignoreCase = true)
                                            if (looksLikeRepoOnly) {
                                                mainApkOrRepoInput = clipText
                                                onFetchGitHubRelease(clipText) { release ->
                                                    mainApkOrRepoInput = release.apkUrl
                                                    mainVersionName = release.versionName
                                                    if (release.releaseNotes.isNotBlank()) {
                                                        mainChangelog = release.releaseNotes
                                                    }
                                                }
                                            } else {
                                                mainApkOrRepoInput = AppUpdateInfo.normalizeApkDownloadUrl(clipText)
                                                onShowMessage("Link colado!")
                                            }
                                        }
                                    },
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("admin_hub_paste_main_url")
                                ) {
                                    Icon(Icons.Filled.ContentPaste, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Colar Link", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }

                                OutlinedButton(
                                    onClick = {
                                        val targetInput = mainApkOrRepoInput.trim().ifBlank { DEFAULT_GITHUB_REPO }
                                        mainApkOrRepoInput = targetInput
                                        onFetchGitHubRelease(targetInput) { release ->
                                            mainApkOrRepoInput = release.apkUrl
                                            mainVersionName = release.versionName
                                            if (release.releaseNotes.isNotBlank()) {
                                                mainChangelog = release.releaseNotes
                                            }
                                        }
                                    },
                                    enabled = !isFetchingGitHub,
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("admin_hub_fetch_github_main")
                                ) {
                                    if (isFetchingGitHub) {
                                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Buscando...")
                                    } else {
                                        Icon(Icons.Filled.Search, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Buscar do GitHub", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { showMainVersionExtras = !showMainVersionExtras }
                                    .padding(vertical = 2.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Versão: v${mainVersionName.trim()} (Build $mainVersionCode) • Ajustar",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Icon(
                                    imageVector = if (showMainVersionExtras) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            AnimatedVisibility(visible = showMainVersionExtras) {
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        OutlinedTextField(
                                            value = mainVersionCode,
                                            onValueChange = { mainVersionCode = it.filter { ch -> ch.isDigit() } },
                                            label = { Text("Build") },
                                            singleLine = true,
                                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                            modifier = Modifier.weight(1f)
                                        )
                                        OutlinedTextField(
                                            value = mainVersionName,
                                            onValueChange = { mainVersionName = it },
                                            label = { Text("Versão") },
                                            singleLine = true,
                                            modifier = Modifier.weight(1f)
                                        )
                                    }

                                    OutlinedTextField(
                                        value = mainChangelog,
                                        onValueChange = { mainChangelog = it },
                                        label = { Text("Novidades da versão (opcional)") },
                                        minLines = 2,
                                        maxLines = 3,
                                        modifier = Modifier.fillMaxWidth()
                                    )

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "Atualização Obrigatória",
                                                style = MaterialTheme.typography.titleSmall
                                            )
                                            Text(
                                                text = "Solicita atualização imediata ao abrir o app.",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        Switch(
                                            checked = mainIsMandatory,
                                            onCheckedChange = { mainIsMandatory = it }
                                        )
                                    }
                                }
                            }

                            Button(
                                onClick = {
                                    val trimmed = mainApkOrRepoInput.trim()
                                    val isRepoOnly = AppUpdateInfo.parseGitHubRepo(trimmed) != null &&
                                        !trimmed.substringBefore('?').substringBefore('#').endsWith(".apk", ignoreCase = true)
                                    if (isRepoOnly) {
                                        onFetchGitHubRelease(trimmed) { release ->
                                            val code = mainVersionCode.trim().toLongOrNull() ?: nextMainCode
                                            mainApkOrRepoInput = release.apkUrl
                                            mainVersionName = release.versionName
                                            onPublishMainAppCustom(
                                                code,
                                                release.versionName,
                                                release.apkUrl,
                                                mainChangelog.trim().ifBlank {
                                                    release.releaseNotes.ifBlank { "Nova versão v${release.versionName} disponível." }
                                                },
                                                mainIsMandatory
                                            )
                                        }
                                    } else {
                                        val cleanUrl = AppUpdateInfo.normalizeApkDownloadUrl(trimmed)
                                        val code = mainVersionCode.trim().toLongOrNull() ?: nextMainCode
                                        val vName = mainVersionName.trim().ifBlank { nextMainName }
                                        if (!UrlSecurityValidator.isPublicHttpsUrl(cleanUrl)) {
                                            onShowMessage("Digite seu repositório GitHub (ex: $DEFAULT_GITHUB_REPO) ou cole um link https:// válido.")
                                        } else {
                                            onPublishMainAppCustom(
                                                code,
                                                vName,
                                                cleanUrl,
                                                mainChangelog.trim().ifBlank { "Nova versão v$vName disponível." },
                                                mainIsMandatory
                                            )
                                        }
                                    }
                                },
                                enabled = !isPublishing && !isFetchingGitHub,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 50.dp)
                                    .testTag("admin_hub_publish_main_custom")
                            ) {
                                if (isPublishing || isFetchingGitHub) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.onPrimary
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("Enviando para todos...")
                                } else {
                                    Icon(Icons.Filled.Publish, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("Publicar via GitHub (v${mainVersionName.trim().ifBlank { nextMainName }})")
                                }
                            }
                        }
                    }
                }
            }
        }

        // Section 2 Header: Companion Apps
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Apps,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Column {
                        Text(
                            text = "Outros Apps Gerenciados",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "${managedApps.size} app(s) na central",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Button(
                    onClick = {
                        editingApp = null
                        showAppEditorDialog = true
                    },
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("admin_hub_add_app_button")
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Novo App")
                }
            }
        }

        if (managedApps.isEmpty()) {
            item {
                Card(
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Apps,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(36.dp)
                        )
                        Text(
                            text = "Nenhum outro app cadastrado ainda",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            textAlign = TextAlign.Center
                        )
                        Text(
                            text = "Toque em \"+ Novo App\" acima para conectar outro repositório público do GitHub e atualizar todos com 2 cliques.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        } else {
            items(managedApps, key = { it.id }) { app ->
                val nextCode = (app.versionCode + 1L).coerceAtLeast(2L)
                val nextVersionName = AppUpdateInfo.bumpVersionName(app.versionName, nextCode)

                Card(
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("admin_managed_app_card_${app.id}")
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.Top
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = app.appName,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = app.packageName,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.primaryContainer
                            ) {
                                Text(
                                    text = "v${app.versionName} • #${app.versionCode}",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }

                        if (app.changelog.isNotBlank()) {
                            Text(
                                text = app.changelog,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Link,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = app.apkUrl,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }

                        HorizontalDivider()

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Button(
                                onClick = {
                                    quickBumpTarget = app
                                    quickBumpOverrideUrl = ""
                                    quickBumpOverrideNotes = ""
                                },
                                enabled = !isPublishing,
                                shape = RoundedCornerShape(12.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("admin_quick_bump_app_${app.id}")
                            ) {
                                Icon(Icons.Filled.Bolt, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "Disparar v$nextVersionName",
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            IconButton(
                                onClick = {
                                    editingApp = app
                                    showAppEditorDialog = true
                                },
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("admin_edit_app_${app.id}")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Edit,
                                    contentDescription = "Editar ${app.appName}"
                                )
                            }

                            IconButton(
                                onClick = { deleteTarget = app },
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("admin_delete_app_${app.id}")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Delete,
                                    contentDescription = "Remover ${app.appName}",
                                    tint = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showConfirmQuickMainDialog) {
        AlertDialog(
            onDismissRequest = { showConfirmQuickMainDialog = false },
            title = { Text("Atualizar Achadinhos VIP para v$nextMainName?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Publicará a versão v$nextMainName (Build $nextMainCode) para todos os usuários conectados.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        text = "Deixe o campo abaixo vazio para manter o link atual, ou cole um novo link direto do GitHub Releases:",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = quickMainOverrideUrl,
                        onValueChange = { quickMainOverrideUrl = it },
                        label = { Text("Novo link do APK no GitHub (opcional)") },
                        placeholder = { Text("Vazio mantém o link atual") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedButton(
                        onClick = {
                            val clip = clipboard.getText()?.text.orEmpty().trim()
                            if (clip.isBlank()) {
                                onShowMessage("Copie primeiro o link do GitHub e toque aqui.")
                            } else {
                                quickMainOverrideUrl = AppUpdateInfo.normalizeApkDownloadUrl(clip)
                            }
                        },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                    ) {
                        Icon(Icons.Filled.ContentPaste, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Colar Link Novo")
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val overrideUrl = quickMainOverrideUrl.trim().takeIf { it.isNotBlank() }
                        showConfirmQuickMainDialog = false
                        onQuickBumpMainApp(overrideUrl, null, null)
                    },
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("admin_confirm_quick_bump_main")
                ) {
                    Text("Sim, Atualizar Todos")
                }
            },
            dismissButton = {
                OutlinedButton(
                    onClick = { showConfirmQuickMainDialog = false },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("Cancelar")
                }
            }
        )
    }

    val bumpApp = quickBumpTarget
    if (bumpApp != null) {
        val nextCode = (bumpApp.versionCode + 1L).coerceAtLeast(2L)
        val nextVersionName = AppUpdateInfo.bumpVersionName(bumpApp.versionName, nextCode)
        val gitHubRepo = remember(bumpApp.apkUrl) { AppUpdateInfo.parseGitHubRepo(bumpApp.apkUrl) }

        AlertDialog(
            onDismissRequest = { quickBumpTarget = null },
            title = { Text("Atualizar ${bumpApp.appName}?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Versão será elevada para v$nextVersionName (Build $nextCode) para todos os usuários conectados.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    if (gitHubRepo != null) {
                        OutlinedButton(
                            onClick = {
                                onFetchGitHubRelease("${gitHubRepo.first}/${gitHubRepo.second}") { release ->
                                    quickBumpOverrideUrl = release.apkUrl
                                    if (release.releaseNotes.isNotBlank()) {
                                        quickBumpOverrideNotes = release.releaseNotes
                                    }
                                }
                            },
                            enabled = !isFetchingGitHub,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                        ) {
                            Icon(Icons.Filled.Search, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(if (isFetchingGitHub) "Buscando..." else "Puxar Último Release do GitHub")
                        }
                    }
                    OutlinedTextField(
                        value = quickBumpOverrideUrl,
                        onValueChange = { quickBumpOverrideUrl = it },
                        label = { Text("Novo link APK no GitHub (opcional; vazio mantém o atual)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedButton(
                        onClick = {
                            val clip = clipboard.getText()?.text.orEmpty().trim()
                            if (clip.isBlank()) {
                                onShowMessage("Copie primeiro o link do GitHub e toque aqui.")
                            } else {
                                quickBumpOverrideUrl = AppUpdateInfo.normalizeApkDownloadUrl(clip)
                            }
                        },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                    ) {
                        Icon(Icons.Filled.ContentPaste, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Colar Link Novo")
                    }
                    OutlinedTextField(
                        value = quickBumpOverrideNotes,
                        onValueChange = { quickBumpOverrideNotes = it },
                        label = { Text("Novidades (opcional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val target = bumpApp
                        val urlOverride = quickBumpOverrideUrl.trim().takeIf { it.isNotBlank() }
                        val notesOverride = quickBumpOverrideNotes.trim().takeIf { it.isNotBlank() }
                        quickBumpTarget = null
                        onQuickBumpManagedApp(target, urlOverride, notesOverride)
                    },
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("admin_confirm_quick_bump_app")
                ) {
                    Text("Disparar v$nextVersionName")
                }
            },
            dismissButton = {
                OutlinedButton(
                    onClick = { quickBumpTarget = null },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("Cancelar")
                }
            }
        )
    }

    if (showAppEditorDialog) {
        ManagedAppEditorDialog(
            existing = editingApp,
            isFetchingGitHub = isFetchingGitHub,
            onFetchGitHubRelease = onFetchGitHubRelease,
            onInspectPickedApk = onInspectPickedApk,
            onShareApkToCloud = onShareApkToCloud,
            onDismiss = {
                showAppEditorDialog = false
                editingApp = null
            },
            onSave = { name, pkg, code, vName, url, notes, mandatory ->
                val targetId = editingApp?.id
                showAppEditorDialog = false
                editingApp = null
                onSaveManagedApp(targetId, name, pkg, code, vName, url, notes, mandatory)
            },
            onShowMessage = onShowMessage
        )
    }

    val appToDelete = deleteTarget
    if (appToDelete != null) {
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("Remover ${appToDelete.appName}?") },
            text = {
                Text("Este aplicativo deixará de aparecer na central de atualizações dos usuários.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        val id = appToDelete.id
                        deleteTarget = null
                        onDeleteManagedApp(id)
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    ),
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("Sim, Remover")
                }
            },
            dismissButton = {
                OutlinedButton(
                    onClick = { deleteTarget = null },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("Cancelar")
                }
            }
        )
    }
}

@Composable
private fun ManagedAppEditorDialog(
    existing: ManagedAppRelease?,
    isFetchingGitHub: Boolean,
    onFetchGitHubRelease: (repoInput: String, onSuccess: (GitHubLatestApkRelease) -> Unit) -> Unit,
    onInspectPickedApk: (uri: Uri, onSuccess: (LocalApkMetadata) -> Unit) -> Unit,
    onShareApkToCloud: (cachedFilePath: String?) -> Unit,
    onDismiss: () -> Unit,
    onSave: (
        appName: String,
        packageName: String,
        versionCode: Long,
        versionName: String,
        apkUrl: String,
        changelog: String,
        isMandatory: Boolean
    ) -> Unit,
    onShowMessage: (String) -> Unit
) {
    val clipboard = LocalClipboardManager.current
    val uriHandler = LocalUriHandler.current

    var appName by remember(existing) { mutableStateOf(existing?.appName.orEmpty()) }
    var packageName by remember(existing) { mutableStateOf(existing?.packageName.orEmpty()) }
    var apkUrlOrRepo by remember(existing) { mutableStateOf(existing?.apkUrl.orEmpty()) }
    var versionCode by remember(existing) {
        mutableStateOf((existing?.versionCode ?: 1L).toString())
    }
    var versionName by remember(existing) {
        mutableStateOf(existing?.versionName ?: "1.0")
    }
    var changelog by remember(existing) { mutableStateOf(existing?.changelog.orEmpty()) }
    var isMandatory by remember(existing) { mutableStateOf(existing?.isMandatory ?: false) }
    var attempted by remember { mutableStateOf(false) }

    val cleanPkg = packageName.trim()
    val cleanUrl = AppUpdateInfo.normalizeApkDownloadUrl(apkUrlOrRepo)
    val pkgError = if (attempted && !ManagedAppRelease.isValidPackageName(cleanPkg)) {
        "Use o ID Android válido (ex: com.suaempresa.meuapp)"
    } else null
    val urlError = if (attempted && !UrlSecurityValidator.isPublicHttpsUrl(cleanUrl)) {
        "Busque pelo repositório GitHub ou cole o link https:// do APK"
    } else null
    val nameError = if (attempted && appName.trim().isBlank()) {
        "Informe o nome do aplicativo"
    } else null

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = if (existing == null) "Cadastrar App via GitHub" else "Editar ${existing.appName}",
                style = MaterialTheme.typography.titleLarge
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        val (releasesUrl, _) = resolveGitHubRepoUrls(apkUrlOrRepo)
                        uriHandler.openUri(releasesUrl)
                    },
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                ) {
                    Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Abrir GitHub Releases")
                }

                OutlinedTextField(
                    value = appName,
                    onValueChange = { appName = it },
                    label = { Text("Nome do Aplicativo") },
                    placeholder = { Text("Ex: Meu App VIP") },
                    isError = nameError != null,
                    supportingText = nameError?.let { { Text(it) } },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("managed_app_name_input")
                )

                OutlinedTextField(
                    value = packageName,
                    onValueChange = { packageName = it },
                    label = { Text("ID do Pacote (applicationId)") },
                    placeholder = { Text("Ex: com.suaempresa.meuapp") },
                    isError = pkgError != null,
                    supportingText = pkgError?.let { { Text(it) } },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("managed_app_package_input")
                )

                OutlinedTextField(
                    value = apkUrlOrRepo,
                    onValueChange = { apkUrlOrRepo = it },
                    label = { Text("usuario/repositorio no GitHub") },
                    placeholder = { Text("Ex: $DEFAULT_GITHUB_REPO") },
                    isError = urlError != null,
                    supportingText = urlError?.let { { Text(it) } },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("managed_app_url_input")
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            val clipText = clipboard.getText()?.text.orEmpty().trim()
                            if (clipText.isBlank()) {
                                onShowMessage("Copie primeiro usuario/repositorio ou link do GitHub.")
                            } else {
                                val isRepo = AppUpdateInfo.parseGitHubRepo(clipText) != null &&
                                    !clipText.substringBefore('?').substringBefore('#').endsWith(".apk", ignoreCase = true)
                                if (isRepo) {
                                    apkUrlOrRepo = clipText
                                    onFetchGitHubRelease(clipText) { release ->
                                        apkUrlOrRepo = release.apkUrl
                                        if (appName.isBlank()) appName = release.repo
                                        versionName = release.versionName
                                        if (changelog.isBlank() && release.releaseNotes.isNotBlank()) {
                                            changelog = release.releaseNotes
                                        }
                                    }
                                } else {
                                    apkUrlOrRepo = AppUpdateInfo.normalizeApkDownloadUrl(clipText)
                                    onShowMessage("Link colado!")
                                }
                            }
                        },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("managed_app_paste_url_button")
                    ) {
                        Icon(Icons.Filled.ContentPaste, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Colar Link", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }

                    OutlinedButton(
                        onClick = {
                            if (apkUrlOrRepo.isBlank()) {
                                onShowMessage("Informe primeiro usuario/repositorio do GitHub acima.")
                            } else {
                                onFetchGitHubRelease(apkUrlOrRepo) { release ->
                                    apkUrlOrRepo = release.apkUrl
                                    if (appName.isBlank()) appName = release.repo
                                    versionName = release.versionName
                                    if (changelog.isBlank() && release.releaseNotes.isNotBlank()) {
                                        changelog = release.releaseNotes
                                    }
                                }
                            }
                        },
                        enabled = !isFetchingGitHub,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("managed_app_fetch_github_button")
                    ) {
                        if (isFetchingGitHub) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Filled.Search, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Buscar GitHub", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = versionCode,
                        onValueChange = { versionCode = it.filter { ch -> ch.isDigit() } },
                        label = { Text("Build") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = versionName,
                        onValueChange = { versionName = it },
                        label = { Text("Versão") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }

                OutlinedTextField(
                    value = changelog,
                    onValueChange = { changelog = it },
                    label = { Text("Novidades (opcional)") },
                    minLines = 2,
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Atualização obrigatória",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f)
                    )
                    Switch(
                        checked = isMandatory,
                        onCheckedChange = { isMandatory = it }
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    attempted = true
                    if (appName.trim().isBlank() || !ManagedAppRelease.isValidPackageName(cleanPkg)) {
                        return@Button
                    }
                    val trimmed = apkUrlOrRepo.trim()
                    val isRepoOnly = AppUpdateInfo.parseGitHubRepo(trimmed) != null &&
                        !trimmed.substringBefore('?').substringBefore('#').endsWith(".apk", ignoreCase = true)
                    if (isRepoOnly) {
                        onFetchGitHubRelease(trimmed) { release ->
                            val code = (versionCode.trim().toLongOrNull() ?: 1L).coerceIn(1L, 100_000_000L)
                            val vName = release.versionName.ifBlank { versionName.trim().ifBlank { "1.0" } }
                            val notes = changelog.trim().ifBlank { release.releaseNotes }
                            onSave(
                                appName.trim(),
                                cleanPkg,
                                code,
                                vName,
                                release.apkUrl,
                                notes,
                                isMandatory
                            )
                        }
                    } else if (UrlSecurityValidator.isPublicHttpsUrl(cleanUrl)) {
                        val code = (versionCode.trim().toLongOrNull() ?: 1L).coerceIn(1L, 100_000_000L)
                        val vName = versionName.trim().ifBlank { "1.0" }
                        onSave(
                            appName.trim(),
                            cleanPkg,
                            code,
                            vName,
                            cleanUrl,
                            changelog.trim(),
                            isMandatory
                        )
                    }
                },
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("managed_app_save_button")
            ) {
                Text("Salvar App")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text("Cancelar")
            }
        }
    )
}
