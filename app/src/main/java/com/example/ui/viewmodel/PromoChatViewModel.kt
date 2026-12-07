package com.example.ui.viewmodel

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.ai.GeminiPromoAssistant
import com.example.data.model.ChatMessage
import com.example.data.model.TrackedProduct
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.util.Locale
import java.util.UUID

class PromoChatViewModel(
    private val geminiAssistant: GeminiPromoAssistant
) : ViewModel() {

    companion object {
        private const val TAG = "PromoChatVM"
    }

    private val _messages = MutableStateFlow(
        listOf(
            ChatMessage(
                id = "welcome_msg",
                isUser = false,
                text = "Olá! Sou o **Achadinhos VIP IA**, seu estrategista de promoções da Shopee para WhatsApp.\n\n" +
                    "Posso criar textos persuasivos com seu link de afiliado, sugerir horários de disparo ou montar campanhas para grupos VIP. Como posso ajudar agora?"
            )
        )
    )
    val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()

    private val _isSending = MutableStateFlow(false)
    val isSending: StateFlow<Boolean> = _isSending.asStateFlow()

    fun sendMessage(rawText: String) {
        val prompt = rawText.trim().take(4000)
        if (prompt.isBlank() || _isSending.value) return

        val userMsg = ChatMessage(
            id = UUID.randomUUID().toString(),
            isUser = true,
            text = prompt
        )
        val modelMsgId = UUID.randomUUID().toString()
        val placeholderModelMsg = ChatMessage(
            id = modelMsgId,
            isUser = false,
            text = "",
            isStreaming = true
        )

        _messages.update { it + userMsg + placeholderModelMsg }
        _isSending.value = true

        viewModelScope.launch {
            try {
                geminiAssistant.sendMessageStream(prompt).collect { partialText ->
                    _messages.update { list ->
                        list.map { msg ->
                            if (msg.id == modelMsgId) {
                                msg.copy(text = partialText, isStreaming = true)
                            } else {
                                msg
                            }
                        }
                    }
                }
                _messages.update { list ->
                    list.map { msg ->
                        if (msg.id == modelMsgId) msg.copy(isStreaming = false) else msg
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Gemini chat failed: ${e.javaClass.simpleName}")
                val errText = e.localizedMessage ?: "Não foi possível obter resposta do Gemini."
                _messages.update { list ->
                    list.map { msg ->
                        if (msg.id == modelMsgId) {
                            msg.copy(
                                text = "Erro ao consultar Gemini: $errText",
                                isStreaming = false,
                                isError = true
                            )
                        } else {
                            msg
                        }
                    }
                }
            } finally {
                _isSending.value = false
            }
        }
    }

    fun askAboutProduct(product: TrackedProduct) {
        val brl = NumberFormat.getNumberInstance(Locale.forLanguageTag("pt-BR")).apply {
            minimumFractionDigits = 2
            maximumFractionDigits = 2
        }
        val prompt = buildString {
            appendLine("Crie 2 opções de mensagem (uma curta urgente e outra estilo achadinho VIP) para eu disparar no WhatsApp:")
            appendLine("Produto: ${product.title}")
            appendLine("Preço atual: R$ ${brl.format(product.currentPrice)} (${product.discountPercent}% de desconto)")
            if (product.targetPrice > 0.0) {
                appendLine("Preço alvo: R$ ${brl.format(product.targetPrice)}")
            }
            appendLine("Link de afiliado: ${product.affiliateUrl.ifBlank { product.productUrl }}")
        }
        sendMessage(prompt)
    }

    fun resetConversation() {
        if (_isSending.value) return
        geminiAssistant.resetChatSession()
        _messages.value = listOf(
            ChatMessage(
                id = UUID.randomUUID().toString(),
                isUser = false,
                text = "Conversa reiniciada! Envie um produto da Shopee ou peça uma nova estratégia para seus grupos de WhatsApp."
            )
        )
    }
}
