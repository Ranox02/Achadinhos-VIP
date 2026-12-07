package com.example.ui.viewmodel

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.ai.GeminiPromoAssistant
import com.example.data.local.LocalSecretsStore
import com.example.data.model.BotConfig
import com.example.data.model.DispatchChannel
import com.example.data.model.DispatchLog
import com.example.data.model.DispatchStatus
import com.example.data.model.ProductStatus
import com.example.data.model.SecretCredentials
import com.example.data.model.ShopeeDiscoverySettings
import com.example.data.model.ShopeeDiscoverySort
import com.example.data.model.TrackedProduct
import com.example.data.model.UiState
import com.example.data.model.WebhookProvider
import com.example.data.model.WhatsappChannelMode
import com.example.data.network.CapturedIntentOffer
import com.example.data.network.DiscoveredShopeeOffer
import com.example.data.network.GreenApiAuthCodeResult
import com.example.data.network.GreenApiChatsResult
import com.example.data.network.GreenApiQrResult
import com.example.data.network.GreenApiStatusResult
import com.example.data.network.IntentTarget
import com.example.data.network.ResolvedShopeeOffer
import com.example.data.network.ShopeeAffiliateService
import com.example.data.network.UrlSecurityValidator
import com.example.data.network.WhatsAppDispatcher
import com.example.data.repository.AffiliateBotRepository
import com.example.BuildConfig
import com.example.data.update.AppUpdateInfo
import com.example.data.update.AppUpdateManager
import com.example.data.update.GitHubLatestApkRelease
import com.example.data.update.LocalApkMetadata
import com.example.data.update.ManagedAppRelease
import com.example.worker.BotScanEngine
import com.example.worker.BotWorkScheduler
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class UrlLookupState(
    val isLoading: Boolean = false,
    val resolved: ResolvedShopeeOffer? = null,
    val error: String? = null
)

data class ShopeeDiscoveryUiState(
    val isLoading: Boolean = false,
    val offers: List<DiscoveredShopeeOffer> = emptyList(),
    val statusMessage: String? = null,
    val isError: Boolean = false,
    val hasSearched: Boolean = false
)

class BotDashboardViewModel(
    private val repository: AffiliateBotRepository,
    private val secretsStore: LocalSecretsStore,
    private val shopeeService: ShopeeAffiliateService,
    private val whatsAppDispatcher: WhatsAppDispatcher,
    private val geminiAssistant: GeminiPromoAssistant,
    val appUpdateManager: AppUpdateManager? = null,
    private val currentUserId: String
) : ViewModel() {

    companion object {
        private const val TAG = "BotDashboardVM"
        private const val STOP_TIMEOUT_MILLIS = 5000L
    }

    val botConfigState: StateFlow<UiState<BotConfig>> = repository.observeBotConfig(currentUserId)
        .map<BotConfig?, UiState<BotConfig>> { config ->
            UiState.Success(config ?: BotConfig(userId = currentUserId))
        }
        .catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            val rootError = firestoreError ?: error
            Log.w(TAG, "Error observing botConfig: ${rootError.javaClass.simpleName}")
            emit(UiState.Error(rootError.message ?: "Falha ao carregar configurações."))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = UiState.Loading
        )

    val productsState: StateFlow<UiState<List<TrackedProduct>>> = repository.observeProducts(currentUserId)
        .map<List<TrackedProduct>, UiState<List<TrackedProduct>>> { UiState.Success(it) }
        .catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            val rootError = firestoreError ?: error
            Log.w(TAG, "Error observing products: ${rootError.javaClass.simpleName}")
            emit(UiState.Error(rootError.message ?: "Falha ao carregar produtos."))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = UiState.Loading
        )

    val logsState: StateFlow<UiState<List<DispatchLog>>> = repository.observeDispatchLogs(currentUserId)
        .map<List<DispatchLog>, UiState<List<DispatchLog>>> { UiState.Success(it) }
        .catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            val rootError = firestoreError ?: error
            Log.w(TAG, "Error observing logs: ${rootError.javaClass.simpleName}")
            emit(UiState.Error(rootError.message ?: "Falha ao carregar histórico de envios."))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = UiState.Loading
        )

    private val _secrets = MutableStateFlow(SecretCredentials())
    val secrets: StateFlow<SecretCredentials> = _secrets.asStateFlow()

    private val _discoverySettings = MutableStateFlow(ShopeeDiscoverySettings())
    val discoverySettings: StateFlow<ShopeeDiscoverySettings> = _discoverySettings.asStateFlow()

    private val _discoveryState = MutableStateFlow(ShopeeDiscoveryUiState())
    val discoveryState: StateFlow<ShopeeDiscoveryUiState> = _discoveryState.asStateFlow()

    init {
        viewModelScope.launch(Dispatchers.IO) {
            val loaded = secretsStore.load(currentUserId)
            _secrets.value = loaded
            val restored = secretsStore.restoreFromBackupIfNeeded(currentUserId)
            if (restored != null) {
                _secrets.value = restored
            }
            _discoverySettings.value = secretsStore.loadDiscoverySettings(currentUserId)
        }
    }

    private val _urlLookup = MutableStateFlow(UrlLookupState())
    val urlLookup: StateFlow<UrlLookupState> = _urlLookup.asStateFlow()

    private val _isScanning = MutableStateFlow(false)
    val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

    private val _isReplenishingReserve = MutableStateFlow(false)
    val isReplenishingReserve: StateFlow<Boolean> = _isReplenishingReserve.asStateFlow()

    private val _isSyncingMetrics = MutableStateFlow(false)
    val isSyncingMetrics: StateFlow<Boolean> = _isSyncingMetrics.asStateFlow()

    private val _aiGeneratingProductId = MutableStateFlow<String?>(null)
    val aiGeneratingProductId: StateFlow<String?> = _aiGeneratingProductId.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    val latestAppUpdate: StateFlow<AppUpdateInfo?> = (appUpdateManager?.observeLatestUpdate()
        ?: kotlinx.coroutines.flow.flowOf(null))
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = null
        )

    val managedApps: StateFlow<List<ManagedAppRelease>> = (appUpdateManager?.observeManagedApps()
        ?: kotlinx.coroutines.flow.flowOf(emptyList()))
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = emptyList()
        )

    private val _isDownloadingUpdate = MutableStateFlow(false)
    val isDownloadingUpdate: StateFlow<Boolean> = _isDownloadingUpdate.asStateFlow()

    private val _installingAppId = MutableStateFlow<String?>(null)
    val installingAppId: StateFlow<String?> = _installingAppId.asStateFlow()

    private val _downloadProgress = MutableStateFlow(0f)
    val downloadProgress: StateFlow<Float> = _downloadProgress.asStateFlow()

    private val _isPublishingUpdate = MutableStateFlow(false)
    val isPublishingUpdate: StateFlow<Boolean> = _isPublishingUpdate.asStateFlow()

    private val _isFetchingGitHub = MutableStateFlow(false)
    val isFetchingGitHub: StateFlow<Boolean> = _isFetchingGitHub.asStateFlow()

    private val _isUploadingApk = MutableStateFlow(false)
    val isUploadingApk: StateFlow<Boolean> = _isUploadingApk.asStateFlow()

    private val _uploadApkProgress = MutableStateFlow(0f)
    val uploadApkProgress: StateFlow<Float> = _uploadApkProgress.asStateFlow()

    private val _cloudStorageError = MutableStateFlow<String?>(null)
    val cloudStorageError: StateFlow<String?> = _cloudStorageError.asStateFlow()

    private var schedulerJob: Job? = null

    fun startAutoLoop(appContext: Context) {
        val initialConfig = (botConfigState.value as? UiState.Success)?.data
        if (initialConfig != null) {
            BotWorkScheduler.syncScheduleAsync(
                context = appContext,
                enabled = initialConfig.botEnabled,
                intervalMinutes = initialConfig.effectiveIntervalMinutes
            )
        }
        if (schedulerJob?.isActive == true) return
        schedulerJob = viewModelScope.launch {
            launch(Dispatchers.IO) {
                botConfigState.collect { state ->
                    if (state is UiState.Success) {
                        BotWorkScheduler.syncSchedule(
                            context = appContext,
                            enabled = state.data.botEnabled,
                            intervalMinutes = state.data.effectiveIntervalMinutes
                        )
                    }
                }
            }
            while (isActive) {
                val currentConfig = (botConfigState.value as? UiState.Success)?.data
                val baseInterval = currentConfig?.effectiveIntervalMinutes ?: BotConfig.DEFAULT_NEW_CHIP_MINUTES
                val randomizedDelayMillis = BotConfig.getRandomizedIntervalMillis(baseInterval)
                delay(randomizedDelayMillis)
                val latestConfig = (botConfigState.value as? UiState.Success)?.data
                if (latestConfig?.botEnabled == true) {
                    runScanInternal(appContext, isAutomatic = true)
                }
            }
        }
    }

    fun resolveShopeeUrl(rawUrl: String) {
        val trimmed = rawUrl.trim()
        if (trimmed.isBlank()) {
            _urlLookup.value = UrlLookupState(error = "Cole um link de produto da Shopee.")
            return
        }
        val upgraded = UrlSecurityValidator.upgradeToHttps(trimmed)
        if (!UrlSecurityValidator.isAllowedShopeeUrl(upgraded)) {
            _urlLookup.value = UrlLookupState(
                error = "Informe um link oficial da Shopee (ex: shopee.com.br, s.shopee.com.br ou shp.ee)."
            )
            return
        }
        viewModelScope.launch {
            _urlLookup.value = UrlLookupState(isLoading = true)
            try {
                val config = (botConfigState.value as? UiState.Success)?.data
                    ?: BotConfig(userId = currentUserId)
                val currentSecrets = _secrets.value
                val resolved = shopeeService.resolveAndBuildAffiliateLink(
                    rawUrl = upgraded,
                    affiliateId = config.affiliateId,
                    affiliateId2 = config.affiliateId2,
                    subId = config.subId,
                    shopeeAppId = config.shopeeAppId,
                    shopeeAppId2 = config.shopeeAppId2,
                    shopeeAppSecret = currentSecrets.shopeeAppSecret,
                    shopeeAppSecret2 = currentSecrets.shopeeAppSecret2
                )
                val noteError = resolved.note?.takeIf { !resolved.usedOfficialOpenApi && resolved.title.isNullOrBlank() }
                _urlLookup.value = UrlLookupState(resolved = resolved, error = noteError)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _urlLookup.value = UrlLookupState(
                    error = e.localizedMessage ?: "Não foi possível analisar o link."
                )
            }
        }
    }

    fun clearUrlLookup() {
        _urlLookup.value = UrlLookupState()
    }

    fun buildAffiliateUrlPreview(productUrl: String): String {
        val trimmed = productUrl.trim()
        if (trimmed.isBlank()) return ""
        val upgraded = UrlSecurityValidator.upgradeToHttps(trimmed)
        if (!UrlSecurityValidator.isAllowedShopeeUrl(upgraded)) return ""
        val config = (botConfigState.value as? UiState.Success)?.data ?: BotConfig(userId = currentUserId)
        val effectiveAffiliateId = config.affiliateId.ifBlank { config.affiliateId2 }
        return shopeeService.buildUniversalAffiliateLink(
            productUrl = upgraded,
            affiliateId = effectiveAffiliateId,
            subId = config.subId
        )
    }

    fun saveProduct(
        existingId: String?,
        title: String,
        productUrl: String,
        affiliateUrl: String,
        imageUrl: String,
        category: String,
        currentPrice: Double,
        originalPrice: Double,
        targetPrice: Double,
        commissionPercent: Double,
        autoSend: Boolean,
        paused: Boolean
    ) {
        viewModelScope.launch {
            val cleanTitle = title.trim()
            val cleanUrl = UrlSecurityValidator.upgradeToHttps(productUrl.trim())
            if (cleanTitle.isBlank() || cleanUrl.isBlank()) {
                _messages.tryEmit("Informe o título e o link do produto da Shopee.")
                return@launch
            }
            if (!UrlSecurityValidator.isAllowedShopeeUrl(cleanUrl)) {
                _messages.tryEmit("Use apenas links oficiais da Shopee (ex: shopee.com.br ou s.shopee.com.br).")
                return@launch
            }
            val config = (botConfigState.value as? UiState.Success)?.data
                ?: BotConfig(userId = currentUserId)

            val effectiveAffiliateId = config.affiliateId.ifBlank { config.affiliateId2 }
            val candidateAffiliate = affiliateUrl.trim()
                .takeIf { it.isNotBlank() }
                ?.let { UrlSecurityValidator.upgradeToHttps(it) }
                ?.takeIf { UrlSecurityValidator.isAllowedShopeeUrl(it) }
            val effectiveAffiliateUrl = candidateAffiliate
                ?: shopeeService.buildUniversalAffiliateLink(cleanUrl, effectiveAffiliateId, config.subId)
            val cleanImageUrl = imageUrl.trim()
                .takeIf { it.isNotBlank() }
                ?.let { UrlSecurityValidator.upgradeToHttps(it) }
                ?.takeIf { UrlSecurityValidator.isPublicHttpsUrl(it) }
                .orEmpty()
            val effectiveOriginal = if (originalPrice >= currentPrice) originalPrice else currentPrice
            val discount = shopeeService.computeDiscountPercent(currentPrice, effectiveOriginal)
            val status = when {
                paused -> ProductStatus.PAUSED
                (targetPrice > 0.0 && currentPrice in 0.01..targetPrice) ||
                    (discount >= config.minDiscountPercent && discount > 0L) -> ProductStatus.TARGET_HIT
                else -> ProductStatus.ACTIVE
            }

            val existingProduct = existingId?.let { id ->
                (productsState.value as? UiState.Success)?.data?.firstOrNull { it.id == id }
            }

            val model = TrackedProduct(
                id = existingId.orEmpty(),
                userId = currentUserId,
                title = cleanTitle,
                productUrl = cleanUrl,
                affiliateUrl = effectiveAffiliateUrl,
                imageUrl = cleanImageUrl,
                category = category.trim().ifBlank { "Geral" },
                currentPrice = currentPrice,
                originalPrice = effectiveOriginal,
                targetPrice = targetPrice,
                discountPercent = discount,
                commissionPercent = commissionPercent,
                status = status.name,
                autoSend = autoSend,
                generatedCopy = existingProduct?.generatedCopy.orEmpty()
            )

            val result = if (existingId.isNullOrBlank()) {
                repository.addProduct(currentUserId, model).map { Unit }
            } else {
                repository.updateProduct(currentUserId, model)
            }

            result.onSuccess {
                _messages.tryEmit(
                    if (existingId.isNullOrBlank()) "Produto adicionado ao radar!"
                    else "Produto atualizado!"
                )
            }.onFailure { err ->
                _messages.tryEmit(err.localizedMessage ?: "Erro ao salvar produto.")
            }
        }
    }

    fun toggleProductAutoSend(product: TrackedProduct) {
        viewModelScope.launch {
            val updated = product.copy(autoSend = !product.autoSend)
            repository.updateProduct(currentUserId, updated).onFailure { err ->
                _messages.tryEmit(err.localizedMessage ?: "Erro ao atualizar envio automático.")
            }
        }
    }

    fun toggleProductPaused(product: TrackedProduct) {
        viewModelScope.launch {
            val nextStatus = if (product.productStatus == ProductStatus.PAUSED) {
                ProductStatus.ACTIVE
            } else {
                ProductStatus.PAUSED
            }
            val updated = product.copy(status = nextStatus.name)
            repository.updateProduct(currentUserId, updated).onFailure { err ->
                _messages.tryEmit(err.localizedMessage ?: "Erro ao alterar status.")
            }
        }
    }

    fun deleteProduct(productId: String) {
        viewModelScope.launch {
            repository.deleteProduct(currentUserId, productId)
                .onSuccess { _messages.tryEmit("Produto removido do radar.") }
                .onFailure { err ->
                    _messages.tryEmit(err.localizedMessage ?: "Erro ao excluir produto.")
                }
        }
    }

    fun generateAiCopyForProduct(product: TrackedProduct) {
        viewModelScope.launch {
            _aiGeneratingProductId.value = product.id
            try {
                val config = (botConfigState.value as? UiState.Success)?.data
                    ?: BotConfig(userId = currentUserId)
                val slot = product.effectiveAccountSlot
                val nicheHint = if (slot == 2) {
                    _discoverySettings.value.keyword2.ifBlank { _discoverySettings.value.keyword }
                } else {
                    _discoverySettings.value.keyword
                }
                val copy = geminiAssistant.generateQuickWhatsAppCopy(
                    product = product,
                    accountSlot = slot,
                    groupLabel = product.resolvedRecipient(config),
                    nicheHint = nicheHint
                )
                val updated = product.copy(generatedCopy = copy)
                repository.updateProduct(currentUserId, updated)
                    .onSuccess { _messages.tryEmit("Texto promocional gerado com Gemini (Conta $slot)!") }
                    .onFailure { err ->
                        _messages.tryEmit(err.localizedMessage ?: "Erro ao salvar texto.")
                    }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _messages.tryEmit(e.localizedMessage ?: "Falha ao gerar texto com IA.")
            } finally {
                _aiGeneratingProductId.value = null
            }
        }
    }

    fun sendProductToWhatsApp(context: Context, product: TrackedProduct) {
        viewModelScope.launch {
            val config = (botConfigState.value as? UiState.Success)?.data
                ?: BotConfig(userId = currentUserId)
            val message = product.generatedCopy.takeIf { it.isNotBlank() }
                ?: whatsAppDispatcher.formatPromoMessage(product, config.messageTemplate)
            val targetRecipient = product.resolvedRecipient(config)

            val outcome = if (config.channelMode == WhatsappChannelMode.INTENT) {
                whatsAppDispatcher.openWhatsAppIntent(
                    context = context,
                    message = message,
                    recipientPhone = targetRecipient,
                    imageUrl = product.imageUrl
                )
            } else {
                whatsAppDispatcher.dispatchAutomatic(
                    product = product,
                    config = config,
                    whatsappAccessToken = _secrets.value.whatsappAccessToken,
                    webhookProvider = WebhookProvider.fromRaw(_secrets.value.webhookProvider),
                    webhookInstanceId = _secrets.value.webhookInstanceId,
                    webhookAuthToken = _secrets.value.webhookAuthToken,
                    customMessage = message,
                    recipientOverride = targetRecipient
                )
            }

            repository.addDispatchLog(
                currentUserId,
                DispatchLog(
                    userId = currentUserId,
                    productId = product.id,
                    productTitle = product.title,
                    affiliateUrl = product.affiliateUrl.ifBlank { product.productUrl },
                    channel = outcome.channel.name,
                    recipient = outcome.recipientLabel,
                    messagePreview = outcome.message.take(1900),
                    status = outcome.status.name,
                    errorMessage = outcome.errorDetail.take(450)
                )
            )

            if (outcome.status != DispatchStatus.FAILED) {
                val nextStatus = if (product.productStatus == ProductStatus.RESERVED) {
                    ProductStatus.TARGET_HIT
                } else {
                    product.productStatus
                }
                repository.recordCheckResult(
                    userId = currentUserId,
                    productId = product.id,
                    title = product.title,
                    imageUrl = product.imageUrl,
                    currentPrice = product.currentPrice,
                    originalPrice = product.originalPrice,
                    discountPercent = product.discountPercent,
                    status = nextStatus,
                    generatedCopy = message,
                    markSentNow = true
                )
                _messages.tryEmit(
                    if (outcome.channel == DispatchChannel.WHATSAPP_INTENT) {
                        formatIntentOpenedGuidance(targetRecipient)
                    } else {
                        "Oferta da Conta ${product.effectiveAccountSlot} disparada!"
                    }
                )
            } else {
                _messages.tryEmit(outcome.errorDetail.ifBlank { "Falha ao enviar oferta." })
            }
        }
    }

    fun dispatchCapturedIntentOffer(context: Context, offer: CapturedIntentOffer) {
        viewModelScope.launch {
            val matchingProduct = (productsState.value as? UiState.Success)?.data
                ?.firstOrNull { it.id == offer.productId }
            if (matchingProduct == null) {
                Log.w(TAG, "Rejected captured intent offer: product ID '${offer.productId}' not found in user radar.")
                return@launch
            }
            val config = (botConfigState.value as? UiState.Success)?.data
                ?: BotConfig(userId = currentUserId)
            val effectiveRecipient = matchingProduct.resolvedRecipient(config)
            val effectiveAffiliateUrl = matchingProduct.affiliateUrl
                .takeIf { it.isNotBlank() && UrlSecurityValidator.isAllowedShopeeUrl(it) }
                ?: matchingProduct.productUrl
            val effectiveMessage = matchingProduct.generatedCopy.ifBlank {
                whatsAppDispatcher.formatPromoMessage(matchingProduct, config.messageTemplate)
            }
            val effectiveImageUrl = matchingProduct.imageUrl
                .takeIf { UrlSecurityValidator.isPublicHttpsUrl(it) }
                .orEmpty()

            val outcome = whatsAppDispatcher.openWhatsAppIntent(
                context = context,
                message = effectiveMessage,
                recipientPhone = effectiveRecipient,
                imageUrl = effectiveImageUrl
            )

            repository.addDispatchLog(
                currentUserId,
                DispatchLog(
                    userId = currentUserId,
                    productId = matchingProduct.id,
                    productTitle = matchingProduct.title,
                    affiliateUrl = effectiveAffiliateUrl,
                    channel = outcome.channel.name,
                    recipient = outcome.recipientLabel,
                    messagePreview = outcome.message.take(1900),
                    status = outcome.status.name,
                    errorMessage = outcome.errorDetail.take(450)
                )
            )

            if (outcome.status != DispatchStatus.FAILED) {
                val slot = matchingProduct.effectiveAccountSlot
                secretsStore.setLastAutoDispatchTimestamp(currentUserId, System.currentTimeMillis(), slot)
                val nextStatus = if (matchingProduct.productStatus == ProductStatus.RESERVED) {
                    ProductStatus.TARGET_HIT
                } else {
                    matchingProduct.productStatus
                }
                repository.recordCheckResult(
                    userId = currentUserId,
                    productId = matchingProduct.id,
                    title = matchingProduct.title,
                    imageUrl = effectiveImageUrl,
                    currentPrice = matchingProduct.currentPrice,
                    originalPrice = matchingProduct.originalPrice,
                    discountPercent = matchingProduct.discountPercent,
                    status = nextStatus,
                    generatedCopy = effectiveMessage,
                    markSentNow = true
                )
                _messages.tryEmit(formatIntentOpenedGuidance(effectiveRecipient))
            } else {
                _messages.tryEmit(outcome.errorDetail.ifBlank { "Não foi possível abrir o WhatsApp." })
            }
        }
    }

    fun testWhatsAppIntentShare(context: Context, recipient: String) {
        viewModelScope.launch {
            val sampleMessage = "🔥 *Teste Achadinhos VIP!* 🔥\n\n" +
                "✅ Integração via Intent de compartilhamento configurada com sucesso.\n" +
                "👉 https://shopee.com.br"
            val outcome = whatsAppDispatcher.openWhatsAppIntent(
                context = context,
                message = sampleMessage,
                recipientPhone = recipient
            )
            if (outcome.status != DispatchStatus.FAILED) {
                _messages.tryEmit(formatIntentOpenedGuidance(recipient))
            } else {
                _messages.tryEmit(outcome.errorDetail.ifBlank { "Não foi possível abrir o WhatsApp." })
            }
        }
    }

    private fun formatIntentOpenedGuidance(recipient: String): String {
        return when (val target = WhatsAppDispatcher.classifyIntentRecipient(recipient)) {
            is IntentTarget.PhoneContact ->
                "WhatsApp aberto direto na conversa de ${target.normalizedDigits}!"
            is IntentTarget.SpecificGroup ->
                "WhatsApp aberto! Escolha o grupo \"${target.label}\" para enviar a oferta."
            IntentTarget.Picker ->
                "Oferta aberta no seletor do WhatsApp! Escolha o contato ou grupo."
        }
    }

    fun runManualScanNow(context: Context) {
        viewModelScope.launch {
            runScanInternal(context.applicationContext, isAutomatic = false)
        }
    }

    private suspend fun runScanInternal(appContext: Context, isAutomatic: Boolean) {
        if (_isScanning.value) return
        val loadedProducts = (productsState.value as? UiState.Success)?.data
        val discoveryEnabled = _discoverySettings.value.enabled
        if (!discoveryEnabled && loadedProducts != null && loadedProducts.none { it.productStatus != ProductStatus.PAUSED }) {
            if (!isAutomatic) _messages.tryEmit("Nenhum produto ativo no radar para rastrear.")
            return
        }

        val loadedConfig = (botConfigState.value as? UiState.Success)?.data

        _isScanning.value = true
        try {
            val summary = BotScanEngine.runScan(
                appContext = appContext,
                repository = repository,
                secretsStore = secretsStore,
                shopeeService = shopeeService,
                whatsAppDispatcher = whatsAppDispatcher,
                userId = currentUserId,
                isAutomatic = isAutomatic,
                preloadedConfig = loadedConfig,
                preloadedProducts = loadedProducts,
                geminiAssistant = geminiAssistant,
                onIntentDispatch = { offer ->
                    withContext(Dispatchers.Main) {
                        whatsAppDispatcher.openWhatsAppIntent(
                            context = appContext,
                            message = offer.message,
                            recipientPhone = offer.recipient,
                            imageUrl = offer.imageUrl
                        )
                    }
                }
            )

            if (!isAutomatic) {
                val isIntentMode = (loadedConfig?.channelMode == WhatsappChannelMode.INTENT)
                val discoveredSuffix = if (summary.discoveredCount > 0) {
                    " (+${summary.discoveredCount} na reserva)"
                } else {
                    ""
                }
                val message = when {
                    summary.checkedCount == 0 && summary.discoveredCount == 0 && summary.autoDispatched == 0 ->
                        if (discoveryEnabled) {
                            summary.reserveNote.ifBlank { "Nenhuma nova oferta encontrada na busca automática agora." }
                        } else {
                            "Nenhum produto ativo no radar para rastrear."
                        }
                    summary.autoDispatched > 0 && summary.deferredByAntiBan > 0 -> {
                        val waitMin = summary.remainingAntiBanMinutes.coerceAtLeast(1L)
                        val cycleMin = loadedConfig?.effectiveIntervalMinutes ?: BotConfig.DEFAULT_NEW_CHIP_MINUTES
                        if (isIntentMode) {
                            "${summary.autoDispatched} oferta aberta no WhatsApp! As demais (${summary.deferredByAntiBan}) aguardam ~$waitMin min (ciclo de $cycleMin min).$discoveredSuffix"
                        } else {
                            "${summary.autoDispatched} anúncio(s) enviado(s)! Os demais (${summary.deferredByAntiBan}) aguardam ~$waitMin min (ciclo de $cycleMin min).$discoveredSuffix"
                        }
                    }
                    summary.autoDispatched > 0 ->
                        if (isIntentMode) {
                            formatIntentOpenedGuidance(loadedConfig.whatsappRecipient) + discoveredSuffix
                        } else {
                            "Varredura concluída: ${summary.autoDispatched} envio(s) automático(s)!$discoveredSuffix"
                        }
                    summary.intentReadyCount > 0 ->
                        "Oferta capturada! Toque na notificação \"Enviar no WhatsApp\" para compartilhar.$discoveredSuffix"
                    summary.deferredByAntiBan > 0 ->
                        "Reserva pronta! Anti-banimento ativo: próximo envio automático em ~${summary.remainingAntiBanMinutes} min.$discoveredSuffix"
                    summary.dealsHit > 0 ->
                        "Varredura concluída: ${summary.dealsHit} oferta(s) atingiram a meta!$discoveredSuffix"
                    summary.discoveredCount > 0 ->
                        "${summary.discoveredCount} nova(s) oferta(s) adicionada(s) à sua reserva!"
                    else ->
                        "Varredura concluída (${summary.checkedCount} produtos verificados)."
                }
                _messages.tryEmit(message)
            }
        } finally {
            _isScanning.value = false
        }
    }

    fun updateDiscoverySettings(
        enabled: Boolean? = null,
        keyword: String? = null,
        keyword2: String? = null,
        sortMode: ShopeeDiscoverySort? = null
    ) {
        val current = _discoverySettings.value
        val updated = current.copy(
            enabled = enabled ?: current.enabled,
            keyword = keyword ?: current.keyword,
            keyword2 = keyword2 ?: current.keyword2,
            sortMode = sortMode ?: current.sortMode
        )
        _discoverySettings.value = updated
        viewModelScope.launch(Dispatchers.IO) {
            secretsStore.saveDiscoverySettings(currentUserId, updated)
        }
        if (enabled != null && enabled != current.enabled) {
            val intervalMin = (botConfigState.value as? UiState.Success)?.data?.effectiveIntervalMinutes
                ?: BotConfig.DEFAULT_NEW_CHIP_MINUTES
            _messages.tryEmit(
                if (enabled) "Descoberta e reserva automática ativadas (mín. 10 por conta, envio a cada $intervalMin min)!"
                else "Descoberta automática desativada."
            )
        }
    }

    fun fillOfferReservesNow() {
        if (_isReplenishingReserve.value || _isScanning.value) return
        viewModelScope.launch {
            _isReplenishingReserve.value = true
            try {
                val loadedConfig = (botConfigState.value as? UiState.Success)?.data
                val loadedProducts = (productsState.value as? UiState.Success)?.data
                val summary = BotScanEngine.replenishReservesOnly(
                    repository = repository,
                    secretsStore = secretsStore,
                    shopeeService = shopeeService,
                    whatsAppDispatcher = whatsAppDispatcher,
                    geminiAssistant = geminiAssistant,
                    userId = currentUserId,
                    preloadedConfig = loadedConfig,
                    preloadedProducts = loadedProducts
                )
                val cfg = loadedConfig ?: BotConfig(userId = currentUserId)
                val hasSlot2 = cfg.hasAccount2Configured(_secrets.value.shopeeAppSecret2)
                val reserveSummary = if (hasSlot2) {
                    "Reserva Conta 1: ${summary.reservedCountSlot1}/10 • Conta 2: ${summary.reservedCountSlot2}/10"
                } else {
                    "Reserva Conta 1: ${summary.reservedCountSlot1}/10"
                }
                val aiInfo = if (summary.aiCuratedCount > 0) " • ${summary.aiCuratedCount} copys diferenciadas via Gemini IA" else ""
                val msg = when {
                    summary.discoveredCount > 0 ->
                        "+${summary.discoveredCount} ofertas na reserva! ($reserveSummary$aiInfo)"
                    summary.reserveNote.isNotBlank() ->
                        "$reserveSummary • ${summary.reserveNote}"
                    else ->
                        "Reservas já abastecidas ($reserveSummary)!"
                }
                _messages.tryEmit(msg)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _messages.tryEmit(e.localizedMessage ?: "Erro ao abastecer reserva de ofertas.")
            } finally {
                _isReplenishingReserve.value = false
            }
        }
    }

    fun discoverShopeeOffersNow() {
        if (_discoveryState.value.isLoading) return
        viewModelScope.launch {
            val config = (botConfigState.value as? UiState.Success)?.data
                ?: BotConfig(userId = currentUserId)
            val currentSecrets = _secrets.value
            val settings = _discoverySettings.value

            val pair1 = Pair(config.shopeeAppId.trim(), currentSecrets.shopeeAppSecret.trim())
                .takeIf { it.first.isNotBlank() && it.second.isNotBlank() }
            val pair2 = Pair(config.shopeeAppId2.trim(), currentSecrets.shopeeAppSecret2.trim())
                .takeIf { it.first.isNotBlank() && it.second.isNotBlank() }
            val allApiPairs = listOfNotNull(pair1, pair2)

            _discoveryState.value = _discoveryState.value.copy(
                isLoading = true,
                statusMessage = null,
                isError = false
            )
            try {
                val existingProducts = (productsState.value as? UiState.Success)?.data.orEmpty()
                val excludeIds = existingProducts.mapNotNull { shopeeService.extractItemIdFromUrl(it.productUrl) }.toMutableSet()
                val excludeUrls = existingProducts.map { it.productUrl.substringBefore("?").lowercase() }.toMutableSet()

                val slot1Enabled = config.hasAccount1Configured(currentSecrets.shopeeAppSecret)
                val slot2Enabled = config.hasAccount2Configured(currentSecrets.shopeeAppSecret2)

                val res1 = if (slot1Enabled || !slot2Enabled) {
                    shopeeService.discoverTopOffersForAccount(
                        accountSlot = 1,
                        affiliateId = config.affiliateId,
                        subId = config.subId,
                        shopeeAppId = config.shopeeAppId,
                        shopeeAppSecret = currentSecrets.shopeeAppSecret,
                        fallbackApiPairs = allApiPairs,
                        keyword = settings.keyword,
                        sortMode = settings.sortMode,
                        minDiscountPercent = config.minDiscountPercent,
                        filterByMinDiscount = false,
                        excludeItemIds = excludeIds,
                        excludeUrls = excludeUrls,
                        desiredCount = 10,
                        startPage = 1
                    )
                } else null

                if (res1 != null) {
                    res1.offers.forEach { offer ->
                        if (offer.itemId > 0L) excludeIds.add(offer.itemId)
                        excludeUrls.add(offer.productUrl.substringBefore("?").lowercase())
                    }
                }

                val res2 = if (slot2Enabled) {
                    val kw2 = settings.keyword2.trim().ifBlank { settings.keyword.trim() }
                    shopeeService.discoverTopOffersForAccount(
                        accountSlot = 2,
                        affiliateId = config.affiliateId2,
                        subId = config.subId,
                        shopeeAppId = config.shopeeAppId2,
                        shopeeAppSecret = currentSecrets.shopeeAppSecret2,
                        fallbackApiPairs = allApiPairs,
                        keyword = kw2,
                        sortMode = settings.sortMode,
                        minDiscountPercent = config.minDiscountPercent,
                        filterByMinDiscount = false,
                        excludeItemIds = excludeIds,
                        excludeUrls = excludeUrls,
                        desiredCount = 10,
                        startPage = if (kw2.equals(settings.keyword.trim(), ignoreCase = true)) 2 else 1
                    )
                } else null

                val combined = buildList {
                    val list1 = res1?.offers.orEmpty()
                    val list2 = res2?.offers.orEmpty()
                    val maxLen = maxOf(list1.size, list2.size)
                    for (i in 0 until maxLen) {
                        if (i < list1.size) add(list1[i])
                        if (i < list2.size) add(list2[i])
                    }
                }
                val anySuccess = (res1?.success == true) || (res2?.success == true)
                val statusMsg = when {
                    !anySuccess -> listOfNotNull(res1?.message, res2?.message).firstOrNull()
                        ?: "Não foi possível buscar ofertas na API Shopee."
                    slot2Enabled -> "Conta 1: ${res1?.offers?.size ?: 0} • Conta 2: ${res2?.offers?.size ?: 0} oferta(s) separada(s)!"
                    else -> res1?.message ?: "${combined.size} oferta(s) encontrada(s)!"
                }

                _discoveryState.value = ShopeeDiscoveryUiState(
                    isLoading = false,
                    offers = combined,
                    statusMessage = statusMsg,
                    isError = !anySuccess,
                    hasSearched = true
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _discoveryState.value = ShopeeDiscoveryUiState(
                    isLoading = false,
                    offers = emptyList(),
                    statusMessage = e.localizedMessage ?: "Falha ao buscar ofertas na API Shopee.",
                    isError = true,
                    hasSearched = true
                )
            }
        }
    }

    fun addDiscoveredOfferToRadar(offer: DiscoveredShopeeOffer, asReserve: Boolean = true) {
        viewModelScope.launch {
            val existing = (productsState.value as? UiState.Success)?.data.orEmpty()
            val alreadyTracked = existing.any { prod ->
                val prodItemId = shopeeService.extractItemIdFromUrl(prod.productUrl)
                (offer.itemId > 0L && prodItemId == offer.itemId) ||
                    prod.productUrl.substringBefore("?").equals(offer.productUrl.substringBefore("?"), ignoreCase = true)
            }
            if (alreadyTracked) {
                _messages.tryEmit("Esse produto já está no seu radar!")
                return@launch
            }
            val config = (botConfigState.value as? UiState.Success)?.data
                ?: BotConfig(userId = currentUserId)
            val slot = if (offer.accountSlot == 2) 2 else 1
            val hitTarget = offer.discountPercent >= config.minDiscountPercent && offer.discountPercent > 0L
            val status = when {
                asReserve -> ProductStatus.RESERVED
                hitTarget -> ProductStatus.TARGET_HIT
                else -> ProductStatus.ACTIVE
            }
            val slotKeyword = if (slot == 2) {
                _discoverySettings.value.keyword2.trim().ifBlank { _discoverySettings.value.keyword.trim() }
            } else {
                _discoverySettings.value.keyword.trim()
            }
            val model = TrackedProduct(
                userId = currentUserId,
                title = offer.title,
                productUrl = offer.productUrl,
                affiliateUrl = offer.affiliateUrl,
                imageUrl = offer.imageUrl,
                category = slotKeyword.ifBlank { "Oferta Conta $slot" }.take(60),
                currentPrice = offer.currentPrice,
                originalPrice = offer.originalPrice,
                targetPrice = offer.currentPrice,
                discountPercent = offer.discountPercent,
                commissionPercent = offer.commissionPercent,
                status = status.name,
                autoSend = true,
                accountSlot = slot,
                targetRecipient = config.recipientForSlot(slot)
            )
            val promoCopy = whatsAppDispatcher.formatPromoMessage(model, config.messageTemplate)
            repository.addProduct(currentUserId, model.copy(generatedCopy = promoCopy))
                .onSuccess {
                    _messages.tryEmit(
                        if (asReserve) "Oferta adicionada à reserva da Conta $slot!"
                        else "Oferta adicionada ao radar da Conta $slot!"
                    )
                }
                .onFailure { err -> _messages.tryEmit(err.localizedMessage ?: "Erro ao salvar oferta.") }
        }
    }

    fun sendDiscoveredOfferToWhatsApp(context: Context, offer: DiscoveredShopeeOffer) {
        val config = (botConfigState.value as? UiState.Success)?.data
            ?: BotConfig(userId = currentUserId)
        val slot = if (offer.accountSlot == 2) 2 else 1
        val tempProduct = TrackedProduct(
            id = "discovered_${offer.itemId}",
            userId = currentUserId,
            title = offer.title,
            productUrl = offer.productUrl,
            affiliateUrl = offer.affiliateUrl,
            imageUrl = offer.imageUrl,
            currentPrice = offer.currentPrice,
            originalPrice = offer.originalPrice,
            targetPrice = offer.currentPrice,
            discountPercent = offer.discountPercent,
            commissionPercent = offer.commissionPercent,
            status = ProductStatus.TARGET_HIT.name,
            accountSlot = slot,
            targetRecipient = config.recipientForSlot(slot)
        )
        sendProductToWhatsApp(context, tempProduct)
    }

    fun toggleBotEnabled(appContext: Context, enabled: Boolean) {
        val current = (botConfigState.value as? UiState.Success)?.data ?: BotConfig(userId = currentUserId)
        val intervalMin = current.effectiveIntervalMinutes
        viewModelScope.launch {
            repository.saveBotConfig(
                currentUserId,
                current.copy(
                    botEnabled = enabled,
                    checkIntervalMinutes = intervalMin
                )
            )
                .onSuccess {
                    BotWorkScheduler.syncScheduleAsync(
                        context = appContext,
                        enabled = enabled,
                        intervalMinutes = intervalMin
                    )
                    _messages.tryEmit(
                        if (enabled) "Robô ligado (envio anti-ban a cada $intervalMin min em segundo plano)!"
                        else "Robô pausado."
                    )
                }
                .onFailure { err ->
                    _messages.tryEmit(err.localizedMessage ?: "Erro ao alterar estado do bot.")
                }
        }
    }

    fun saveSettings(
        appContext: Context,
        config: BotConfig,
        shopeeAppSecret: String,
        shopeeAppSecret2: String = "",
        whatsappAccessToken: String,
        webhookProvider: WebhookProvider = WebhookProvider.fromRaw(_secrets.value.webhookProvider),
        webhookInstanceId: String = _secrets.value.webhookInstanceId,
        webhookAuthToken: String = _secrets.value.webhookAuthToken
    ) {
        viewModelScope.launch {
            val rawWebhook = config.webhookUrl.trim()
            val normalizedWebhook = if (rawWebhook.isNotBlank()) {
                val upgraded = UrlSecurityValidator.upgradeToHttps(rawWebhook)
                if (!UrlSecurityValidator.isPublicHttpsUrl(upgraded)) {
                    _messages.tryEmit("Informe uma URL pública HTTPS válida para o Webhook (ex: https://...).")
                    return@launch
                }
                upgraded
            } else {
                ""
            }

            val newSecrets = SecretCredentials(
                shopeeAppSecret = shopeeAppSecret.trim(),
                shopeeAppSecret2 = shopeeAppSecret2.trim(),
                whatsappAccessToken = whatsappAccessToken.trim(),
                webhookProvider = webhookProvider.name,
                webhookInstanceId = webhookInstanceId.trim(),
                webhookAuthToken = webhookAuthToken.trim()
            )
            secretsStore.save(currentUserId, newSecrets)
            _secrets.value = newSecrets

            val sanitizedInterval = BotConfig.sanitizeCheckIntervalMinutes(config.checkIntervalMinutes)
            val normalizedConfig = config.copy(
                userId = currentUserId,
                webhookUrl = normalizedWebhook,
                checkIntervalMinutes = sanitizedInterval
            )
            repository.saveBotConfig(currentUserId, normalizedConfig)
                .onSuccess {
                    BotWorkScheduler.syncScheduleAsync(
                        context = appContext,
                        enabled = normalizedConfig.botEnabled,
                        intervalMinutes = normalizedConfig.effectiveIntervalMinutes
                    )
                    _messages.tryEmit("Configurações salvas! Envio anti-ban a cada ${normalizedConfig.effectiveIntervalMinutes} min.")
                }
                .onFailure { err ->
                    _messages.tryEmit(err.localizedMessage ?: "Erro ao salvar configurações.")
                }
        }
    }

    fun clearLogs() {
        val logs = (logsState.value as? UiState.Success)?.data.orEmpty()
        if (logs.isEmpty()) return
        viewModelScope.launch {
            repository.clearDispatchLogs(currentUserId, logs.map { it.id })
                .onSuccess { _messages.tryEmit("Histórico limpo.") }
                .onFailure { err ->
                    _messages.tryEmit(err.localizedMessage ?: "Erro ao limpar histórico.")
                }
        }
    }

    fun updateProductMetrics(
        productId: String,
        clicksCount: Long,
        purchasesCount: Long,
        earnedProfit: Double
    ) {
        viewModelScope.launch {
            repository.updateProductMetrics(
                userId = currentUserId,
                productId = productId,
                clicksCount = clicksCount,
                purchasesCount = purchasesCount,
                earnedProfit = earnedProfit
            ).onSuccess {
                _messages.tryEmit("Métricas de cliques e vendas atualizadas!")
            }.onFailure { err ->
                _messages.tryEmit(err.localizedMessage ?: "Erro ao salvar métricas.")
            }
        }
    }

    fun registerLinkClick(productId: String) {
        viewModelScope.launch {
            repository.incrementProductClick(currentUserId, productId)
                .onSuccess {
                    _messages.tryEmit("Clique registrado no link de afiliado!")
                }
                .onFailure { err ->
                    _messages.tryEmit(err.localizedMessage ?: "Erro ao registrar clique.")
                }
        }
    }

    fun syncShopeeConversions() {
        if (_isSyncingMetrics.value) return
        viewModelScope.launch {
            _isSyncingMetrics.value = true
            try {
                val config = (botConfigState.value as? UiState.Success)?.data
                    ?: BotConfig(userId = currentUserId)
                val result = shopeeService.fetchConversionReport(
                    shopeeAppId = config.shopeeAppId,
                    shopeeAppId2 = config.shopeeAppId2,
                    shopeeAppSecret = _secrets.value.shopeeAppSecret,
                    shopeeAppSecret2 = _secrets.value.shopeeAppSecret2
                )
                if (!result.success) {
                    _messages.tryEmit(result.message)
                    return@launch
                }

                val products = (productsState.value as? UiState.Success)?.data.orEmpty()
                var updatedProducts = 0
                for (product in products) {
                    val itemId = shopeeService.extractItemIdFromUrl(product.productUrl) ?: continue
                    val stats = result.statsByItemId[itemId] ?: continue
                    repository.updateProductMetrics(
                        userId = currentUserId,
                        productId = product.id,
                        clicksCount = product.clicksCount,
                        purchasesCount = stats.purchasesCount,
                        earnedProfit = stats.netCommission
                    ).onSuccess {
                        updatedProducts++
                    }
                }
                val finalMessage = if (updatedProducts > 0) {
                    "${result.message} ($updatedProducts produto(s) atualizado(s))"
                } else {
                    result.message
                }
                _messages.tryEmit(finalMessage)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _messages.tryEmit(e.localizedMessage ?: "Erro ao sincronizar conversões.")
            } finally {
                _isSyncingMetrics.value = false
            }
        }
    }

    fun testWebhookConnection(
        webhookUrl: String,
        recipient: String,
        provider: WebhookProvider,
        instanceId: String,
        authToken: String,
        onResult: (Boolean, String) -> Unit
    ) {
        viewModelScope.launch {
            val config = (botConfigState.value as? UiState.Success)?.data
                ?: BotConfig(userId = currentUserId)
            val effectiveUrl = webhookUrl.trim().ifBlank { config.webhookUrl }
            val effectiveRecipient = recipient.trim().ifBlank { config.whatsappRecipient }
            val (success, message) = whatsAppDispatcher.testWebhookConnection(
                webhookUrl = effectiveUrl,
                recipient = effectiveRecipient,
                provider = provider,
                instanceId = instanceId,
                authToken = authToken
            )
            onResult(success, message)
        }
    }

    fun checkGreenApiStatus(
        webhookUrl: String,
        instanceId: String,
        authToken: String,
        onResult: (GreenApiStatusResult) -> Unit
    ) {
        viewModelScope.launch {
            val result = whatsAppDispatcher.checkGreenApiStatus(
                webhookUrl = webhookUrl,
                instanceId = instanceId,
                authToken = authToken
            )
            onResult(result)
        }
    }

    fun fetchGreenApiQrCode(
        webhookUrl: String,
        instanceId: String,
        authToken: String,
        onResult: (GreenApiQrResult) -> Unit
    ) {
        viewModelScope.launch {
            val result = whatsAppDispatcher.fetchGreenApiQrCode(
                webhookUrl = webhookUrl,
                instanceId = instanceId,
                authToken = authToken
            )
            onResult(result)
        }
    }

    fun requestGreenApiAuthCode(
        webhookUrl: String,
        instanceId: String,
        authToken: String,
        phoneNumber: String,
        onResult: (GreenApiAuthCodeResult) -> Unit
    ) {
        viewModelScope.launch {
            val result = whatsAppDispatcher.requestGreenApiAuthCode(
                webhookUrl = webhookUrl,
                instanceId = instanceId,
                authToken = authToken,
                phoneNumber = phoneNumber
            )
            onResult(result)
        }
    }

    fun fetchGreenApiChats(
        webhookUrl: String,
        instanceId: String,
        authToken: String,
        onResult: (GreenApiChatsResult) -> Unit
    ) {
        viewModelScope.launch {
            val result = whatsAppDispatcher.fetchGreenApiChats(
                webhookUrl = webhookUrl,
                instanceId = instanceId,
                authToken = authToken
            )
            onResult(result)
        }
    }

    fun publishAppUpdate(
        versionCode: Long,
        versionName: String,
        apkUrl: String,
        changelog: String,
        isMandatory: Boolean,
        adminEmail: String,
        onSuccess: () -> Unit = {},
        onError: (String) -> Unit = {}
    ) {
        val manager = appUpdateManager ?: run {
            val msg = "Gerenciador de atualizações não configurado."
            _messages.tryEmit(msg)
            onError(msg)
            return
        }
        if (!AppUpdateInfo.isAdmin(adminEmail)) {
            val msg = "Apenas o administrador (${AppUpdateInfo.ADMIN_EMAIL}) pode publicar atualizações."
            _messages.tryEmit(msg)
            onError(msg)
            return
        }
        val cleanUrl = AppUpdateInfo.normalizeApkDownloadUrl(apkUrl)
        if (!UrlSecurityValidator.isPublicHttpsUrl(cleanUrl)) {
            val msg = "Informe um link público seguro começando com https:// (ex: GitHub Releases ou Google Drive)."
            _messages.tryEmit(msg)
            onError(msg)
            return
        }
        if (versionName.trim().isBlank()) {
            val msg = "Informe o nome da versão (ex: 1.1 ou 2.0)."
            _messages.tryEmit(msg)
            onError(msg)
            return
        }

        viewModelScope.launch {
            _isPublishingUpdate.value = true
            val result = manager.publishUpdate(
                versionCode = versionCode,
                versionName = versionName.trim(),
                apkUrl = cleanUrl,
                changelog = changelog.trim(),
                isMandatory = isMandatory,
                publishedBy = adminEmail.trim()
            )
            _isPublishingUpdate.value = false
            result.onSuccess {
                _messages.tryEmit("Nova versão v${versionName.trim()} publicada com sucesso para todos os usuários!")
                onSuccess()
            }.onFailure { err ->
                val errorMsg = err.message ?: "Falha ao publicar atualização."
                _messages.tryEmit("Erro ao publicar: $errorMsg")
                onError(errorMsg)
            }
        }
    }

    fun checkForUpdateManually(currentVersionCode: Long) {
        val manager = appUpdateManager ?: return
        viewModelScope.launch {
            val info = manager.fetchLatestUpdateOnce()
            if (info != null && info.isUpdateAvailable(currentVersionCode)) {
                _messages.tryEmit("Nova versão v${info.versionName} disponível para download!")
            } else {
                _messages.tryEmit("Seu aplicativo já está atualizado na versão mais recente.")
            }
        }
    }

    fun quickBumpMainAppUpdate(
        adminEmail: String,
        overrideApkUrl: String? = null,
        overrideChangelog: String? = null,
        isMandatory: Boolean? = null
    ) {
        val current = latestAppUpdate.value
        val nextCode = maxOf(BuildConfig.VERSION_CODE.toLong(), current?.versionCode ?: 1L) + 1L
        val nextName = AppUpdateInfo.bumpVersionName(current?.versionName, nextCode)
        val rawUrl = overrideApkUrl?.takeIf { it.isNotBlank() } ?: current?.apkUrl.orEmpty()
        val cleanUrl = AppUpdateInfo.normalizeApkDownloadUrl(rawUrl)
        if (!UrlSecurityValidator.isPublicHttpsUrl(cleanUrl)) {
            _messages.tryEmit("Informe um link público https:// válido antes de disparar a atualização.")
            return
        }
        val notes = overrideChangelog?.trim()?.takeIf { it.isNotBlank() }
            ?: "Nova versão v$nextName disponível com melhorias e correções."
        publishAppUpdate(
            versionCode = nextCode,
            versionName = nextName,
            apkUrl = cleanUrl,
            changelog = notes,
            isMandatory = isMandatory ?: (current?.isMandatory ?: false),
            adminEmail = adminEmail
        )
    }

    fun saveManagedApp(
        appId: String?,
        appName: String,
        packageName: String,
        versionCode: Long,
        versionName: String,
        apkUrl: String,
        changelog: String,
        isMandatory: Boolean,
        adminEmail: String,
        onSuccess: () -> Unit = {},
        onError: (String) -> Unit = {}
    ) {
        val manager = appUpdateManager ?: run {
            val msg = "Gerenciador de atualizações não configurado."
            _messages.tryEmit(msg)
            onError(msg)
            return
        }
        if (!AppUpdateInfo.isAdmin(adminEmail)) {
            val msg = "Apenas o administrador (${AppUpdateInfo.ADMIN_EMAIL}) pode gerenciar apps."
            _messages.tryEmit(msg)
            onError(msg)
            return
        }
        if (appName.trim().isBlank()) {
            val msg = "Informe o nome do aplicativo."
            _messages.tryEmit(msg)
            onError(msg)
            return
        }
        if (!ManagedAppRelease.isValidPackageName(packageName)) {
            val msg = "Informe um ID de pacote válido (ex: com.suaempresa.app)."
            _messages.tryEmit(msg)
            onError(msg)
            return
        }
        val cleanUrl = AppUpdateInfo.normalizeApkDownloadUrl(apkUrl)
        if (!UrlSecurityValidator.isPublicHttpsUrl(cleanUrl)) {
            val msg = "Informe um link público seguro começando com https://."
            _messages.tryEmit(msg)
            onError(msg)
            return
        }

        viewModelScope.launch {
            _isPublishingUpdate.value = true
            val result = manager.saveManagedApp(
                appId = appId,
                appName = appName,
                packageName = packageName,
                versionCode = versionCode,
                versionName = versionName,
                apkUrl = cleanUrl,
                changelog = changelog,
                isMandatory = isMandatory,
                adminEmail = adminEmail
            )
            _isPublishingUpdate.value = false
            result.onSuccess {
                _messages.tryEmit("Atualização de ${appName.trim()} (v${versionName.trim()}) liberada para todos!")
                onSuccess()
            }.onFailure { err ->
                val errorMsg = err.message ?: "Falha ao salvar aplicativo."
                _messages.tryEmit("Erro ao salvar app: $errorMsg")
                onError(errorMsg)
            }
        }
    }

    fun quickBumpManagedApp(
        app: ManagedAppRelease,
        adminEmail: String,
        overrideApkUrl: String? = null,
        overrideChangelog: String? = null,
        overrideMandatory: Boolean? = null
    ) {
        val nextCode = (app.versionCode + 1L).coerceAtLeast(2L)
        val nextName = AppUpdateInfo.bumpVersionName(app.versionName, nextCode)
        val effectiveUrl = overrideApkUrl?.trim()?.takeIf { it.isNotBlank() } ?: app.apkUrl
        val effectiveChangelog = overrideChangelog?.trim()?.takeIf { it.isNotBlank() }
            ?: "Atualização rápida v$nextName liberada pela Central ADM."
        saveManagedApp(
            appId = app.id,
            appName = app.appName,
            packageName = app.packageName,
            versionCode = nextCode,
            versionName = nextName,
            apkUrl = effectiveUrl,
            changelog = effectiveChangelog,
            isMandatory = overrideMandatory ?: app.isMandatory,
            adminEmail = adminEmail
        )
    }

    fun deleteManagedApp(appId: String, adminEmail: String) {
        val manager = appUpdateManager ?: return
        if (!AppUpdateInfo.isAdmin(adminEmail)) {
            _messages.tryEmit("Acesso negado: apenas o administrador pode remover apps.")
            return
        }
        viewModelScope.launch {
            _isPublishingUpdate.value = true
            val result = manager.deleteManagedApp(appId)
            _isPublishingUpdate.value = false
            result.onSuccess {
                _messages.tryEmit("Aplicativo removido da Central ADM.")
            }.onFailure { err ->
                _messages.tryEmit("Erro ao remover app: ${err.message ?: "falha desconhecida"}")
            }
        }
    }

    fun downloadAndInstallUpdate(
        context: Context,
        updateInfo: AppUpdateInfo,
        onError: (String) -> Unit = {}
    ) {
        val manager = appUpdateManager ?: run {
            val msg = "Gerenciador de atualização indisponível."
            _messages.tryEmit(msg)
            onError(msg)
            return
        }
        if (_isDownloadingUpdate.value) return

        viewModelScope.launch {
            _isDownloadingUpdate.value = true
            _installingAppId.value = "main_app"
            _downloadProgress.value = 0f
            _messages.tryEmit("Baixando atualização v${updateInfo.versionName}...")
            val result = manager.downloadAndInstallApk(
                context = context,
                apkUrl = updateInfo.apkUrl,
                versionCode = updateInfo.versionCode,
                onProgress = { progress ->
                    _downloadProgress.value = progress
                }
            )
            _isDownloadingUpdate.value = false
            _installingAppId.value = null
            result.onSuccess {
                _messages.tryEmit("Download concluído! Se solicitado, permita a instalação e toque em Instalar.")
            }.onFailure { err ->
                val msg = err.message ?: "Falha ao baixar atualização."
                _messages.tryEmit("Erro no download: $msg")
                onError(msg)
            }
        }
    }

    fun installManagedApp(
        context: Context,
        app: ManagedAppRelease,
        onError: (String) -> Unit = {}
    ) {
        val manager = appUpdateManager ?: run {
            val msg = "Gerenciador de atualização indisponível."
            _messages.tryEmit(msg)
            onError(msg)
            return
        }
        if (_isDownloadingUpdate.value) return

        viewModelScope.launch {
            _isDownloadingUpdate.value = true
            _installingAppId.value = app.id
            _downloadProgress.value = 0f
            _messages.tryEmit("Baixando ${app.appName} v${app.versionName}...")
            val result = manager.downloadAndInstallCatalogApp(
                context = context,
                expectedPackageName = app.packageName,
                apkUrl = app.apkUrl,
                versionCode = app.versionCode,
                onProgress = { progress ->
                    _downloadProgress.value = progress
                }
            )
            _isDownloadingUpdate.value = false
            _installingAppId.value = null
            result.onSuccess {
                _messages.tryEmit("${app.appName} pronto! Confirme a instalação na tela do Android.")
            }.onFailure { err ->
                val msg = err.message ?: "Falha ao baixar ${app.appName}."
                _messages.tryEmit("Erro ao baixar ${app.appName}: $msg")
                onError(msg)
            }
        }
    }

    fun fetchGitHubLatestApk(
        repoInput: String,
        onSuccess: (GitHubLatestApkRelease) -> Unit,
        onError: (String) -> Unit = {}
    ) {
        val manager = appUpdateManager ?: run {
            val msg = "Gerenciador de atualização indisponível."
            _messages.tryEmit(msg)
            onError(msg)
            return
        }
        viewModelScope.launch {
            _isFetchingGitHub.value = true
            val result = manager.fetchLatestGitHubApkRelease(repoInput)
            _isFetchingGitHub.value = false
            result.onSuccess { release ->
                _messages.tryEmit("APK v${release.versionName} encontrado em ${release.owner}/${release.repo}!")
                onSuccess(release)
            }.onFailure { err ->
                val msg = err.message ?: "Não foi possível buscar no GitHub."
                _messages.tryEmit(msg)
                onError(msg)
            }
        }
    }

    fun inspectPickedApkFile(
        context: Context,
        uri: Uri,
        onResult: (LocalApkMetadata) -> Unit,
        onError: (String) -> Unit = {}
    ) {
        val manager = appUpdateManager ?: return
        viewModelScope.launch {
            val result = manager.inspectPickedApkFile(context, uri)
            result.onSuccess { meta ->
                _messages.tryEmit("APK lido: ${meta.appName} v${meta.versionName} (${meta.packageName})")
                onResult(meta)
            }.onFailure { err ->
                val msg = err.message ?: "Não foi possível ler o arquivo APK."
                _messages.tryEmit(msg)
                onError(msg)
            }
        }
    }

    fun clearCloudStorageError() {
        _cloudStorageError.value = null
    }

    fun uploadApkToFirebaseCloud(
        context: Context,
        adminEmail: String,
        cachedApkPath: String?,
        packageName: String,
        versionCode: Long,
        versionName: String,
        onUploaded: (downloadUrl: String) -> Unit,
        onError: (String) -> Unit = {}
    ) {
        val manager = appUpdateManager ?: run {
            val msg = "Gerenciador de atualizações não configurado."
            _messages.tryEmit(msg)
            onError(msg)
            return
        }
        if (!AppUpdateInfo.isAdmin(adminEmail)) {
            val msg = "Apenas o administrador (${AppUpdateInfo.ADMIN_EMAIL}) pode enviar APKs para a nuvem."
            _messages.tryEmit(msg)
            onError(msg)
            return
        }
        if (_isUploadingApk.value) return

        viewModelScope.launch {
            _isUploadingApk.value = true
            _uploadApkProgress.value = 0f
            _cloudStorageError.value = null

            val fileResult = if (!cachedApkPath.isNullOrBlank()) {
                val f = java.io.File(cachedApkPath)
                if (f.exists()) Result.success(f)
                else manager.prepareOwnAppApkForShare(context, versionName)
            } else {
                manager.prepareOwnAppApkForShare(context, versionName)
            }

            val apkFile = fileResult.getOrElse { err ->
                _isUploadingApk.value = false
                val msg = err.message ?: "Não foi possível preparar o arquivo APK."
                _messages.tryEmit(msg)
                onError(msg)
                return@launch
            }

            _messages.tryEmit("Enviando APK para a nuvem do Firebase...")
            val uploadResult = manager.uploadApkToFirebaseStorage(
                apkFile = apkFile,
                packageName = packageName.ifBlank { BuildConfig.APPLICATION_ID },
                versionCode = versionCode,
                onProgress = { progress ->
                    _uploadApkProgress.value = progress
                }
            )
            _isUploadingApk.value = false
            uploadResult.onSuccess { downloadUrl ->
                _uploadApkProgress.value = 1f
                _cloudStorageError.value = null
                _messages.tryEmit("APK enviado para a nuvem com sucesso!")
                onUploaded(downloadUrl)
            }.onFailure { err ->
                val msg = err.message ?: "Falha ao enviar o APK para a nuvem do Firebase."
                _cloudStorageError.value = msg
                _messages.tryEmit(msg)
                onError(msg)
            }
        }
    }

    fun shareApkToCloud(context: Context, cachedApkPath: String? = null) {
        val manager = appUpdateManager ?: return
        viewModelScope.launch {
            val fileResult = if (!cachedApkPath.isNullOrBlank()) {
                val f = java.io.File(cachedApkPath)
                if (f.exists()) Result.success(f) else manager.prepareOwnAppApkForShare(context, BuildConfig.VERSION_NAME)
            } else {
                manager.prepareOwnAppApkForShare(context, BuildConfig.VERSION_NAME)
            }
            fileResult.onSuccess { file ->
                manager.shareApkFile(
                    context = context,
                    apkFile = file,
                    chooserTitle = "Compartilhar APK no WhatsApp ou nuvem"
                )
            }.onFailure { err ->
                _messages.tryEmit(err.message ?: "Não foi possível preparar o APK para envio.")
            }
        }
    }
}
