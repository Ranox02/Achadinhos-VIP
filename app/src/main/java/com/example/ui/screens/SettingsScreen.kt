package com.example.ui.screens

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Update
import androidx.compose.material.icons.filled.Wallpaper
import androidx.core.content.pm.PackageInfoCompat
import com.example.BuildConfig
import com.example.data.update.AppUpdateInfo
import com.example.data.update.ManagedAppRelease
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.auth.AuthPreferences
import com.example.auth.BiometricAuthResult
import com.example.auth.BiometricHelper
import com.example.auth.BiometricStatus
import com.example.auth.LoginBackgroundMode
import com.example.auth.findFragmentActivity
import kotlinx.coroutines.launch
import com.example.data.model.AntiBanProfile
import com.example.data.model.BotConfig
import com.example.data.model.SecretCredentials
import com.example.data.model.UiState
import com.example.data.model.WebhookProvider
import com.example.data.model.WhatsappChannelMode
import com.example.data.network.GreenApiTools
import com.example.data.network.UrlSecurityValidator
import com.example.ui.components.GreenApiActions
import com.example.ui.components.GreenApiAssistantPanel
import kotlin.math.roundToLong

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    botConfigState: UiState<BotConfig>,
    secrets: SecretCredentials,
    userEmail: String,
    userName: String,
    onSaveSettings: (
        BotConfig,
        shopeeAppSecret: String,
        shopeeAppSecret2: String,
        whatsappAccessToken: String,
        webhookProvider: WebhookProvider,
        webhookInstanceId: String,
        webhookAuthToken: String
    ) -> Unit,
    onSignOut: () -> Unit,
    onSwitchAccount: () -> Unit,
    onShowMessage: (String) -> Unit,
    onTestWebhook: ((String, String, WebhookProvider, String, String, (Boolean, String) -> Unit) -> Unit)? = null,
    onTestIntentShare: ((String) -> Unit)? = null,
    greenApiActions: GreenApiActions? = null,
    latestAppUpdate: AppUpdateInfo? = null,
    managedApps: List<ManagedAppRelease> = emptyList(),
    isDownloadingUpdate: Boolean = false,
    installingAppId: String? = null,
    downloadProgress: Float = 0f,
    onDownloadAndInstall: ((AppUpdateInfo) -> Unit)? = null,
    onInstallManagedApp: ((ManagedAppRelease) -> Unit)? = null,
    onCheckUpdateManually: (() -> Unit)? = null,
    onOpenAdminHub: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val clipboard = LocalClipboardManager.current
    val config = (botConfigState as? UiState.Success)?.data ?: BotConfig()
    var rememberAccount by remember {
        mutableStateOf(AuthPreferences.isRememberAccountEnabled(context))
    }
    val scope = rememberCoroutineScope()
    var biometricEnabled by remember {
        mutableStateOf(AuthPreferences.isBiometricLoginEnabled(context))
    }
    var biometricStatus by remember {
        mutableStateOf(BiometricHelper.checkBiometricStatus(context))
    }
    var isTestingBiometric by remember { mutableStateOf(false) }

    var affiliateId by remember(config.affiliateId) { mutableStateOf(config.affiliateId) }
    var affiliateId2 by remember(config.affiliateId2) { mutableStateOf(config.affiliateId2) }
    var subId by remember(config.subId) { mutableStateOf(config.subId) }
    var shopeeAppId by remember(config.shopeeAppId) { mutableStateOf(config.shopeeAppId) }
    var shopeeAppId2 by remember(config.shopeeAppId2) { mutableStateOf(config.shopeeAppId2) }
    var shopeeAppSecret by remember(secrets.shopeeAppSecret) { mutableStateOf(secrets.shopeeAppSecret) }
    var shopeeAppSecret2 by remember(secrets.shopeeAppSecret2) { mutableStateOf(secrets.shopeeAppSecret2) }
    var showAdvancedShopee by remember(config.shopeeAppId, config.shopeeAppId2, secrets.shopeeAppSecret, secrets.shopeeAppSecret2) {
        mutableStateOf(config.shopeeAppId.isNotBlank() || config.shopeeAppId2.isNotBlank() || secrets.shopeeAppSecret.isNotBlank() || secrets.shopeeAppSecret2.isNotBlank())
    }

    var channelMode by remember(config.whatsappChannel) { mutableStateOf(config.channelMode) }
    var recipient by remember(config.whatsappRecipient) {
        mutableStateOf(
            if (config.whatsappRecipient == "Grupo VIP WhatsApp (Automático)") "" else config.whatsappRecipient
        )
    }
    var recipient2 by remember(config.whatsappRecipient2) { mutableStateOf(config.whatsappRecipient2) }
    var recipient3 by remember(config.whatsappRecipient3) { mutableStateOf(config.whatsappRecipient3) }
    var phoneNumberId by remember(config.whatsappPhoneNumberId) { mutableStateOf(config.whatsappPhoneNumberId) }
    var whatsappToken by remember(secrets.whatsappAccessToken) { mutableStateOf(secrets.whatsappAccessToken) }
    var webhookProvider by remember(secrets.webhookProvider, config.webhookUrl) {
        val host = UrlSecurityValidator.extractNormalizedHost(config.webhookUrl)
        mutableStateOf(
            when {
                host == "green-api.com" || host.endsWith(".green-api.com") ||
                    host == "greenapi.com" || host.endsWith(".greenapi.com") -> WebhookProvider.GREEN_API
                host == "api.callmebot.com" || host.endsWith(".callmebot.com") -> WebhookProvider.CALLMEBOT
                else -> WebhookProvider.fromRaw(secrets.webhookProvider)
            }
        )
    }
    var webhookUrl by remember(config.webhookUrl, secrets.webhookProvider) {
        val host = UrlSecurityValidator.extractNormalizedHost(config.webhookUrl)
        mutableStateOf(
            when {
                host == "httpbin.org" || host.endsWith(".httpbin.org") -> ""
                config.webhookUrl.isBlank() && WebhookProvider.fromRaw(secrets.webhookProvider) == WebhookProvider.GREEN_API ->
                    "https://api.green-api.com"
                else -> config.webhookUrl
            }
        )
    }
    var webhookInstanceId by remember(secrets.webhookInstanceId) { mutableStateOf(secrets.webhookInstanceId) }
    var webhookAuthToken by remember(secrets.webhookAuthToken) { mutableStateOf(secrets.webhookAuthToken) }

    var isTestingWebhook by remember { mutableStateOf(false) }
    var webhookTestMessage by remember { mutableStateOf<String?>(null) }

    var minDiscount by remember(config.minDiscountPercent) { mutableFloatStateOf(config.minDiscountPercent.toFloat()) }
    var checkIntervalMinutes by remember(config.checkIntervalMinutes) {
        mutableLongStateOf(config.effectiveIntervalMinutes)
    }
    val selectedAntiBanProfile = BotConfig.resolveAntiBanProfile(checkIntervalMinutes)
    var template by remember(config.messageTemplate) { mutableStateOf(config.messageTemplate) }
    var showTemplateEditor by remember { mutableStateOf(false) }
    var showBgPickerDialog by remember { mutableStateOf(false) }
    var attemptedSave by remember { mutableStateOf(false) }
    var showConfirmSaveDialog by remember { mutableStateOf(false) }
    var showConfirmSignOutDialog by remember { mutableStateOf(false) }
    var showConfirmSwitchAccountDialog by remember { mutableStateOf(false) }

    val isAdmin = remember(userEmail) { AppUpdateInfo.isAdmin(userEmail) }

    val cleanAffiliateId = affiliateId.trim()
    val affiliateIdError = when {
        !attemptedSave -> null
        cleanAffiliateId.isNotBlank() && !cleanAffiliateId.all { it.isDigit() } ->
            "O ID de Afiliado deve conter apenas números (ex: 1839201920). Não use letras ou pontuações."
        else -> null
    }

    val cleanAffiliateId2 = affiliateId2.trim()
    val affiliateId2Error = when {
        !attemptedSave -> null
        cleanAffiliateId2.isNotBlank() && !cleanAffiliateId2.all { it.isDigit() } ->
            "O ID de Afiliado (Conta 2) deve conter apenas números (ex: 1948572019)."
        else -> null
    }

    val cleanRecipient = recipient.trim()
    val cleanRecipient2 = recipient2.trim()
    val cleanRecipient3 = recipient3.trim()
    val recipientDigits = cleanRecipient.filter { it.isDigit() }
    val recipientError = when {
        !attemptedSave -> null
        channelMode == WhatsappChannelMode.CLOUD_API && cleanRecipient.isBlank() ->
            "No modo Cloud API, o número de telefone de destino é obrigatório."
        channelMode == WhatsappChannelMode.CLOUD_API && (!cleanRecipient.all { it.isDigit() } || cleanRecipient.length < 10) ->
            "Informe o número completo com DDI (55) e DDD sem traços (somente dígitos, ex: 5511999999999)."
        channelMode == WhatsappChannelMode.INTENT &&
            cleanRecipient.isNotBlank() &&
            cleanRecipient.all { it.isDigit() || it == '+' || it == '-' || it == ' ' || it == '(' || it == ')' || it == '.' } &&
            recipientDigits.length !in 10..15 ->
            "Número incompleto: informe DDD + número (ex: 11999999999) ou o nome/link do grupo."
        channelMode == WhatsappChannelMode.WEBHOOK && webhookProvider == WebhookProvider.GREEN_API && cleanRecipient.isBlank() ->
            "Informe o número (ex: 5511999999999) ou ID do grupo (@g.us) de destino."
        channelMode == WhatsappChannelMode.WEBHOOK && webhookProvider == WebhookProvider.GREEN_API && !cleanRecipient.contains("@") && recipientDigits.length < 10 ->
            "Informe o número com DDD e DDI (ex: 5511999999999) ou um ID de grupo terminado em @g.us."
        channelMode == WhatsappChannelMode.WEBHOOK && webhookProvider == WebhookProvider.CALLMEBOT && recipientDigits.length < 10 ->
            "Informe seu número do WhatsApp com DDD e DDI (ex: 5511999999999)."
        channelMode == WhatsappChannelMode.WEBHOOK && (webhookProvider == WebhookProvider.EVOLUTION_API || webhookProvider == WebhookProvider.Z_API) && cleanRecipient.isBlank() ->
            "Informe o número ou ID do Grupo de destino para a ${webhookProvider.shortTitle}."
        else -> null
    }

    val cleanPhoneNumberId = phoneNumberId.trim()
    val phoneNumberIdError = when {
        !attemptedSave -> null
        channelMode == WhatsappChannelMode.CLOUD_API && cleanPhoneNumberId.isBlank() ->
            "O ID do Número de Telefone na Meta Cloud API é obrigatório."
        channelMode == WhatsappChannelMode.CLOUD_API && !cleanPhoneNumberId.matches(Regex("^[0-9]{5,32}$")) ->
            "O ID do Número na Meta Cloud API deve conter apenas dígitos (ex: 109283746554321)."
        else -> null
    }

    val whatsappTokenError = when {
        !attemptedSave -> null
        channelMode == WhatsappChannelMode.CLOUD_API && whatsappToken.isBlank() ->
            "O Token de Acesso da Cloud API é obrigatório para autenticar o envio."
        else -> null
    }

    val effectiveWebhookUrl = when {
        channelMode == WhatsappChannelMode.WEBHOOK && webhookProvider == WebhookProvider.CALLMEBOT ->
            "https://api.callmebot.com/whatsapp.php"
        channelMode == WhatsappChannelMode.WEBHOOK && webhookProvider == WebhookProvider.GREEN_API ->
            webhookUrl.trim().let {
                val host = UrlSecurityValidator.extractNormalizedHost(it)
                if (it.isBlank() || host == "callmebot.com" || host.endsWith(".callmebot.com")) {
                    "https://api.green-api.com"
                } else {
                    it
                }
            }
        else -> webhookUrl.trim()
    }
    val cleanWebhookUrl = effectiveWebhookUrl.trim()
    val cleanWebhookHost = UrlSecurityValidator.extractNormalizedHost(cleanWebhookUrl)
    val isFullGreenApiUrl = cleanWebhookUrl.contains("/waInstance") && cleanWebhookUrl.contains("/sendMessage")
    val webhookUrlError = when {
        !attemptedSave -> null
        channelMode == WhatsappChannelMode.WEBHOOK && webhookProvider != WebhookProvider.CALLMEBOT && cleanWebhookUrl.isBlank() ->
            "Informe a URL do seu Webhook (${webhookProvider.shortTitle})."
        channelMode == WhatsappChannelMode.WEBHOOK && webhookProvider != WebhookProvider.CALLMEBOT &&
            (cleanWebhookHost == "httpbin.org" || cleanWebhookHost.endsWith(".httpbin.org")) ->
            "httpbin.org é apenas um endpoint de teste e não entrega mensagens no WhatsApp."
        channelMode == WhatsappChannelMode.WEBHOOK && webhookProvider != WebhookProvider.CALLMEBOT && !UrlSecurityValidator.isPublicHttpsUrl(cleanWebhookUrl) ->
            "Por segurança, use uma URL pública válida começando com https:// (conexão criptografada)."
        else -> null
    }

    val cleanWebhookInstanceId = webhookInstanceId.trim()
    val webhookInstanceIdError = when {
        !attemptedSave -> null
        channelMode == WhatsappChannelMode.WEBHOOK && webhookProvider == WebhookProvider.GREEN_API && !isFullGreenApiUrl && cleanWebhookInstanceId.isBlank() ->
            "Informe o idInstance exibido no painel da Green-API."
        channelMode == WhatsappChannelMode.WEBHOOK && webhookProvider == WebhookProvider.GREEN_API && !isFullGreenApiUrl && !cleanWebhookInstanceId.matches(Regex("^[a-zA-Z0-9_-]{1,64}$")) ->
            "O idInstance deve conter apenas letras, números, '-' ou '_' (sem barras ou espaços)."
        else -> null
    }

    val cleanWebhookToken = webhookAuthToken.trim()
    val webhookAuthTokenError = when {
        !attemptedSave -> null
        channelMode == WhatsappChannelMode.WEBHOOK && webhookProvider == WebhookProvider.CALLMEBOT && cleanWebhookToken.isBlank() ->
            "Cole aqui a chave API que o CallMeBot respondeu no seu WhatsApp."
        channelMode == WhatsappChannelMode.WEBHOOK && webhookProvider == WebhookProvider.GREEN_API && !isFullGreenApiUrl && cleanWebhookToken.isBlank() ->
            "Informe o apiTokenInstance exibido no painel da Green-API."
        channelMode == WhatsappChannelMode.WEBHOOK && webhookProvider == WebhookProvider.GREEN_API && !isFullGreenApiUrl && !GreenApiTools.TOKEN_REGEX.matches(cleanWebhookToken) ->
            "Token Green-API inválido (verifique se não há espaços ou caracteres inválidos)."
        else -> null
    }

    val hasSettingsErrors = affiliateIdError != null ||
        affiliateId2Error != null ||
        recipientError != null ||
        phoneNumberIdError != null ||
        whatsappTokenError != null ||
        webhookUrlError != null ||
        webhookInstanceIdError != null ||
        webhookAuthTokenError != null

    val bgPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null && AuthPreferences.saveCustomLoginBackground(context, uri)) {
            onShowMessage("Imagem da tela de login atualizada!")
        }
        showBgPickerDialog = false
    }

    val notificationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
        onResult = { granted ->
            if (granted) onShowMessage("Notificações de oferta ativadas!")
            else onShowMessage("Permissão de notificação negada.")
        }
    )

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("settings_list"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "Configuração Fácil",
                    style = MaterialTheme.typography.headlineSmall
                )
                Text(
                    text = "Para começar, você só precisa colocar seu ID da Shopee e escolher como quer enviar no WhatsApp.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // 1. Shopee Affiliate Section
        item {
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "1. Suas contas Shopee (independentes)",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Conta 1 e Conta 2 operam separadamente ao mesmo tempo: cada uma gera comissão para o seu ID, mantém reserva própria (10+ ofertas) e envia para o seu grupo conectado.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    OutlinedTextField(
                        value = affiliateId,
                        onValueChange = { affiliateId = it },
                        label = { Text("ID de Afiliado Shopee (Conta 1)") },
                        placeholder = { Text("Ex: 1839201920") },
                        isError = affiliateIdError != null,
                        supportingText = {
                            if (affiliateIdError != null) {
                                Text(affiliateIdError, color = MaterialTheme.colorScheme.error)
                            } else {
                                Text("Onde achar: Portal de Afiliados Shopee → Minha Conta.")
                            }
                        },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("affiliate_id_input")
                    )

                    OutlinedTextField(
                        value = affiliateId2,
                        onValueChange = { affiliateId2 = it },
                        label = { Text("ID de Afiliado Shopee (Conta 2 - Independente)") },
                        placeholder = { Text("Ex: 1948572019") },
                        isError = affiliateId2Error != null,
                        supportingText = {
                            if (affiliateId2Error != null) {
                                Text(affiliateId2Error, color = MaterialTheme.colorScheme.error)
                            } else {
                                Text("Ativa em paralelo à Conta 1 com ofertas, IA e grupo próprios.")
                            }
                        },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("affiliate_id_2_input")
                    )

                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showAdvancedShopee = !showAdvancedShopee }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Opções avançadas da Shopee (Opcional)",
                                    style = MaterialTheme.typography.labelLarge
                                )
                                Text(
                                    text = "Só preencha se tiver chaves da API Oficial da Shopee.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Icon(
                                imageVector = if (showAdvancedShopee) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                                contentDescription = null
                            )
                        }
                    }

                    AnimatedVisibility(visible = showAdvancedShopee) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedTextField(
                                value = subId,
                                onValueChange = { subId = it },
                                label = { Text("Etiqueta de Rastreio (Sub-ID)") },
                                placeholder = { Text("afiliabot_wpp") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = shopeeAppId,
                                onValueChange = { shopeeAppId = it },
                                label = { Text("App ID da API Shopee (Conta 1)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = shopeeAppId2,
                                onValueChange = { shopeeAppId2 = it },
                                label = { Text("App ID da API Shopee (Conta 2 - Opcional)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = shopeeAppSecret,
                                onValueChange = { shopeeAppSecret = it },
                                label = { Text("Chave Secreta Shopee (Conta 1)") },
                                visualTransformation = PasswordVisualTransformation(),
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = shopeeAppSecret2,
                                onValueChange = { shopeeAppSecret2 = it },
                                label = { Text("Chave Secreta Shopee (Conta 2 - Opcional)") },
                                visualTransformation = PasswordVisualTransformation(),
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }
            }
        }

        // 2. WhatsApp Channel Section
        item {
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "2. Como enviar no WhatsApp",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )

                    WhatsappModeOption(
                        title = "WhatsApp no Celular (Intent de Compartilhamento)",
                        description = "Abre o WhatsApp automaticamente com a oferta capturada pronta para enviar a um contato específico ou grupo.",
                        selected = channelMode == WhatsappChannelMode.INTENT,
                        onClick = { channelMode = WhatsappChannelMode.INTENT }
                    )
                    WhatsappModeOption(
                        title = "Automático via Webhook / Conexão WhatsApp",
                        description = "Envia mensagens reais em segundo plano conectando seu WhatsApp por QR Code grátis (Green-API) ou via Evolution API, Z-API e n8n.",
                        selected = channelMode == WhatsappChannelMode.WEBHOOK,
                        onClick = { channelMode = WhatsappChannelMode.WEBHOOK }
                    )
                    WhatsappModeOption(
                        title = "Envio Automático Oficial (Meta Cloud API)",
                        description = "Envia em segundo plano pela API oficial da Meta. Requer conta Meta Business e token.",
                        selected = channelMode == WhatsappChannelMode.CLOUD_API,
                        onClick = { channelMode = WhatsappChannelMode.CLOUD_API }
                    )

                    if (channelMode == WhatsappChannelMode.WEBHOOK) {
                        Text(
                            text = "Escolha como conectar seu WhatsApp ao Webhook:",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold
                        )

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            WebhookProvider.entries.forEach { provider ->
                                FilterChip(
                                    selected = webhookProvider == provider,
                                    onClick = {
                                        webhookProvider = provider
                                        webhookTestMessage = null
                                        val currentHost = UrlSecurityValidator.extractNormalizedHost(webhookUrl)
                                        val isCallMeBotHost = currentHost == "callmebot.com" || currentHost.endsWith(".callmebot.com")
                                        val isGreenApiHost = currentHost == "green-api.com" ||
                                            currentHost.endsWith(".green-api.com") ||
                                            currentHost == "greenapi.com" ||
                                            currentHost.endsWith(".greenapi.com")
                                        if (provider == WebhookProvider.GREEN_API &&
                                            (webhookUrl.isBlank() || isCallMeBotHost)
                                        ) {
                                            webhookUrl = "https://api.green-api.com"
                                        } else if (provider != WebhookProvider.GREEN_API &&
                                            provider != WebhookProvider.CALLMEBOT &&
                                            (isGreenApiHost || isCallMeBotHost)
                                        ) {
                                            webhookUrl = ""
                                        }
                                    },
                                    label = { Text(provider.shortTitle) },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                )
                            }
                        }

                        Card(
                            shape = RoundedCornerShape(14.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceVariant
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = webhookProvider.displayName,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = webhookProvider.subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )

                                if (webhookProvider == WebhookProvider.GREEN_API) {
                                    GreenApiAssistantPanel(
                                        webhookUrl = webhookUrl,
                                        instanceId = webhookInstanceId,
                                        authToken = webhookAuthToken,
                                        greenApiActions = greenApiActions,
                                        onApplyCredentials = { newUrl, newId, newToken ->
                                            webhookUrl = newUrl
                                            webhookInstanceId = newId
                                            webhookAuthToken = newToken
                                            webhookTestMessage = null
                                        },
                                        onSelectChatRecipient = { chatId, displayName ->
                                            recipient = chatId
                                            webhookTestMessage = null
                                            onShowMessage("Grupo 1 selecionado: $displayName ($chatId)")
                                        },
                                        onSelectChatForSlot = { slot, chatId, displayName ->
                                            when (slot) {
                                                2 -> recipient2 = chatId
                                                3 -> recipient3 = chatId
                                                else -> recipient = chatId
                                            }
                                            webhookTestMessage = null
                                            val label = when (slot) {
                                                2 -> "Grupo 2 (Conta 2)"
                                                3 -> "3º Grupo"
                                                else -> "Grupo 1 (Conta 1)"
                                            }
                                            onShowMessage("$label definido: $displayName")
                                        },
                                        onShowMessage = onShowMessage
                                    )
                                }

                                if (webhookProvider == WebhookProvider.CALLMEBOT) {
                                    Text(
                                        text = "Aviso: O bot gratuito do CallMeBot costuma lotar temporariamente e mudar de número. Para conectar sem fila, recomendamos usar a opção Green-API (QR Code) acima.\n\nPara tentar o CallMeBot:\n1. Toque abaixo para conferir o número ativo de hoje no site oficial do CallMeBot.\n2. Envie \"I allow callmebot to send me messages\" no WhatsApp para o número ativo e cole sua apikey aqui embaixo.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Button(
                                            onClick = {
                                                uriHandler.openUri("https://www.callmebot.com/blog/free-api-whatsapp-messages/")
                                            },
                                            shape = RoundedCornerShape(12.dp),
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                            modifier = Modifier
                                                .weight(1f)
                                                .heightIn(min = 48.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text("1. Ver número ativo", textAlign = TextAlign.Center)
                                        }
                                        OutlinedButton(
                                            onClick = {
                                                clipboard.setText(AnnotatedString("I allow callmebot to send me messages"))
                                                onShowMessage("Frase copiada! Envie no WhatsApp para o número ativo exibido no site do CallMeBot.")
                                            },
                                            shape = RoundedCornerShape(12.dp),
                                            colors = ButtonDefaults.outlinedButtonColors(
                                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                                            ),
                                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                            modifier = Modifier
                                                .weight(1f)
                                                .heightIn(min = 48.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.ContentCopy,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text("Copiar frase", textAlign = TextAlign.Center)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    OutlinedTextField(
                        value = recipient,
                        onValueChange = { recipient = it },
                        label = {
                            Text(
                                when {
                                    channelMode == WhatsappChannelMode.INTENT -> "Grupo/Contato Conta 1 (Principal)"
                                    channelMode == WhatsappChannelMode.CLOUD_API -> "Número Conta 1 com DDI+DDD (Ex: 5511999999999)"
                                    webhookProvider == WebhookProvider.GREEN_API -> "Grupo 1 / Conta 1 (número ou ...@g.us)"
                                    webhookProvider == WebhookProvider.CALLMEBOT -> "Seu Número WhatsApp com DDI + DDD"
                                    webhookProvider == WebhookProvider.EVOLUTION_API -> "Grupo 1 / Conta 1 (número ou ...@g.us)"
                                    webhookProvider == WebhookProvider.Z_API -> "Grupo 1 / Conta 1 Z-API"
                                    else -> "Destino Conta 1 (Opcional)"
                                }
                            )
                        },
                        placeholder = {
                            Text(
                                when {
                                    channelMode == WhatsappChannelMode.INTENT -> "Ex: 5511999999999 ou Grupo VIP Ofertas 1"
                                    channelMode == WhatsappChannelMode.WEBHOOK && webhookProvider == WebhookProvider.GREEN_API ->
                                        "Ex: 5511999999999 ou 1203630...@g.us"
                                    else -> "Ex: 5511999999999"
                                }
                            )
                        },
                        isError = recipientError != null,
                        supportingText = {
                            if (recipientError != null) {
                                Text(recipientError, color = MaterialTheme.colorScheme.error)
                            } else if (channelMode == WhatsappChannelMode.INTENT) {
                                Text("Destino conectado à Conta 1. Para grupo, digite o nome/link ou deixe vazio para escolher na hora.")
                            } else if (channelMode == WhatsappChannelMode.CLOUD_API) {
                                Text("Número para onde as ofertas da Conta 1 serão disparadas.")
                            } else if (webhookProvider == WebhookProvider.GREEN_API) {
                                Text("Grupo 1 conectado à Conta 1 (ou use 'Buscar Meus Grupos' acima e escolha Grupo 1, 2 ou 3).")
                            } else if (webhookProvider == WebhookProvider.CALLMEBOT) {
                                Text("Mesmo número do WhatsApp em que você enviou a mensagem para o CallMeBot.")
                            } else {
                                Text("Destino conectado à Conta 1 na ${webhookProvider.shortTitle}.")
                            }
                        },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = if (channelMode == WhatsappChannelMode.INTENT ||
                                (channelMode == WhatsappChannelMode.WEBHOOK && webhookProvider != WebhookProvider.CALLMEBOT)
                            ) {
                                KeyboardType.Text
                            } else {
                                KeyboardType.Phone
                            }
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("whatsapp_recipient_input")
                    )

                    OutlinedTextField(
                        value = recipient2,
                        onValueChange = { recipient2 = it },
                        label = {
                            Text(
                                if (channelMode == WhatsappChannelMode.WEBHOOK && webhookProvider == WebhookProvider.GREEN_API) {
                                    "Grupo 2 / Conta 2 (Independente - Opcional)"
                                } else {
                                    "Grupo ou Contato Conta 2 (Independente - Opcional)"
                                }
                            )
                        },
                        placeholder = {
                            Text(
                                if (channelMode == WhatsappChannelMode.WEBHOOK && webhookProvider == WebhookProvider.GREEN_API) {
                                    "Ex: 1203630...@g.us ou 5511999999999"
                                } else {
                                    "Ex: Grupo VIP 2 ou 5511988887777"
                                }
                            )
                        },
                        supportingText = {
                            Text("Destino exclusivo da Conta 2. A IA diferencia as ofertas entre Grupo 1 e Grupo 2.")
                        },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("whatsapp_recipient_2_input")
                    )

                    if ((channelMode == WhatsappChannelMode.WEBHOOK && webhookProvider == WebhookProvider.GREEN_API) ||
                        recipient3.isNotBlank()
                    ) {
                        OutlinedTextField(
                            value = recipient3,
                            onValueChange = { recipient3 = it },
                            label = { Text("3º Grupo Green-API (Opcional)") },
                            placeholder = { Text("Ex: 1203630...@g.us (até 3 grupos na Green-API)") },
                            supportingText = {
                                Text("Espaço reservado para o 3º grupo liberado na sua instância Green-API.")
                            },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("whatsapp_recipient_3_input")
                        )
                    }

                    if (channelMode == WhatsappChannelMode.INTENT && onTestIntentShare != null) {
                        OutlinedButton(
                            onClick = {
                                attemptedSave = true
                                if (recipientError != null) {
                                    onShowMessage("Revise o campo de destino antes de testar.")
                                } else {
                                    onTestIntentShare(cleanRecipient)
                                }
                            },
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("test_intent_share_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Testar Abertura no WhatsApp", textAlign = TextAlign.Center)
                        }
                    }

                    if (channelMode == WhatsappChannelMode.WEBHOOK) {
                        if (webhookProvider == WebhookProvider.GREEN_API) {
                            OutlinedTextField(
                                value = webhookInstanceId,
                                onValueChange = { webhookInstanceId = it },
                                label = { Text("idInstance (Painel Green-API)") },
                                placeholder = { Text("Ex: 7103123456") },
                                isError = webhookInstanceIdError != null,
                                supportingText = {
                                    if (webhookInstanceIdError != null) {
                                        Text(webhookInstanceIdError, color = MaterialTheme.colorScheme.error)
                                    } else {
                                        Text("Número de identificação da instância exibido no painel da Green-API.")
                                    }
                                },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("green_api_instance_input")
                            )

                            OutlinedTextField(
                                value = webhookAuthToken,
                                onValueChange = { webhookAuthToken = it },
                                label = { Text("apiTokenInstance (Painel Green-API)") },
                                placeholder = { Text("Cole o token da sua instância Green-API") },
                                isError = webhookAuthTokenError != null,
                                supportingText = {
                                    if (webhookAuthTokenError != null) {
                                        Text(webhookAuthTokenError, color = MaterialTheme.colorScheme.error)
                                    } else {
                                        Text("Fica salvo apenas no seu aparelho.")
                                    }
                                },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("webhook_auth_token_input")
                            )

                            OutlinedTextField(
                                value = webhookUrl,
                                onValueChange = { webhookUrl = it },
                                label = { Text("apiUrl da Green-API (já vem preenchido)") },
                                placeholder = { Text("https://api.green-api.com") },
                                isError = webhookUrlError != null,
                                supportingText = {
                                    if (webhookUrlError != null) {
                                        Text(webhookUrlError, color = MaterialTheme.colorScheme.error)
                                    } else {
                                        Text("Se o seu painel Green-API mostrar um apiUrl diferente (ex: https://7103.api.greenapi.com), cole aqui.")
                                    }
                                },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                        } else {
                            if (webhookProvider != WebhookProvider.CALLMEBOT) {
                                OutlinedTextField(
                                    value = webhookUrl,
                                    onValueChange = { webhookUrl = it },
                                    label = {
                                        Text(
                                            when (webhookProvider) {
                                                WebhookProvider.EVOLUTION_API -> "URL da Evolution API (ex: .../message/sendText/instancia)"
                                                WebhookProvider.Z_API -> "URL da Z-API (ex: .../send-text)"
                                                else -> "URL do Webhook (n8n / Make / Servidor)"
                                            }
                                        )
                                    },
                                    placeholder = {
                                        Text(
                                            when (webhookProvider) {
                                                WebhookProvider.EVOLUTION_API -> "https://sua-api.com/message/sendText/MinhaInstancia"
                                                WebhookProvider.Z_API -> "https://api.z-api.io/instances/SEU_ID/token/SEU_TOKEN/send-text"
                                                else -> "https://seu-n8n.com/webhook/shopee"
                                            }
                                        )
                                    },
                                    isError = webhookUrlError != null,
                                    supportingText = {
                                        if (webhookUrlError != null) {
                                            Text(webhookUrlError, color = MaterialTheme.colorScheme.error)
                                        } else {
                                            Text("Cole a URL real do seu servidor conectado ao WhatsApp.")
                                        }
                                    },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }

                            OutlinedTextField(
                                value = webhookAuthToken,
                                onValueChange = { webhookAuthToken = it },
                                label = {
                                    Text(
                                        when (webhookProvider) {
                                            WebhookProvider.CALLMEBOT -> "Chave API do CallMeBot (apikey)"
                                            WebhookProvider.EVOLUTION_API -> "API Key da Evolution API (Opcional)"
                                            WebhookProvider.Z_API -> "Client-Token da Z-API (Opcional)"
                                            else -> "Bearer Token de Autorização (Opcional)"
                                        }
                                    )
                                },
                                placeholder = {
                                    Text(
                                        if (webhookProvider == WebhookProvider.CALLMEBOT) "Ex: 123456"
                                        else "Cole o token caso seu servidor exija"
                                    )
                                },
                                isError = webhookAuthTokenError != null,
                                supportingText = {
                                    if (webhookAuthTokenError != null) {
                                        Text(webhookAuthTokenError, color = MaterialTheme.colorScheme.error)
                                    } else if (webhookProvider == WebhookProvider.CALLMEBOT) {
                                        Text("Fica salva apenas no seu aparelho.")
                                    }
                                },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("webhook_auth_token_input")
                            )
                        }

                        Button(
                            onClick = {
                                attemptedSave = true
                                val hasWebhookErrors = recipientError != null ||
                                    webhookUrlError != null ||
                                    webhookInstanceIdError != null ||
                                    webhookAuthTokenError != null
                                if (hasWebhookErrors) {
                                    onShowMessage("Revise os campos em vermelho antes de testar a conexão.")
                                    return@Button
                                }
                                isTestingWebhook = true
                                onTestWebhook?.invoke(
                                    cleanWebhookUrl,
                                    cleanRecipient,
                                    webhookProvider,
                                    cleanWebhookInstanceId,
                                    cleanWebhookToken
                                ) { _, msg ->
                                    isTestingWebhook = false
                                    webhookTestMessage = msg
                                    onShowMessage(msg)
                                }
                            },
                            enabled = !isTestingWebhook,
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("test_webhook_button")
                        ) {
                            if (isTestingWebhook) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Enviando mensagem real de teste...", textAlign = TextAlign.Center)
                            } else {
                                Icon(Icons.Filled.Bolt, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Testar e Enviar Mensagem Real Agora", textAlign = TextAlign.Center)
                            }
                        }

                        if (!webhookTestMessage.isNullOrBlank()) {
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = webhookTestMessage.orEmpty(),
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.padding(10.dp)
                                )
                            }
                        }
                    }

                    if (channelMode == WhatsappChannelMode.CLOUD_API) {
                        OutlinedTextField(
                            value = phoneNumberId,
                            onValueChange = { phoneNumberId = it },
                            label = { Text("ID do Número na Meta Cloud API") },
                            isError = phoneNumberIdError != null,
                            supportingText = {
                                if (phoneNumberIdError != null) {
                                    Text(phoneNumberIdError, color = MaterialTheme.colorScheme.error)
                                }
                            },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = whatsappToken,
                            onValueChange = { whatsappToken = it },
                            label = { Text("Token de Acesso Cloud API (salvo só no celular)") },
                            isError = whatsappTokenError != null,
                            supportingText = {
                                if (whatsappTokenError != null) {
                                    Text(whatsappTokenError, color = MaterialTheme.colorScheme.error)
                                }
                            },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }

        // 3. Automation Rules & Template
        item {
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "3. Regras do Robô",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )

                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "Desconto mínimo para avisar: ${minDiscount.roundToLong()}%",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = "Só considera oferta boa se o desconto for maior ou igual a ${minDiscount.roundToLong()}%.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Slider(
                        value = minDiscount,
                        onValueChange = { minDiscount = it },
                        valueRange = 0f..90f,
                        steps = 17
                    )

                    Column(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("anti_ban_interval_info")
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "Tempo de Lançamento nos Grupos (Anti-Ban)",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Escolha o ritmo ideal conforme a idade do seu chip de WhatsApp e dos seus grupos, depois toque em Salvar Configurações:",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        val isAgedChipSelected = selectedAntiBanProfile == AntiBanProfile.AGED_CHIP
                        Surface(
                            color = if (isAgedChipSelected) {
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.42f)
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                            },
                            border = BorderStroke(
                                width = if (isAgedChipSelected) 1.5.dp else 1.dp,
                                color = if (isAgedChipSelected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
                                }
                            ),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    if (!isAgedChipSelected) {
                                        checkIntervalMinutes = BotConfig.DEFAULT_AGED_CHIP_MINUTES
                                    }
                                }
                                .testTag("anti_ban_mode_aged_chip")
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalAlignment = Alignment.Top
                                ) {
                                    Icon(
                                        imageVector = if (isAgedChipSelected) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked,
                                        contentDescription = null,
                                        tint = if (isAgedChipSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(22.dp)
                                    )
                                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(
                                            text = AntiBanProfile.AGED_CHIP.title,
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Text(
                                            text = "Serve apenas para chips com mais de 1 mês de uso e grupos mais antigos (já aquecidos). Permite lançar ofertas com intervalo menor sem forçar números que já possuem histórico.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }

                                if (isAgedChipSelected) {
                                    val agedMinutes = checkIntervalMinutes.coerceIn(
                                        BotConfig.MIN_AGED_CHIP_MINUTES,
                                        BotConfig.MAX_AGED_CHIP_MINUTES
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "Intervalo escolhido",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Text(
                                            text = "$agedMinutes minutos",
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                    Slider(
                                        value = agedMinutes.toFloat(),
                                        onValueChange = {
                                            checkIntervalMinutes = it.roundToLong().coerceIn(
                                                BotConfig.MIN_AGED_CHIP_MINUTES,
                                                BotConfig.MAX_AGED_CHIP_MINUTES
                                            )
                                        },
                                        valueRange = BotConfig.MIN_AGED_CHIP_MINUTES.toFloat()..BotConfig.MAX_AGED_CHIP_MINUTES.toFloat(),
                                        steps = 6,
                                        modifier = Modifier.testTag("anti_ban_slider_aged_chip")
                                    )
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        listOf(17L, 20L, 24L).forEach { preset ->
                                            FilterChip(
                                                selected = agedMinutes == preset,
                                                onClick = { checkIntervalMinutes = preset },
                                                label = { Text("$preset min") },
                                                modifier = Modifier.heightIn(min = 48.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        val isNewChipSelected = selectedAntiBanProfile == AntiBanProfile.NEW_CHIP
                        Surface(
                            color = if (isNewChipSelected) {
                                MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.45f)
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                            },
                            border = BorderStroke(
                                width = if (isNewChipSelected) 1.5.dp else 1.dp,
                                color = if (isNewChipSelected) {
                                    MaterialTheme.colorScheme.tertiary
                                } else {
                                    MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
                                }
                            ),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    if (!isNewChipSelected) {
                                        checkIntervalMinutes = BotConfig.DEFAULT_NEW_CHIP_MINUTES
                                    }
                                }
                                .testTag("anti_ban_mode_new_chip")
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalAlignment = Alignment.Top
                                ) {
                                    Icon(
                                        imageVector = if (isNewChipSelected) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked,
                                        contentDescription = null,
                                        tint = if (isNewChipSelected) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(22.dp)
                                    )
                                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(
                                            text = AntiBanProfile.NEW_CHIP.title,
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Text(
                                            text = "Para chips novos e recentes (menos de 1 mês de uso) e grupos recém-criados. O intervalo mais espaçado protege o número contra bloqueios e banimento.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }

                                if (isNewChipSelected) {
                                    val newChipMinutes = checkIntervalMinutes.coerceIn(
                                        BotConfig.MIN_NEW_CHIP_MINUTES,
                                        BotConfig.MAX_NEW_CHIP_MINUTES
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "Intervalo escolhido",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Text(
                                            text = "$newChipMinutes minutos",
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.tertiary
                                        )
                                    }
                                    Slider(
                                        value = newChipMinutes.toFloat(),
                                        onValueChange = {
                                            checkIntervalMinutes = it.roundToLong().coerceIn(
                                                BotConfig.MIN_NEW_CHIP_MINUTES,
                                                BotConfig.MAX_NEW_CHIP_MINUTES
                                            )
                                        },
                                        valueRange = BotConfig.MIN_NEW_CHIP_MINUTES.toFloat()..BotConfig.MAX_NEW_CHIP_MINUTES.toFloat(),
                                        steps = 4,
                                        modifier = Modifier.testTag("anti_ban_slider_new_chip")
                                    )
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        listOf(40L, 42L, 45L).forEach { preset ->
                                            FilterChip(
                                                selected = newChipMinutes == preset,
                                                onClick = { checkIntervalMinutes = preset },
                                                label = { Text("$preset min") },
                                                modifier = Modifier.heightIn(min = 48.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        OutlinedButton(
                            onClick = { notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) },
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                            ),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 50.dp)
                        ) {
                            Icon(Icons.Filled.NotificationsActive, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Ativar Notificações de Oferta",
                                textAlign = TextAlign.Center
                            )
                        }
                    }

                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showTemplateEditor = !showTemplateEditor }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Personalizar texto padrão do WhatsApp",
                                    style = MaterialTheme.typography.labelLarge
                                )
                                Text(
                                    text = "Já vem pronto para usar. Toque para editar se quiser.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Icon(
                                imageVector = if (showTemplateEditor) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                                contentDescription = null
                            )
                        }
                    }

                    AnimatedVisibility(visible = showTemplateEditor) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Toque para inserir no texto:",
                                    style = MaterialTheme.typography.labelMedium
                                )
                                TextButton(
                                    onClick = { template = BotConfig.DEFAULT_TEMPLATE },
                                    colors = ButtonDefaults.textButtonColors(
                                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                                    ),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Restore,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Restaurar padrão")
                                }
                            }

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                listOf(
                                    "+ Nome" to "{TITLE}",
                                    "+ Preço" to "{PRICE}",
                                    "+ Preço Antigo" to "{ORIGINAL_PRICE}",
                                    "+ Desconto %" to "{DISCOUNT}",
                                    "+ Seu Link" to "{LINK}"
                                ).forEach { (label, token) ->
                                    AssistChip(
                                        onClick = { template = "$template $token" },
                                        label = { Text(label, style = MaterialTheme.typography.labelSmall) }
                                    )
                                }
                            }
                            OutlinedTextField(
                                value = template,
                                onValueChange = { template = it },
                                minLines = 4,
                                maxLines = 8,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }
            }
        }

        if (attemptedSave && hasSettingsErrors) {
            item {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer
                    ),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.ErrorOutline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onErrorContainer
                        )
                        Column {
                            Text(
                                text = "Campos com preenchimento incorreto",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                            Text(
                                text = "Revise as mensagens em vermelho acima para salvar suas alterações.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                    }
                }
            }
        }

        item {
            Button(
                onClick = {
                    attemptedSave = true
                    if (hasSettingsErrors) {
                        onShowMessage("Revise os campos com avisos em vermelho antes de salvar.")
                    } else {
                        showConfirmSaveDialog = true
                    }
                },
                shape = RoundedCornerShape(14.dp),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 54.dp)
                    .testTag("save_settings_button")
            ) {
                Icon(Icons.Filled.Save, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(id = R.string.save_settings),
                    textAlign = TextAlign.Center
                )
            }
        }

        // Account Card
        item {
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = userName.ifBlank { "Conta Google Conectada" },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = userEmail.ifBlank { "Sessão Google ativa" },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Salvar conta Google neste celular",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = "Não precisa entrar com o Google toda vez que abrir o app.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Switch(
                            checked = rememberAccount,
                            onCheckedChange = { enabled ->
                                rememberAccount = enabled
                                AuthPreferences.setRememberAccountEnabled(context, enabled)
                                if (enabled) {
                                    AuthPreferences.saveAccount(context, userName, userEmail)
                                    onShowMessage("Conta Google salva neste aparelho!")
                                } else {
                                    onShowMessage("Login automático desativado.")
                                }
                            },
                            modifier = Modifier.testTag("settings_remember_account_switch")
                        )
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Fingerprint,
                                    contentDescription = null,
                                    tint = if (biometricStatus.isAvailable) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp)
                                )
                                Text(
                                    text = "Entrar com a Digital (Biometria)",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = if (biometricStatus.isAvailable) {
                                    "Acesse sua conta com segurança usando o leitor de digital do celular."
                                } else {
                                    biometricStatus.userMessagePt
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (biometricStatus.isAvailable) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error
                            )
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Switch(
                            checked = biometricEnabled && biometricStatus.isAvailable,
                            enabled = biometricStatus.isAvailable,
                            onCheckedChange = { enabled ->
                                biometricEnabled = enabled
                                AuthPreferences.setBiometricLoginEnabled(context, enabled)
                                if (enabled) {
                                    onShowMessage("Entrar com a digital ativado com sucesso!")
                                } else {
                                    onShowMessage("Login por digital desativado.")
                                }
                            },
                            modifier = Modifier.testTag("settings_biometric_switch")
                        )
                    }

                    if (biometricStatus.isAvailable) {
                        OutlinedButton(
                            onClick = {
                                val activity = context.findFragmentActivity()
                                if (activity == null) {
                                    onShowMessage("Não foi possível acessar a janela para teste biométrico.")
                                    return@OutlinedButton
                                }
                                isTestingBiometric = true
                                scope.launch {
                                    val result = BiometricHelper.authenticate(
                                        activity = activity,
                                        title = "Teste do Leitor de Digital",
                                        subtitle = "Achadinhos VIP",
                                        description = "Toque no sensor biométrico para testar"
                                    )
                                    isTestingBiometric = false
                                    when (result) {
                                        is BiometricAuthResult.Success -> {
                                            onShowMessage("Digital reconhecida com sucesso! O sensor biométrico está funcionando perfeitamente.")
                                        }
                                        is BiometricAuthResult.Cancelled -> {
                                            onShowMessage("Teste biométrico cancelado.")
                                        }
                                        is BiometricAuthResult.Error -> {
                                            onShowMessage("Falha no teste biométrico: ${result.message}")
                                        }
                                    }
                                }
                            },
                            enabled = !isTestingBiometric,
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = MaterialTheme.colorScheme.tertiary
                            ),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.6f)),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("test_biometric_button")
                        ) {
                            if (isTestingBiometric) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.tertiary
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Aguardando toque no sensor...", textAlign = TextAlign.Center)
                            } else {
                                Icon(Icons.Filled.Fingerprint, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Testar Sensor de Digital Agora", textAlign = TextAlign.Center)
                            }
                        }
                    }


                    OutlinedButton(
                        onClick = { showBgPickerDialog = true },
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                        ),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 50.dp)
                            .testTag("settings_login_bg_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Wallpaper,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Alterar imagem da tela de login",
                            textAlign = TextAlign.Center
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            onClick = { showConfirmSwitchAccountDialog = true },
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                            ),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 50.dp)
                                .testTag("switch_account_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.SwapHoriz,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Trocar conta",
                                textAlign = TextAlign.Center
                            )
                        }

                        OutlinedButton(
                            onClick = { showConfirmSignOutDialog = true },
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = MaterialTheme.colorScheme.error
                            ),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.6f)),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 50.dp)
                                .testTag("sign_out_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.Logout,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = stringResource(id = R.string.sign_out),
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            }
        }

        // 4. App Updates Card (For All Users)
        item {
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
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
                            imageVector = Icons.Filled.SystemUpdate,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(22.dp)
                        )
                        Text(
                            text = "Atualizações do Aplicativo",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(
                                text = "Versão Instalada",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = "v${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE})",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                        }

                        val hasNewVersion = latestAppUpdate != null && latestAppUpdate.isUpdateAvailable(BuildConfig.VERSION_CODE.toLong())
                        Surface(
                            color = if (hasNewVersion) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text(
                                text = if (hasNewVersion) "Nova versão disponível" else "App Atualizado",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = if (hasNewVersion) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }

                    if (latestAppUpdate != null && latestAppUpdate.isUpdateAvailable(BuildConfig.VERSION_CODE.toLong())) {
                        Card(
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = "Versão ${latestAppUpdate.versionName} pronta para download!",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                                if (latestAppUpdate.changelog.isNotBlank()) {
                                    Text(
                                        text = latestAppUpdate.changelog,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                }
                            }
                        }

                        val isMainDownloading = isDownloadingUpdate && (installingAppId == null || installingAppId == "main_app")
                        Button(
                            onClick = {
                                onDownloadAndInstall?.invoke(latestAppUpdate)
                            },
                            enabled = !isDownloadingUpdate,
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("update_now_button")
                        ) {
                            if (isMainDownloading) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Baixando atualização (${(downloadProgress * 100).toInt()}%)...")
                            } else {
                                Icon(
                                    Icons.Filled.CloudDownload,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Baixar e Atualizar Agora (v${latestAppUpdate.versionName})")
                            }
                        }
                    } else {
                        OutlinedButton(
                            onClick = {
                                onCheckUpdateManually?.invoke()
                                    ?: onShowMessage("Você já está usando a versão mais recente (v${BuildConfig.VERSION_NAME}).")
                            },
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("check_update_button")
                        ) {
                            Icon(Icons.Filled.Update, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Verificar Atualizações Agora")
                        }
                    }

                    if (managedApps.isNotEmpty()) {
                        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Apps,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = "Outros Apps & Atualizações (${managedApps.size})",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            managedApps.forEach { app ->
                                val installedCode = remember(app.packageName, app.versionCode) {
                                    resolveInstalledVersionCode(context, app.packageName)
                                }
                                val needsUpdate = installedCode != null && app.versionCode > installedCode
                                val isUpToDate = installedCode != null && app.versionCode <= installedCode
                                val isAppDownloading = isDownloadingUpdate && installingAppId == app.id

                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("settings_managed_app_${app.id}")
                                ) {
                                    Column(
                                        modifier = Modifier.padding(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = app.appName,
                                                    style = MaterialTheme.typography.titleSmall,
                                                    fontWeight = FontWeight.Bold
                                                )
                                                Text(
                                                    text = when {
                                                        needsUpdate -> "Nova versão v${app.versionName} disponível"
                                                        isUpToDate -> "Instalado (v${app.versionName})"
                                                        else -> "Disponível via APK • v${app.versionName}"
                                                    },
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = if (needsUpdate) {
                                                        MaterialTheme.colorScheme.primary
                                                    } else {
                                                        MaterialTheme.colorScheme.onSurfaceVariant
                                                    }
                                                )
                                            }
                                            Surface(
                                                shape = RoundedCornerShape(8.dp),
                                                color = if (needsUpdate) {
                                                    MaterialTheme.colorScheme.primaryContainer
                                                } else {
                                                    MaterialTheme.colorScheme.surface
                                                }
                                            ) {
                                                Text(
                                                    text = "v${app.versionName}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.Bold,
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                                )
                                            }
                                        }

                                        if (app.changelog.isNotBlank()) {
                                            Text(
                                                text = app.changelog,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }

                                        if (isUpToDate) {
                                            OutlinedButton(
                                                onClick = { onInstallManagedApp?.invoke(app) },
                                                enabled = !isDownloadingUpdate,
                                                shape = RoundedCornerShape(10.dp),
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .heightIn(min = 48.dp)
                                                    .testTag("install_managed_app_${app.id}")
                                            ) {
                                                if (isAppDownloading) {
                                                    CircularProgressIndicator(
                                                        modifier = Modifier.size(16.dp),
                                                        strokeWidth = 2.dp
                                                    )
                                                    Spacer(modifier = Modifier.width(8.dp))
                                                    Text("Baixando (${(downloadProgress * 100).toInt()}%)...")
                                                } else {
                                                    Icon(Icons.Filled.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                                                    Spacer(modifier = Modifier.width(8.dp))
                                                    Text("Reinstalar v${app.versionName}")
                                                }
                                            }
                                        } else {
                                            Button(
                                                onClick = { onInstallManagedApp?.invoke(app) },
                                                enabled = !isDownloadingUpdate,
                                                shape = RoundedCornerShape(10.dp),
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .heightIn(min = 48.dp)
                                                    .testTag("install_managed_app_${app.id}")
                                            ) {
                                                if (isAppDownloading) {
                                                    CircularProgressIndicator(
                                                        modifier = Modifier.size(16.dp),
                                                        strokeWidth = 2.dp,
                                                        color = MaterialTheme.colorScheme.onPrimary
                                                    )
                                                    Spacer(modifier = Modifier.width(8.dp))
                                                    Text("Baixando (${(downloadProgress * 100).toInt()}%)...")
                                                } else {
                                                    Icon(Icons.Filled.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                                                    Spacer(modifier = Modifier.width(8.dp))
                                                    Text(
                                                        if (needsUpdate) {
                                                            "Atualizar ${app.appName} (v${app.versionName})"
                                                        } else {
                                                            "Baixar e Instalar v${app.versionName}"
                                                        }
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 5. Admin Central Shortcut (Exclusively for ranox853@gmail.com)
        if (isAdmin && onOpenAdminHub != null) {
            item {
                Card(
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)),
                    border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary),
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
                            Icon(
                                imageVector = Icons.Filled.AdminPanelSettings,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(26.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Central ADM Exclusiva",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                                Text(
                                    text = "Atualize este aplicativo e outros apps em 2 cliques para todo mundo.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                        }

                        Button(
                            onClick = onOpenAdminHub,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("settings_open_admin_hub_button")
                        ) {
                            Icon(Icons.Filled.Bolt, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Abrir Aba Central ADM")
                        }
                    }
                }
            }
        }
    }

    if (showBgPickerDialog) {
        AlertDialog(
            onDismissRequest = { showBgPickerDialog = false },
            title = {
                Text(
                    text = "Imagem da tela de login",
                    style = MaterialTheme.typography.titleLarge
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Escolha uma foto da sua galeria ou selecione um visual pronto para a tela de login:",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Button(
                        onClick = {
                            bgPickerLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        },
                        shape = RoundedCornerShape(14.dp),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 50.dp)
                    ) {
                        Icon(Icons.Filled.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Escolher foto da galeria", textAlign = TextAlign.Center)
                    }
                    OutlinedButton(
                        onClick = {
                            AuthPreferences.setLoginBackgroundMode(context, LoginBackgroundMode.DEFAULT_VIP)
                            onShowMessage("Imagem padrão Achadinhos VIP restaurada.")
                            showBgPickerDialog = false
                        },
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                        ),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 50.dp)
                    ) {
                        Icon(Icons.Filled.Image, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Usar padrão Achadinhos VIP", textAlign = TextAlign.Center)
                    }
                    OutlinedButton(
                        onClick = {
                            AuthPreferences.setLoginBackgroundMode(context, LoginBackgroundMode.BLACK_SOLID)
                            onShowMessage("Fundo preto liso aplicado na tela de login.")
                            showBgPickerDialog = false
                        },
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                        ),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 50.dp)
                    ) {
                        Icon(Icons.Filled.DarkMode, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Fundo preto liso (sem imagem)", textAlign = TextAlign.Center)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { showBgPickerDialog = false },
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                    ),
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("Fechar")
                }
            }
        )
    }

    if (showConfirmSaveDialog) {
        AlertDialog(
            onDismissRequest = { showConfirmSaveDialog = false },
            title = {
                Text(
                    text = "Salvar Configurações?",
                    style = MaterialTheme.typography.titleLarge
                )
            },
            text = {
                Text(
                    text = "Deseja salvar e aplicar as alterações no Achadinhos VIP? O robô passará a usar essas preferências para monitorar e enviar ofertas.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showConfirmSaveDialog = false
                        onSaveSettings(
                            config.copy(
                                affiliateId = cleanAffiliateId,
                                affiliateId2 = cleanAffiliateId2,
                                subId = subId.trim(),
                                shopeeAppId = shopeeAppId.trim(),
                                shopeeAppId2 = shopeeAppId2.trim(),
                                whatsappChannel = channelMode.name,
                                whatsappRecipient = cleanRecipient,
                                whatsappRecipient2 = cleanRecipient2,
                                whatsappRecipient3 = cleanRecipient3,
                                whatsappPhoneNumberId = phoneNumberId.trim(),
                                webhookUrl = cleanWebhookUrl,
                                minDiscountPercent = minDiscount.roundToLong().coerceIn(0L, 99L),
                                checkIntervalMinutes = BotConfig.sanitizeCheckIntervalMinutes(checkIntervalMinutes),
                                messageTemplate = template
                            ),
                            shopeeAppSecret.trim(),
                            shopeeAppSecret2.trim(),
                            whatsappToken.trim(),
                            webhookProvider,
                            cleanWebhookInstanceId,
                            cleanWebhookToken
                        )
                    },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("Sim, Salvar")
                }
            },
            dismissButton = {
                OutlinedButton(
                    onClick = { showConfirmSaveDialog = false },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("Voltar")
                }
            }
        )
    }

    if (showConfirmSignOutDialog) {
        AlertDialog(
            onDismissRequest = { showConfirmSignOutDialog = false },
            title = {
                Text(
                    text = "Sair da Conta Google",
                    style = MaterialTheme.typography.titleLarge
                )
            },
            text = {
                Text(
                    text = "Tem certeza que deseja sair? O robô de ofertas em segundo plano será pausado até você se conectar novamente.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showConfirmSignOutDialog = false
                        onSignOut()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    ),
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("Sim, Sair")
                }
            },
            dismissButton = {
                OutlinedButton(
                    onClick = { showConfirmSignOutDialog = false },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("Cancelar")
                }
            }
        )
    }

    if (showConfirmSwitchAccountDialog) {
        AlertDialog(
            onDismissRequest = { showConfirmSwitchAccountDialog = false },
            title = {
                Text(
                    text = "Trocar de Conta Google",
                    style = MaterialTheme.typography.titleLarge
                )
            },
            text = {
                Text(
                    text = "Deseja entrar com outra conta Google? Suas contas anteriores continuarão salvas para troca rápida.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showConfirmSwitchAccountDialog = false
                        onSwitchAccount()
                    },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("Trocar Conta")
                }
            },
            dismissButton = {
                OutlinedButton(
                    onClick = { showConfirmSwitchAccountDialog = false },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("Cancelar")
                }
            }
        )
    }

}

private fun resolveInstalledVersionCode(context: Context, packageName: String): Long? {
    return try {
        val pm = context.packageManager
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(packageName, 0)
        }
        PackageInfoCompat.getLongVersionCode(info)
    } catch (_: Exception) {
        null
    }
}

@Composable
private fun WhatsappModeOption(
    title: String,
    description: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
        },
        border = if (selected) {
            BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
        } else {
            null
        },
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.Top
        ) {
            Icon(
                imageVector = if (selected) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked,
                contentDescription = null,
                tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
