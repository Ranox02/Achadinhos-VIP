package com.example.worker

import android.content.Context
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.example.data.ai.GeminiPromoAssistant
import com.example.data.local.LocalSecretsStore
import com.example.data.model.BotConfig
import com.example.data.model.DispatchLog
import com.example.data.model.DispatchStatus
import com.example.data.model.ProductStatus
import com.example.data.model.ShopeeDiscoverySettings
import com.example.data.model.TrackedProduct
import com.example.data.model.WebhookProvider
import com.example.data.model.WhatsappChannelMode
import com.example.data.network.CapturedIntentOffer
import com.example.data.network.DiscoveredShopeeOffer
import com.example.data.network.DispatchOutcome
import com.example.data.network.ShopeeAffiliateService
import com.example.data.network.WhatsAppDispatcher
import com.example.data.repository.AffiliateBotRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.concurrent.TimeUnit

data class ScanExecutionResult(
    val checkedCount: Int,
    val dealsHit: Int,
    val autoDispatched: Int,
    val deferredByAntiBan: Int = 0,
    val remainingAntiBanMinutes: Long = 0L,
    val intentReadyCount: Int = 0,
    val discoveredCount: Int = 0,
    val reservedCountSlot1: Int = 0,
    val reservedCountSlot2: Int = 0,
    val aiCuratedCount: Int = 0,
    val reserveNote: String = ""
)

object BotScanEngine {

    private const val TAG = "BotScanEngine"
    private const val COOLDOWN_MILLIS = 6L * 3600_000L

    fun isNightQuietHours(): Boolean {
        val cal = java.util.Calendar.getInstance()
        val hour = cal.get(java.util.Calendar.HOUR_OF_DAY)
        val minute = cal.get(java.util.Calendar.MINUTE)
        val totalMinutes = hour * 60 + minute
        return totalMinutes in 0 until 450
    }

    suspend fun runScan(
        appContext: Context,
        repository: AffiliateBotRepository,
        secretsStore: LocalSecretsStore,
        shopeeService: ShopeeAffiliateService,
        whatsAppDispatcher: WhatsAppDispatcher,
        userId: String,
        isAutomatic: Boolean,
        preloadedConfig: BotConfig? = null,
        preloadedProducts: List<TrackedProduct>? = null,
        geminiAssistant: GeminiPromoAssistant? = null,
        onIntentDispatch: (suspend (CapturedIntentOffer) -> DispatchOutcome)? = null
    ): ScanExecutionResult {
        val config = preloadedConfig
            ?: repository.getBotConfigOnce(userId)
            ?: BotConfig(userId = userId)

        val intervalMinutes = config.effectiveIntervalMinutes
        val antiBanGroupIntervalMillis = intervalMinutes * 60_000L

        if (isAutomatic && (!config.botEnabled || isNightQuietHours())) {
            val note = if (isNightQuietHours()) "Modo Noturno ativo (00:00 às 07:30): envios automáticos pausados." else ""
            return ScanExecutionResult(checkedCount = 0, dealsHit = 0, autoDispatched = 0, reserveNote = note)
        }

        val discoverySettings = secretsStore.loadDiscoverySettings(userId)
        val allProducts = preloadedProducts ?: repository.getProductsOnce(userId)
        val monitoredProducts = allProducts.filter {
            it.productStatus == ProductStatus.ACTIVE || it.productStatus == ProductStatus.TARGET_HIT
        }
        val reservedProducts = allProducts.filter { it.productStatus == ProductStatus.RESERVED }

        if (monitoredProducts.isEmpty() && reservedProducts.isEmpty() && !discoverySettings.enabled) {
            return ScanExecutionResult(checkedCount = 0, dealsHit = 0, autoDispatched = 0)
        }

        val currentSecrets = secretsStore.load(userId)
        val slot1Enabled = config.hasAccount1Configured(currentSecrets.shopeeAppSecret)
        val slot2Enabled = config.hasAccount2Configured(currentSecrets.shopeeAppSecret2)
        val activeSlots = buildList {
            if (slot1Enabled || !slot2Enabled) add(1)
            if (slot2Enabled) add(2)
        }

        val lastDispatchBySlot = mutableMapOf<Int, Long>()
        for (slot in listOf(1, 2)) {
            val storedMs = secretsStore.getLastAutoDispatchTimestamp(userId, slot)
            val productMaxMs = allProducts
                .filter { it.effectiveAccountSlot == slot }
                .maxOfOrNull { it.lastSentAt?.toDate()?.time ?: 0L } ?: 0L
            lastDispatchBySlot[slot] = maxOf(storedMs, productMaxMs)
        }
        val dispatchedThisCycleSlots = mutableSetOf<Int>()
        var intentLaunchedThisCycle = false

        var dealsHit = 0
        var autoDispatched = 0
        var deferredByAntiBan = 0
        var minRemainingAntiBanMinutes = 0L
        var intentReadyCount = 0
        var discoveredCount = 0
        var aiCuratedCount = 0
        var reserveNote = ""

        fun elapsedSinceSlotDispatch(slot: Int, nowMs: Long): Long {
            val lastMs = lastDispatchBySlot[slot] ?: 0L
            return if (lastMs == 0L) antiBanGroupIntervalMillis else (nowMs - lastMs).coerceAtLeast(0L)
        }

        fun recordWaitMinutes(elapsedMs: Long) {
            val remainingMs = (antiBanGroupIntervalMillis - elapsedMs).coerceAtLeast(1L)
            val waitMin = ((remainingMs + 59_999L) / 60_000L).coerceAtLeast(1L)
            if (minRemainingAntiBanMinutes == 0L || waitMin < minRemainingAntiBanMinutes) {
                minRemainingAntiBanMinutes = waitMin
            }
        }

        // 1. Check manually tracked / active products per slot
        for (product in monitoredProducts) {
            val slot = product.effectiveAccountSlot
            val resolved = try {
                shopeeService.resolveAndBuildAffiliateLink(
                    rawUrl = product.productUrl,
                    affiliateId = config.affiliateId,
                    affiliateId2 = config.affiliateId2,
                    subId = config.subId,
                    shopeeAppId = config.shopeeAppId,
                    shopeeAppId2 = config.shopeeAppId2,
                    shopeeAppSecret = currentSecrets.shopeeAppSecret,
                    shopeeAppSecret2 = currentSecrets.shopeeAppSecret2,
                    preferredSlot = slot
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Product check failed for ${product.id}: ${e.javaClass.simpleName}")
                null
            }

            val latestPrice = resolved?.currentPrice?.takeIf { it > 0.0 } ?: product.currentPrice
            val latestOrig = resolved?.originalPrice?.takeIf { it >= latestPrice }
                ?: maxOf(product.originalPrice, latestPrice)
            val latestDiscount = shopeeService.computeDiscountPercent(latestPrice, latestOrig)
            val latestTitle = resolved?.title?.takeIf { it.isNotBlank() } ?: product.title
            val latestImg = resolved?.imageUrl?.takeIf { it.isNotBlank() } ?: product.imageUrl

            val hitTarget = (product.targetPrice > 0.0 && latestPrice in 0.01..product.targetPrice) ||
                (latestDiscount >= config.minDiscountPercent && latestDiscount > 0L)
            val newStatus = if (hitTarget) ProductStatus.TARGET_HIT else ProductStatus.ACTIVE
            if (hitTarget) dealsHit++

            val updatedProduct = product.copy(
                title = latestTitle,
                imageUrl = latestImg,
                currentPrice = latestPrice,
                originalPrice = latestOrig,
                discountPercent = latestDiscount,
                status = newStatus.name
            )
            val promoText = updatedProduct.generatedCopy.takeIf { it.isNotBlank() }
                ?: whatsAppDispatcher.formatPromoMessage(updatedProduct, config.messageTemplate)
            val targetRecipient = updatedProduct.resolvedRecipient(config)

            var sentThisRound = false
            val lastSentMs = product.lastSentAt?.toDate()?.time ?: 0L
            val cooldownPassed = lastSentMs == 0L || (System.currentTimeMillis() - lastSentMs) >= COOLDOWN_MILLIS
            val droppedMore = latestPrice < product.currentPrice && product.currentPrice > 0.0
            val shouldDispatchNow = hitTarget && product.autoSend && config.botEnabled &&
                (!isAutomatic || cooldownPassed || droppedMore)

            if (shouldDispatchNow) {
                val bodySummary = String.format(
                    Locale.forLanguageTag("pt-BR"),
                    "Preço atual R$ %.2f (%d%% OFF)",
                    latestPrice,
                    latestDiscount
                )
                val nowMs = System.currentTimeMillis()
                val elapsed = elapsedSinceSlotDispatch(slot, nowMs)
                val slotReady = !dispatchedThisCycleSlots.contains(slot) &&
                    elapsed >= antiBanGroupIntervalMillis

                if (config.channelMode == WhatsappChannelMode.INTENT) {
                    if (slotReady) {
                        val intentOffer = CapturedIntentOffer(
                            productId = updatedProduct.id,
                            productTitle = latestTitle,
                            affiliateUrl = updatedProduct.affiliateUrl.ifBlank { updatedProduct.productUrl },
                            message = promoText,
                            recipient = targetRecipient,
                            imageUrl = updatedProduct.imageUrl,
                            isAutomaticCapture = true
                        )
                        val outcome = if (!intentLaunchedThisCycle && onIntentDispatch != null) {
                            onIntentDispatch(intentOffer)
                        } else {
                            null
                        }
                        if (outcome != null) {
                            repository.addDispatchLog(
                                userId,
                                DispatchLog(
                                    userId = userId,
                                    productId = product.id,
                                    productTitle = latestTitle,
                                    affiliateUrl = updatedProduct.affiliateUrl.ifBlank { updatedProduct.productUrl },
                                    channel = outcome.channel.name,
                                    recipient = outcome.recipientLabel,
                                    messagePreview = outcome.message.take(1900),
                                    status = outcome.status.name,
                                    errorMessage = outcome.errorDetail.take(450)
                                )
                            )
                            if (outcome.status != DispatchStatus.FAILED) {
                                autoDispatched++
                                sentThisRound = true
                                intentLaunchedThisCycle = true
                                dispatchedThisCycleSlots.add(slot)
                                val sentAt = System.currentTimeMillis()
                                lastDispatchBySlot[slot] = sentAt
                                secretsStore.setLastAutoDispatchTimestamp(userId, sentAt, slot)
                            } else {
                                whatsAppDispatcher.showDealAlertNotification(
                                    context = appContext,
                                    product = updatedProduct,
                                    bodyText = bodySummary,
                                    shareMessage = promoText,
                                    shareRecipient = targetRecipient,
                                    autoShareViaIntent = true
                                )
                                intentReadyCount++
                            }
                        } else {
                            whatsAppDispatcher.showDealAlertNotification(
                                context = appContext,
                                product = updatedProduct,
                                bodyText = bodySummary,
                                shareMessage = promoText,
                                shareRecipient = targetRecipient,
                                autoShareViaIntent = true
                            )
                            intentReadyCount++
                        }
                    } else {
                        whatsAppDispatcher.showDealAlertNotification(
                            context = appContext,
                            product = updatedProduct,
                            bodyText = bodySummary,
                            shareMessage = promoText,
                            shareRecipient = targetRecipient,
                            autoShareViaIntent = true
                        )
                        deferredByAntiBan++
                        recordWaitMinutes(elapsed)
                    }
                } else {
                    whatsAppDispatcher.showDealAlertNotification(
                        context = appContext,
                        product = updatedProduct,
                        bodyText = bodySummary
                    )
                    if (slotReady) {
                        val outcome = whatsAppDispatcher.dispatchAutomatic(
                            product = updatedProduct,
                            config = config,
                            whatsappAccessToken = currentSecrets.whatsappAccessToken,
                            webhookProvider = WebhookProvider.fromRaw(currentSecrets.webhookProvider),
                            webhookInstanceId = currentSecrets.webhookInstanceId,
                            webhookAuthToken = currentSecrets.webhookAuthToken,
                            customMessage = promoText,
                            recipientOverride = targetRecipient
                        )
                        repository.addDispatchLog(
                            userId,
                            DispatchLog(
                                userId = userId,
                                productId = product.id,
                                productTitle = latestTitle,
                                affiliateUrl = updatedProduct.affiliateUrl.ifBlank { updatedProduct.productUrl },
                                channel = outcome.channel.name,
                                recipient = outcome.recipientLabel,
                                messagePreview = outcome.message.take(1900),
                                status = outcome.status.name,
                                errorMessage = outcome.errorDetail.take(450)
                            )
                        )
                        if (outcome.status == DispatchStatus.SENT) {
                            autoDispatched++
                            sentThisRound = true
                            dispatchedThisCycleSlots.add(slot)
                            val sentAt = System.currentTimeMillis()
                            lastDispatchBySlot[slot] = sentAt
                            secretsStore.setLastAutoDispatchTimestamp(userId, sentAt, slot)
                        }
                    } else {
                        deferredByAntiBan++
                        recordWaitMinutes(elapsed)
                    }
                }
            }

            repository.recordCheckResult(
                userId = userId,
                productId = product.id,
                title = latestTitle,
                imageUrl = latestImg,
                currentPrice = latestPrice,
                originalPrice = latestOrig,
                discountPercent = latestDiscount,
                status = newStatus,
                generatedCopy = promoText,
                markSentNow = sentThisRound
            )
        }

        // 2. Build/replenish per-account reserves (>= 10 offers per active Shopee Account/ID)
        val reserveQueuesBySlot = mutableMapOf(
            1 to reservedProducts
                .filter { it.effectiveAccountSlot == 1 }
                .sortedBy { it.createdAt?.toDate()?.time ?: Long.MAX_VALUE }
                .toMutableList(),
            2 to reservedProducts
                .filter { it.effectiveAccountSlot == 2 }
                .sortedBy { it.createdAt?.toDate()?.time ?: Long.MAX_VALUE }
                .toMutableList()
        )

        if (discoverySettings.enabled) {
            val nowForReserveCheck = System.currentTimeMillis()
            val extraOneForDueSlot = activeSlots.associateWith { slot ->
                config.botEnabled &&
                    !dispatchedThisCycleSlots.contains(slot) &&
                    elapsedSinceSlotDispatch(slot, nowForReserveCheck) >= antiBanGroupIntervalMillis
            }
            val repSummary = replenishReservesInternal(
                repository = repository,
                shopeeService = shopeeService,
                whatsAppDispatcher = whatsAppDispatcher,
                geminiAssistant = geminiAssistant,
                config = config,
                secrets = currentSecrets,
                discoverySettings = discoverySettings,
                allProducts = allProducts,
                reserveQueuesBySlot = reserveQueuesBySlot,
                activeSlots = activeSlots,
                extraSlotForImmediateRelease = extraOneForDueSlot,
                userId = userId
            )
            discoveredCount += repSummary.addedCount
            aiCuratedCount += repSummary.aiCuratedCount
            reserveNote = repSummary.note
        }

        // 3. Release 1 queued offer from EACH active account's reserve following the configured anti-ban interval
        if (config.botEnabled) {
            for (slot in activeSlots) {
                val slotQueue = reserveQueuesBySlot[slot] ?: continue
                if (slotQueue.isEmpty()) continue
                if (dispatchedThisCycleSlots.contains(slot)) continue

                val nowMs = System.currentTimeMillis()
                val elapsed = elapsedSinceSlotDispatch(slot, nowMs)
                if (elapsed < antiBanGroupIntervalMillis) {
                    deferredByAntiBan++
                    recordWaitMinutes(elapsed)
                    continue
                }

                val queuedProduct = slotQueue.first()
                val targetRecipient = queuedProduct.resolvedRecipient(config)
                val promoText = queuedProduct.generatedCopy.takeIf { it.isNotBlank() }
                    ?: whatsAppDispatcher.formatPromoMessage(queuedProduct, config.messageTemplate)
                val bodySummary = String.format(
                    Locale.forLanguageTag("pt-BR"),
                    "Reserva Conta %d • R$ %.2f (%d%% OFF)",
                    slot,
                    queuedProduct.currentPrice,
                    queuedProduct.discountPercent
                )

                var released = false
                if (config.channelMode == WhatsappChannelMode.INTENT) {
                    val intentOffer = CapturedIntentOffer(
                        productId = queuedProduct.id,
                        productTitle = queuedProduct.title,
                        affiliateUrl = queuedProduct.affiliateUrl.ifBlank { queuedProduct.productUrl },
                        message = promoText,
                        recipient = targetRecipient,
                        imageUrl = queuedProduct.imageUrl,
                        isAutomaticCapture = true
                    )
                    val outcome = if (!intentLaunchedThisCycle && onIntentDispatch != null) {
                        onIntentDispatch(intentOffer)
                    } else {
                        null
                    }
                    if (outcome != null) {
                        repository.addDispatchLog(
                            userId,
                            DispatchLog(
                                userId = userId,
                                productId = queuedProduct.id,
                                productTitle = queuedProduct.title,
                                affiliateUrl = queuedProduct.affiliateUrl.ifBlank { queuedProduct.productUrl },
                                channel = outcome.channel.name,
                                recipient = outcome.recipientLabel,
                                messagePreview = outcome.message.take(1900),
                                status = outcome.status.name,
                                errorMessage = outcome.errorDetail.take(450)
                            )
                        )
                        if (outcome.status != DispatchStatus.FAILED) {
                            released = true
                            intentLaunchedThisCycle = true
                            autoDispatched++
                            dealsHit++
                            dispatchedThisCycleSlots.add(slot)
                            val sentAt = System.currentTimeMillis()
                            lastDispatchBySlot[slot] = sentAt
                            secretsStore.setLastAutoDispatchTimestamp(userId, sentAt, slot)
                        } else {
                            whatsAppDispatcher.showDealAlertNotification(
                                context = appContext,
                                product = queuedProduct,
                                bodyText = bodySummary,
                                shareMessage = promoText,
                                shareRecipient = targetRecipient,
                                autoShareViaIntent = true
                            )
                            intentReadyCount++
                        }
                    } else {
                        whatsAppDispatcher.showDealAlertNotification(
                            context = appContext,
                            product = queuedProduct,
                            bodyText = bodySummary,
                            shareMessage = promoText,
                            shareRecipient = targetRecipient,
                            autoShareViaIntent = true
                        )
                        intentReadyCount++
                    }
                } else {
                    val outcome = whatsAppDispatcher.dispatchAutomatic(
                        product = queuedProduct,
                        config = config,
                        whatsappAccessToken = currentSecrets.whatsappAccessToken,
                        webhookProvider = WebhookProvider.fromRaw(currentSecrets.webhookProvider),
                        webhookInstanceId = currentSecrets.webhookInstanceId,
                        webhookAuthToken = currentSecrets.webhookAuthToken,
                        customMessage = promoText,
                        recipientOverride = targetRecipient
                    )
                    repository.addDispatchLog(
                        userId,
                        DispatchLog(
                            userId = userId,
                            productId = queuedProduct.id,
                            productTitle = queuedProduct.title,
                            affiliateUrl = queuedProduct.affiliateUrl.ifBlank { queuedProduct.productUrl },
                            channel = outcome.channel.name,
                            recipient = outcome.recipientLabel,
                            messagePreview = outcome.message.take(1900),
                            status = outcome.status.name,
                            errorMessage = outcome.errorDetail.take(450)
                        )
                    )
                    if (outcome.status == DispatchStatus.SENT) {
                        released = true
                        autoDispatched++
                        dealsHit++
                        dispatchedThisCycleSlots.add(slot)
                        val sentAt = System.currentTimeMillis()
                        lastDispatchBySlot[slot] = sentAt
                        secretsStore.setLastAutoDispatchTimestamp(userId, sentAt, slot)
                    }
                }

                if (released) {
                    slotQueue.removeAt(0)
                    repository.recordCheckResult(
                        userId = userId,
                        productId = queuedProduct.id,
                        title = queuedProduct.title,
                        imageUrl = queuedProduct.imageUrl,
                        currentPrice = queuedProduct.currentPrice,
                        originalPrice = queuedProduct.originalPrice,
                        discountPercent = queuedProduct.discountPercent,
                        status = ProductStatus.TARGET_HIT,
                        generatedCopy = promoText,
                        markSentNow = true
                    )
                }
            }
        }

        return ScanExecutionResult(
            checkedCount = monitoredProducts.size,
            dealsHit = dealsHit,
            autoDispatched = autoDispatched,
            deferredByAntiBan = deferredByAntiBan,
            remainingAntiBanMinutes = minRemainingAntiBanMinutes,
            intentReadyCount = intentReadyCount,
            discoveredCount = discoveredCount,
            reservedCountSlot1 = reserveQueuesBySlot[1]?.size ?: 0,
            reservedCountSlot2 = reserveQueuesBySlot[2]?.size ?: 0,
            aiCuratedCount = aiCuratedCount,
            reserveNote = reserveNote
        )
    }

    suspend fun replenishReservesOnly(
        repository: AffiliateBotRepository,
        secretsStore: LocalSecretsStore,
        shopeeService: ShopeeAffiliateService,
        whatsAppDispatcher: WhatsAppDispatcher,
        geminiAssistant: GeminiPromoAssistant?,
        userId: String,
        preloadedConfig: BotConfig? = null,
        preloadedProducts: List<TrackedProduct>? = null
    ): ScanExecutionResult {
        val config = preloadedConfig
            ?: repository.getBotConfigOnce(userId)
            ?: BotConfig(userId = userId)
        val currentSecrets = secretsStore.load(userId)
        val discoverySettings = secretsStore.loadDiscoverySettings(userId)
        val allProducts = preloadedProducts ?: repository.getProductsOnce(userId)

        val slot1Enabled = config.hasAccount1Configured(currentSecrets.shopeeAppSecret)
        val slot2Enabled = config.hasAccount2Configured(currentSecrets.shopeeAppSecret2)
        val activeSlots = buildList {
            if (slot1Enabled || !slot2Enabled) add(1)
            if (slot2Enabled) add(2)
        }

        val reservedProducts = allProducts.filter { it.productStatus == ProductStatus.RESERVED }
        val reserveQueuesBySlot = mutableMapOf(
            1 to reservedProducts
                .filter { it.effectiveAccountSlot == 1 }
                .sortedBy { it.createdAt?.toDate()?.time ?: Long.MAX_VALUE }
                .toMutableList(),
            2 to reservedProducts
                .filter { it.effectiveAccountSlot == 2 }
                .sortedBy { it.createdAt?.toDate()?.time ?: Long.MAX_VALUE }
                .toMutableList()
        )

        val repSummary = replenishReservesInternal(
            repository = repository,
            shopeeService = shopeeService,
            whatsAppDispatcher = whatsAppDispatcher,
            geminiAssistant = geminiAssistant,
            config = config,
            secrets = currentSecrets,
            discoverySettings = discoverySettings,
            allProducts = allProducts,
            reserveQueuesBySlot = reserveQueuesBySlot,
            activeSlots = activeSlots,
            extraSlotForImmediateRelease = emptyMap(),
            userId = userId
        )

        return ScanExecutionResult(
            checkedCount = 0,
            dealsHit = 0,
            autoDispatched = 0,
            discoveredCount = repSummary.addedCount,
            reservedCountSlot1 = reserveQueuesBySlot[1]?.size ?: 0,
            reservedCountSlot2 = reserveQueuesBySlot[2]?.size ?: 0,
            aiCuratedCount = repSummary.aiCuratedCount,
            reserveNote = repSummary.note
        )
    }

    private data class ReplenishSummary(
        val addedCount: Int,
        val aiCuratedCount: Int,
        val note: String
    )

    private suspend fun replenishReservesInternal(
        repository: AffiliateBotRepository,
        shopeeService: ShopeeAffiliateService,
        whatsAppDispatcher: WhatsAppDispatcher,
        geminiAssistant: GeminiPromoAssistant?,
        config: BotConfig,
        secrets: com.example.data.model.SecretCredentials,
        discoverySettings: ShopeeDiscoverySettings,
        allProducts: List<TrackedProduct>,
        reserveQueuesBySlot: MutableMap<Int, MutableList<TrackedProduct>>,
        activeSlots: List<Int>,
        extraSlotForImmediateRelease: Map<Int, Boolean>,
        userId: String
    ): ReplenishSummary {
        val pair1 = Pair(config.shopeeAppId.trim(), secrets.shopeeAppSecret.trim())
            .takeIf { it.first.isNotBlank() && it.second.isNotBlank() }
        val pair2 = Pair(config.shopeeAppId2.trim(), secrets.shopeeAppSecret2.trim())
            .takeIf { it.first.isNotBlank() && it.second.isNotBlank() }
        val allApiPairs = listOfNotNull(pair1, pair2)
        if (allApiPairs.isEmpty()) {
            return ReplenishSummary(
                addedCount = 0,
                aiCuratedCount = 0,
                note = "Configure ao menos um App ID e Chave Secreta da API Shopee (em Configurar → Opções avançadas) para abastecer a reserva automática."
            )
        }

        val existingItemIds = allProducts
            .mapNotNull { shopeeService.extractItemIdFromUrl(it.productUrl) }
            .toMutableSet()
        val existingUrls = allProducts
            .map { it.productUrl.substringBefore("?").lowercase() }
            .toMutableSet()

        var addedCount = 0
        var aiCuratedCount = 0
        val notes = mutableListOf<String>()

        for (slot in activeSlots) {
            val queue = reserveQueuesBySlot.getOrPut(slot) { mutableListOf() }
            val extra = if (extraSlotForImmediateRelease[slot] == true) 1 else 0
            val targetSize = BotConfig.MIN_RESERVE_PER_ACCOUNT + extra
            val missingCount = (targetSize - queue.size).coerceAtLeast(0)
            if (missingCount == 0) continue

            val slotAffiliateId = if (slot == 2) config.affiliateId2 else config.affiliateId
            val slotAppId = if (slot == 2) config.shopeeAppId2 else config.shopeeAppId
            val slotSecret = if (slot == 2) secrets.shopeeAppSecret2 else secrets.shopeeAppSecret
            val slotKeyword = if (slot == 2) {
                discoverySettings.keyword2.trim().ifBlank { discoverySettings.keyword.trim() }
            } else {
                discoverySettings.keyword.trim()
            }
            val otherNiche = if (slot == 2) {
                discoverySettings.keyword.trim()
            } else {
                discoverySettings.keyword2.trim()
            }
            val slotRecipient = config.recipientForSlot(slot)
            val candidateRequestCount = maxOf(missingCount + 6, 16)
            val startPage = if (slot == 2 && slotKeyword.equals(discoverySettings.keyword.trim(), ignoreCase = true)) {
                2
            } else {
                1
            }

            val strictResult = shopeeService.discoverTopOffersForAccount(
                accountSlot = slot,
                affiliateId = slotAffiliateId,
                subId = config.subId,
                shopeeAppId = slotAppId,
                shopeeAppSecret = slotSecret,
                fallbackApiPairs = allApiPairs,
                keyword = slotKeyword,
                sortMode = discoverySettings.sortMode,
                minDiscountPercent = config.minDiscountPercent,
                filterByMinDiscount = config.minDiscountPercent > 0L,
                excludeItemIds = existingItemIds,
                excludeUrls = existingUrls,
                desiredCount = candidateRequestCount,
                startPage = startPage
            )

            val candidateOffers = mutableListOf<DiscoveredShopeeOffer>()
            candidateOffers.addAll(strictResult.offers)

            if (candidateOffers.size < missingCount) {
                val relaxedExcludeIds = existingItemIds + candidateOffers.mapNotNull { it.itemId.takeIf { id -> id > 0L } }
                val relaxedExcludeUrls = existingUrls + candidateOffers.map { it.productUrl.substringBefore("?").lowercase() }
                val relaxedResult = shopeeService.discoverTopOffersForAccount(
                    accountSlot = slot,
                    affiliateId = slotAffiliateId,
                    subId = config.subId,
                    shopeeAppId = slotAppId,
                    shopeeAppSecret = slotSecret,
                    fallbackApiPairs = allApiPairs,
                    keyword = slotKeyword,
                    sortMode = discoverySettings.sortMode,
                    minDiscountPercent = config.minDiscountPercent,
                    filterByMinDiscount = false,
                    excludeItemIds = relaxedExcludeIds,
                    excludeUrls = relaxedExcludeUrls,
                    desiredCount = (candidateRequestCount - candidateOffers.size).coerceAtLeast(missingCount),
                    startPage = startPage
                )
                candidateOffers.addAll(relaxedResult.offers)
                if (!strictResult.success && !relaxedResult.success && candidateOffers.isEmpty()) {
                    notes.add(relaxedResult.message)
                    continue
                }
            }

            if (candidateOffers.isEmpty()) {
                notes.add("Conta $slot: sem novas ofertas inéditas retornadas no momento.")
                continue
            }

            // Use Gemini AI to differentiate Conta 1 vs Conta 2 and craft unique group-tailored copies
            val aiSelections: Map<Long, String> = if (geminiAssistant != null) {
                try {
                    geminiAssistant.curateDistinctBatchForAccount(
                        offers = candidateOffers,
                        accountSlot = slot,
                        targetCount = missingCount,
                        targetGroupLabel = slotRecipient,
                        preferredNiche = slotKeyword,
                        otherAccountNiche = otherNiche
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Gemini batch curation fallback for slot $slot: ${e.javaClass.simpleName}")
                    emptyMap()
                }
            } else {
                emptyMap()
            }

            val prioritizedOffers = buildList {
                val aiPickedIds = aiSelections.keys
                addAll(candidateOffers.filter { aiPickedIds.contains(it.itemId) })
                addAll(candidateOffers.filterNot { aiPickedIds.contains(it.itemId) })
            }.take(missingCount)

            for (offer in prioritizedOffers) {
                val normUrl = offer.productUrl.substringBefore("?").lowercase()
                if ((offer.itemId > 0L && existingItemIds.contains(offer.itemId)) || existingUrls.contains(normUrl)) {
                    continue
                }
                val draft = TrackedProduct(
                    userId = userId,
                    title = offer.title,
                    productUrl = offer.productUrl,
                    affiliateUrl = offer.affiliateUrl,
                    imageUrl = offer.imageUrl,
                    category = slotKeyword.ifBlank { "Reserva Conta $slot" }.take(60),
                    currentPrice = offer.currentPrice,
                    originalPrice = offer.originalPrice,
                    targetPrice = offer.currentPrice,
                    discountPercent = offer.discountPercent,
                    commissionPercent = offer.commissionPercent,
                    status = ProductStatus.RESERVED.name,
                    autoSend = true,
                    accountSlot = slot,
                    targetRecipient = slotRecipient
                )
                val aiCopy = aiSelections[offer.itemId]
                val finalCopy = if (!aiCopy.isNullOrBlank()) {
                    aiCuratedCount++
                    aiCopy
                } else {
                    whatsAppDispatcher.formatPromoMessage(draft, config.messageTemplate)
                }
                val savedDraft = draft.copy(generatedCopy = finalCopy)
                val addedId = repository.addProduct(userId, savedDraft).getOrNull() ?: continue
                queue.add(savedDraft.copy(id = addedId))
                addedCount++
                if (offer.itemId > 0L) existingItemIds.add(offer.itemId)
                existingUrls.add(normUrl)
            }
        }

        return ReplenishSummary(
            addedCount = addedCount,
            aiCuratedCount = aiCuratedCount,
            note = notes.joinToString(" • ")
        )
    }
}

object BotWorkScheduler {

    private const val TAG = "BotWorkScheduler"
    const val WORK_NAME = "achadinhos_vip_bg_monitor"
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var lastSyncedEnabled: Boolean? = null

    @Volatile
    private var lastSyncedIntervalMinutes: Long? = null

    fun syncScheduleAsync(
        context: Context,
        enabled: Boolean,
        intervalMinutes: Long = BotConfig.DEFAULT_NEW_CHIP_MINUTES
    ) {
        val appContext = context.applicationContext
        ioScope.launch {
            syncSchedule(appContext, enabled, intervalMinutes)
        }
    }

    @Synchronized
    fun syncSchedule(
        context: Context,
        enabled: Boolean,
        intervalMinutes: Long = BotConfig.DEFAULT_NEW_CHIP_MINUTES
    ) {
        val effectiveMinutes = BotConfig.sanitizeCheckIntervalMinutes(intervalMinutes).coerceIn(15L, 1440L)
        if (lastSyncedEnabled == enabled && (!enabled || lastSyncedIntervalMinutes == effectiveMinutes)) return
        val workManager = WorkManager.getInstance(context.applicationContext)
        if (!enabled) {
            workManager.cancelUniqueWork(WORK_NAME)
            lastSyncedEnabled = false
            lastSyncedIntervalMinutes = null
            Log.d(TAG, "Background bot schedule cancelled.")
            return
        }

        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        val request = PeriodicWorkRequestBuilder<PromoMonitorWorker>(
            effectiveMinutes,
            TimeUnit.MINUTES
        )
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 5L, TimeUnit.MINUTES)
            .addTag(WORK_NAME)
            .build()

        workManager.enqueueUniquePeriodicWork(
            WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            request
        )
        lastSyncedEnabled = true
        lastSyncedIntervalMinutes = effectiveMinutes
        Log.d(TAG, "Background bot scheduled every $effectiveMinutes min.")
    }
}
