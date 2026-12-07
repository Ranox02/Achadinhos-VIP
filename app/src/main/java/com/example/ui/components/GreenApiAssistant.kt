package com.example.ui.components

import android.graphics.BitmapFactory
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AlertDialog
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.network.GreenApiAuthCodeResult
import com.example.data.network.GreenApiChatItem
import com.example.data.network.GreenApiChatsResult
import com.example.data.network.GreenApiInstanceState
import com.example.data.network.GreenApiQrResult
import com.example.data.network.GreenApiStatusResult
import com.example.data.network.GreenApiTools

data class GreenApiActions(
    val onCheckStatus: (
        url: String,
        instanceId: String,
        token: String,
        onResult: (GreenApiStatusResult) -> Unit
    ) -> Unit,
    val onFetchQrCode: (
        url: String,
        instanceId: String,
        token: String,
        onResult: (GreenApiQrResult) -> Unit
    ) -> Unit,
    val onRequestAuthCode: (
        url: String,
        instanceId: String,
        token: String,
        phoneNumber: String,
        onResult: (GreenApiAuthCodeResult) -> Unit
    ) -> Unit,
    val onFetchChats: (
        url: String,
        instanceId: String,
        token: String,
        onResult: (GreenApiChatsResult) -> Unit
    ) -> Unit
)

@Composable
fun GreenApiAssistantPanel(
    webhookUrl: String,
    instanceId: String,
    authToken: String,
    greenApiActions: GreenApiActions?,
    onApplyCredentials: (newUrl: String, newInstanceId: String, newToken: String) -> Unit,
    onSelectChatRecipient: (chatId: String, displayName: String) -> Unit,
    onSelectChatForSlot: ((slot: Int, chatId: String, displayName: String) -> Unit)? = null,
    onShowMessage: (String) -> Unit
) {
    val uriHandler = LocalUriHandler.current
    val clipboard = LocalClipboardManager.current

    var isCheckingStatus by remember { mutableStateOf(false) }
    var statusResult by remember { mutableStateOf<GreenApiStatusResult?>(null) }

    var showSmartPasteDialog by remember { mutableStateOf(false) }
    var pasteInput by remember { mutableStateOf("") }

    var showQrDialog by remember { mutableStateOf(false) }
    var isLoadingQr by remember { mutableStateOf(false) }
    var qrResult by remember { mutableStateOf<GreenApiQrResult?>(null) }

    var showPhoneCodeDialog by remember { mutableStateOf(false) }
    var phoneForPairing by remember { mutableStateOf("") }
    var isLoadingAuthCode by remember { mutableStateOf(false) }
    var authCodeResult by remember { mutableStateOf<GreenApiAuthCodeResult?>(null) }

    var showChatsDialog by remember { mutableStateOf(false) }
    var isLoadingChats by remember { mutableStateOf(false) }
    var chatsResult by remember { mutableStateOf<GreenApiChatsResult?>(null) }

    fun applyParsedInput(rawText: String): Boolean {
        val parsed = GreenApiTools.parseGreenApiCredentials(rawText)
        if (!parsed.hasAnyField) return false
        val resolvedUrl = parsed.apiUrl.ifBlank { webhookUrl }
        val resolvedId = parsed.instanceId.ifBlank { instanceId }
        val resolvedToken = parsed.apiToken.ifBlank { authToken }
        onApplyCredentials(resolvedUrl, resolvedId, resolvedToken)
        statusResult = null
        val filledParts = buildList {
            if (parsed.instanceId.isNotBlank()) add("idInstance")
            if (parsed.apiToken.isNotBlank()) add("apiTokenInstance")
            if (parsed.apiUrl.isNotBlank()) add("apiUrl")
        }
        onShowMessage("Preenchido automaticamente: ${filledParts.joinToString(", ")}!")
        return true
    }

    fun runStatusCheck() {
        if (greenApiActions == null) return
        val preError = GreenApiTools.validateBasicCredentials(webhookUrl, instanceId, authToken)
        if (preError != null) {
            onShowMessage(preError)
            return
        }
        isCheckingStatus = true
        greenApiActions.onCheckStatus(webhookUrl, instanceId, authToken) { res ->
            isCheckingStatus = false
            statusResult = res
            if (!res.suggestedApiUrl.isNullOrBlank()) {
                onApplyCredentials(res.suggestedApiUrl, instanceId, authToken)
            }
            onShowMessage(res.message)
        }
    }

    fun loadQrCode() {
        if (greenApiActions == null) return
        isLoadingQr = true
        greenApiActions.onFetchQrCode(webhookUrl, instanceId, authToken) { res ->
            isLoadingQr = false
            qrResult = res
            if (!res.suggestedApiUrl.isNullOrBlank()) {
                onApplyCredentials(res.suggestedApiUrl, instanceId, authToken)
            }
            if (res.alreadyLogged) {
                statusResult = GreenApiStatusResult(
                    ok = true,
                    state = GreenApiInstanceState.AUTHORIZED,
                    message = res.message,
                    suggestedApiUrl = res.suggestedApiUrl
                )
            }
        }
    }

    fun loadChatsList() {
        if (greenApiActions == null) return
        val preError = GreenApiTools.validateBasicCredentials(webhookUrl, instanceId, authToken)
        if (preError != null) {
            onShowMessage(preError)
            return
        }
        isLoadingChats = true
        showChatsDialog = true
        greenApiActions.onFetchChats(webhookUrl, instanceId, authToken) { res ->
            isLoadingChats = false
            chatsResult = res
            if (!res.suggestedApiUrl.isNullOrBlank()) {
                onApplyCredentials(res.suggestedApiUrl, instanceId, authToken)
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            text = "Conexão simplificada em 3 passos (sem complicação):\n" +
                "1. Crie sua instância grátis (Developer) na Green-API.\n" +
                "2. Copie os dados do painel e toque em 'Colar Tudo (Auto-Preencher)'.\n" +
                "3. Conecte seu WhatsApp por Código de 8 dígitos ou QR Code e escolha seu grupo direto da lista!",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = { uriHandler.openUri("https://console.green-api.com") },
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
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
                Text("1. Abrir Green-API", textAlign = TextAlign.Center)
            }

            OutlinedButton(
                onClick = {
                    val clipText = clipboard.getText()?.text.orEmpty()
                    if (!applyParsedInput(clipText)) {
                        pasteInput = clipText
                        showSmartPasteDialog = true
                    }
                },
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.outlinedButtonColors(
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                ),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .testTag("green_api_smart_paste_button")
            ) {
                Icon(
                    imageVector = Icons.Filled.ContentPaste,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("Colar Tudo (Auto)", textAlign = TextAlign.Center)
            }
        }

        if (greenApiActions != null) {
            OutlinedButton(
                onClick = { runStatusCheck() },
                enabled = !isCheckingStatus,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.outlinedButtonColors(
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                ),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("green_api_check_status_button")
            ) {
                if (isCheckingStatus) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Verificando servidor e WhatsApp...", textAlign = TextAlign.Center)
                } else {
                    Icon(
                        imageVector = Icons.Filled.VerifiedUser,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("2. Verificar Conexão / Conectar WhatsApp", textAlign = TextAlign.Center)
                }
            }

            val currentStatus = statusResult
            if (currentStatus != null) {
                val isAuthorized = currentStatus.ok && currentStatus.state == GreenApiInstanceState.AUTHORIZED
                val isNotAuthorized = currentStatus.ok && currentStatus.state == GreenApiInstanceState.NOT_AUTHORIZED
                val boxColor = when {
                    isAuthorized -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
                    isNotAuthorized -> MaterialTheme.colorScheme.secondaryContainer
                    else -> MaterialTheme.colorScheme.errorContainer
                }
                val contentColor = when {
                    isAuthorized -> MaterialTheme.colorScheme.onPrimaryContainer
                    isNotAuthorized -> MaterialTheme.colorScheme.onSecondaryContainer
                    else -> MaterialTheme.colorScheme.onErrorContainer
                }

                Surface(
                    color = boxColor,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = if (isAuthorized) Icons.Filled.CheckCircle else Icons.Filled.ErrorOutline,
                                contentDescription = null,
                                tint = contentColor,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = currentStatus.message,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold,
                                color = contentColor
                            )
                        }

                        if (isNotAuthorized) {
                            Text(
                                text = "Escolha como parear seu WhatsApp agora:",
                                style = MaterialTheme.typography.labelSmall,
                                color = contentColor
                            )
                            Button(
                                onClick = {
                                    authCodeResult = null
                                    showPhoneCodeDialog = true
                                },
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("green_api_pair_code_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.PhoneAndroid,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "Conectar neste Celular (Código 8 dígitos)",
                                    textAlign = TextAlign.Center
                                )
                            }

                            OutlinedButton(
                                onClick = {
                                    showQrDialog = true
                                    loadQrCode()
                                },
                                shape = RoundedCornerShape(10.dp),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    contentColor = contentColor
                                ),
                                border = BorderStroke(1.dp, contentColor.copy(alpha = 0.5f)),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("green_api_show_qr_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.QrCode2,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "Mostrar QR Code (escanear com outro aparelho)",
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                    }
                }
            }

            OutlinedButton(
                onClick = { loadChatsList() },
                enabled = !isLoadingChats,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.outlinedButtonColors(
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                ),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("green_api_fetch_chats_button")
            ) {
                Icon(
                    imageVector = Icons.Filled.Group,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "3. Buscar Meus Grupos e Contatos do WhatsApp",
                    textAlign = TextAlign.Center
                )
            }
        }
    }

    if (showSmartPasteDialog) {
        AlertDialog(
            onDismissRequest = { showSmartPasteDialog = false },
            title = { Text("Colar dados da Green-API") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Cole abaixo qualquer texto copiado do painel da Green-API (url completa de envio, JSON ou o bloco com apiUrl, idInstance e apiTokenInstance):",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = pasteInput,
                        onValueChange = { pasteInput = it },
                        label = { Text("Texto ou URL da Green-API") },
                        placeholder = { Text("Ex: https://7103.api.greenapi.com/waInstance.../sendMessage/...") },
                        minLines = 3,
                        maxLines = 6,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (applyParsedInput(pasteInput)) {
                            showSmartPasteDialog = false
                        } else {
                            onShowMessage("Não encontrei idInstance, token ou apiUrl válidos nesse texto.")
                        }
                    },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("Extrair e Preencher")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showSmartPasteDialog = false },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("Cancelar")
                }
            }
        )
    }

    if (showPhoneCodeDialog) {
        AlertDialog(
            onDismissRequest = { showPhoneCodeDialog = false },
            title = { Text("Conectar sem QR Code") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Digite o número do SEU WhatsApp (com DDD) para gerar um código de 8 letras/números:",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = phoneForPairing,
                        onValueChange = { phoneForPairing = it },
                        label = { Text("Seu número WhatsApp (ex: 11999998888)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Button(
                        onClick = {
                            if (greenApiActions == null) return@Button
                            isLoadingAuthCode = true
                            greenApiActions.onRequestAuthCode(
                                webhookUrl,
                                instanceId,
                                authToken,
                                phoneForPairing
                            ) { res ->
                                isLoadingAuthCode = false
                                authCodeResult = res
                                if (!res.suggestedApiUrl.isNullOrBlank()) {
                                    onApplyCredentials(res.suggestedApiUrl, instanceId, authToken)
                                }
                            }
                        },
                        enabled = !isLoadingAuthCode,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                    ) {
                        if (isLoadingAuthCode) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Gerando código...")
                        } else {
                            Text("Gerar Código de Pareamento")
                        }
                    }

                    val codeRes = authCodeResult
                    if (codeRes != null) {
                        Surface(
                            color = if (codeRes.ok) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.errorContainer
                            },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                if (codeRes.ok && codeRes.code.isNotBlank()) {
                                    Text(
                                        text = codeRes.code,
                                        style = MaterialTheme.typography.headlineMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                    OutlinedButton(
                                        onClick = {
                                            clipboard.setText(AnnotatedString(codeRes.code))
                                            onShowMessage("Código copiado! Cole no WhatsApp → Aparelhos Conectados.")
                                        },
                                        modifier = Modifier.heightIn(min = 48.dp)
                                    ) {
                                        Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Copiar Código")
                                    }
                                    Text(
                                        text = "No WhatsApp: toque em Aparelhos Conectados → Conectar aparelho → Conectar com número de telefone.",
                                        style = MaterialTheme.typography.bodySmall,
                                        textAlign = TextAlign.Center
                                    )
                                } else {
                                    Text(
                                        text = codeRes.message,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onErrorContainer
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showPhoneCodeDialog = false
                        runStatusCheck()
                    },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("Já digitei, Verificar")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showPhoneCodeDialog = false },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("Fechar")
                }
            }
        )
    }

    if (showQrDialog) {
        val qrBitmap: ImageBitmap? = remember(qrResult?.pngBytes) {
            val bytes = qrResult?.pngBytes ?: return@remember null
            try {
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
            } catch (_: Exception) {
                null
            }
        }
        AlertDialog(
            onDismissRequest = { showQrDialog = false },
            title = { Text("QR Code Green-API") },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    when {
                        isLoadingQr -> {
                            CircularProgressIndicator(modifier = Modifier.size(36.dp))
                            Text(
                                text = "Gerando QR Code na Green-API...",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        qrBitmap != null -> {
                            Surface(
                                color = MaterialTheme.colorScheme.surface,
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                            ) {
                                Image(
                                    bitmap = qrBitmap,
                                    contentDescription = "QR Code para conectar WhatsApp na Green-API",
                                    modifier = Modifier
                                        .size(220.dp)
                                        .padding(10.dp)
                                )
                            }
                            Text(
                                text = "Abra o WhatsApp em outro aparelho → Aparelhos Conectados → Conectar aparelho. O QR expira a cada ~20s.",
                                style = MaterialTheme.typography.bodySmall,
                                textAlign = TextAlign.Center,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        else -> {
                            Text(
                                text = qrResult?.message ?: "Não foi possível carregar o QR Code.",
                                style = MaterialTheme.typography.bodySmall,
                                textAlign = TextAlign.Center
                            )
                        }
                    }

                    OutlinedButton(
                        onClick = { loadQrCode() },
                        enabled = !isLoadingQr,
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Atualizar QR Code")
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showQrDialog = false
                        runStatusCheck()
                    },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("Já escaneei")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showQrDialog = false },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("Fechar")
                }
            }
        )
    }

    if (showChatsDialog) {
        GreenApiChatsPickerDialog(
            isLoading = isLoadingChats,
            result = chatsResult,
            supportsMultiSlot = onSelectChatForSlot != null,
            onRefresh = { loadChatsList() },
            onSelectChat = { slot, chat ->
                showChatsDialog = false
                if (onSelectChatForSlot != null) {
                    onSelectChatForSlot(slot, chat.id, chat.name)
                } else {
                    onSelectChatRecipient(chat.id, chat.name)
                }
            },
            onDismiss = { showChatsDialog = false }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GreenApiChatsPickerDialog(
    isLoading: Boolean,
    result: GreenApiChatsResult?,
    supportsMultiSlot: Boolean,
    onRefresh: () -> Unit,
    onSelectChat: (slot: Int, GreenApiChatItem) -> Unit,
    onDismiss: () -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }
    var filterMode by remember { mutableIntStateOf(0) } // 0 = Todos, 1 = Grupos, 2 = Contatos
    var targetSlot by remember { mutableIntStateOf(1) }

    val filteredChats = remember(result, searchQuery, filterMode) {
        val all = result?.chats.orEmpty()
        val byType = when (filterMode) {
            1 -> all.filter { it.isGroup }
            2 -> all.filter { !it.isGroup }
            else -> all
        }
        val query = searchQuery.trim().lowercase()
        if (query.isBlank()) byType
        else byType.filter {
            it.name.lowercase().contains(query) || it.id.lowercase().contains(query)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Escolher Grupo ou Contato") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (supportsMultiSlot) {
                    Text(
                        text = "Salvar seleção em qual destino?",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(
                            1 to "Grupo 1 (Conta 1)",
                            2 to "Grupo 2 (Conta 2)",
                            3 to "3º Grupo"
                        ).forEach { (slot, label) ->
                            FilterChip(
                                selected = targetSlot == slot,
                                onClick = { targetSlot = slot },
                                label = { Text(label) },
                                modifier = Modifier.heightIn(min = 48.dp)
                            )
                        }
                    }
                }
                if (isLoading) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 18.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                        Spacer(modifier = Modifier.width(10.dp))
                        Text("Buscando seus grupos do WhatsApp...", style = MaterialTheme.typography.bodySmall)
                    }
                } else if (result == null || !result.ok) {
                    Text(
                        text = result?.message ?: "Não foi possível buscar sua lista de grupos.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                } else {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                        label = { Text("Filtrar por nome ou número") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf("Todos", "Grupos", "Contatos").forEachIndexed { idx, label ->
                            FilterChip(
                                selected = filterMode == idx,
                                onClick = { filterMode = idx },
                                label = { Text(label) },
                                modifier = Modifier.heightIn(min = 48.dp)
                            )
                        }
                    }

                    if (filteredChats.isEmpty()) {
                        Text(
                            text = if (result.chats.isEmpty()) result.message
                            else "Nenhum resultado para o filtro atual.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 8.dp)
                        )
                    } else {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(260.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            items(filteredChats, key = { it.id }) { chat ->
                                Card(
                                    shape = RoundedCornerShape(10.dp),
                                    colors = CardDefaults.cardColors(
                                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .clickable { onSelectChat(targetSlot, chat) }
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 10.dp, vertical = 10.dp),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            imageVector = if (chat.isGroup) Icons.Filled.Group else Icons.Filled.Person,
                                            contentDescription = if (chat.isGroup) "Grupo" else "Contato",
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(20.dp)
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = chat.name,
                                                style = MaterialTheme.typography.titleSmall,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = chat.id,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                }
            }
        },
        confirmButton = {
            OutlinedButton(
                onClick = onRefresh,
                enabled = !isLoading,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Atualizar")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text("Fechar")
            }
        }
    )
}
