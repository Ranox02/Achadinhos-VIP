package com.example.ui.screens

import android.content.Intent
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AdsClick
import androidx.compose.material.icons.filled.AttachMoney
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Insights
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.ShoppingBag
import androidx.compose.material.icons.filled.ShoppingCartCheckout
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import com.example.data.network.UrlSecurityValidator
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.data.model.TrackedProduct
import com.example.data.model.UiState
import java.text.NumberFormat
import java.util.Locale

@Composable
fun PerformanceScreen(
    productsState: UiState<List<TrackedProduct>>,
    isSyncing: Boolean,
    onSyncShopee: () -> Unit,
    onRegisterLinkClick: (TrackedProduct) -> Unit,
    onUpdateMetrics: (productId: String, clicks: Long, purchases: Long, earnedProfit: Double) -> Unit,
    onOpenRadar: () -> Unit
) {
    val context = LocalContext.current
    val brl = remember { NumberFormat.getCurrencyInstance(Locale.forLanguageTag("pt-BR")) }
    var editingMetricsProduct by remember { mutableStateOf<TrackedProduct?>(null) }

    when (productsState) {
        is UiState.Loading -> {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        }

        is UiState.Error -> {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = productsState.message,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyLarge
                )
            }
        }

        is UiState.Success -> {
            val products = productsState.data
            val totalClicks = products.sumOf { it.clicksCount }
            val totalPurchases = products.sumOf { it.purchasesCount }
            val totalEstimatedProfit = products.sumOf { it.estimatedProfit }
            val overallConversion = if (totalClicks > 0L) {
                (totalPurchases.toDouble() / totalClicks.toDouble()) * 100.0
            } else {
                0.0
            }
            val maxProfit = products.maxOfOrNull { it.estimatedProfit }?.coerceAtLeast(1.0) ?: 1.0

            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("performance_list"),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                item {
                    PerformanceSummaryCard(
                        totalClicks = totalClicks,
                        totalPurchases = totalPurchases,
                        totalEstimatedProfit = totalEstimatedProfit,
                        conversionRate = overallConversion,
                        isSyncing = isSyncing,
                        brl = brl,
                        onSyncShopee = onSyncShopee
                    )
                }

                item {
                    Text(
                        text = "Os cliques sobem ao abrir seus links por aqui. Use \"Sincronizar Vendas\" (com a API da Shopee) ou toque em \"Informar Vendas\" em cada produto.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (products.isEmpty()) {
                    item {
                        Card(
                            shape = RoundedCornerShape(20.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surface
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(26.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Insights,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(44.dp)
                                )
                                Text(
                                    text = "Nenhum produto no painel ainda",
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Text(
                                    text = "Adicione produtos na aba Radar para acompanhar os cliques nos seus links, compras confirmadas e a estimativa de lucro.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Button(
                                    onClick = onOpenRadar,
                                    shape = RoundedCornerShape(14.dp),
                                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
                                    modifier = Modifier
                                        .padding(top = 4.dp)
                                        .heightIn(min = 50.dp)
                                ) {
                                    Text("Ir para o Radar")
                                }
                            }
                        }
                    }
                } else {
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Desempenho por Produto",
                                style = MaterialTheme.typography.titleLarge
                            )
                            Text(
                                text = "${products.size} link(s)",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }

                    items(
                        items = products.sortedByDescending { it.estimatedProfit },
                        key = { it.id }
                    ) { product ->
                        ProductPerformanceCard(
                            product = product,
                            maxProfit = maxProfit,
                            brl = brl,
                            onOpenAffiliateLink = {
                                val raw = product.affiliateUrl.ifBlank { product.productUrl }
                                val safeUrl = UrlSecurityValidator.upgradeToHttps(raw)
                                if (UrlSecurityValidator.isPublicHttpsUrl(safeUrl)) {
                                    onRegisterLinkClick(product)
                                    runCatching {
                                        context.startActivity(
                                            Intent(Intent.ACTION_VIEW, safeUrl.toUri()).apply {
                                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                            }
                                        )
                                    }
                                }
                            },
                            onEditMetrics = { editingMetricsProduct = product }
                        )
                    }
                }
            }
        }
    }

    editingMetricsProduct?.let { product ->
        EditMetricsDialog(
            product = product,
            onDismiss = { editingMetricsProduct = null },
            onSave = { clicks, purchases, earned ->
                onUpdateMetrics(product.id, clicks, purchases, earned)
                editingMetricsProduct = null
            }
        )
    }
}

@Composable
private fun PerformanceSummaryCard(
    totalClicks: Long,
    totalPurchases: Long,
    totalEstimatedProfit: Double,
    conversionRate: Double,
    isSyncing: Boolean,
    brl: NumberFormat,
    onSyncShopee: () -> Unit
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
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Estimativa de Lucro Total",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = brl.format(totalEstimatedProfit),
                        style = MaterialTheme.typography.displaySmall,
                        color = MaterialTheme.colorScheme.tertiary,
                        fontWeight = FontWeight.Bold
                    )
                }

                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalAlignment = Alignment.End
                    ) {
                        Text(
                            text = "Conversão",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Text(
                            text = String.format(Locale.forLanguageTag("pt-BR"), "%.1f%%", conversionRate),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                SummaryKpiTile(
                    icon = Icons.Filled.AdsClick,
                    label = "Cliques nos Links",
                    value = totalClicks.toString(),
                    accent = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f)
                )
                SummaryKpiTile(
                    icon = Icons.Filled.ShoppingCartCheckout,
                    label = "Pessoas Compraram",
                    value = totalPurchases.toString(),
                    accent = MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier.weight(1f)
                )
            }

            Button(
                onClick = onSyncShopee,
                enabled = !isSyncing,
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                ),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .testTag("sync_shopee_metrics_button")
            ) {
                if (isSyncing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        color = MaterialTheme.colorScheme.onPrimary,
                        strokeWidth = 2.dp
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Sincronizando vendas...",
                        textAlign = TextAlign.Center
                    )
                } else {
                    Icon(Icons.Filled.Sync, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Sincronizar Vendas Shopee",
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }
}

@Composable
private fun SummaryKpiTile(
    icon: ImageVector,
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
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(22.dp)
            )
            Column {
                Text(
                    text = value,
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun ProductPerformanceCard(
    product: TrackedProduct,
    maxProfit: Double,
    brl: NumberFormat,
    onOpenAffiliateLink: () -> Unit,
    onEditMetrics: () -> Unit
) {
    val profit = product.estimatedProfit
    val progress = (profit / maxProfit).toFloat().coerceIn(0f, 1f)

    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("perf_card_${product.id}")
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.size(54.dp)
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
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = product.title,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${brl.format(product.currentPrice)} • Comissão ${String.format(Locale.forLanguageTag("pt-BR"), "%.1f", product.commissionPercent)}%",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                MetricBox(
                    icon = Icons.Filled.AdsClick,
                    label = "Cliques",
                    value = product.clicksCount.toString(),
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f)
                )
                MetricBox(
                    icon = Icons.Filled.ShoppingCartCheckout,
                    label = "Compraram",
                    value = product.purchasesCount.toString(),
                    tint = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.weight(1f)
                )
                MetricBox(
                    icon = Icons.Filled.AttachMoney,
                    label = "Lucro Est.",
                    value = brl.format(profit),
                    tint = MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier.weight(1.25f)
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Participação no lucro",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "Taxa de conversão: ${String.format(Locale.forLanguageTag("pt-BR"), "%.1f%%", product.conversionRatePercent)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(7.dp)
                        .clip(RoundedCornerShape(50)),
                    color = MaterialTheme.colorScheme.secondary,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onOpenAffiliateLink,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                    ),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 50.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.OpenInBrowser,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Abrir (+1)",
                        textAlign = TextAlign.Center
                    )
                }

                FilledTonalButton(
                    onClick = onEditMetrics,
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                    modifier = Modifier
                        .weight(1.2f)
                        .heightIn(min = 50.dp)
                        .testTag("edit_metrics_${product.id}")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Edit,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Editar Vendas",
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }
}

@Composable
private fun MetricBox(
    icon: ImageVector,
    label: String,
    value: String,
    tint: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
            Text(
                text = value,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun EditMetricsDialog(
    product: TrackedProduct,
    onDismiss: () -> Unit,
    onSave: (clicks: Long, purchases: Long, earnedProfit: Double) -> Unit
) {
    var clicksText by remember(product.id) { mutableStateOf(product.clicksCount.toString()) }
    var purchasesText by remember(product.id) { mutableStateOf(product.purchasesCount.toString()) }
    var earnedText by remember(product.id) {
        mutableStateOf(if (product.earnedProfit > 0.0) product.earnedProfit.toString() else "")
    }
    var attemptedSave by remember { mutableStateOf(false) }
    var showConfirmSaveDialog by remember { mutableStateOf(false) }

    val cleanClicks = clicksText.trim()
    val parsedClicks = cleanClicks.toLongOrNull()
    val clicksError = when {
        !attemptedSave -> null
        cleanClicks.isBlank() -> "Informe o número de cliques no link (ex: 10)."
        parsedClicks == null || parsedClicks < 0L -> "O número de cliques deve ser 0 ou maior."
        else -> null
    }

    val cleanPurchases = purchasesText.trim()
    val parsedPurchases = cleanPurchases.toLongOrNull()
    val purchasesError = when {
        !attemptedSave -> null
        cleanPurchases.isBlank() -> "Informe a quantidade de pessoas que compraram (ex: 2)."
        parsedPurchases == null || parsedPurchases < 0L -> "A quantidade de compras deve ser 0 ou maior."
        else -> null
    }

    val cleanEarned = earnedText.trim()
    val parsedEarned = cleanEarned.toDoubleOrNull()
    val earnedError = when {
        !attemptedSave || cleanEarned.isBlank() -> null
        parsedEarned == null || parsedEarned < 0.0 -> "Digite um valor numérico válido para a comissão em R$ (ex: 25.50)."
        else -> null
    }

    val purchasesWarning = if (parsedClicks != null && parsedPurchases != null && parsedPurchases > parsedClicks && parsedClicks > 0L) {
        "Aviso: Compras ($parsedPurchases) estão maiores que cliques ($parsedClicks)."
    } else null

    val hasErrors = clicksError != null || purchasesError != null || earnedError != null

    val previewPurchases = parsedPurchases ?: 0L
    val autoEstimate = previewPurchases * product.currentPrice * (product.commissionPercent / 100.0)
    val finalProfit = if (parsedEarned != null && parsedEarned > 0.0) parsedEarned else autoEstimate
    val brl = NumberFormat.getCurrencyInstance(Locale.forLanguageTag("pt-BR"))

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "Atualizar Desempenho",
                style = MaterialTheme.typography.titleLarge
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = product.title,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                OutlinedTextField(
                    value = clicksText,
                    onValueChange = { clicksText = it.filter { ch -> ch.isDigit() } },
                    label = { Text("Cliques no link") },
                    isError = clicksError != null,
                    supportingText = {
                        if (clicksError != null) {
                            Text(clicksError, color = MaterialTheme.colorScheme.error)
                        } else {
                            Text("Total de vezes que clicaram no seu link deste produto")
                        }
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("metrics_clicks_input")
                )

                OutlinedTextField(
                    value = purchasesText,
                    onValueChange = { purchasesText = it.filter { ch -> ch.isDigit() } },
                    label = { Text("Quantidade de compras") },
                    isError = purchasesError != null,
                    supportingText = {
                        if (purchasesError != null) {
                            Text(purchasesError, color = MaterialTheme.colorScheme.error)
                        } else if (purchasesWarning != null) {
                            Text(purchasesWarning, color = MaterialTheme.colorScheme.tertiary)
                        } else {
                            Text("Quantidade de pedidos confirmados por esse link")
                        }
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("metrics_purchases_input")
                )

                OutlinedTextField(
                    value = earnedText,
                    onValueChange = { earnedText = it.replace(",", ".") },
                    label = { Text("Comissão exata em R$ (opcional)") },
                    placeholder = { Text("Automático: ${brl.format(autoEstimate)}") },
                    isError = earnedError != null,
                    supportingText = {
                        if (earnedError != null) {
                            Text(earnedError, color = MaterialTheme.colorScheme.error)
                        } else {
                            Text("Deixe em branco para cálculo automático via comissão do produto (${String.format(Locale.forLanguageTag("pt-BR"), "%.1f", product.commissionPercent)}%).")
                        }
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("metrics_profit_input")
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    attemptedSave = true
                    if (!hasErrors && parsedClicks != null && parsedPurchases != null) {
                        showConfirmSaveDialog = true
                    }
                },
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("save_metrics_button")
            ) {
                Text("Salvar")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                colors = ButtonDefaults.textButtonColors(
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                ),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text("Cancelar")
            }
        }
    )

    if (showConfirmSaveDialog) {
        val clicks = parsedClicks ?: 0L
        val purchases = parsedPurchases ?: 0L
        val earned = parsedEarned?.coerceAtLeast(0.0) ?: 0.0

        AlertDialog(
            onDismissRequest = { showConfirmSaveDialog = false },
            title = {
                Text(
                    text = "Confirmar Métricas?",
                    style = MaterialTheme.typography.titleLarge
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Deseja salvar as seguintes métricas para este produto?",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        text = "• Cliques: $clicks\n• Compras: $purchases\n• Lucro estimado: ${brl.format(finalProfit)}",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showConfirmSaveDialog = false
                        onSave(clicks, purchases, earned)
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
}
