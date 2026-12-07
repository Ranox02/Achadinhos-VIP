package com.example.data.network

import android.util.Log
import com.example.data.model.ShopeeDiscoverySort
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.roundToLong

data class ResolvedShopeeOffer(
    val resolvedProductUrl: String,
    val affiliateUrl: String,
    val title: String?,
    val imageUrl: String?,
    val currentPrice: Double?,
    val originalPrice: Double?,
    val discountPercent: Long?,
    val commissionPercent: Double?,
    val usedOfficialOpenApi: Boolean,
    val note: String? = null
)

data class ItemConversionStats(
    val purchasesCount: Long,
    val netCommission: Double
)

data class ConversionReportSyncResult(
    val success: Boolean,
    val statsByItemId: Map<Long, ItemConversionStats> = emptyMap(),
    val totalPurchases: Long = 0L,
    val totalCommission: Double = 0.0,
    val message: String = ""
)

data class DiscoveredShopeeOffer(
    val itemId: Long,
    val shopId: Long,
    val title: String,
    val productUrl: String,
    val affiliateUrl: String,
    val imageUrl: String,
    val currentPrice: Double,
    val originalPrice: Double,
    val discountPercent: Long,
    val commissionPercent: Double,
    val salesCount: Long = 0L,
    val ratingStar: Double = 0.0,
    val accountSlot: Int = 1
)

data class ShopeeDiscoveryResult(
    val success: Boolean,
    val offers: List<DiscoveredShopeeOffer> = emptyList(),
    val message: String = ""
)

class ShopeeAffiliateService(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .followRedirects(true)
        .followSslRedirects(false)
        .addNetworkInterceptor { chain ->
            val request = chain.request()
            val url = request.url
            if (!url.scheme.equals("https", ignoreCase = true) ||
                !UrlSecurityValidator.isAllowedShopeeUrl(url.toString()) ||
                !UrlSecurityValidator.isSafeResolvedAddress(url.host)
            ) {
                throw IOException("Conexão bloqueada por segurança: apenas URLs públicas HTTPS da Shopee são permitidas.")
            }
            chain.proceed(request)
        }
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()
) {
    companion object {
        private const val TAG = "ShopeeAffiliateService"
        private const val OPEN_API_GRAPHQL = "https://open-api.affiliate.shopee.com.br/graphql"
    }

    /**
     * Resolves short links (shp.ee / s.shopee.com.br), extracts real product metadata when
     * accessible, calls Shopee Affiliate Open API GraphQL if AppId+Secret are configured,
     * and builds a valid Shopee affiliate tracking link for [preferredSlot].
     */
    suspend fun resolveAndBuildAffiliateLink(
        rawUrl: String,
        affiliateId: String,
        affiliateId2: String = "",
        subId: String,
        shopeeAppId: String,
        shopeeAppId2: String = "",
        shopeeAppSecret: String,
        shopeeAppSecret2: String = "",
        preferredSlot: Int = 1
    ): ResolvedShopeeOffer = withContext(Dispatchers.IO) {
        val cleanedUrl = UrlSecurityValidator.upgradeToHttps(rawUrl)
        if (!UrlSecurityValidator.isAllowedShopeeUrl(cleanedUrl)) {
            return@withContext ResolvedShopeeOffer(
                resolvedProductUrl = cleanedUrl,
                affiliateUrl = cleanedUrl,
                title = null,
                imageUrl = null,
                currentPrice = null,
                originalPrice = null,
                discountPercent = null,
                commissionPercent = null,
                usedOfficialOpenApi = false,
                note = "URL inválida ou não pertencente à Shopee."
            )
        }
        val initialHost = UrlSecurityValidator.extractNormalizedHost(cleanedUrl)
        if (!UrlSecurityValidator.isSafeResolvedAddress(initialHost)) {
            return@withContext ResolvedShopeeOffer(
                resolvedProductUrl = cleanedUrl,
                affiliateUrl = cleanedUrl,
                title = null,
                imageUrl = null,
                currentPrice = null,
                originalPrice = null,
                discountPercent = null,
                commissionPercent = null,
                usedOfficialOpenApi = false,
                note = "Endereço de destino bloqueado por segurança."
            )
        }

        var finalUrl = cleanedUrl
        var extractedTitle: String? = null
        var extractedImage: String? = null
        var extractedPrice: Double? = null
        var extractedOriginalPrice: Double? = null

        // 1. Follow redirects & fetch OpenGraph / JSON-LD metadata from the real Shopee page
        try {
            val request = Request.Builder()
                .url(cleanedUrl)
                .header(
                    "User-Agent",
                    "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
                )
                .header("Accept-Language", "pt-BR,pt;q=0.9,en-US;q=0.8")
                .get()
                .build()

            client.newCall(request).execute().use { response ->
                val resolvedCandidate = stripTrackingQuery(response.request.url.toString())
                if (UrlSecurityValidator.isAllowedShopeeUrl(resolvedCandidate)) {
                    finalUrl = resolvedCandidate
                }
                val body = response.body?.string().orEmpty()
                if (body.isNotBlank()) {
                    extractedTitle = extractMetaContent(body, "og:title")
                        ?.replace(" | Shopee Brasil", "")
                        ?.replace("Compre ", "")
                        ?.trim()
                        ?.takeIf {
                            it.isNotBlank() &&
                                !it.contains("Shopee Brasil", ignoreCase = true) &&
                                !it.contains("Compre Online", ignoreCase = true) &&
                                (!it.contains("Shopee", ignoreCase = true) || it.length > 25)
                        }
                    extractedImage = extractMetaContent(body, "og:image")
                        ?.takeIf { UrlSecurityValidator.isSafeWebNavigationUrl(it) }
                        ?.let { UrlSecurityValidator.upgradeToHttps(it) }
                    val metaPrice = extractMetaContent(body, "product:price:amount")
                        ?: extractMetaContent(body, "og:price:amount")
                        ?: extractJsonLdPrice(body)
                    extractedPrice = metaPrice?.toDoubleOrNull()
                    if (extractedPrice != null && extractedPrice > 0.0) {
                        extractedOriginalPrice = extractedPrice
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Direct metadata fetch fallback: ${e.javaClass.simpleName}")
        }

        // Fallback title extraction directly from Shopee URL slug if page blocked headless fetch
        if (extractedTitle.isNullOrBlank()) {
            extractedTitle = extractTitleFromShopeeUrl(finalUrl)
        }

        // 2. If Shopee Open API credentials are configured, call official GraphQL generateShortLink + productOfferV2
        var officialShortLink: String? = null
        var commissionRate: Double? = null
        var openApiNote: String? = null
        var usedOpenApi = false

        val pair1 = Pair(shopeeAppId.trim(), shopeeAppSecret.trim())
            .takeIf { it.first.isNotBlank() && it.second.isNotBlank() }
        val pair2 = Pair(shopeeAppId2.trim(), shopeeAppSecret2.trim())
            .takeIf { it.first.isNotBlank() && it.second.isNotBlank() }

        val effectiveAffiliateId = if (preferredSlot == 2) {
            affiliateId2.trim().ifBlank { affiliateId.trim() }
        } else {
            affiliateId.trim().ifBlank { affiliateId2.trim() }
        }
        val slotOwnPair = if (preferredSlot == 2) pair2 else pair1
        val apiPairs = if (preferredSlot == 2 && pair2 != null) {
            listOf(pair2)
        } else if (preferredSlot != 2 && pair1 != null) {
            listOf(pair1)
        } else {
            listOfNotNull(pair1, pair2)
        }
        val canUseReturnedOfferLink = slotOwnPair != null || effectiveAffiliateId.isBlank()

        if (apiPairs.isNotEmpty()) {
            for ((appId, secret) in apiPairs) {
                if (usedOpenApi && officialShortLink != null) break

                if (canUseReturnedOfferLink) {
                    val subIds = subId.split(",")
                        .map { it.trim() }
                        .filter { it.matches(Regex("^[a-zA-Z0-9_-]{1,32}$")) }
                        .take(5)
                    val subIdsGraphQl = subIds.joinToString(",") { "\"${escapeGraphQlString(it)}\"" }
                    val shortLinkQuery =
                        "mutation { generateShortLink(input: { originUrl: \"${escapeGraphQlString(finalUrl)}\", subIds: [$subIdsGraphQl] }) { shortLink } }"
                    val shortLinkPayload = JSONObject().put("query", shortLinkQuery).toString()

                    val shortLinkResp = executeSignedGraphQl(
                        payload = shortLinkPayload,
                        appId = appId,
                        appSecret = secret
                    )
                    if (shortLinkResp != null) {
                        val dataObj = shortLinkResp.optJSONObject("data")
                            ?.optJSONObject("generateShortLink")
                        val link = dataObj?.optString("shortLink").orEmpty()
                        if (link.isNotBlank() && UrlSecurityValidator.isAllowedShopeeUrl(link)) {
                            officialShortLink = UrlSecurityValidator.upgradeToHttps(link)
                            usedOpenApi = true
                        } else {
                            val errMsg = shortLinkResp.optJSONArray("errors")?.optJSONObject(0)?.optString("message")
                            if (!errMsg.isNullOrBlank()) {
                                openApiNote = "Shopee API: $errMsg"
                            }
                        }
                    }
                }

                // Try querying productOfferV2 if itemId can be parsed from URL
                val ids = parseShopAndItemIds(finalUrl)
                if (ids != null) {
                    val offerQuery =
                        "query { productOfferV2(itemId: ${ids.second}, shopId: ${ids.first}, limit: 1) { nodes { productName priceMin priceMax commissionRate imageUrl offerLink } } }"
                    val offerPayload = JSONObject().put("query", offerQuery).toString()
                    val offerResp = executeSignedGraphQl(
                        payload = offerPayload,
                        appId = appId,
                        appSecret = secret
                    )
                    val node = offerResp?.optJSONObject("data")
                        ?.optJSONObject("productOfferV2")
                        ?.optJSONArray("nodes")
                        ?.optJSONObject(0)
                    if (node != null) {
                        usedOpenApi = true
                        node.optString("productName").takeIf { it.isNotBlank() }?.let { extractedTitle = it }
                        node.optString("imageUrl")
                            .takeIf { it.isNotBlank() && UrlSecurityValidator.isSafeWebNavigationUrl(it) }
                            ?.let { extractedImage = UrlSecurityValidator.upgradeToHttps(it) }
                        node.optDouble("priceMin", -1.0).takeIf { it > 0.0 }?.let { extractedPrice = it }
                        node.optDouble("priceMax", -1.0).takeIf { it > 0.0 }?.let { extractedOriginalPrice = it }
                        node.optDouble("commissionRate", -1.0).takeIf { it >= 0.0 }?.let {
                            commissionRate = (it * 100.0).coerceIn(0.0, 100.0)
                        }
                        if (canUseReturnedOfferLink) {
                            node.optString("offerLink")
                                .takeIf { it.isNotBlank() && UrlSecurityValidator.isAllowedShopeeUrl(it) }
                                ?.let {
                                    if (officialShortLink.isNullOrBlank()) {
                                        officialShortLink = UrlSecurityValidator.upgradeToHttps(it)
                                    }
                                }
                        }
                    }
                }
            }
        }

        val finalAffiliateUrl = officialShortLink
            ?: buildUniversalAffiliateLink(finalUrl, effectiveAffiliateId, subId.trim())

        val discount = computeDiscountPercent(extractedPrice, extractedOriginalPrice)

        ResolvedShopeeOffer(
            resolvedProductUrl = finalUrl,
            affiliateUrl = finalAffiliateUrl,
            title = extractedTitle,
            imageUrl = extractedImage,
            currentPrice = extractedPrice,
            originalPrice = extractedOriginalPrice,
            discountPercent = discount,
            commissionPercent = commissionRate,
            usedOfficialOpenApi = usedOpenApi,
            note = openApiNote
        )
    }

    fun buildUniversalAffiliateLink(
        productUrl: String,
        affiliateId: String,
        subId: String
    ): String {
        val cleanProduct = stripTrackingQuery(normalizeInputUrl(productUrl))
        val cleanAffiliateId = affiliateId.trim()
        if (cleanAffiliateId.isBlank()) return cleanProduct
        val encodedOrigin = URLEncoder.encode(cleanProduct, "UTF-8")
        val encodedAffiliate = URLEncoder.encode(cleanAffiliateId, "UTF-8")
        val encodedSub = URLEncoder.encode(subId.trim().ifBlank { "afiliabot" }, "UTF-8")
        return "https://s.shopee.com.br/an_redir?origin_link=$encodedOrigin&affiliate_id=$encodedAffiliate&sub_id=$encodedSub"
    }

    fun computeDiscountPercent(currentPrice: Double?, originalPrice: Double?): Long {
        if (currentPrice == null || originalPrice == null) return 0L
        if (originalPrice <= 0.0 || currentPrice >= originalPrice) return 0L
        val pct = (((originalPrice - currentPrice) / originalPrice) * 100.0).roundToLong()
        return pct.coerceIn(0L, 99L)
    }

    fun extractItemIdFromUrl(url: String): Long? = parseShopAndItemIds(url)?.second

    suspend fun fetchConversionReport(
        shopeeAppId: String,
        shopeeAppId2: String = "",
        shopeeAppSecret: String,
        shopeeAppSecret2: String = ""
    ): ConversionReportSyncResult = withContext(Dispatchers.IO) {
        val apiPairs = listOfNotNull(
            Pair(shopeeAppId.trim(), shopeeAppSecret.trim()).takeIf { it.first.isNotBlank() && it.second.isNotBlank() },
            Pair(shopeeAppId2.trim().ifBlank { shopeeAppId.trim() }, shopeeAppSecret2.trim()).takeIf { it.first.isNotBlank() && it.second.isNotBlank() }
        )
        if (apiPairs.isEmpty()) {
            return@withContext ConversionReportSyncResult(
                success = false,
                message = "Configure ao menos um App ID e Chave Secreta da API Shopee na aba Configurar (Opções avançadas) para sincronizar vendas automaticamente."
            )
        }
        val nowSec = System.currentTimeMillis() / 1000L
        val startSec = nowSec - (30L * 24L * 3600L)
        val reportQuery =
            "query { conversionReport(purchaseTimeStart: $startSec, purchaseTimeEnd: $nowSec, limit: 100) { nodes { conversionStatus totalCommission netCommission orders { items { itemId qty itemTotalCommission } } } } }"
        val payload = JSONObject().put("query", reportQuery).toString()

        var lastResp: JSONObject? = null
        var lastErr: String? = null
        for ((appId, secret) in apiPairs) {
            val resp = executeSignedGraphQl(
                payload = payload,
                appId = appId,
                appSecret = secret
            )
            if (resp != null) {
                val errMsg = resp.optJSONArray("errors")?.optJSONObject(0)?.optString("message")
                if (errMsg.isNullOrBlank()) {
                    lastResp = resp
                    break
                } else {
                    lastErr = errMsg
                }
            }
        }

        val resp = lastResp ?: return@withContext ConversionReportSyncResult(
            success = false,
            message = lastErr?.let { "API Shopee: $it" } ?: "Não foi possível conectar à API da Shopee agora."
        )

        val errMsg = resp.optJSONArray("errors")?.optJSONObject(0)?.optString("message")
        if (!errMsg.isNullOrBlank()) {
            return@withContext ConversionReportSyncResult(
                success = false,
                message = "API Shopee: $errMsg"
            )
        }

        val nodes = resp.optJSONObject("data")
            ?.optJSONObject("conversionReport")
            ?.optJSONArray("nodes")

        if (nodes == null || nodes.length() == 0) {
            return@withContext ConversionReportSyncResult(
                success = true,
                message = "Nenhuma nova venda registrada na API Shopee nos últimos 30 dias."
            )
        }

        val statsMap = mutableMapOf<Long, ItemConversionStats>()
        var totalPurchases = 0L
        var totalCommission = 0.0

        for (i in 0 until nodes.length()) {
            val node = nodes.optJSONObject(i) ?: continue
            val orders = node.optJSONArray("orders") ?: continue
            for (o in 0 until orders.length()) {
                val order = orders.optJSONObject(o) ?: continue
                val items = order.optJSONArray("items") ?: continue
                for (itIdx in 0 until items.length()) {
                    val item = items.optJSONObject(itIdx) ?: continue
                    val itemId = item.optLong("itemId", 0L)
                    val qty = item.optLong("qty", 1L).coerceAtLeast(1L)
                    val comm = item.optDouble("itemTotalCommission", 0.0).coerceAtLeast(0.0)
                    totalPurchases += qty
                    totalCommission += comm
                    if (itemId > 0L) {
                        val prev = statsMap[itemId]
                        statsMap[itemId] = ItemConversionStats(
                            purchasesCount = (prev?.purchasesCount ?: 0L) + qty,
                            netCommission = (prev?.netCommission ?: 0.0) + comm
                        )
                    }
                }
            }
        }

        ConversionReportSyncResult(
            success = true,
            statsByItemId = statsMap,
            totalPurchases = totalPurchases,
            totalCommission = totalCommission,
            message = "Sincronizado: $totalPurchases compra(s) confirmada(s) na API Shopee!"
        )
    }

    suspend fun discoverTopOffers(
        affiliateId: String,
        affiliateId2: String = "",
        subId: String,
        shopeeAppId: String,
        shopeeAppId2: String = "",
        shopeeAppSecret: String,
        shopeeAppSecret2: String = "",
        keyword: String = "",
        sortMode: ShopeeDiscoverySort = ShopeeDiscoverySort.TOP_SALES,
        minDiscountPercent: Long = 0L,
        filterByMinDiscount: Boolean = false,
        limit: Int = 15
    ): ShopeeDiscoveryResult = discoverTopOffersForAccount(
        accountSlot = 1,
        affiliateId = affiliateId.trim().ifBlank { affiliateId2.trim() },
        subId = subId,
        shopeeAppId = shopeeAppId.trim().ifBlank { shopeeAppId2.trim() },
        shopeeAppSecret = shopeeAppSecret.trim().ifBlank { shopeeAppSecret2.trim() },
        fallbackApiPairs = listOfNotNull(
            Pair(shopeeAppId2.trim().ifBlank { shopeeAppId.trim() }, shopeeAppSecret2.trim())
                .takeIf { it.first.isNotBlank() && it.second.isNotBlank() }
        ),
        keyword = keyword,
        sortMode = sortMode,
        minDiscountPercent = minDiscountPercent,
        filterByMinDiscount = filterByMinDiscount,
        desiredCount = limit,
        startPage = 1
    )

    suspend fun discoverTopOffersForAccount(
        accountSlot: Int,
        affiliateId: String,
        subId: String,
        shopeeAppId: String,
        shopeeAppSecret: String,
        fallbackApiPairs: List<Pair<String, String>> = emptyList(),
        keyword: String = "",
        sortMode: ShopeeDiscoverySort = ShopeeDiscoverySort.TOP_SALES,
        minDiscountPercent: Long = 0L,
        filterByMinDiscount: Boolean = false,
        excludeItemIds: Set<Long> = emptySet(),
        excludeUrls: Set<String> = emptySet(),
        desiredCount: Int = 12,
        startPage: Int = 1
    ): ShopeeDiscoveryResult = withContext(Dispatchers.IO) {
        val ownPair = Pair(shopeeAppId.trim(), shopeeAppSecret.trim())
            .takeIf { it.first.isNotBlank() && it.second.isNotBlank() }
        val cleanAffiliateId = affiliateId.trim()
        val usingOwnCredentials = ownPair != null
        val queryPairs = when {
            ownPair != null -> listOf(ownPair)
            cleanAffiliateId.isNotBlank() -> fallbackApiPairs.filter { it.first.isNotBlank() && it.second.isNotBlank() }
            else -> emptyList()
        }

        if (queryPairs.isEmpty()) {
            return@withContext ShopeeDiscoveryResult(
                success = false,
                message = "Configure o App ID e a Chave Secreta da API Shopee (Conta $accountSlot) em Configurar → Opções avançadas."
            )
        }

        val cleanKeyword = keyword.trim().take(80)
        val targetCount = desiredCount.coerceIn(1, 30)
        val pageLimit = 20
        val maxPagesToScan = 4
        val collected = mutableListOf<DiscoveredShopeeOffer>()
        val seenItemIds = excludeItemIds.toMutableSet()
        val seenUrls = excludeUrls.map { it.lowercase() }.toMutableSet()
        var anyPageSucceeded = false
        var lastError: String? = null
        var rawParsedCount = 0

        for (pageOffset in 0 until maxPagesToScan) {
            if (collected.size >= targetCount) break
            val pageNumber = (startPage.coerceAtLeast(1) + pageOffset)
            val args = buildList {
                if (cleanKeyword.isNotBlank()) {
                    add("keyword: \"${escapeGraphQlString(cleanKeyword)}\"")
                }
                add("listType: 0")
                add("sortType: ${sortMode.sortTypeCode}")
                add("page: $pageNumber")
                add("limit: $pageLimit")
            }.joinToString(", ")

            val query =
                "query { productOfferV2($args) { nodes { itemId shopId productName price priceMin priceMax priceDiscountRate commissionRate sales ratingStar imageUrl productLink offerLink } } }"
            val payload = JSONObject().put("query", query).toString()

            var successResp: JSONObject? = null
            for ((appId, secret) in queryPairs) {
                val resp = executeSignedGraphQl(
                    payload = payload,
                    appId = appId,
                    appSecret = secret
                )
                if (resp != null) {
                    val errMsg = resp.optJSONArray("errors")?.optJSONObject(0)?.optString("message")
                    if (errMsg.isNullOrBlank()) {
                        successResp = resp
                        break
                    } else {
                        lastError = errMsg
                    }
                }
            }

            if (successResp == null) continue
            anyPageSucceeded = true

            val nodes = successResp.optJSONObject("data")
                ?.optJSONObject("productOfferV2")
                ?.optJSONArray("nodes")

            val parsedPage = parseProductOfferV2Nodes(
                nodes = nodes,
                affiliateId = cleanAffiliateId,
                affiliateId2 = "",
                subId = subId,
                accountSlot = accountSlot,
                forceUniversalLink = !usingOwnCredentials && cleanAffiliateId.isNotBlank()
            )
            rawParsedCount += parsedPage.size

            for (offer in parsedPage) {
                if (filterByMinDiscount && minDiscountPercent > 0L && offer.discountPercent < minDiscountPercent) {
                    continue
                }
                val normUrl = offer.productUrl.substringBefore("?").lowercase()
                if ((offer.itemId > 0L && seenItemIds.contains(offer.itemId)) || seenUrls.contains(normUrl)) {
                    continue
                }
                if (offer.itemId > 0L) seenItemIds.add(offer.itemId)
                seenUrls.add(normUrl)
                collected.add(offer)
                if (collected.size >= targetCount) break
            }

            if (parsedPage.isEmpty()) break
        }

        if (!anyPageSucceeded) {
            return@withContext ShopeeDiscoveryResult(
                success = false,
                message = lastError?.let { "API Shopee (Conta $accountSlot): $it" }
                    ?: "Não foi possível buscar ofertas para a Conta $accountSlot na API Shopee."
            )
        }

        val sorted = if (filterByMinDiscount && minDiscountPercent > 0L) {
            collected
        } else {
            collected.sortedByDescending { it.discountPercent >= minDiscountPercent }
        }

        val message = when {
            rawParsedCount == 0 ->
                if (cleanKeyword.isNotBlank()) "Nenhuma oferta encontrada na Shopee para \"$cleanKeyword\"."
                else "Nenhuma oferta retornada pela API Shopee no momento."
            sorted.isEmpty() ->
                "Nenhuma oferta inédita atingiu o desconto mínimo de $minDiscountPercent% para a Conta $accountSlot."
            else ->
                "Conta $accountSlot: ${sorted.size} oferta(s) pronta(s)!"
        }

        ShopeeDiscoveryResult(
            success = true,
            offers = sorted,
            message = message
        )
    }

    internal data class ProductOfferRawNode(
        val itemId: Long,
        val shopId: Long,
        val productName: String,
        val productLink: String,
        val offerLink: String,
        val imageUrl: String,
        val priceMin: Double?,
        val priceSingle: Double?,
        val priceMax: Double?,
        val priceDiscountRate: Long,
        val commissionRate: Double,
        val salesCount: Long,
        val ratingStar: Double
    )

    internal fun parseProductOfferV2Nodes(
        nodes: JSONArray?,
        affiliateId: String,
        affiliateId2: String = "",
        subId: String = "afiliabot_wpp",
        accountSlot: Int = 1,
        forceUniversalLink: Boolean = false
    ): List<DiscoveredShopeeOffer> {
        if (nodes == null || nodes.length() == 0) return emptyList()
        val rawNodes = ArrayList<ProductOfferRawNode>(nodes.length())
        for (i in 0 until nodes.length()) {
            val node = nodes.optJSONObject(i) ?: continue
            rawNodes.add(
                ProductOfferRawNode(
                    itemId = node.optLong("itemId", 0L),
                    shopId = node.optLong("shopId", 0L),
                    productName = node.optString("productName", ""),
                    productLink = node.optString("productLink", ""),
                    offerLink = node.optString("offerLink", ""),
                    imageUrl = node.optString("imageUrl", ""),
                    priceMin = node.optDouble("priceMin", -1.0).takeIf { !it.isNaN() && it > 0.0 },
                    priceSingle = node.optDouble("price", -1.0).takeIf { !it.isNaN() && it > 0.0 },
                    priceMax = node.optDouble("priceMax", -1.0).takeIf { !it.isNaN() && it > 0.0 },
                    priceDiscountRate = node.optLong("priceDiscountRate", 0L),
                    commissionRate = node.optDouble("commissionRate", 0.0).takeIf { !it.isNaN() && it >= 0.0 } ?: 0.0,
                    salesCount = node.optLong("sales", 0L),
                    ratingStar = node.optDouble("ratingStar", 0.0).takeIf { !it.isNaN() && it >= 0.0 } ?: 0.0
                )
            )
        }
        return parseProductOfferRawNodes(
            nodes = rawNodes,
            affiliateId = affiliateId,
            affiliateId2 = affiliateId2,
            subId = subId,
            accountSlot = accountSlot,
            forceUniversalLink = forceUniversalLink
        )
    }

    internal fun parseProductOfferRawNodes(
        nodes: List<ProductOfferRawNode>,
        affiliateId: String,
        affiliateId2: String = "",
        subId: String = "afiliabot_wpp",
        accountSlot: Int = 1,
        forceUniversalLink: Boolean = false
    ): List<DiscoveredShopeeOffer> {
        if (nodes.isEmpty()) return emptyList()
        val effectiveAffiliateId = affiliateId.trim().ifBlank { affiliateId2.trim() }
        val results = mutableListOf<DiscoveredShopeeOffer>()

        for (node in nodes) {
            val itemId = node.itemId
            val shopId = node.shopId
            val title = node.productName.trim()
            if (title.isBlank()) continue

            val rawProductLink = node.productLink.trim()
            val fallbackProductUrl = if (shopId > 0L && itemId > 0L) {
                "https://shopee.com.br/product/$shopId/$itemId"
            } else {
                ""
            }
            val candidateProductUrl = UrlSecurityValidator.upgradeToHttps(
                rawProductLink.ifBlank { fallbackProductUrl }
            )
            if (!UrlSecurityValidator.isAllowedShopeeUrl(candidateProductUrl)) continue
            val productUrl = stripTrackingQuery(candidateProductUrl)

            val rawOfferLink = node.offerLink.trim()
            val upgradedOfferLink = UrlSecurityValidator.upgradeToHttps(rawOfferLink)
            val affiliateUrl = if (!forceUniversalLink &&
                upgradedOfferLink.isNotBlank() &&
                UrlSecurityValidator.isAllowedShopeeUrl(upgradedOfferLink)
            ) {
                upgradedOfferLink
            } else {
                buildUniversalAffiliateLink(productUrl, effectiveAffiliateId, subId.trim())
            }

            val rawImage = node.imageUrl.trim()
            val imageUrl = if (rawImage.isNotBlank() && UrlSecurityValidator.isSafeWebNavigationUrl(rawImage)) {
                UrlSecurityValidator.upgradeToHttps(rawImage)
            } else {
                ""
            }

            val currentPrice = node.priceMin ?: node.priceSingle ?: continue
            val priceMax = node.priceMax?.takeIf { it >= currentPrice }
            val rawDiscountRate = node.priceDiscountRate.coerceIn(0L, 99L)

            val computedFromRange = if (priceMax != null && priceMax > currentPrice) {
                computeDiscountPercent(currentPrice, priceMax)
            } else {
                0L
            }
            val discountPercent = maxOf(rawDiscountRate, computedFromRange).coerceIn(0L, 99L)
            val originalPrice = when {
                priceMax != null && priceMax > currentPrice -> priceMax
                discountPercent in 1L..98L ->
                    ((currentPrice / (1.0 - discountPercent / 100.0)) * 100.0).roundToLong() / 100.0
                else -> currentPrice
            }

            val rawComm = node.commissionRate.coerceAtLeast(0.0)
            val commissionPercent = if (rawComm in 0.0..1.0) {
                (rawComm * 100.0).coerceIn(0.0, 100.0)
            } else {
                rawComm.coerceIn(0.0, 100.0)
            }

            val salesCount = node.salesCount.coerceAtLeast(0L)
            val ratingStar = node.ratingStar.coerceAtLeast(0.0)

            results.add(
                DiscoveredShopeeOffer(
                    itemId = itemId,
                    shopId = shopId,
                    title = title.take(240),
                    productUrl = productUrl,
                    affiliateUrl = affiliateUrl,
                    imageUrl = imageUrl,
                    currentPrice = currentPrice,
                    originalPrice = originalPrice,
                    discountPercent = discountPercent,
                    commissionPercent = commissionPercent,
                    salesCount = salesCount,
                    ratingStar = ratingStar,
                    accountSlot = if (accountSlot == 2) 2 else 1
                )
            )
        }
        return results
    }

    private fun executeSignedGraphQl(
        payload: String,
        appId: String,
        appSecret: String
    ): JSONObject? {
        return try {
            val timestamp = (System.currentTimeMillis() / 1000L).toString()
            val signatureInput = "$appId$timestamp$payload$appSecret"
            val signature = sha256Hex(signatureInput)
            val authHeader = "SHA256 Credential=$appId, Timestamp=$timestamp, Signature=$signature"

            val request = Request.Builder()
                .url(OPEN_API_GRAPHQL)
                .header("Authorization", authHeader)
                .header("Content-Type", "application/json")
                .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()

            client.newCall(request).execute().use { response ->
                val raw = response.body?.string().orEmpty()
                if (raw.isBlank()) null else JSONObject(raw)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Shopee Open API request failed: ${e.javaClass.simpleName}")
            null
        }
    }

    private fun sha256Hex(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { String.format(Locale.ROOT, "%02x", it) }
    }

    private fun normalizeInputUrl(raw: String): String {
        return UrlSecurityValidator.upgradeToHttps(raw)
    }

    private fun stripTrackingQuery(url: String): String {
        return try {
            val uri = java.net.URI(url)
            val path = uri.rawPath.orEmpty()
            val scheme = uri.scheme ?: "https"
            val host = uri.host ?: return url
            // Keep clean product path without old third-party utm params
            if (path.contains("-i.")) {
                "$scheme://$host$path"
            } else {
                url
            }
        } catch (_: Exception) {
            url
        }
    }

    private fun extractTitleFromShopeeUrl(url: String): String? {
        return try {
            val path = java.net.URI(url).path.orEmpty().trim('/')
            if (!path.contains("-i.")) return null
            val beforeIds = path.substringBefore("-i.")
            if (beforeIds.isBlank()) return null
            val cleaned = beforeIds.replace("-", " ").replace("_", " ").trim()
            if (cleaned.length >= 4) cleaned else null
        } catch (_: Exception) {
            null
        }
    }

    private fun parseShopAndItemIds(url: String): Pair<Long, Long>? {
        val dashMatch = Regex("-i\\.(\\d+)\\.(\\d+)").find(url)
        if (dashMatch != null) {
            val shopId = dashMatch.groupValues[1].toLongOrNull()
            val itemId = dashMatch.groupValues[2].toLongOrNull()
            if (shopId != null && itemId != null) return shopId to itemId
        }
        val pathMatch = Regex("/product/(\\d+)/(\\d+)").find(url)
        if (pathMatch != null) {
            val shopId = pathMatch.groupValues[1].toLongOrNull()
            val itemId = pathMatch.groupValues[2].toLongOrNull()
            if (shopId != null && itemId != null) return shopId to itemId
        }
        return null
    }

    private fun extractMetaContent(html: String, propertyName: String): String? {
        val regex1 = Regex(
            """<meta[^>]+(?:property|name)=["']${Regex.escape(propertyName)}["'][^>]+content=["']([^"']+)["']""",
            RegexOption.IGNORE_CASE
        )
        val regex2 = Regex(
            """<meta[^>]+content=["']([^"']+)["'][^>]+(?:property|name)=["']${Regex.escape(propertyName)}["']""",
            RegexOption.IGNORE_CASE
        )
        return (regex1.find(html)?.groupValues?.getOrNull(1)
            ?: regex2.find(html)?.groupValues?.getOrNull(1))
            ?.replace("&amp;", "&")
            ?.replace("&quot;", "\"")
            ?.trim()
    }

    private fun extractJsonLdPrice(html: String): String? {
        val match = Regex(""""price"\s*:\s*"?([0-9]+(?:\.[0-9]+)?)"?""").find(html)
        return match?.groupValues?.getOrNull(1)
    }

    private fun escapeGraphQlString(value: String): String {
        return value
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\r", "")
            .replace("\n", "")
    }
}
