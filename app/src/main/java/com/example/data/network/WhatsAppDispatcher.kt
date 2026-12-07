package com.example.data.network

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.os.Build
import android.util.Log
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import com.example.MainActivity
import com.example.R
import com.example.data.model.BotConfig
import com.example.data.model.DispatchChannel
import com.example.data.model.DispatchStatus
import com.example.data.model.TrackedProduct
import com.example.data.model.WebhookProvider
import com.example.data.model.WhatsappChannelMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.NumberFormat
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

data class DispatchOutcome(
    val channel: DispatchChannel,
    val status: DispatchStatus,
    val message: String,
    val recipientLabel: String,
    val errorDetail: String = ""
)

sealed interface IntentTarget {
    data class PhoneContact(val normalizedDigits: String) : IntentTarget
    data class SpecificGroup(val label: String, val isInviteLink: Boolean) : IntentTarget
    data object Picker : IntentTarget
}

data class CapturedIntentOffer(
    val productId: String,
    val productTitle: String,
    val affiliateUrl: String,
    val message: String,
    val recipient: String,
    val imageUrl: String = "",
    val isAutomaticCapture: Boolean = true
)

object WhatsAppShareTriggerBus {
    private val _pendingOffer = MutableStateFlow<CapturedIntentOffer?>(null)
    val pendingOffer: StateFlow<CapturedIntentOffer?> = _pendingOffer.asStateFlow()

    fun publish(offer: CapturedIntentOffer) {
        _pendingOffer.value = offer
    }

    fun consume(offer: CapturedIntentOffer) {
        if (_pendingOffer.value == offer) {
            _pendingOffer.value = null
        }
    }
}

class WhatsAppDispatcher(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .addNetworkInterceptor { chain ->
            val request = chain.request()
            val url = request.url
            if (!url.scheme.equals("https", ignoreCase = true) ||
                !UrlSecurityValidator.isSafeResolvedAddress(url.host)
            ) {
                throw IOException("Conexão bloqueada por segurança: apenas URLs públicas HTTPS são permitidas.")
            }
            chain.proceed(request)
        }
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()
) {
    companion object {
        private const val TAG = "WhatsAppDispatcher"
        private const val CHANNEL_ID = "afiliabot_deals"
        private const val PREFS_INTERNAL_INTENT_AUTH = "afiliabot_internal_intent_auth"
        private const val KEY_INTERNAL_SECRET = "intent_hmac_secret_v1"
        private const val MAX_SHARE_IMAGE_BYTES = 10L * 1024L * 1024L
        const val EXTRA_AUTO_SHARE_OFFER = "extra_auto_share_offer"
        const val EXTRA_SHARE_PRODUCT_ID = "extra_share_product_id"
        const val EXTRA_SHARE_PRODUCT_TITLE = "extra_share_product_title"
        const val EXTRA_SHARE_AFFILIATE_URL = "extra_share_affiliate_url"
        const val EXTRA_SHARE_MESSAGE = "extra_share_message"
        const val EXTRA_SHARE_RECIPIENT = "extra_share_recipient"
        const val EXTRA_SHARE_IMAGE_URL = "extra_share_image_url"
        const val EXTRA_INTERNAL_SHARE_TOKEN = "extra_internal_share_token"

        private fun getOrCreateInternalSecret(context: Context): ByteArray {
            val prefs = context.applicationContext.getSharedPreferences(
                PREFS_INTERNAL_INTENT_AUTH,
                Context.MODE_PRIVATE
            )
            val existingHex = prefs.getString(KEY_INTERNAL_SECRET, null)
            val decoded = existingHex?.let { decodeHex(it) }
            if (decoded != null && decoded.size >= 32) {
                return decoded
            }
            val generated = ByteArray(32).apply { SecureRandom().nextBytes(this) }
            prefs.edit().putString(KEY_INTERNAL_SECRET, encodeHex(generated)).apply()
            return generated
        }

        private fun encodeHex(bytes: ByteArray): String {
            val hexChars = CharArray(bytes.size * 2)
            val digits = "0123456789abcdef"
            for (i in bytes.indices) {
                val v = bytes[i].toInt() and 0xFF
                hexChars[i * 2] = digits[v ushr 4]
                hexChars[i * 2 + 1] = digits[v and 0x0F]
            }
            return String(hexChars)
        }

        private fun decodeHex(hex: String): ByteArray? {
            if (hex.length % 2 != 0 || hex.isEmpty()) return null
            val out = ByteArray(hex.length / 2)
            for (i in out.indices) {
                val hi = hex[i * 2].digitToIntOrNull(16) ?: return null
                val lo = hex[i * 2 + 1].digitToIntOrNull(16) ?: return null
                out[i] = ((hi shl 4) or lo).toByte()
            }
            return out
        }

        internal fun computeShareHmac(
            secretBytes: ByteArray,
            productId: String,
            affiliateUrl: String
        ): String {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(secretBytes, "HmacSHA256"))
            val payload = "${productId.trim()}|${affiliateUrl.trim()}".toByteArray(Charsets.UTF_8)
            return encodeHex(mac.doFinal(payload))
        }

        internal fun verifyShareHmac(
            secretBytes: ByteArray,
            productId: String,
            affiliateUrl: String,
            providedToken: String?
        ): Boolean {
            if (secretBytes.size < 16 || providedToken.isNullOrBlank()) return false
            val expectedBytes = decodeHex(computeShareHmac(secretBytes, productId, affiliateUrl)) ?: return false
            val providedBytes = decodeHex(providedToken.trim()) ?: return false
            if (expectedBytes.size != providedBytes.size) return false
            return MessageDigest.isEqual(expectedBytes, providedBytes)
        }

        fun generateInternalShareToken(
            context: Context,
            productId: String,
            affiliateUrl: String
        ): String {
            val secret = getOrCreateInternalSecret(context)
            return computeShareHmac(secret, productId, affiliateUrl)
        }

        fun verifyInternalShareToken(
            context: Context,
            productId: String,
            affiliateUrl: String,
            providedToken: String?
        ): Boolean {
            val secret = getOrCreateInternalSecret(context)
            return verifyShareHmac(secret, productId, affiliateUrl, providedToken)
        }

        fun classifyIntentRecipient(rawRecipient: String): IntentTarget {
            val trimmed = rawRecipient.trim()
            if (trimmed.isBlank()) return IntentTarget.Picker
            val lower = trimmed.lowercase(Locale.ROOT)
            if (lower.startsWith("http://") ||
                lower.startsWith("https://") ||
                lower.contains("chat.whatsapp.com")
            ) {
                return IntentTarget.SpecificGroup(label = trimmed, isInviteLink = true)
            }
            if (trimmed.contains("@") || lower.contains("-group")) {
                return IntentTarget.SpecificGroup(label = trimmed, isInviteLink = false)
            }
            val phoneAllowedChars = trimmed.all {
                it.isDigit() || it == '+' || it == '-' || it == ' ' || it == '(' || it == ')' || it == '.'
            }
            if (phoneAllowedChars) {
                val digits = trimmed.filter { it.isDigit() }
                if (digits.length in 10..15) {
                    val normalized = if (digits.length in 10..11 && !digits.startsWith("55")) {
                        "55$digits"
                    } else {
                        digits
                    }
                    return IntentTarget.PhoneContact(normalized)
                }
            }
            return IntentTarget.SpecificGroup(label = trimmed, isInviteLink = false)
        }
    }

    suspend fun testWebhookConnection(
        webhookUrl: String,
        recipient: String,
        provider: WebhookProvider,
        instanceId: String,
        authToken: String
    ): Pair<Boolean, String> {
        val sampleProduct = TrackedProduct(
            id = "test_connection",
            title = "Teste Achadinhos VIP",
            currentPrice = 49.90,
            originalPrice = 99.90,
            discountPercent = 50L,
            affiliateUrl = "https://shopee.com.br"
        )
        val testMessage = "✅ *Achadinhos VIP*: Conexão automática com seu WhatsApp funcionando perfeitamente!"
        val outcome = sendViaWebhook(
            webhookUrl = webhookUrl,
            recipient = recipient,
            product = sampleProduct,
            message = testMessage,
            provider = provider,
            instanceId = instanceId,
            authToken = authToken
        )
        return if (outcome.status == DispatchStatus.SENT) {
            true to "Mensagem real enviada com sucesso via ${provider.shortTitle}!"
        } else {
            false to outcome.errorDetail.ifBlank { "Não foi possível enviar pelo ${provider.shortTitle}." }
        }
    }

    suspend fun checkGreenApiStatus(
        webhookUrl: String,
        instanceId: String,
        authToken: String
    ): GreenApiStatusResult = GreenApiTools.checkInstanceState(
        client = client,
        rawUrl = webhookUrl,
        instanceId = instanceId,
        apiToken = authToken
    )

    suspend fun fetchGreenApiQrCode(
        webhookUrl: String,
        instanceId: String,
        authToken: String
    ): GreenApiQrResult = GreenApiTools.fetchQrCode(
        client = client,
        rawUrl = webhookUrl,
        instanceId = instanceId,
        apiToken = authToken
    )

    suspend fun requestGreenApiAuthCode(
        webhookUrl: String,
        instanceId: String,
        authToken: String,
        phoneNumber: String
    ): GreenApiAuthCodeResult = GreenApiTools.requestAuthorizationCode(
        client = client,
        rawUrl = webhookUrl,
        instanceId = instanceId,
        apiToken = authToken,
        phoneNumber = phoneNumber
    )

    suspend fun fetchGreenApiChats(
        webhookUrl: String,
        instanceId: String,
        authToken: String
    ): GreenApiChatsResult = GreenApiTools.fetchChatsAndGroups(
        client = client,
        rawUrl = webhookUrl,
        instanceId = instanceId,
        apiToken = authToken
    )

    fun formatPromoMessage(product: TrackedProduct, template: String): String {
        val brl = NumberFormat.getNumberInstance(Locale.forLanguageTag("pt-BR")).apply {
            minimumFractionDigits = 2
            maximumFractionDigits = 2
        }
        val headers = listOf(
            "🔥 *ACHADINHO IMPERDÍVEL NA SHOPEE!* 🚨\n\n",
            "⚡ *PROMOÇÃO RELÂMPAGO DO DIA!* 🏃💨\n\n",
            "😱 *BAIXOU MUITO! CORRE PRA APROVEITAR!* 📉✨\n\n",
            "🌟 *OFERTA EXCLUSIVA SELECIONADA PARA VOCÊ!* 🛒🎁\n\n"
        )
        val randomHeader = headers.random()

        val effectiveTemplate = template.ifBlank { BotConfig.DEFAULT_TEMPLATE }
        val cleanTemplate = effectiveTemplate
            .replace("🔥 *OFERTA RELÂMPAGO SHOPEE!* 🔥", "").trim()
            .replace("🔥 *OFERTA IMPERDÍVEL!* 🔥", "").trim()

        val bodyTemplate = if (cleanTemplate.isNotBlank()) cleanTemplate else "🛍️ *{TITLE}*\n💸 De R$ {ORIGINAL_PRICE} por apenas *R$ {PRICE}* ({DISCOUNT}% de desconto)\n\n⚡ Aproveite antes que acabe:\n👉 {LINK}"

        val origPrice = if (product.originalPrice > product.currentPrice) {
            product.originalPrice
        } else {
            product.currentPrice
        }
        val formattedBody = bodyTemplate
            .replace("{TITLE}", product.title.ifBlank { "Oferta Shopee" })
            .replace("{PRICE}", brl.format(product.currentPrice))
            .replace("{ORIGINAL_PRICE}", brl.format(origPrice))
            .replace("{DISCOUNT}", product.discountPercent.toString())
            .replace("{LINK}", product.affiliateUrl.ifBlank { product.productUrl })
            .replace("{CATEGORY}", product.category)

        return "$randomHeader$formattedBody"
    }

    suspend fun dispatchAutomatic(
        product: TrackedProduct,
        config: BotConfig,
        whatsappAccessToken: String,
        webhookProvider: WebhookProvider = WebhookProvider.GREEN_API,
        webhookInstanceId: String = "",
        webhookAuthToken: String = "",
        customMessage: String? = null,
        recipientOverride: String? = null
    ): DispatchOutcome {
        val message = customMessage?.takeIf { it.isNotBlank() }
            ?: product.generatedCopy.takeIf { it.isNotBlank() }
            ?: formatPromoMessage(product, config.messageTemplate)
        val targetRecipient = recipientOverride?.trim()?.ifBlank { null }
            ?: product.resolvedRecipient(config)

        return when (config.channelMode) {
            WhatsappChannelMode.CLOUD_API -> sendViaCloudApi(
                recipient = targetRecipient,
                phoneNumberId = config.whatsappPhoneNumberId,
                accessToken = whatsappAccessToken,
                message = message,
                imageUrl = product.imageUrl
            )

            WhatsappChannelMode.WEBHOOK -> sendViaWebhook(
                webhookUrl = config.webhookUrl,
                recipient = targetRecipient,
                product = product,
                message = message,
                provider = webhookProvider,
                instanceId = webhookInstanceId,
                authToken = webhookAuthToken
            )

            WhatsappChannelMode.INTENT -> DispatchOutcome(
                channel = DispatchChannel.WHATSAPP_INTENT,
                status = DispatchStatus.FAILED,
                message = message,
                recipientLabel = targetRecipient.ifBlank { "WhatsApp App" },
                errorDetail = "Modo WhatsApp App requer abertura manual; configure Green-API, Webhook ou Cloud API para disparo automático."
            )
        }
    }

    fun findInstalledWhatsAppPackage(context: Context): String? {
        val pm = context.packageManager
        return listOf("com.whatsapp", "com.whatsapp.w4b").firstOrNull { pkg ->
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0))
                } else {
                    @Suppress("DEPRECATION")
                    pm.getPackageInfo(pkg, 0)
                }
                true
            } catch (_: Exception) {
                false
            }
        }
    }

    suspend fun prepareImageUriForShare(context: Context, imageUrl: String): Uri? = withContext(Dispatchers.IO) {
        val trimmed = imageUrl.trim()
        if (trimmed.isBlank() || !UrlSecurityValidator.isPublicHttpsUrl(trimmed)) return@withContext null
        return@withContext try {
            val imagesDir = File(context.cacheDir, "shared_images").apply { mkdirs() }
            imagesDir.listFiles()?.forEach { oldFile ->
                if (oldFile.isFile) oldFile.delete()
            }
            val imageFile = File(imagesDir, "oferta_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(8)}.jpg")
            val request = Request.Builder().url(trimmed).build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@withContext null
                val contentType = response.header("Content-Type").orEmpty().lowercase(Locale.ROOT)
                if (contentType.isNotBlank() && !contentType.startsWith("image/")) {
                    Log.w(TAG, "Rejected share image with non-image content type.")
                    return@withContext null
                }
                val body = response.body ?: return@withContext null
                val declaredLen = body.contentLength()
                if (declaredLen > MAX_SHARE_IMAGE_BYTES) {
                    Log.w(TAG, "Rejected share image exceeding 10MB cap.")
                    return@withContext null
                }
                body.byteStream().use { input ->
                    imageFile.outputStream().use { output ->
                        val buffer = ByteArray(8192)
                        var totalBytes = 0L
                        var read: Int
                        while (input.read(buffer).also { read = it } != -1) {
                            totalBytes += read
                            if (totalBytes > MAX_SHARE_IMAGE_BYTES) {
                                imageFile.delete()
                                return@withContext null
                            }
                            output.write(buffer, 0, read)
                        }
                    }
                }
            }
            if (!imageFile.exists() || imageFile.length() == 0L) {
                imageFile.delete()
                return@withContext null
            }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(imageFile.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                imageFile.delete()
                return@withContext null
            }
            FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                imageFile
            )
        } catch (e: Exception) {
            Log.w(TAG, "Failed to download image for share: ${e.javaClass.simpleName}")
            null
        }
    }

    fun buildWhatsAppShareIntent(
        context: Context,
        message: String,
        recipient: String,
        imageUri: Uri? = null
    ): Pair<Intent, String> {
        val waPackage = findInstalledWhatsAppPackage(context)
        return when (val target = classifyIntentRecipient(recipient)) {
            is IntentTarget.PhoneContact -> {
                if (imageUri != null) {
                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                        type = "image/jpeg"
                        putExtra(Intent.EXTRA_STREAM, imageUri)
                        putExtra(Intent.EXTRA_TEXT, message)
                        putExtra("jid", "${target.normalizedDigits}@s.whatsapp.net")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        if (waPackage != null) setPackage(waPackage)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    shareIntent to target.normalizedDigits
                } else {
                    val encoded = URLEncoder.encode(message, "UTF-8")
                    val intent = Intent(
                        Intent.ACTION_VIEW,
                        "https://wa.me/${target.normalizedDigits}?text=$encoded".toUri()
                    ).apply {
                        if (waPackage != null) setPackage(waPackage)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    intent to target.normalizedDigits
                }
            }

            is IntentTarget.SpecificGroup,
            IntentTarget.Picker -> {
                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    if (imageUri != null) {
                        type = "image/jpeg"
                        putExtra(Intent.EXTRA_STREAM, imageUri)
                        putExtra(Intent.EXTRA_TEXT, message)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    } else {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, message)
                    }
                    putExtra(Intent.EXTRA_SUBJECT, "Oferta Achadinhos VIP")
                    if (waPackage != null) setPackage(waPackage)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                val finalIntent = if (waPackage != null) {
                    shareIntent
                } else {
                    Intent.createChooser(shareIntent, "Enviar oferta no WhatsApp").apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        if (imageUri != null) {
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                    }
                }
                val label = when (target) {
                    is IntentTarget.SpecificGroup -> target.label
                    else -> "Seletor WhatsApp"
                }
                finalIntent to label
            }
        }
    }

    suspend fun openWhatsAppIntent(
        context: Context,
        message: String,
        recipientPhone: String,
        imageUrl: String = ""
    ): DispatchOutcome = withContext(Dispatchers.IO) {
        val imageUri = if (imageUrl.isNotBlank()) {
            prepareImageUriForShare(context, imageUrl)
        } else {
            null
        }
        val (primaryIntent, recipientLabel) = buildWhatsAppShareIntent(context, message, recipientPhone, imageUri)
        return@withContext try {
            withContext(Dispatchers.Main) {
                try {
                    context.startActivity(primaryIntent)
                } catch (_: ActivityNotFoundException) {
                    if (primaryIntent.`package` != null) {
                        val fallback = Intent(primaryIntent).apply { setPackage(null) }
                        val launchFallback = if (fallback.action == Intent.ACTION_SEND) {
                            Intent.createChooser(fallback, "Enviar oferta no WhatsApp").apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                if (imageUri != null) addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                        } else {
                            fallback
                        }
                        context.startActivity(launchFallback)
                    } else {
                        throw ActivityNotFoundException()
                    }
                }
            }
            DispatchOutcome(
                channel = DispatchChannel.WHATSAPP_INTENT,
                status = DispatchStatus.OPENED_WHATSAPP,
                message = message,
                recipientLabel = recipientLabel
            )
        } catch (e: Exception) {
            Log.e(TAG, "Failed to open WhatsApp Intent: ${e.javaClass.simpleName}")
            DispatchOutcome(
                channel = DispatchChannel.WHATSAPP_INTENT,
                status = DispatchStatus.FAILED,
                message = message,
                recipientLabel = recipientPhone.ifBlank { "WhatsApp App" },
                errorDetail = "Não foi possível abrir o WhatsApp neste aparelho/emulador. Instale o WhatsApp no aparelho ou configure um Webhook automático."
            )
        }
    }

    private suspend fun sendViaCloudApi(
        recipient: String,
        phoneNumberId: String,
        accessToken: String,
        message: String,
        imageUrl: String = ""
    ): DispatchOutcome = withContext(Dispatchers.IO) {
        val cleanedRecipient = recipient.filter { it.isDigit() }
        val cleanPhoneId = phoneNumberId.trim()
        val cleanToken = accessToken.trim()
        val cleanImage = imageUrl.trim()
        val hasImage = cleanImage.isNotBlank() && UrlSecurityValidator.isPublicHttpsUrl(cleanImage)
        if (cleanPhoneId.isBlank() || cleanToken.isBlank() || cleanedRecipient.isBlank()) {
            return@withContext DispatchOutcome(
                channel = DispatchChannel.WHATSAPP_CLOUD_API,
                status = DispatchStatus.FAILED,
                message = message,
                recipientLabel = recipient.ifBlank { "Não configurado" },
                errorDetail = "Preencha ID do Número, Token e Destino na aba Configurar."
            )
        }
        if (!cleanPhoneId.matches(Regex("^[0-9]{5,32}$"))) {
            return@withContext DispatchOutcome(
                channel = DispatchChannel.WHATSAPP_CLOUD_API,
                status = DispatchStatus.FAILED,
                message = message,
                recipientLabel = cleanedRecipient,
                errorDetail = "ID do Número na Meta Cloud API inválido (use apenas dígitos)."
            )
        }

        return@withContext try {
            val url = "https://graph.facebook.com/v21.0/$cleanPhoneId/messages"

            fun makePayload(withImage: Boolean): JSONObject = JSONObject().apply {
                put("messaging_product", "whatsapp")
                put("to", cleanedRecipient)
                if (withImage && hasImage) {
                    put("type", "image")
                    put(
                        "image",
                        JSONObject().apply {
                            put("link", cleanImage)
                            put("caption", message)
                        }
                    )
                } else {
                    put("type", "text")
                    put(
                        "text",
                        JSONObject().apply {
                            put("preview_url", true)
                            put("body", message)
                        }
                    )
                }
            }

            var bodyJson = makePayload(withImage = hasImage)
            var request = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $cleanToken")
                .header("Content-Type", "application/json")
                .post(bodyJson.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()

            var response = client.newCall(request).execute()
            if (!response.isSuccessful && hasImage) {
                response.close()
                bodyJson = makePayload(withImage = false)
                request = Request.Builder()
                    .url(url)
                    .header("Authorization", "Bearer $cleanToken")
                    .header("Content-Type", "application/json")
                    .post(bodyJson.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .build()
                response = client.newCall(request).execute()
            }

            response.use { resp ->
                val respBody = resp.body?.string().orEmpty()
                if (resp.isSuccessful) {
                    DispatchOutcome(
                        channel = DispatchChannel.WHATSAPP_CLOUD_API,
                        status = DispatchStatus.SENT,
                        message = message,
                        recipientLabel = cleanedRecipient
                    )
                } else {
                    val errMsg = try {
                        JSONObject(respBody).optJSONObject("error")?.optString("message")
                            ?.takeIf { it.isNotBlank() } ?: "HTTP ${resp.code}"
                    } catch (_: Exception) {
                        "HTTP ${resp.code}"
                    }
                    DispatchOutcome(
                        channel = DispatchChannel.WHATSAPP_CLOUD_API,
                        status = DispatchStatus.FAILED,
                        message = message,
                        recipientLabel = cleanedRecipient,
                        errorDetail = errMsg.replace(cleanToken, "***")
                    )
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "WhatsApp Cloud API call failed: ${e.javaClass.simpleName}")
            DispatchOutcome(
                channel = DispatchChannel.WHATSAPP_CLOUD_API,
                status = DispatchStatus.FAILED,
                message = message,
                recipientLabel = cleanedRecipient,
                errorDetail = e.localizedMessage?.replace(cleanToken, "***") ?: "Erro de rede Cloud API"
            )
        }
    }

    private suspend fun sendViaWebhook(
        webhookUrl: String,
        recipient: String,
        product: TrackedProduct,
        message: String,
        provider: WebhookProvider = WebhookProvider.GENERIC,
        instanceId: String = "",
        authToken: String = ""
    ): DispatchOutcome = withContext(Dispatchers.IO) {
        val trimmedUrl = webhookUrl.trim()
        val trimmedToken = authToken.trim()
        val urlHost = UrlSecurityValidator.extractNormalizedHost(trimmedUrl)
        val effectiveProvider = when {
            urlHost == "api.callmebot.com" || urlHost.endsWith(".callmebot.com") -> WebhookProvider.CALLMEBOT
            urlHost == "green-api.com" || urlHost.endsWith(".green-api.com") ||
                urlHost == "greenapi.com" || urlHost.endsWith(".greenapi.com") -> WebhookProvider.GREEN_API
            else -> provider
        }

        if (effectiveProvider == WebhookProvider.GREEN_API) {
            return@withContext sendViaGreenApi(
                webhookUrl = trimmedUrl,
                recipient = recipient,
                instanceId = instanceId,
                apiToken = trimmedToken,
                message = message,
                imageUrl = product.imageUrl
            )
        }

        if (effectiveProvider == WebhookProvider.CALLMEBOT) {
            return@withContext sendViaCallMeBot(
                webhookUrl = trimmedUrl,
                recipient = recipient,
                apiKey = trimmedToken,
                message = message
            )
        }

        val effectiveRecipient = recipient.trim().ifBlank { "Webhook" }

        if (!UrlSecurityValidator.isPublicHttpsUrl(trimmedUrl)) {
            return@withContext DispatchOutcome(
                channel = DispatchChannel.WEBHOOK,
                status = DispatchStatus.FAILED,
                message = message,
                recipientLabel = effectiveRecipient,
                errorDetail = "Por segurança, configure uma URL pública HTTPS válida do seu Webhook (${effectiveProvider.shortTitle}) na aba Configurar."
            )
        }

        if (!UrlSecurityValidator.isSafeResolvedAddress(urlHost)) {
            return@withContext DispatchOutcome(
                channel = DispatchChannel.WEBHOOK,
                status = DispatchStatus.FAILED,
                message = message,
                recipientLabel = effectiveRecipient,
                errorDetail = "Endereço de Webhook bloqueado por segurança (use um domínio público HTTPS)."
            )
        }

        if ((effectiveProvider == WebhookProvider.EVOLUTION_API || effectiveProvider == WebhookProvider.Z_API) && recipient.isBlank()) {
            return@withContext DispatchOutcome(
                channel = DispatchChannel.WEBHOOK,
                status = DispatchStatus.FAILED,
                message = message,
                recipientLabel = effectiveRecipient,
                errorDetail = "Informe o número ou ID do Grupo de destino para a ${effectiveProvider.shortTitle}."
            )
        }

        val hasProductImage = product.imageUrl.isNotBlank() && UrlSecurityValidator.isPublicHttpsUrl(product.imageUrl)

        val payload = when (effectiveProvider) {
            WebhookProvider.EVOLUTION_API -> {
                val target = normalizePhoneOrGroup(recipient.trim())
                if (hasProductImage) {
                    JSONObject().apply {
                        put("number", target)
                        put("mediatype", "image")
                        put("media", product.imageUrl.trim())
                        put("caption", message)
                    }
                } else {
                    JSONObject().apply {
                        put("number", target)
                        put("text", message)
                        put("textMessage", JSONObject().put("text", message))
                    }
                }
            }
            WebhookProvider.Z_API -> {
                val raw = recipient.trim()
                val target = if (raw.contains("-group", ignoreCase = true) || raw.contains("@")) {
                    raw
                } else {
                    normalizePhoneDigits(raw)
                }
                if (hasProductImage) {
                    JSONObject().apply {
                        put("phone", target)
                        put("image", product.imageUrl.trim())
                        put("caption", message)
                    }
                } else {
                    JSONObject().apply {
                        put("phone", target)
                        put("message", message)
                    }
                }
            }
            else -> JSONObject().apply {
                put("event", "PROMOTION_DISPATCH")
                put("app", "Achadinhos VIP")
                put("recipient", recipient.trim())
                put("productId", product.id)
                put("title", product.title)
                put("price", product.currentPrice)
                put("originalPrice", product.originalPrice)
                put("discountPercent", product.discountPercent)
                put("affiliateUrl", product.affiliateUrl)
                put("imageUrl", product.imageUrl)
                put("message", message)
                put("timestamp", System.currentTimeMillis())
            }
        }

        return@withContext try {
            val requestBuilder = Request.Builder()
                .url(trimmedUrl)
                .header("Content-Type", "application/json")
                .header("User-Agent", "AchadinhosVIP/2.0 (Android; Automation)")
                .header("X-Achadinhos-Event", "promo_dispatch")
                .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))

            if (trimmedToken.isNotBlank()) {
                when (effectiveProvider) {
                    WebhookProvider.EVOLUTION_API -> requestBuilder.header("apikey", trimmedToken)
                    WebhookProvider.Z_API -> requestBuilder.header("Client-Token", trimmedToken)
                    else -> requestBuilder.header("Authorization", "Bearer $trimmedToken")
                }
            }

            client.newCall(requestBuilder.build()).execute().use { response ->
                if (response.isSuccessful) {
                    DispatchOutcome(
                        channel = DispatchChannel.WEBHOOK,
                        status = DispatchStatus.SENT,
                        message = message,
                        recipientLabel = recipient.ifBlank { trimmedUrl }
                    )
                } else {
                    val errBody = response.body?.string().orEmpty()
                        .let { if (trimmedToken.isNotBlank()) it.replace(trimmedToken, "***") else it }
                        .take(120)
                    DispatchOutcome(
                        channel = DispatchChannel.WEBHOOK,
                        status = DispatchStatus.FAILED,
                        message = message,
                        recipientLabel = recipient.ifBlank { trimmedUrl },
                        errorDetail = "Webhook HTTP ${response.code}${if (errBody.isNotBlank()) ": $errBody" else ""}"
                    )
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Webhook dispatch failed: ${e.javaClass.simpleName}")
            DispatchOutcome(
                channel = DispatchChannel.WEBHOOK,
                status = DispatchStatus.FAILED,
                message = message,
                recipientLabel = recipient.ifBlank { trimmedUrl },
                errorDetail = e.localizedMessage
                    ?.let { if (trimmedToken.isNotBlank()) it.replace(trimmedToken, "***") else it }
                    ?: "Falha na conexão com Webhook"
            )
        }
    }

    private fun sendViaGreenApi(
        webhookUrl: String,
        recipient: String,
        instanceId: String,
        apiToken: String,
        message: String,
        imageUrl: String = ""
    ): DispatchOutcome {
        val cleanRecipient = recipient.trim()
        val chatId = when {
            cleanRecipient.isBlank() -> ""
            cleanRecipient.matches(Regex("^[a-zA-Z0-9._-]+@(c\\.us|g\\.us)$")) -> cleanRecipient
            cleanRecipient.contains("@") -> ""
            else -> {
                val digits = normalizePhoneDigits(cleanRecipient)
                if (digits.isNotBlank()) "$digits@c.us" else ""
            }
        }

        if (chatId.isBlank()) {
            return DispatchOutcome(
                channel = DispatchChannel.WEBHOOK,
                status = DispatchStatus.FAILED,
                message = message,
                recipientLabel = "Green-API",
                errorDetail = "Informe o número de destino (ex: 5511999999999) ou use 'Buscar Meus Grupos' para selecionar um grupo (@g.us)."
            )
        }

        val parsedCreds = GreenApiTools.parseIfFullUrlProvided(webhookUrl, instanceId, apiToken)
        val validationError = GreenApiTools.validateBasicCredentials(
            rawUrl = parsedCreds.apiUrl,
            instanceId = parsedCreds.instanceId,
            apiToken = parsedCreds.apiToken
        )
        if (validationError != null) {
            return DispatchOutcome(
                channel = DispatchChannel.WEBHOOK,
                status = DispatchStatus.FAILED,
                message = message,
                recipientLabel = chatId,
                errorDetail = validationError
            )
        }

        val (candidates, resolveError) = GreenApiTools.resolveSafeCandidateUrlsOrError(
            parsedCreds.apiUrl,
            parsedCreds.instanceId
        )
        if (candidates.isEmpty()) {
            return DispatchOutcome(
                channel = DispatchChannel.WEBHOOK,
                status = DispatchStatus.FAILED,
                message = message,
                recipientLabel = chatId,
                errorDetail = resolveError ?: "Por segurança, o apiUrl da Green-API deve ser um endereço público com https://."
            )
        }

        val cleanImageUrl = imageUrl.trim()
        val hasValidImage = cleanImageUrl.isNotBlank() && UrlSecurityValidator.isPublicHttpsUrl(cleanImageUrl)

        val filePayload = if (hasValidImage) {
            JSONObject().apply {
                put("chatId", chatId)
                put("urlFile", cleanImageUrl)
                put("fileName", "oferta.jpg")
                put("caption", message)
            }.toString()
        } else null

        val textPayload = JSONObject().apply {
            put("chatId", chatId)
            put("message", message)
            put("linkPreview", true)
        }.toString()

        var lastError = "Falha ao conectar com a Green-API."
        for (baseUrl in candidates) {
            // Se temos a foto do produto, envia a foto com a legenda e link no grupo via sendFileByUrl
            if (filePayload != null) {
                val fileEndpoint = "$baseUrl/waInstance${parsedCreds.instanceId}/sendFileByUrl/${parsedCreds.apiToken}"
                try {
                    val fileRequest = Request.Builder()
                        .url(fileEndpoint)
                        .header("Content-Type", "application/json")
                        .header("User-Agent", "AchadinhosVIP/2.0 (Android; Automation)")
                        .post(filePayload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                        .build()

                    client.newCall(fileRequest).execute().use { response ->
                        val body = response.body?.string().orEmpty()
                        if (response.isSuccessful) {
                            return DispatchOutcome(
                                channel = DispatchChannel.WEBHOOK,
                                status = DispatchStatus.SENT,
                                message = message,
                                recipientLabel = "$cleanRecipient (Green-API com Foto)"
                            )
                        } else {
                            Log.w(TAG, "sendFileByUrl returned HTTP ${response.code}, falling back to sendMessage.")
                            lastError = GreenApiTools.translateHttpError(
                                code = response.code,
                                rawBody = body,
                                apiToken = parsedCreds.apiToken
                            )
                            if (response.code in setOf(401, 403, 404)) {
                                // Se o endpoint retornar 401/403/404 de auth/cluster, pula para o próximo candidate
                            }
                        }
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "sendFileByUrl exception: ${e.javaClass.simpleName}, falling back to sendMessage.")
                }
            }

            // Fallback para envio com link preview se não tiver imagem ou se o envio da foto falhar
            val textEndpoint = "$baseUrl/waInstance${parsedCreds.instanceId}/sendMessage/${parsedCreds.apiToken}"
            try {
                val request = Request.Builder()
                    .url(textEndpoint)
                    .header("Content-Type", "application/json")
                    .header("User-Agent", "AchadinhosVIP/2.0 (Android; Automation)")
                    .post(textPayload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .build()

                client.newCall(request).execute().use { response ->
                    val body = response.body?.string().orEmpty()
                    if (response.isSuccessful) {
                        return DispatchOutcome(
                            channel = DispatchChannel.WEBHOOK,
                            status = DispatchStatus.SENT,
                            message = message,
                            recipientLabel = "$cleanRecipient (Green-API)"
                        )
                    } else {
                        lastError = GreenApiTools.translateHttpError(
                            code = response.code,
                            rawBody = body,
                            apiToken = parsedCreds.apiToken
                        )
                        if (response.code !in setOf(401, 403, 404)) {
                            return DispatchOutcome(
                                channel = DispatchChannel.WEBHOOK,
                                status = DispatchStatus.FAILED,
                                message = message,
                                recipientLabel = cleanRecipient,
                                errorDetail = lastError
                            )
                        }
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Green-API dispatch failed on $baseUrl: ${e.javaClass.simpleName}")
                lastError = e.localizedMessage
                    ?.let { if (parsedCreds.apiToken.isNotBlank()) it.replace(parsedCreds.apiToken, "***") else it }
                    ?: "Falha ao conectar com a Green-API."
            }
        }

        return DispatchOutcome(
            channel = DispatchChannel.WEBHOOK,
            status = DispatchStatus.FAILED,
            message = message,
            recipientLabel = cleanRecipient,
            errorDetail = lastError
        )
    }

    private fun sendViaCallMeBot(
        webhookUrl: String,
        recipient: String,
        apiKey: String,
        message: String
    ): DispatchOutcome {
        val uri = try {
            if (webhookUrl.isNotBlank()) webhookUrl.toUri() else null
        } catch (_: Exception) {
            null
        }
        val phoneRaw = recipient.trim().ifBlank { uri?.getQueryParameter("phone").orEmpty() }
        val normalizedPhone = normalizePhoneDigits(phoneRaw)
        val effectiveApiKey = apiKey.trim().ifBlank { uri?.getQueryParameter("apikey").orEmpty() }

        if (normalizedPhone.length < 10) {
            return DispatchOutcome(
                channel = DispatchChannel.WEBHOOK,
                status = DispatchStatus.FAILED,
                message = message,
                recipientLabel = phoneRaw.ifBlank { "CallMeBot" },
                errorDetail = "Informe seu número do WhatsApp com DDI e DDD (ex: 5511999999999) na aba Configurar."
            )
        }
        if (effectiveApiKey.isBlank()) {
            return DispatchOutcome(
                channel = DispatchChannel.WEBHOOK,
                status = DispatchStatus.FAILED,
                message = message,
                recipientLabel = "+$normalizedPhone",
                errorDetail = "Cole a chave API recebida do CallMeBot no WhatsApp na aba Configurar."
            )
        }

        val encodedPhone = URLEncoder.encode("+$normalizedPhone", "UTF-8")
        val encodedText = URLEncoder.encode(message, "UTF-8")
        val encodedKey = URLEncoder.encode(effectiveApiKey, "UTF-8")
        val requestUrl = "https://api.callmebot.com/whatsapp.php?phone=$encodedPhone&text=$encodedText&apikey=$encodedKey"

        return try {
            val request = Request.Builder()
                .url(requestUrl)
                .header("User-Agent", "AchadinhosVIP/2.0 (Android; Automation)")
                .get()
                .build()

            client.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty().trim()
                val lower = body.lowercase()
                val hasApiError = lower.contains("invalid") ||
                    lower.contains("error") ||
                    lower.contains("not allowed") ||
                    lower.contains("apikey is missing") ||
                    lower.contains("paused")

                if (response.isSuccessful && !hasApiError) {
                    DispatchOutcome(
                        channel = DispatchChannel.WEBHOOK,
                        status = DispatchStatus.SENT,
                        message = message,
                        recipientLabel = "+$normalizedPhone (CallMeBot)"
                    )
                } else {
                    val cleanBody = body
                        .replace(effectiveApiKey, "***")
                        .replace(encodedKey, "***")
                        .replace(Regex("<[^>]*>"), " ")
                        .replace(Regex("\\s+"), " ")
                        .trim()
                        .take(180)
                    DispatchOutcome(
                        channel = DispatchChannel.WEBHOOK,
                        status = DispatchStatus.FAILED,
                        message = message,
                        recipientLabel = "+$normalizedPhone",
                        errorDetail = cleanBody.ifBlank { "CallMeBot retornou HTTP ${response.code}." }
                    )
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "CallMeBot dispatch failed: ${e.javaClass.simpleName}")
            val safeError = e.localizedMessage
                ?.replace(effectiveApiKey, "***")
                ?.replace(encodedKey, "***")
                ?: "Falha ao conectar com CallMeBot."
            DispatchOutcome(
                channel = DispatchChannel.WEBHOOK,
                status = DispatchStatus.FAILED,
                message = message,
                recipientLabel = "+$normalizedPhone",
                errorDetail = safeError
            )
        }
    }

    private fun normalizePhoneDigits(raw: String): String {
        val digits = raw.filter { it.isDigit() }
        return if (digits.length in 10..11 && !digits.startsWith("55")) "55$digits" else digits
    }

    private fun normalizePhoneOrGroup(raw: String): String {
        return if (raw.contains("@")) raw else normalizePhoneDigits(raw)
    }

    fun showDealAlertNotification(
        context: Context,
        product: TrackedProduct,
        bodyText: String,
        shareMessage: String? = null,
        shareRecipient: String = "",
        autoShareViaIntent: Boolean = false
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }

        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Alertas de Ofertas Shopee",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Notifica quando um produto monitorado atinge o preço-alvo."
            }
            manager.createNotificationChannel(channel)
        }

        val effectiveUrl = product.affiliateUrl.ifBlank { product.productUrl }
        val tapIntent = Intent(context, MainActivity::class.java).apply {
            `package` = context.packageName
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            if (autoShareViaIntent && !shareMessage.isNullOrBlank()) {
                putExtra(EXTRA_AUTO_SHARE_OFFER, true)
                putExtra(EXTRA_SHARE_PRODUCT_ID, product.id)
                putExtra(EXTRA_SHARE_PRODUCT_TITLE, product.title)
                putExtra(EXTRA_SHARE_AFFILIATE_URL, effectiveUrl)
                putExtra(EXTRA_SHARE_MESSAGE, shareMessage)
                putExtra(EXTRA_SHARE_RECIPIENT, shareRecipient)
                putExtra(EXTRA_SHARE_IMAGE_URL, product.imageUrl)
                putExtra(
                    EXTRA_INTERNAL_SHARE_TOKEN,
                    generateInternalShareToken(context, product.id, effectiveUrl)
                )
            }
        }
        val requestCode = (product.id.hashCode() and 0x7fffffff).coerceAtLeast(1001)
        val pendingIntent = PendingIntent.getActivity(
            context,
            requestCode,
            tapIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_deal)
            .setContentTitle("Conta ${product.effectiveAccountSlot} • ${product.title.take(36)}")
            .setContentText(bodyText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(bodyText))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)

        if (autoShareViaIntent && !shareMessage.isNullOrBlank()) {
            val shareActionPendingIntent = PendingIntent.getActivity(
                context,
                requestCode xor 0x5F3759DF,
                tapIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(
                R.drawable.ic_notification_deal,
                "Enviar no WhatsApp",
                shareActionPendingIntent
            )
        }

        NotificationManagerCompat.from(context).notify(requestCode, builder.build())
    }
}
