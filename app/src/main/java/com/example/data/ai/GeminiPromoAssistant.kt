package com.example.data.ai

import android.util.Log
import com.example.data.model.TrackedProduct
import com.example.data.network.DiscoveredShopeeOffer
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.text.NumberFormat
import java.util.Locale

class GeminiPromoAssistant {

    companion object {
        private const val TAG = "GeminiPromoAssistant"
        private const val PRIMARY_MODEL = "gemini-4-hydrogen"
        private const val FALLBACK_MODEL = "gemini-3.5-flash-lite"
        private const val PRIMARY_TIMEOUT_MS = 25_000L
        private const val FALLBACK_TIMEOUT_MS = 35_000L

        private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
        private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
        private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
            "unavailable",
            "overloaded",
            "high demand",
            "resource exhausted",
            "resource_exhausted",
            "quota",
            "rate limit",
            "too many requests",
            "deadline exceeded"
        )
    }

    private fun createChatModel(modelName: String, level: ThinkingLevel): GenerativeModel =
        Firebase.ai.generativeModel(
            modelName = modelName,
            generationConfig = generationConfig {
                thinkingConfig = thinkingConfig {
                    thinkingLevel = level
                }
            },
            systemInstruction = content {
                text(
                    "Você é o Achadinhos VIP IA, um especialista brasileiro em marketing de afiliados da Shopee e copywriting de alta conversão para grupos de promoções no WhatsApp. " +
                        "Seu papel é ajudar o usuário a: " +
                        "1) Escrever mensagens persuasivas e curtas para WhatsApp com gatilhos de escassez, emojis equilibrados, destaque de desconto e chamada para ação clara contendo o link de afiliado fornecido; " +
                        "2) Sugerir nichos lucrativos da Shopee, melhores horários de disparo, regras de precificação-alvo e estratégias para crescer 2 ou 3 grupos VIP distintos com contas separadas de afiliado; " +
                        "3) Analisar produtos informados pelo usuário e recomendar em qual grupo faz mais sentido disparar agora ou aguardar queda de preço. " +
                        "Responda sempre em português do Brasil, de forma prática, direta e pronta para copiar e colar."
                )
            }
        )

    private val primaryChatModel by lazy {
        createChatModel(modelName = PRIMARY_MODEL, level = ThinkingLevel.LOW)
    }

    private val fallbackChatModel by lazy {
        createChatModel(modelName = FALLBACK_MODEL, level = ThinkingLevel.MINIMAL)
    }

    private fun createQuickCopyModel(modelName: String, level: ThinkingLevel): GenerativeModel =
        Firebase.ai.generativeModel(
            modelName = modelName,
            generationConfig = generationConfig {
                maxOutputTokens = 1024
                thinkingConfig = thinkingConfig {
                    thinkingLevel = level
                }
            },
            systemInstruction = content {
                text(
                    "Você cria copys curtas e irresistíveis de oferta da Shopee para WhatsApp em português do Brasil. " +
                        "Retorne APENAS o texto pronto da mensagem (máximo 6 linhas), usando formatação nativa do WhatsApp (*negrito*), emojis moderados, preço promocional, percentual de desconto e o link exato fornecido."
                )
            }
        )

    private val primaryQuickCopyModel by lazy {
        createQuickCopyModel(modelName = PRIMARY_MODEL, level = ThinkingLevel.LOW)
    }

    private val fallbackQuickCopyModel by lazy {
        createQuickCopyModel(modelName = FALLBACK_MODEL, level = ThinkingLevel.MINIMAL)
    }

    private val batchCurationSchema by lazy {
        Schema.obj(
            properties = mapOf(
                "selectedOffers" to Schema.array(
                    items = Schema.obj(
                        properties = mapOf(
                            "itemId" to Schema.integer(description = "ID numérico exato do item escolhido da lista fornecida"),
                            "whatsappCopy" to Schema.string(description = "Mensagem persuasiva curta em pt-BR para WhatsApp contendo obrigatoriamente a URL exata do link de afiliado do item")
                        )
                    ),
                    description = "Ofertas selecionadas e com copy diferenciada para este grupo/conta"
                )
            )
        )
    }

    private fun createBatchCurationModel(modelName: String, level: ThinkingLevel): GenerativeModel =
        Firebase.ai.generativeModel(
            modelName = modelName,
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = batchCurationSchema
                maxOutputTokens = 8192
                thinkingConfig = thinkingConfig {
                    thinkingLevel = level
                }
            },
            systemInstruction = content {
                text(
                    "Você é o curador de ofertas do Achadinhos VIP para múltiplos grupos de afiliados Shopee no WhatsApp. " +
                        "Sua missão é manter a identidade de cada conta/grupo separada: " +
                        "selecionar os melhores itens compatíveis com o perfil e nicho da conta informada, evitando repetir o estilo da outra conta, " +
                        "e gerar uma copy curta e autêntica em português do Brasil (máximo 6 linhas com *negrito* e link de afiliado EXATO e intacto)."
                )
            }
        )

    private val primaryBatchCurationModel by lazy {
        createBatchCurationModel(modelName = PRIMARY_MODEL, level = ThinkingLevel.LOW)
    }

    private val fallbackBatchCurationModel by lazy {
        createBatchCurationModel(modelName = FALLBACK_MODEL, level = ThinkingLevel.MINIMAL)
    }

    private val chatHistory = mutableListOf<Content>()

    fun resetChatSession() {
        chatHistory.clear()
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) {
            return true
        }
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase(Locale.ROOT)
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
        }
        return false
    }

    private suspend fun <T> runWithFallback(
        primary: GenerativeModel,
        fallback: GenerativeModel,
        block: suspend (GenerativeModel) -> T
    ): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primary) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; falling back", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) {
                throw e
            }
            Log.w(TAG, "Primary model hit transient failure; falling back", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallback) }
    }

    fun sendMessageStream(userMessage: String): Flow<String> = flow {
        val historySnapshot = chatHistory.toList()
        val finalReply = runWithFallback(primaryChatModel, fallbackChatModel) { model ->
            val chat = model.startChat(history = historySnapshot)
            val accumulated = StringBuilder()
            chat.sendMessageStream(userMessage).collect { chunk ->
                val piece = chunk.text.orEmpty()
                if (piece.isNotEmpty()) {
                    accumulated.append(piece)
                    emit(accumulated.toString())
                }
            }
            accumulated.toString()
        }
        if (finalReply.isBlank()) {
            throw IllegalStateException("O assistente retornou uma resposta vazia.")
        }
        chatHistory.add(content("user") { text(userMessage) })
        chatHistory.add(content("model") { text(finalReply) })
    }

    suspend fun generateQuickWhatsAppCopy(
        product: TrackedProduct,
        accountSlot: Int = product.effectiveAccountSlot,
        groupLabel: String = "",
        nicheHint: String = ""
    ): String {
        val brl = NumberFormat.getNumberInstance(Locale.forLanguageTag("pt-BR")).apply {
            minimumFractionDigits = 2
            maximumFractionDigits = 2
        }
        val effectiveLink = product.affiliateUrl.ifBlank { product.productUrl }
        val voiceStyle = if (accountSlot == 2) {
            "Tom para Conta/Grupo 2: direto, foco em oportunidade/custo-benefício exclusivo e urgência leve."
        } else {
            "Tom para Conta/Grupo 1: energético, foco em achadinho imperdível, desconto real e prova social."
        }
        val prompt = buildString {
            appendLine("Crie uma mensagem pronta para enviar no grupo de ofertas do WhatsApp:")
            appendLine("Conta de Afiliado: Conta $accountSlot")
            if (groupLabel.isNotBlank()) {
                appendLine("Grupo/Destino conectado: $groupLabel")
            }
            if (nicheHint.isNotBlank()) {
                appendLine("Nicho deste grupo: $nicheHint")
            }
            appendLine(voiceStyle)
            appendLine("Produto: ${product.title}")
            appendLine("Categoria: ${product.category}")
            appendLine("Preço atual: R$ ${brl.format(product.currentPrice)}")
            if (product.originalPrice > product.currentPrice) {
                appendLine("Preço original: R$ ${brl.format(product.originalPrice)}")
            }
            if (product.discountPercent > 0) {
                appendLine("Desconto: ${product.discountPercent}% OFF")
            }
            appendLine("Link de afiliado obrigatório (copie exatamente sem alterar): $effectiveLink")
        }
        return try {
            val generated = runWithFallback(primaryQuickCopyModel, fallbackQuickCopyModel) { model ->
                val buffer = StringBuilder()
                model.generateContentStream(prompt).collect { chunk ->
                    val piece = chunk.text.orEmpty()
                    if (piece.isNotEmpty()) {
                        buffer.append(piece)
                    }
                }
                buffer.toString().trim()
            }
            generated.takeIf { it.isNotBlank() }
                ?: throw IllegalStateException("Gemini retornou resposta vazia.")
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Timeout generating quick WhatsApp copy", e)
            throw IllegalStateException("Tempo limite atingido ao gerar copy com IA.", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Failed to generate quick WhatsApp copy", e)
            throw e
        }
    }

    /**
     * Uses Gemini to distinguish Account 1 vs Account 2 (and their connected WhatsApp groups),
     * selecting the best offers for [accountSlot] and writing unique WhatsApp copies containing
     * each item's exact affiliate URL.
     */
    suspend fun curateDistinctBatchForAccount(
        offers: List<DiscoveredShopeeOffer>,
        accountSlot: Int,
        targetCount: Int,
        targetGroupLabel: String,
        preferredNiche: String,
        otherAccountNiche: String
    ): Map<Long, String> {
        if (offers.isEmpty() || targetCount <= 0) return emptyMap()
        val candidates = offers.take(24)
        val brl = NumberFormat.getNumberInstance(Locale.forLanguageTag("pt-BR")).apply {
            minimumFractionDigits = 2
            maximumFractionDigits = 2
        }

        val personaRule = if (accountSlot == 2) {
            "Esta é a CONTA 2 (afiliado independente 2). Adote uma abordagem distinta da Conta 1: " +
                "destaque custo-benefício inteligente, utilidade prática e chamada elegante (evite copiar clichês idênticos da Conta 1)."
        } else {
            "Esta é a CONTA 1 (afiliado independente 1). Adote uma abordagem energética de 'Achado VIP do dia': " +
                "destaque economia imediata, porcentagem de desconto e escassez."
        }

        val prompt = buildString {
            appendLine("Selecione até $targetCount ofertas da lista abaixo para abastecer a RESERVA EXCLUSIVA da Conta $accountSlot.")
            appendLine(personaRule)
            if (targetGroupLabel.isNotBlank()) {
                appendLine("Grupo WhatsApp conectado à Conta $accountSlot: $targetGroupLabel")
            }
            if (preferredNiche.isNotBlank()) {
                appendLine("Nicho principal da Conta $accountSlot: $preferredNiche")
            }
            if (otherAccountNiche.isNotBlank()) {
                appendLine("Nicho da OUTRA conta (diferencie a seleção e o estilo desta): $otherAccountNiche")
            }
            appendLine("Regras obrigatórias:")
            appendLine("- Retorne apenas itemIds presentes na lista abaixo.")
            appendLine("- Em cada whatsappCopy, inclua obrigatoriamente a URL EXATA de 'link' sem encurtar ou modificar caracteres.")
            appendLine("- Máximo 6 linhas por copy, em português do Brasil.")
            appendLine()
            appendLine("CANDIDATOS:")
            for (offer in candidates) {
                appendLine(
                    "itemId=${offer.itemId} | titulo=${offer.title.take(120)} | " +
                        "preco=R$ ${brl.format(offer.currentPrice)} | " +
                        "desconto=${offer.discountPercent}% | " +
                        "comissao=${String.format(Locale.US, "%.1f", offer.commissionPercent)}% | " +
                        "vendas=${offer.salesCount} | " +
                        "link=${offer.affiliateUrl}"
                )
            }
        }

        val jsonText = runWithFallback(primaryBatchCurationModel, fallbackBatchCurationModel) { model ->
            val buffer = StringBuilder()
            model.generateContentStream(prompt).collect { chunk ->
                val piece = chunk.text.orEmpty()
                if (piece.isNotEmpty()) {
                    buffer.append(piece)
                }
            }
            buffer.toString().trim()
        }

        if (jsonText.isBlank()) return emptyMap()
        val offerById = candidates.associateBy { it.itemId }
        val result = LinkedHashMap<Long, String>()
        val root = JSONObject(jsonText)
        val array = root.optJSONArray("selectedOffers") ?: return emptyMap()
        for (i in 0 until array.length()) {
            val itemObj = array.optJSONObject(i) ?: continue
            val itemId = itemObj.optLong("itemId", 0L)
            val originalOffer = offerById[itemId] ?: continue
            val copy = itemObj.optString("whatsappCopy", "").trim()
            if (copy.isNotBlank()) {
                // Guarantee the exact affiliate URL of THIS account is present inside the generated copy
                val verifiedCopy = if (copy.contains(originalOffer.affiliateUrl)) {
                    copy
                } else {
                    "$copy\n👉 ${originalOffer.affiliateUrl}"
                }
                result[itemId] = verifiedCopy
            }
        }
        return result
    }
}
