package com.example.data.model

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties

enum class WhatsappChannelMode(val displayName: String) {
    INTENT("WhatsApp no Celular (1 toque)"),
    WEBHOOK("Webhook Automático / Conexão WhatsApp"),
    CLOUD_API("Meta Cloud API Oficial (Automático)");

    companion object {
        fun fromRaw(raw: String?): WhatsappChannelMode =
            entries.firstOrNull { it.name == raw } ?: INTENT
    }
}

enum class WebhookProvider(val displayName: String, val shortTitle: String, val subtitle: String) {
    GREEN_API(
        displayName = "Green-API Grátis (QR Code - Recomendado)",
        shortTitle = "Green-API (QR Code)",
        subtitle = "Conecte seu próprio WhatsApp por QR Code grátis, sem servidor e sem fila. Envia para contatos e Grupos VIP."
    ),
    EVOLUTION_API(
        displayName = "Evolution API (Grupos VIP)",
        shortTitle = "Evolution API",
        subtitle = "Conecte via QR Code no seu servidor para disparar automático em Grupos e contatos."
    ),
    Z_API(
        displayName = "Z-API (Grupos VIP)",
        shortTitle = "Z-API",
        subtitle = "Envie ofertas automaticamente para Grupos VIP e números pela Z-API."
    ),
    CALLMEBOT(
        displayName = "CallMeBot (Bot Gratuito)",
        shortTitle = "CallMeBot",
        subtitle = "Envia mensagens para o seu próprio número usando uma chave de ativação (sujeito a lotação do bot)."
    ),
    GENERIC(
        displayName = "n8n / Make / Webhook Genérico",
        shortTitle = "n8n / Webhook",
        subtitle = "Envia o JSON completo da oferta para seu fluxo de automação."
    );

    companion object {
        fun fromRaw(raw: String?): WebhookProvider =
            entries.firstOrNull { it.name == raw } ?: GREEN_API
    }
}

enum class ProductStatus(val label: String) {
    ACTIVE("Monitorando"),
    TARGET_HIT("Meta Atingida"),
    RESERVED("Na Reserva"),
    PAUSED("Pausado");

    companion object {
        fun fromRaw(raw: String?): ProductStatus =
            entries.firstOrNull { it.name == raw } ?: ACTIVE
    }
}

enum class DispatchChannel(val label: String) {
    WHATSAPP_INTENT("WhatsApp App"),
    WHATSAPP_CLOUD_API("Cloud API"),
    WEBHOOK("Webhook");

    companion object {
        fun fromRaw(raw: String?): DispatchChannel =
            entries.firstOrNull { it.name == raw } ?: WHATSAPP_INTENT
    }
}

enum class DispatchStatus(val label: String) {
    SENT("Enviado"),
    FAILED("Falhou"),
    OPENED_WHATSAPP("Aberto no WhatsApp");

    companion object {
        fun fromRaw(raw: String?): DispatchStatus =
            entries.firstOrNull { it.name == raw } ?: SENT
    }
}

@Keep
enum class AntiBanProfile(
    val minMinutes: Long,
    val maxMinutes: Long,
    val defaultMinutes: Long,
    val title: String
) {
    AGED_CHIP(
        minMinutes = 17L,
        maxMinutes = 24L,
        defaultMinutes = 20L,
        title = "Chip Antigo (+1 mês) • 17 a 24 min"
    ),
    NEW_CHIP(
        minMinutes = 40L,
        maxMinutes = 45L,
        defaultMinutes = 42L,
        title = "Chip Novo (<1 mês) • 40 a 45 min"
    )
}

@Keep
@IgnoreExtraProperties
data class BotConfig(
    @DocumentId val id: String = "settings",
    val userId: String = "",
    val affiliateId: String = "",
    val affiliateId2: String = "",
    val subId: String = "afiliabot_wpp",
    val shopeeAppId: String = "",
    val shopeeAppId2: String = "",
    val whatsappChannel: String = WhatsappChannelMode.INTENT.name,
    val whatsappRecipient: String = "",
    val whatsappRecipient2: String = "",
    val whatsappRecipient3: String = "",
    val whatsappPhoneNumberId: String = "",
    val webhookUrl: String = "",
    val minDiscountPercent: Long = 15L,
    val checkIntervalMinutes: Long = DEFAULT_NEW_CHIP_MINUTES,
    val botEnabled: Boolean = true,
    val messageTemplate: String = DEFAULT_TEMPLATE,
    val createdAt: Timestamp? = null,
    val updatedAt: Timestamp? = null
) {
    val channelMode: WhatsappChannelMode
        get() = WhatsappChannelMode.fromRaw(whatsappChannel)

    val effectiveIntervalMinutes: Long
        get() = sanitizeCheckIntervalMinutes(checkIntervalMinutes)

    val antiBanProfile: AntiBanProfile
        get() = resolveAntiBanProfile(effectiveIntervalMinutes)

    fun hasAccount1Configured(shopeeSecret1: String): Boolean =
        affiliateId.isNotBlank() || (shopeeAppId.isNotBlank() && shopeeSecret1.isNotBlank())

    fun hasAccount2Configured(shopeeSecret2: String): Boolean =
        affiliateId2.isNotBlank() || (shopeeAppId2.isNotBlank() && shopeeSecret2.isNotBlank())

    fun recipientForSlot(accountSlot: Int): String = when (accountSlot) {
        2 -> whatsappRecipient2.trim().ifBlank { whatsappRecipient.trim() }
        3 -> whatsappRecipient3.trim().ifBlank { whatsappRecipient.trim() }
        else -> whatsappRecipient.trim()
    }

    companion object {
        const val MIN_AGED_CHIP_MINUTES = 17L
        const val MAX_AGED_CHIP_MINUTES = 24L
        const val DEFAULT_AGED_CHIP_MINUTES = 20L
        const val MIN_NEW_CHIP_MINUTES = 40L
        const val MAX_NEW_CHIP_MINUTES = 45L
        const val DEFAULT_NEW_CHIP_MINUTES = 42L
        const val MIN_RESERVE_PER_ACCOUNT = 10

        fun sanitizeCheckIntervalMinutes(rawMinutes: Long): Long = when {
            rawMinutes in MIN_AGED_CHIP_MINUTES..MAX_AGED_CHIP_MINUTES -> rawMinutes
            rawMinutes in MIN_NEW_CHIP_MINUTES..MAX_NEW_CHIP_MINUTES -> rawMinutes
            rawMinutes < MIN_AGED_CHIP_MINUTES -> MIN_AGED_CHIP_MINUTES
            rawMinutes <= 32L -> MAX_AGED_CHIP_MINUTES
            rawMinutes < MIN_NEW_CHIP_MINUTES -> MIN_NEW_CHIP_MINUTES
            else -> MAX_NEW_CHIP_MINUTES
        }

        fun resolveAntiBanProfile(intervalMinutes: Long): AntiBanProfile {
            val safe = sanitizeCheckIntervalMinutes(intervalMinutes)
            return if (safe in MIN_AGED_CHIP_MINUTES..MAX_AGED_CHIP_MINUTES) {
                AntiBanProfile.AGED_CHIP
            } else {
                AntiBanProfile.NEW_CHIP
            }
        }

        fun getRandomizedIntervalMillis(intervalMinutes: Long): Long {
            val safeBase = sanitizeCheckIntervalMinutes(intervalMinutes)
            val profile = resolveAntiBanProfile(safeBase)
            val (minMin, maxMin) = if (profile == AntiBanProfile.AGED_CHIP) {
                MIN_AGED_CHIP_MINUTES to MAX_AGED_CHIP_MINUTES
            } else {
                MIN_NEW_CHIP_MINUTES to MAX_NEW_CHIP_MINUTES
            }
            // Pick a completely random minute value within the profile's allowed range plus random seconds jitter (-45s to +90s)
            val randomMinute = (minMin..maxMin).random()
            val jitterSeconds = (-45L..90L).random()
            val totalMillis = (randomMinute * 60_000L) + (jitterSeconds * 1000L)
            return totalMillis.coerceAtLeast(10_000L)
        }

        const val DEFAULT_TEMPLATE =
            "🔥 *OFERTA RELÂMPAGO SHOPEE!* 🔥\n\n" +
                "🛍️ *{TITLE}*\n" +
                "💸 De R$ {ORIGINAL_PRICE} por apenas *R$ {PRICE}* ({DISCOUNT}% de desconto)\n\n" +
                "⚡ Aproveite antes que acabe:\n" +
                "👉 {LINK}"
    }
}

@Keep
@IgnoreExtraProperties
data class TrackedProduct(
    @DocumentId val id: String = "",
    val userId: String = "",
    val title: String = "",
    val productUrl: String = "",
    val affiliateUrl: String = "",
    val imageUrl: String = "",
    val category: String = "Geral",
    val currentPrice: Double = 0.0,
    val originalPrice: Double = 0.0,
    val targetPrice: Double = 0.0,
    val discountPercent: Long = 0L,
    val commissionPercent: Double = 8.0,
    val status: String = ProductStatus.ACTIVE.name,
    val autoSend: Boolean = true,
    val generatedCopy: String = "",
    val accountSlot: Int = 1,
    val targetRecipient: String = "",
    val clicksCount: Long = 0L,
    val purchasesCount: Long = 0L,
    val earnedProfit: Double = 0.0,
    val lastCheckedAt: Timestamp? = null,
    val lastSentAt: Timestamp? = null,
    val createdAt: Timestamp? = null,
    val updatedAt: Timestamp? = null
) {
    val productStatus: ProductStatus
        get() = ProductStatus.fromRaw(status)

    val effectiveAccountSlot: Int
        get() = if (accountSlot == 2) 2 else 1

    fun resolvedRecipient(config: BotConfig): String =
        targetRecipient.trim().ifBlank { config.recipientForSlot(effectiveAccountSlot) }

    val estimatedProfit: Double
        get() = if (earnedProfit > 0.0) {
            earnedProfit
        } else {
            purchasesCount * currentPrice * (commissionPercent / 100.0)
        }

    val conversionRatePercent: Double
        get() = if (clicksCount > 0L) {
            (purchasesCount.toDouble() / clicksCount.toDouble()) * 100.0
        } else {
            0.0
        }
}

@Keep
@IgnoreExtraProperties
data class DispatchLog(
    @DocumentId val id: String = "",
    val userId: String = "",
    val productId: String = "",
    val productTitle: String = "",
    val affiliateUrl: String = "",
    val channel: String = DispatchChannel.WHATSAPP_INTENT.name,
    val recipient: String = "",
    val messagePreview: String = "",
    val status: String = DispatchStatus.SENT.name,
    val errorMessage: String = "",
    val createdAt: Timestamp? = null
) {
    val dispatchChannel: DispatchChannel
        get() = DispatchChannel.fromRaw(channel)

    val dispatchStatus: DispatchStatus
        get() = DispatchStatus.fromRaw(status)
}

data class SecretCredentials(
    val shopeeAppSecret: String = "",
    val shopeeAppSecret2: String = "",
    val whatsappAccessToken: String = "",
    val webhookProvider: String = WebhookProvider.GREEN_API.name,
    val webhookInstanceId: String = "",
    val webhookAuthToken: String = ""
)

data class ChatMessage(
    val id: String,
    val isUser: Boolean,
    val text: String,
    val timestampMs: Long = System.currentTimeMillis(),
    val isStreaming: Boolean = false,
    val isError: Boolean = false
)

enum class ShopeeDiscoverySort(val sortTypeCode: Int, val label: String) {
    TOP_SALES(2, "Mais Vendidos"),
    HIGHEST_COMMISSION(5, "Maior Comissão");

    companion object {
        fun fromRaw(raw: String?): ShopeeDiscoverySort =
            entries.firstOrNull { it.name == raw } ?: TOP_SALES
    }
}

data class ShopeeDiscoverySettings(
    val enabled: Boolean = false,
    val keyword: String = "",
    val keyword2: String = "",
    val sortMode: ShopeeDiscoverySort = ShopeeDiscoverySort.TOP_SALES
)

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}
