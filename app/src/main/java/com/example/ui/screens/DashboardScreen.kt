package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.ChatBubbleOutline
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.LocalOffer
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.ShoppingBag
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.R
import com.example.data.model.AntiBanProfile
import com.example.data.model.BotConfig
import com.example.data.model.DispatchLog
import com.example.data.model.ProductStatus
import com.example.data.model.ShopeeDiscoverySettings
import com.example.data.model.ShopeeDiscoverySort
import com.example.data.model.TrackedProduct
import com.example.data.model.UiState
import com.example.data.model.WhatsappChannelMode
import com.example.data.network.DiscoveredShopeeOffer
import com.example.ui.components.ShopeeAutoDiscoveryCard
import com.example.ui.viewmodel.ShopeeDiscoveryUiState
import java.text.NumberFormat
import java.util.Locale

@Composable
fun DashboardScreen(
    botConfigState: UiState<BotConfig>,
    productsState: UiState<List<TrackedProduct>>,
    logsState: UiState<List<DispatchLog>>,
    isScanning: Boolean,
    isReplenishingReserve: Boolean = false,
    aiGeneratingProductId: String?,
    discoverySettings: ShopeeDiscoverySettings,
    discoveryState: ShopeeDiscoveryUiState,
    hasShopeeApiConfigured: Boolean,
    hasAccount2Configured: Boolean = false,
    onToggleBot: (Boolean) -> Unit,
    onScanNow: () -> Unit,
    onToggleAutoDiscover: (Boolean) -> Unit,
    onDiscoveryKeywordChange: (String) -> Unit,
    onDiscoveryKeyword2Change: (String) -> Unit = {},
    onDiscoverySortChange: (ShopeeDiscoverySort) -> Unit,
    onReplenishReserveNow: () -> Unit = {},
    onDiscoverOffersNow: () -> Unit,
    onAddDiscoveredOffer: (DiscoveredShopeeOffer) -> Unit,
    onSendDiscoveredOffer: (DiscoveredShopeeOffer) -> Unit,
    onAddProductClick: () -> Unit,
    onEditProduct: (TrackedProduct) -> Unit,
    onDeleteProduct: (String) -> Unit,
    onToggleAutoSend: (TrackedProduct) -> Unit,
    onSendWhatsApp: (TrackedProduct) -> Unit,
    onGenerateAiCopy: (TrackedProduct) -> Unit,
    onAskGeminiAboutProduct: (TrackedProduct) -> Unit,
    onOpenSettings: () -> Unit
) {
    val config = (botConfigState as? UiState.Success)?.data ?: BotConfig()
    val products = (productsState as? UiState.Success)?.data.orEmpty()
    val logs = (logsState as? UiState.Success)?.data.orEmpty()
    val targetHits = products.count { it.productStatus == ProductStatus.TARGET_HIT }
    val reservedSlot1 = products.count { it.productStatus == ProductStatus.RESERVED && it.effectiveAccountSlot == 1 }
    val reservedSlot2 = products.count { it.productStatus == ProductStatus.RESERVED && it.effectiveAccountSlot == 2 }
    var productToDelete by remember { mutableStateOf<TrackedProduct?>(null) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("dashboard_list"),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            BotCommandHeroCard(
                config = config,
                trackedCount = products.size,
                targetHitCount = targetHits,
                dispatchCount = logs.size,
                isScanning = isScanning,
                onToggleBot = onToggleBot,
                onScanNow = onScanNow
            )
        }

        item {
            ShopeeAutoDiscoveryCard(
                discoverySettings = discoverySettings,
                discoveryState = discoveryState,
                hasShopeeApiConfigured = hasShopeeApiConfigured,
                hasAccount2Configured = hasAccount2Configured,
                reservedCountSlot1 = reservedSlot1,
                reservedCountSlot2 = reservedSlot2,
                isReplenishingReserve = isReplenishingReserve,
                intervalMinutes = config.effectiveIntervalMinutes,
                onToggleAutoDiscover = onToggleAutoDiscover,
                onKeywordChange = onDiscoveryKeywordChange,
                onKeyword2Change = onDiscoveryKeyword2Change,
                onSortModeChange = onDiscoverySortChange,
                onReplenishReserveNow = onReplenishReserveNow,
                onDiscoverNow = onDiscoverOffersNow,
                onAddOfferToRadar = onAddDiscoveredOffer,
                onSendOfferToWhatsApp = onSendDiscoveredOffer,
                onOpenSettings = onOpenSettings
            )
        }

        val hasAffiliate = config.affiliateId.isNotBlank() ||
            config.affiliateId2.isNotBlank() ||
            config.shopeeAppId.isNotBlank() ||
            config.shopeeAppId2.isNotBlank()
        val hasProduct = products.isNotEmpty()
        val hasSent = logs.isNotEmpty()
        if (!hasAffiliate || !hasProduct || !hasSent) {
            item {
                QuickStartChecklistCard(
                    hasAffiliate = hasAffiliate,
                    hasProduct = hasProduct,
                    hasSent = hasSent,
                    onOpenSettings = onOpenSettings,
                    onAddProductClick = onAddProductClick
                )
            }
        }

        if (productsState is UiState.Loading) {
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator()
                }
            }
        } else if (productsState is UiState.Error) {
            item {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = productsState.message,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
        } else if (products.isEmpty()) {
            item {
                EmptyRadarCard(onAddProductClick = onAddProductClick)
            }
        } else {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Produtos Monitorados (${products.size})",
                        style = MaterialTheme.typography.titleLarge
                    )
                    Text(
                        text = "Meta: ≥${config.minDiscountPercent}% desc.",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
            }

            items(products, key = { it.id }) { product ->
                TrackedProductCard(
                    product = product,
                    showAccountBadge = hasAccount2Configured || product.effectiveAccountSlot == 2 || product.productStatus == ProductStatus.RESERVED,
                    intervalMinutes = config.effectiveIntervalMinutes,
                    isGeneratingCopy = aiGeneratingProductId == product.id,
                    onToggleAutoSend = { onToggleAutoSend(product) },
                    onSendWhatsApp = { onSendWhatsApp(product) },
                    onGenerateAiCopy = { onGenerateAiCopy(product) },
                    onAskGemini = { onAskGeminiAboutProduct(product) },
                    onEdit = { onEditProduct(product) },
                    onDelete = { productToDelete = product }
                )
            }
        }
    }

    productToDelete?.let { product ->
        AlertDialog(
            onDismissRequest = { productToDelete = null },
            title = {
                Text(
                    text = "Excluir Produto do Radar?",
                    style = MaterialTheme.typography.titleLarge
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Tem certeza que deseja remover este produto do seu radar?",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = product.title,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                    Text(
                        text = "O monitoramento de preços e os envios automáticos para este item serão encerrados.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteProduct(product.id)
                        productToDelete = null
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    ),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("Sim, Excluir")
                }
            },
            dismissButton = {
                OutlinedButton(
                    onClick = { productToDelete = null },
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                    ),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("Cancelar")
                }
            }
        )
    }
}

@Composable
private fun BotCommandHeroCard(
    config: BotConfig,
    trackedCount: Int,
    targetHitCount: Int,
    dispatchCount: Int,
    isScanning: Boolean,
    onToggleBot: (Boolean) -> Unit,
    onScanNow: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Surface(
                        color = if (config.botEnabled) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.size(42.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Filled.Bolt,
                                contentDescription = null,
                                tint = if (config.botEnabled) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
                    }
                    Column {
                        Text(
                            text = if (config.botEnabled) {
                                stringResource(id = R.string.bot_active_label)
                            } else {
                                stringResource(id = R.string.bot_paused_label)
                            },
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.Bold
                        )
                        val profileShort = if (config.antiBanProfile == AntiBanProfile.AGED_CHIP) {
                            "Chip +1 mês"
                        } else {
                            "Chip Novo"
                        }
                        val scheduleLabel = if (config.botEnabled) {
                            "Anti-ban a cada ${config.effectiveIntervalMinutes} min ($profileShort)"
                        } else {
                            "${config.channelMode.displayName} • Pausado"
                        }
                        Text(
                            text = scheduleLabel,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Switch(
                    checked = config.botEnabled,
                    onCheckedChange = onToggleBot,
                    modifier = Modifier.testTag("bot_master_switch")
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                HeroStatBox(
                    label = "No Radar",
                    value = trackedCount.toString(),
                    accent = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f)
                )
                HeroStatBox(
                    label = "Ofertas Alvo",
                    value = targetHitCount.toString(),
                    accent = MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier.weight(1f)
                )
                HeroStatBox(
                    label = "Envios",
                    value = dispatchCount.toString(),
                    accent = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.weight(1f)
                )
            }

            Button(
                onClick = onScanNow,
                enabled = !isScanning,
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                ),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .testTag("scan_now_button")
            ) {
                if (isScanning) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        color = MaterialTheme.colorScheme.onPrimary,
                        strokeWidth = 2.dp
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Rastreando preços na Shopee...",
                        textAlign = TextAlign.Center
                    )
                } else {
                    Icon(
                        imageVector = Icons.Filled.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(id = R.string.scan_now),
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }
}

@Composable
private fun HeroStatBox(
    label: String,
    value: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(14.dp),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.headlineSmall,
                color = accent,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun QuickStartChecklistCard(
    hasAffiliate: Boolean,
    hasProduct: Boolean,
    hasSent: Boolean,
    onOpenSettings: () -> Unit,
    onAddProductClick: () -> Unit
) {
    val completedCount = listOf(hasAffiliate, hasProduct, hasSent).count { it }
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f)
        ),
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Primeiros passos ($completedCount/3)",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Toque para fazer",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }

            ChecklistStepRow(
                done = hasAffiliate,
                title = "1. Colocar seu ID de Afiliado Shopee",
                onClick = onOpenSettings
            )
            ChecklistStepRow(
                done = hasProduct,
                title = "2. Colar o link do 1º produto da Shopee",
                onClick = onAddProductClick
            )
            ChecklistStepRow(
                done = hasSent,
                title = "3. Enviar uma oferta no WhatsApp",
                onClick = if (hasProduct) null else onAddProductClick
            )
        }
    }
}

@Composable
private fun ChecklistStepRow(
    done: Boolean,
    title: String,
    onClick: (() -> Unit)?
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null && !done) Modifier.clickable(onClick = onClick) else Modifier)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = if (done) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked,
                contentDescription = null,
                tint = if (done) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp)
            )
            Text(
                text = title,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = if (done) FontWeight.Normal else FontWeight.SemiBold,
                textDecoration = if (done) TextDecoration.LineThrough else TextDecoration.None,
                color = if (done) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f)
            )
            if (!done && onClick != null) {
                Icon(
                    imageVector = Icons.Filled.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
private fun EmptyRadarCard(onAddProductClick: () -> Unit) {
    Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            val context = LocalContext.current
            AsyncImage(
                model = ImageRequest.Builder(context)
                    .data(R.drawable.img_empty_radar)
                    .crossfade(true)
                    .build(),
                contentDescription = "Radar vazio aguardando produtos da Shopee",
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(170.dp)
                    .clip(RoundedCornerShape(16.dp))
            )
            Text(
                text = "Seu Radar Shopee está pronto",
                style = MaterialTheme.typography.titleLarge
            )
            Text(
                text = "Cole o link de qualquer produto da Shopee para rastrear preço, gerar seu link de afiliado e disparar ofertas no WhatsApp.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Button(
                onClick = onAddProductClick,
                shape = RoundedCornerShape(14.dp),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .testTag("empty_add_product_button")
            ) {
                Icon(Icons.Filled.Add, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(id = R.string.add_product),
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

@Composable
private fun TrackedProductCard(
    product: TrackedProduct,
    showAccountBadge: Boolean,
    intervalMinutes: Long,
    isGeneratingCopy: Boolean,
    onToggleAutoSend: () -> Unit,
    onSendWhatsApp: () -> Unit,
    onGenerateAiCopy: () -> Unit,
    onAskGemini: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val brl = NumberFormat.getCurrencyInstance(Locale.forLanguageTag("pt-BR"))
    val isTargetHit = product.productStatus == ProductStatus.TARGET_HIT
    val isReserved = product.productStatus == ProductStatus.RESERVED
    val isPaused = product.productStatus == ProductStatus.PAUSED

    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("product_card_${product.id}")
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.Top
            ) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.size(72.dp)
                ) {
                    if (product.imageUrl.isNotBlank()) {
                        AsyncImage(
                            model = product.imageUrl,
                            contentDescription = product.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Filled.ShoppingBag,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(32.dp)
                            )
                        }
                    }
                }

                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            color = when {
                                isTargetHit -> MaterialTheme.colorScheme.secondaryContainer
                                isReserved -> MaterialTheme.colorScheme.tertiaryContainer
                                isPaused -> MaterialTheme.colorScheme.surfaceVariant
                                else -> MaterialTheme.colorScheme.primaryContainer
                            },
                            shape = RoundedCornerShape(50)
                        ) {
                            Text(
                                text = product.productStatus.label,
                                style = MaterialTheme.typography.labelSmall,
                                color = when {
                                    isTargetHit -> MaterialTheme.colorScheme.onSecondaryContainer
                                    isReserved -> MaterialTheme.colorScheme.onTertiaryContainer
                                    isPaused -> MaterialTheme.colorScheme.onSurfaceVariant
                                    else -> MaterialTheme.colorScheme.onPrimaryContainer
                                },
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }

                        if (showAccountBadge) {
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                shape = RoundedCornerShape(50)
                            ) {
                                Text(
                                    text = "Conta ${product.effectiveAccountSlot}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                        }

                        if (product.discountPercent > 0) {
                            Surface(
                                color = MaterialTheme.colorScheme.primary,
                                shape = RoundedCornerShape(50)
                            ) {
                                Text(
                                    text = "-${product.discountPercent}%",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                        }
                    }

                    Text(
                        text = product.title,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )

                    Row(
                        verticalAlignment = Alignment.Bottom,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = brl.format(product.currentPrice),
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Bold
                        )
                        if (product.originalPrice > product.currentPrice) {
                            Text(
                                text = brl.format(product.originalPrice),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textDecoration = TextDecoration.LineThrough
                            )
                        }
                    }

                    val helperTargetText = when {
                        isReserved -> "Na reserva da Conta ${product.effectiveAccountSlot} • Envia no ciclo de $intervalMinutes min"
                        isTargetHit -> "Preço atingiu a meta! Pronto para enviar."
                        isPaused -> "Monitoramento pausado neste item."
                        product.targetPrice > 0.0 -> "Avisa se baixar para ${brl.format(product.targetPrice)}"
                        else -> "Comissão estimada ~${String.format(Locale.forLanguageTag("pt-BR"), "%.1f", product.commissionPercent)}%"
                    }
                    Text(
                        text = helperTargetText,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (isTargetHit) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (product.generatedCopy.isNotBlank()) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = product.generatedCopy,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilterChip(
                    selected = product.autoSend,
                    onClick = onToggleAutoSend,
                    leadingIcon = {
                        Icon(
                            imageVector = if (product.autoSend) Icons.Filled.NotificationsActive else Icons.Filled.LocalOffer,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    label = {
                        Text(
                            text = if (product.autoSend) "Auto: Ligado" else "Auto: Desligado",
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                )

                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onAskGemini) {
                        Icon(
                            imageVector = Icons.Filled.ChatBubbleOutline,
                            contentDescription = "Personalizar no Chat IA"
                        )
                    }
                    IconButton(onClick = onEdit) {
                        Icon(
                            imageVector = Icons.Filled.Edit,
                            contentDescription = "Editar produto"
                        )
                    }
                    IconButton(onClick = onDelete) {
                        Icon(
                            imageVector = Icons.Filled.DeleteOutline,
                            contentDescription = "Excluir produto",
                            tint = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                FilledTonalButton(
                    onClick = onGenerateAiCopy,
                    enabled = !isGeneratingCopy,
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                    modifier = Modifier
                        .weight(0.9f)
                        .heightIn(min = 50.dp)
                        .testTag("ai_copy_${product.id}")
                ) {
                    if (isGeneratingCopy) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Criando...",
                            textAlign = TextAlign.Center
                        )
                    } else {
                        Icon(Icons.Filled.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(id = R.string.generate_ai_copy),
                            textAlign = TextAlign.Center
                        )
                    }
                }

                Button(
                    onClick = onSendWhatsApp,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    ),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                    modifier = Modifier
                        .weight(1.4f)
                        .heightIn(min = 50.dp)
                        .testTag("send_whatsapp_${product.id}")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Send,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(id = R.string.send_whatsapp),
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }
}
