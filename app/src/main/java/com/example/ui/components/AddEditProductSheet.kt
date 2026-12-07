package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.model.ProductStatus
import com.example.data.model.TrackedProduct
import com.example.data.network.UrlSecurityValidator
import com.example.ui.viewmodel.UrlLookupState
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddEditProductSheet(
    editingProduct: TrackedProduct?,
    urlLookupState: UrlLookupState,
    onAnalyzeUrl: (String) -> Unit,
    onBuildAffiliatePreview: (String) -> String,
    onDismiss: () -> Unit,
    onSave: (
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
    ) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val clipboard = LocalClipboardManager.current

    var productUrl by remember(editingProduct) { mutableStateOf(editingProduct?.productUrl.orEmpty()) }
    var affiliateUrl by remember(editingProduct) { mutableStateOf(editingProduct?.affiliateUrl.orEmpty()) }
    var title by remember(editingProduct) { mutableStateOf(editingProduct?.title.orEmpty()) }
    var imageUrl by remember(editingProduct) { mutableStateOf(editingProduct?.imageUrl.orEmpty()) }
    var category by remember(editingProduct) { mutableStateOf(editingProduct?.category ?: "Eletrônicos") }
    var currentPriceText by remember(editingProduct) {
        mutableStateOf(editingProduct?.currentPrice?.takeIf { it > 0 }?.toString().orEmpty())
    }
    var originalPriceText by remember(editingProduct) {
        mutableStateOf(editingProduct?.originalPrice?.takeIf { it > 0 }?.toString().orEmpty())
    }
    var targetPriceText by remember(editingProduct) {
        mutableStateOf(editingProduct?.targetPrice?.takeIf { it > 0 }?.toString().orEmpty())
    }
    var commissionText by remember(editingProduct) {
        mutableStateOf((editingProduct?.commissionPercent ?: 8.0).toString())
    }
    var autoSend by remember(editingProduct) { mutableStateOf(editingProduct?.autoSend ?: true) }
    var paused by remember(editingProduct) {
        mutableStateOf(editingProduct?.productStatus == ProductStatus.PAUSED)
    }

    var showExtraOptions by remember(editingProduct) { mutableStateOf(editingProduct != null) }
    var copiedAffiliateNotice by remember { mutableStateOf(false) }
    var attemptedSubmit by remember { mutableStateOf(false) }
    var showDiscardConfirmDialog by remember { mutableStateOf(false) }

    LaunchedEffect(urlLookupState.resolved) {
        val resolved = urlLookupState.resolved ?: return@LaunchedEffect
        productUrl = resolved.resolvedProductUrl
        affiliateUrl = resolved.affiliateUrl
        if (!resolved.title.isNullOrBlank()) title = resolved.title
        if (!resolved.imageUrl.isNullOrBlank()) imageUrl = resolved.imageUrl
        resolved.currentPrice?.let { price ->
            if (price > 0.0) {
                currentPriceText = String.format(Locale.US, "%.2f", price)
                if (targetPriceText.isBlank()) {
                    targetPriceText = String.format(Locale.US, "%.2f", price)
                }
            }
        }
        resolved.originalPrice?.let { orig ->
            if (orig > 0.0) originalPriceText = String.format(Locale.US, "%.2f", orig)
        }
        resolved.commissionPercent?.let { comm ->
            commissionText = String.format(Locale.US, "%.1f", comm)
        }
    }

    val categories = listOf("Eletrônicos", "Casa e Cozinha", "Tecnologia", "Moda", "Beleza", "Geral")

    val cleanUrl = productUrl.trim()
    val urlError = when {
        !attemptedSubmit -> null
        cleanUrl.isBlank() -> "Cole o link do produto na Shopee aqui."
        !cleanUrl.startsWith("https://", ignoreCase = true) && !cleanUrl.startsWith("http://", ignoreCase = true) ->
            "O link deve começar com https://"
        !UrlSecurityValidator.isAllowedShopeeUrl(cleanUrl) ->
            "Informe um link oficial da Shopee (ex: shopee.com.br, s.shopee.com.br ou shp.ee)."
        else -> null
    }

    val cleanTitle = title.trim()
    val titleError = when {
        !attemptedSubmit -> null
        cleanTitle.isBlank() -> "Digite o nome ou modelo do produto."
        cleanTitle.length < 3 -> "O nome precisa ter pelo menos 3 letras para identificação."
        else -> null
    }

    val parsedCurrentPrice = currentPriceText.toDoubleOrNull()
    val currentPriceError = when {
        !attemptedSubmit -> null
        currentPriceText.isBlank() -> "Informe o preço atual do produto em R$."
        parsedCurrentPrice == null -> "Digite um número válido para o preço (ex: 79.90)."
        parsedCurrentPrice <= 0.0 -> "O preço deve ser maior que R$ 0,00."
        else -> null
    }

    val parsedTarget = targetPriceText.toDoubleOrNull()
    val targetPriceError = when {
        !attemptedSubmit || targetPriceText.isBlank() -> null
        parsedTarget == null -> "Digite um número válido para o preço alvo (ex: 59.90)."
        parsedTarget <= 0.0 -> "O preço alvo deve ser maior que R$ 0,00."
        else -> null
    }

    val parsedComm = commissionText.toDoubleOrNull()
    val commissionError = when {
        !attemptedSubmit || commissionText.isBlank() -> null
        parsedComm == null -> "Digite uma porcentagem válida (ex: 8.5)."
        parsedComm < 0.0 || parsedComm > 100.0 -> "A porcentagem de comissão deve estar entre 0% e 100%."
        else -> null
    }

    val hasAnyError = urlError != null || titleError != null || currentPriceError != null || targetPriceError != null || commissionError != null
    val isFormDirty = cleanUrl.isNotBlank() || cleanTitle.isNotBlank() || currentPriceText.isNotBlank()

    val handleDismissWithCheck = {
        if (isFormDirty && editingProduct == null) {
            showDiscardConfirmDialog = true
        } else {
            onDismiss()
        }
    }

    ModalBottomSheet(
        onDismissRequest = handleDismissWithCheck,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = if (editingProduct == null) "Adicionar Produto da Shopee" else "Editar Produto",
                style = MaterialTheme.typography.headlineSmall
            )
            Text(
                text = "Cole o link do produto da Shopee. Nós geramos seu link de afiliado e preenchemos o que for possível.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            // PASSO 1: LINK
            Text(
                text = "1. Link do produto",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Bold
            )

            OutlinedTextField(
                value = productUrl,
                onValueChange = {
                    productUrl = it
                    if (affiliateUrl.isBlank() || editingProduct == null) {
                        affiliateUrl = onBuildAffiliatePreview(it)
                    }
                },
                label = { Text("Link da Shopee") },
                placeholder = { Text("https://shopee.com.br/... ou https://s.shopee.com.br/...") },
                isError = urlError != null,
                supportingText = {
                    if (urlError != null) {
                        Text(urlError, color = MaterialTheme.colorScheme.error)
                    } else {
                        Text("Aceita links diretos do app Shopee ou links curtos s.shopee.com.br")
                    }
                },
                singleLine = true,
                leadingIcon = { Icon(Icons.Filled.Link, contentDescription = null) },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("product_url_input")
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilledTonalButton(
                    onClick = {
                        val pasted = clipboard.getText()?.text?.trim().orEmpty()
                        if (pasted.isNotBlank()) {
                            productUrl = pasted
                            if (!UrlSecurityValidator.isAllowedShopeeUrl(UrlSecurityValidator.upgradeToHttps(pasted))) {
                                attemptedSubmit = true
                            } else {
                                affiliateUrl = onBuildAffiliatePreview(pasted)
                                onAnalyzeUrl(pasted)
                            }
                        }
                    },
                    enabled = !urlLookupState.isLoading,
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 50.dp)
                        .testTag("paste_url_button")
                ) {
                    Icon(Icons.Filled.ContentPaste, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Colar Link",
                        textAlign = TextAlign.Center
                    )
                }

                OutlinedButton(
                    onClick = {
                        if (!UrlSecurityValidator.isAllowedShopeeUrl(UrlSecurityValidator.upgradeToHttps(productUrl))) {
                            attemptedSubmit = true
                        }
                        onAnalyzeUrl(productUrl)
                    },
                    enabled = !urlLookupState.isLoading && productUrl.isNotBlank(),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                    ),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 50.dp)
                        .testTag("analyze_url_button")
                ) {
                    if (urlLookupState.isLoading) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Buscando...",
                            textAlign = TextAlign.Center
                        )
                    } else {
                        Icon(Icons.Filled.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Puxar Dados",
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }

            if (urlLookupState.resolved?.usedOfficialOpenApi == true) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.CheckCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "Dados carregados pela API da Shopee!",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.secondary
                    )
                }
            }

            if (!urlLookupState.error.isNullOrBlank()) {
                Text(
                    text = urlLookupState.error,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }

            if (affiliateUrl.isNotBlank()) {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f)
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (copiedAffiliateNotice) "Link copiado!" else "Seu Link de Afiliado pronto:",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.secondary,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = affiliateUrl,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        IconButton(
                            onClick = {
                                clipboard.setText(AnnotatedString(affiliateUrl))
                                copiedAffiliateNotice = true
                            },
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("copy_affiliate_link_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.ContentCopy,
                                contentDescription = "Copiar link de afiliado",
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }

            // PASSO 2: NOME E PREÇO
            Text(
                text = "2. Nome e Preço",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Bold
            )

            OutlinedTextField(
                value = title,
                onValueChange = { title = it },
                label = { Text("Nome do produto") },
                placeholder = { Text("Ex: Fone Bluetooth Sem Fio") },
                isError = titleError != null,
                supportingText = {
                    if (titleError != null) {
                        Text(titleError, color = MaterialTheme.colorScheme.error)
                    } else {
                        Text("Nome que identificará a oferta no radar e nas mensagens")
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("product_title_input")
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = currentPriceText,
                    onValueChange = { currentPriceText = it.replace(",", ".") },
                    label = { Text("Preço hoje (R$)") },
                    placeholder = { Text("Ex: 89.90") },
                    isError = currentPriceError != null,
                    supportingText = {
                        if (currentPriceError != null) {
                            Text(currentPriceError, color = MaterialTheme.colorScheme.error)
                        }
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("product_current_price_input")
                )
                OutlinedTextField(
                    value = targetPriceText,
                    onValueChange = { targetPriceText = it.replace(",", ".") },
                    label = { Text("Avisar se baixar p/ (R$)") },
                    placeholder = { Text("Opcional") },
                    isError = targetPriceError != null,
                    supportingText = {
                        if (targetPriceError != null) {
                            Text(targetPriceError, color = MaterialTheme.colorScheme.error)
                        } else if (parsedTarget != null && parsedCurrentPrice != null && parsedTarget >= parsedCurrentPrice) {
                            Text("Preço alvo igual ou acima do atual avisa de imediato.")
                        }
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("product_target_price_input")
                )
            }

            val currentVal = parsedCurrentPrice ?: 0.0
            if (currentVal > 0.0) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Atalho rápido para preço alvo:",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(
                            "Preço atual" to 1.0,
                            "-10%" to 0.90,
                            "-20%" to 0.80,
                            "-30%" to 0.70
                        ).forEach { (label, factor) ->
                            AssistChip(
                                onClick = {
                                    targetPriceText = String.format(Locale.US, "%.2f", currentVal * factor)
                                },
                                label = { Text(label) }
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Enviar no WhatsApp automaticamente",
                        style = MaterialTheme.typography.titleSmall
                    )
                    Text(
                        text = "Dispara quando o preço baixar até o valor alvo.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = autoSend,
                    onCheckedChange = { autoSend = it }
                )
            }

            // PASSO 3: OPÇÕES EXTRAS (RECOLHÍVEL)
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { showExtraOptions = !showExtraOptions }
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Opções extras (preço antigo, categoria e comissão)",
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.weight(1f)
                    )
                    Icon(
                        imageVector = if (showExtraOptions) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                        contentDescription = null
                    )
                }
            }

            AnimatedVisibility(visible = showExtraOptions) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = "Categoria",
                        style = MaterialTheme.typography.labelLarge
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        categories.forEach { cat ->
                            FilterChip(
                                selected = category == cat,
                                onClick = { category = cat },
                                label = { Text(cat) }
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedTextField(
                            value = originalPriceText,
                            onValueChange = { originalPriceText = it.replace(",", ".") },
                            label = { Text("Preço antigo (R$)") },
                            placeholder = { Text("Ex: 119.90") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = commissionText,
                            onValueChange = { commissionText = it.replace(",", ".") },
                            label = { Text("Sua comissão (%)") },
                            isError = commissionError != null,
                            supportingText = {
                                if (commissionError != null) {
                                    Text(commissionError, color = MaterialTheme.colorScheme.error)
                                }
                            },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }

                    if (editingProduct != null) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Pausar monitoramento deste item",
                                style = MaterialTheme.typography.titleSmall
                            )
                            Switch(
                                checked = paused,
                                onCheckedChange = { paused = it }
                            )
                        }
                    }
                }
            }

            if (attemptedSubmit && hasAnyError) {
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
                                text = "Dados incompletos ou incorretos",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                            Text(
                                text = "Verifique os avisos explicativos em vermelho acima para salvar.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp, bottom = 18.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedButton(
                    onClick = handleDismissWithCheck,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                    ),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 52.dp)
                ) {
                    Text(
                        text = "Cancelar",
                        textAlign = TextAlign.Center
                    )
                }
                Button(
                    onClick = {
                        attemptedSubmit = true
                        val cur = parsedCurrentPrice ?: 0.0
                        if (!hasAnyError && cleanUrl.isNotBlank() && cleanTitle.isNotBlank() && cur > 0.0) {
                            val orig = originalPriceText.toDoubleOrNull() ?: cur
                            val target = parsedTarget ?: cur
                            val comm = parsedComm ?: 8.0
                            onSave(
                                editingProduct?.id,
                                cleanTitle,
                                cleanUrl,
                                affiliateUrl.trim(),
                                imageUrl.trim(),
                                category,
                                cur,
                                orig,
                                target,
                                comm,
                                autoSend,
                                paused
                            )
                            onDismiss()
                        }
                    },
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                    modifier = Modifier
                        .weight(1.25f)
                        .heightIn(min = 52.dp)
                        .testTag("save_product_button")
                ) {
                    Text(
                        text = if (editingProduct == null) "Salvar Produto" else "Atualizar",
                        textAlign = TextAlign.Center
                    )
                }
            }
        }

        if (showDiscardConfirmDialog) {
            AlertDialog(
                onDismissRequest = { showDiscardConfirmDialog = false },
                title = {
                    Text(
                        text = "Descartar produto?",
                        style = MaterialTheme.typography.titleLarge
                    )
                },
                text = {
                    Text(
                        text = "Você já começou a preencher informações para este produto. Deseja realmente sair sem salvar?",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                },
                confirmButton = {
                    Button(
                        onClick = {
                            showDiscardConfirmDialog = false
                            onDismiss()
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError
                        ),
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Text("Sim, Descartar")
                    }
                },
                dismissButton = {
                    OutlinedButton(
                        onClick = { showDiscardConfirmDialog = false },
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                        ),
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Text("Continuar editando")
                    }
                }
            )
        }
    }
}
