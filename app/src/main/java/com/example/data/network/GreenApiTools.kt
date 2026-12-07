package com.example.data.network

import android.util.Base64
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

data class ParsedGreenApiCredentials(
    val apiUrl: String = "",
    val instanceId: String = "",
    val apiToken: String = ""
) {
    val hasAnyField: Boolean
        get() = apiUrl.isNotBlank() || instanceId.isNotBlank() || apiToken.isNotBlank()
}

enum class GreenApiInstanceState(
    val raw: String,
    val labelPt: String,
    val isConnected: Boolean
) {
    AUTHORIZED("authorized", "WhatsApp conectado e pronto!", true),
    NOT_AUTHORIZED("notAuthorized", "WhatsApp ainda não conectado (falta QR Code ou Código)", false),
    STARTING("starting", "Instância iniciando na Green-API (aguarde ~30s)", false),
    SLEEP_MODE("sleepMode", "Instância em espera (reconecte pelo WhatsApp)", false),
    BLOCKED("blocked", "Instância ou número bloqueado pela Green-API", false),
    YELLOW_CARD("yellowCard", "Alerta de limite/spam (Yellow Card) na conta", false),
    UNKNOWN("unknown", "Status desconhecido", false);

    companion object {
        fun fromRaw(raw: String): GreenApiInstanceState {
            return entries.firstOrNull { it.raw.equals(raw.trim(), ignoreCase = true) } ?: UNKNOWN
        }
    }
}

data class GreenApiStatusResult(
    val ok: Boolean,
    val state: GreenApiInstanceState = GreenApiInstanceState.UNKNOWN,
    val message: String,
    val suggestedApiUrl: String? = null
)

data class GreenApiQrResult(
    val ok: Boolean,
    val alreadyLogged: Boolean = false,
    val pngBytes: ByteArray? = null,
    val message: String,
    val suggestedApiUrl: String? = null
)

data class GreenApiAuthCodeResult(
    val ok: Boolean,
    val code: String = "",
    val message: String,
    val suggestedApiUrl: String? = null
)

data class GreenApiChatItem(
    val id: String,
    val name: String,
    val isGroup: Boolean
)

data class GreenApiChatsResult(
    val ok: Boolean,
    val chats: List<GreenApiChatItem> = emptyList(),
    val message: String,
    val suggestedApiUrl: String? = null
)

object GreenApiTools {
    private const val TAG = "GreenApiTools"
    const val DEFAULT_API_URL = "https://api.green-api.com"
    val INSTANCE_ID_REGEX = Regex("^[a-zA-Z0-9_-]{1,64}$")
    val TOKEN_REGEX = Regex("^[a-zA-Z0-9_.=-]{8,256}$")

    private val FULL_URL_REGEX = Regex(
        "(https?://[a-zA-Z0-9.-]+(?::\\d+)?)/waInstance([a-zA-Z0-9_-]+)/[a-zA-Z0-9_-]+/([a-zA-Z0-9_.=-]{8,256})",
        RegexOption.IGNORE_CASE
    )
    private val ANY_GREEN_URL_REGEX = Regex(
        "https?://[a-zA-Z0-9.-]*green-?api\\.com(?::\\d+)?(?:/[^\\s\"'`,;)]*)?",
        RegexOption.IGNORE_CASE
    )
    private val JSON_OR_KV_URL_REGEX = Regex(
        """(?i)(?:apiUrl|mediaUrl|url)\s*[:=]\s*["']?(https?://[^\s"',;}\]]+)["']?"""
    )
    private val JSON_OR_KV_ID_REGEX = Regex(
        """(?i)(?:idInstance|instanceId|id_instance)\s*[:=]\s*["']?([a-zA-Z0-9_-]{4,64})["']?"""
    )
    private val JSON_OR_KV_TOKEN_REGEX = Regex(
        """(?i)(?:apiTokenInstance|apiToken|tokenInstance|token)\s*[:=]\s*["']?([a-zA-Z0-9_.=-]{8,256})["']?"""
    )

    fun parseGreenApiCredentials(rawInput: String): ParsedGreenApiCredentials {
        val text = rawInput.trim()
        if (text.isBlank()) return ParsedGreenApiCredentials()

        var extractedUrl = ""
        var extractedId = ""
        var extractedToken = ""

        FULL_URL_REGEX.find(text)?.let { match ->
            extractedUrl = normalizeBaseApiUrl(match.groupValues[1])
            extractedId = match.groupValues[2].trim()
            extractedToken = match.groupValues[3].trim()
        }

        if (extractedUrl.isBlank()) {
            JSON_OR_KV_URL_REGEX.find(text)?.let { match ->
                val rawUrl = match.groupValues[1].trim()
                if (!rawUrl.contains("media.", ignoreCase = true)) {
                    extractedUrl = normalizeBaseApiUrl(rawUrl)
                }
            }
        }
        if (extractedUrl.isBlank()) {
            val urls = ANY_GREEN_URL_REGEX.findAll(text)
                .map { it.value.trim().trimEnd('.', ',', ';', '"', '\'') }
                .filter { !it.contains("console.green-api.com", ignoreCase = true) && !it.contains("media.", ignoreCase = true) }
                .toList()
            if (urls.isNotEmpty()) {
                extractedUrl = normalizeBaseApiUrl(urls.first())
            }
        }

        if (extractedId.isBlank()) {
            JSON_OR_KV_ID_REGEX.find(text)?.let { match ->
                extractedId = match.groupValues[1].trim()
            }
        }
        if (extractedToken.isBlank()) {
            JSON_OR_KV_TOKEN_REGEX.find(text)?.let { match ->
                extractedToken = match.groupValues[1].trim()
            }
        }

        if (extractedId.isBlank() || extractedToken.isBlank()) {
            val tokens = text.split(Regex("[\\s,;\"'`{}\\[\\]]+"))
                .map { it.trim() }
                .filter { it.isNotBlank() && !it.startsWith("http", ignoreCase = true) }

            if (extractedId.isBlank()) {
                extractedId = tokens.firstOrNull { token ->
                    token.matches(Regex("^\\d{6,15}$"))
                }.orEmpty()
            }
            if (extractedToken.isBlank()) {
                extractedToken = tokens.firstOrNull { token ->
                    token != extractedId &&
                        token.matches(Regex("^[a-fA-F0-9]{24,128}$|^[a-zA-Z0-9_.=-]{28,256}$"))
                }.orEmpty()
            }
        }

        if (extractedUrl.isBlank() && extractedId.isNotBlank()) {
            val derivedCluster = deriveClusterApiUrlFromInstanceId(extractedId)
            if (derivedCluster != null) {
                extractedUrl = derivedCluster
            }
        }

        return ParsedGreenApiCredentials(
            apiUrl = extractedUrl,
            instanceId = extractedId,
            apiToken = extractedToken
        )
    }

    fun normalizeBaseApiUrl(rawUrl: String): String {
        val trimmed = rawUrl.trim().trimEnd('/')
        if (trimmed.isBlank()) return DEFAULT_API_URL
        val withoutWaInstance = trimmed.replace(Regex("/waInstance.*$", RegexOption.IGNORE_CASE), "")
        val upgraded = UrlSecurityValidator.upgradeToHttps(withoutWaInstance).trimEnd('/')
        return upgraded.ifBlank { DEFAULT_API_URL }
    }

    fun deriveClusterApiUrlFromInstanceId(instanceId: String): String? {
        val clean = instanceId.trim()
        if (!clean.matches(Regex("^\\d{8,14}$"))) return null
        val prefix = clean.take(4)
        return when {
            prefix.startsWith("71") || prefix.startsWith("110") || prefix.startsWith("31") ->
                "https://$prefix.api.greenapi.com"
            else -> null
        }
    }

    fun rawCandidateBaseUrls(rawUrl: String, instanceId: String): List<String> {
        val primary = normalizeBaseApiUrl(rawUrl)
        val candidates = linkedSetOf(primary)
        val isDefaultOrBlank = rawUrl.trim().isBlank() ||
            primary.equals(DEFAULT_API_URL, ignoreCase = true) ||
            primary.equals("https://api.greenapi.com", ignoreCase = true)
        if (isDefaultOrBlank) {
            deriveClusterApiUrlFromInstanceId(instanceId)?.let { clusterUrl ->
                candidates.add(clusterUrl)
                candidates.add(clusterUrl.replace(".api.greenapi.com", ".api.green-api.com"))
            }
        } else if (primary.contains(".api.green-api.com", ignoreCase = true)) {
            candidates.add(primary.replace(".api.green-api.com", ".api.greenapi.com"))
        } else if (primary.contains(".api.greenapi.com", ignoreCase = true)) {
            candidates.add(primary.replace(".api.greenapi.com", ".api.green-api.com"))
        }
        return candidates.filter { url ->
            if (!url.startsWith("https://", ignoreCase = true)) return@filter false
            val host = try {
                java.net.URI(url).host?.lowercase()?.trim()?.trimEnd('.').orEmpty()
            } catch (_: Exception) {
                ""
            }
            host.isNotBlank() && !UrlSecurityValidator.isBlockedHostOrIp(host)
        }
    }

    fun candidateBaseUrls(rawUrl: String, instanceId: String): List<String> {
        return resolveSafeCandidateUrlsOrError(rawUrl, instanceId).first
    }

    fun resolveSafeCandidateUrlsOrError(rawUrl: String, instanceId: String): Pair<List<String>, String?> {
        val rawCandidates = rawCandidateBaseUrls(rawUrl, instanceId)
        if (rawCandidates.isEmpty()) {
            return emptyList<String>() to "O apiUrl da Green-API deve ser um endereço público com https:// (ex: https://7103.api.greenapi.com)."
        }

        val safeUrls = ArrayList<String>(rawCandidates.size)
        var sawBlockedHostOrIp = false
        var sawDnsFailure = false

        for (url in rawCandidates) {
            if (!UrlSecurityValidator.isPublicHttpsUrl(url)) {
                sawBlockedHostOrIp = true
                continue
            }
            val host = UrlSecurityValidator.extractNormalizedHost(url)
            if (UrlSecurityValidator.isBlockedHostOrIp(host)) {
                sawBlockedHostOrIp = true
                continue
            }
            try {
                val addresses = java.net.InetAddress.getAllByName(host)
                if (addresses.isNotEmpty() && UrlSecurityValidator.isSafeResolvedAddress(host)) {
                    safeUrls.add(url)
                } else {
                    sawBlockedHostOrIp = true
                }
            } catch (_: Exception) {
                sawDnsFailure = true
            }
        }

        if (safeUrls.isNotEmpty()) {
            return safeUrls to null
        }

        val errorMsg = when {
            sawDnsFailure && !sawBlockedHostOrIp ->
                "Não foi possível encontrar o servidor Green-API (${normalizeBaseApiUrl(rawUrl)}). Verifique sua conexão com a internet e se o apiUrl está correto."
            else ->
                "Host da Green-API bloqueado por segurança (use um endereço público oficial HTTPS)."
        }
        return emptyList<String>() to errorMsg
    }

    fun validateBasicCredentials(
        rawUrl: String,
        instanceId: String,
        apiToken: String
    ): String? {
        val cleanId = instanceId.trim()
        val cleanToken = apiToken.trim()
        val base = normalizeBaseApiUrl(rawUrl)
        if (cleanId.isBlank()) {
            return "Preencha o idInstance da sua conta Green-API."
        }
        if (!cleanId.matches(INSTANCE_ID_REGEX)) {
            return "idInstance inválido: use apenas letras, números, '-' ou '_'."
        }
        if (cleanToken.isBlank()) {
            return "Preencha o apiTokenInstance da sua conta Green-API."
        }
        if (!cleanToken.matches(TOKEN_REGEX)) {
            return "apiTokenInstance inválido: verifique se não há espaços ou quebras de linha."
        }
        if (!UrlSecurityValidator.isPublicHttpsUrl(base)) {
            return "O apiUrl da Green-API deve começar com https:// e apontar para um domínio público (ex: https://7103.api.greenapi.com)."
        }
        return null
    }

    private fun extractJsonStringField(jsonObjectText: String, fieldName: String): String {
        val regex = Regex(""""${Regex.escape(fieldName)}"\s*:\s*"((?:\\.|[^"\\])*)"""")
        val match = regex.find(jsonObjectText) ?: return ""
        return unescapeJsonString(match.groupValues[1]).trim()
    }

    private fun unescapeJsonString(raw: String): String {
        val sb = StringBuilder(raw.length)
        var i = 0
        while (i < raw.length) {
            val c = raw[i]
            if (c == '\\' && i + 1 < raw.length) {
                when (val next = raw[i + 1]) {
                    '"' -> sb.append('"')
                    '\\' -> sb.append('\\')
                    '/' -> sb.append('/')
                    'n' -> sb.append(' ')
                    'r' -> Unit
                    't' -> sb.append(' ')
                    'u' -> {
                        if (i + 5 < raw.length) {
                            val code = raw.substring(i + 2, i + 6).toIntOrNull(16)
                            if (code != null) {
                                sb.append(code.toChar())
                                i += 4
                            }
                        }
                    }
                    else -> sb.append(next)
                }
                i += 2
            } else {
                sb.append(c)
                i++
            }
        }
        return sb.toString()
    }

    fun translateHttpError(code: Int, rawBody: String, apiToken: String): String {
        val masked = if (apiToken.isNotBlank()) rawBody.replace(apiToken, "***") else rawBody
        val extractedMessage = (
            extractJsonStringField(masked, "message")
                .ifBlank { extractJsonStringField(masked, "error") }
                .ifBlank { extractJsonStringField(masked, "invokeStatus") }
                .ifBlank { masked.replace(Regex("[{}\"]"), " ").replace(Regex("\\s+"), " ").trim() }
            ).take(160)

        val lower = masked.lowercase()
        return when (code) {
            400 -> when {
                lower.contains("chatid") || lower.contains("phone") ->
                    "Número ou ID de grupo inválido. Use 'Buscar Meus Grupos' para escolher direto da lista."
                lower.contains("already") || lower.contains("logged") ->
                    "Este WhatsApp já está conectado na Green-API."
                else ->
                    "Dados inválidos (HTTP 400)${if (extractedMessage.isNotBlank()) ": $extractedMessage" else "."}"
            }
            401, 403 ->
                "Acesso negado pela Green-API (HTTP $code). Verifique idInstance, apiTokenInstance e se o apiUrl corresponde ao do seu painel (ex: https://7103.api.greenapi.com)."
            404 ->
                "Instância ou endereço não encontrado (HTTP 404). Confira se o apiUrl e o idInstance estão exatos."
            429 ->
                "Muitas requisições seguidas na Green-API (HTTP 429). Aguarde alguns segundos e tente novamente."
            466 -> when {
                lower.contains("notauthorized") || lower.contains("authorized") ->
                    "Seu WhatsApp ainda não está conectado na Green-API! Toque em 'Verificar Conexão / Conectar WhatsApp' para parear."
                lower.contains("quota") || lower.contains("limit") ->
                    "Limite gratuito do plano Developer atingido na Green-API (ou chat não permitido na conta gratuita)."
                else ->
                    "Instância ainda não autorizada ou limite atingido (HTTP 466)${if (extractedMessage.isNotBlank()) ": $extractedMessage" else "."}"
            }
            in 500..599 ->
                "Servidor da Green-API instável no momento (HTTP $code). Tente novamente em instantes."
            else ->
                "Green-API retornou HTTP $code${if (extractedMessage.isNotBlank()) ": $extractedMessage" else "."}"
        }
    }

    suspend fun checkInstanceState(
        client: OkHttpClient,
        rawUrl: String,
        instanceId: String,
        apiToken: String
    ): GreenApiStatusResult = withContext(Dispatchers.IO) {
        val parsed = parseIfFullUrlProvided(rawUrl, instanceId, apiToken)
        val validationError = validateBasicCredentials(parsed.apiUrl, parsed.instanceId, parsed.apiToken)
        if (validationError != null) {
            return@withContext GreenApiStatusResult(ok = false, message = validationError)
        }

        val (candidates, resolveError) = resolveSafeCandidateUrlsOrError(parsed.apiUrl, parsed.instanceId)
        if (candidates.isEmpty()) {
            return@withContext GreenApiStatusResult(
                ok = false,
                message = resolveError ?: "Não foi possível resolver o servidor Green-API."
            )
        }
        val primary = candidates.first()
        var lastError = "Não foi possível consultar a Green-API."

        for ((index, baseUrl) in candidates.withIndex()) {
            val endpoint = "$baseUrl/waInstance${parsed.instanceId}/getStateInstance/${parsed.apiToken}"
            try {
                val request = Request.Builder()
                    .url(endpoint)
                    .header("User-Agent", "AchadinhosVIP/2.0 (Android; Automation)")
                    .get()
                    .build()

                client.newCall(request).execute().use { response ->
                    val body = response.body?.string().orEmpty()
                    if (response.isSuccessful) {
                        val stateRaw = try {
                            JSONObject(body).optString("stateInstance")
                        } catch (_: Exception) {
                            ""
                        }
                        val state = GreenApiInstanceState.fromRaw(stateRaw)
                        val suggested = if (index > 0 || !baseUrl.equals(normalizeBaseApiUrl(rawUrl), ignoreCase = true)) {
                            baseUrl
                        } else {
                            null
                        }
                        val suffix = if (suggested != null) " (Servidor ajustado para $suggested)" else ""
                        return@withContext GreenApiStatusResult(
                            ok = true,
                            state = state,
                            message = "${state.labelPt}$suffix",
                            suggestedApiUrl = suggested
                        )
                    } else {
                        lastError = translateHttpError(response.code, body, parsed.apiToken)
                        if (response.code !in setOf(401, 403, 404, 466) && index == 0) {
                            // Continue probing only on auth/route cluster mismatch or network error
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "getStateInstance failed on $baseUrl: ${e.javaClass.simpleName}")
                lastError = (e.localizedMessage ?: "Falha de rede ao conectar com $baseUrl.")
                    .replace(parsed.apiToken, "***")
            }
        }

        GreenApiStatusResult(
            ok = false,
            message = lastError,
            suggestedApiUrl = if (primary != normalizeBaseApiUrl(rawUrl)) primary else null
        )
    }

    suspend fun fetchQrCode(
        client: OkHttpClient,
        rawUrl: String,
        instanceId: String,
        apiToken: String
    ): GreenApiQrResult = withContext(Dispatchers.IO) {
        val parsed = parseIfFullUrlProvided(rawUrl, instanceId, apiToken)
        val validationError = validateBasicCredentials(parsed.apiUrl, parsed.instanceId, parsed.apiToken)
        if (validationError != null) {
            return@withContext GreenApiQrResult(ok = false, message = validationError)
        }

        val (candidates, resolveError) = resolveSafeCandidateUrlsOrError(parsed.apiUrl, parsed.instanceId)
        if (candidates.isEmpty()) {
            return@withContext GreenApiQrResult(
                ok = false,
                message = resolveError ?: "Não foi possível resolver o servidor Green-API."
            )
        }
        var lastError = "Não foi possível obter o QR Code."

        for ((index, baseUrl) in candidates.withIndex()) {
            val endpoint = "$baseUrl/waInstance${parsed.instanceId}/qr/${parsed.apiToken}"
            try {
                val request = Request.Builder()
                    .url(endpoint)
                    .header("User-Agent", "AchadinhosVIP/2.0 (Android; Automation)")
                    .get()
                    .build()

                client.newCall(request).execute().use { response ->
                    val body = response.body?.string().orEmpty()
                    if (response.isSuccessful) {
                        val json = try {
                            JSONObject(body)
                        } catch (_: Exception) {
                            null
                        }
                        val type = json?.optString("type").orEmpty()
                        val msg = json?.optString("message").orEmpty()
                        val suggested = if (index > 0) baseUrl else null

                        return@withContext when {
                            type.equals("alreadyLogged", ignoreCase = true) -> GreenApiQrResult(
                                ok = true,
                                alreadyLogged = true,
                                message = "Seu WhatsApp já está conectado na Green-API!",
                                suggestedApiUrl = suggested
                            )
                            type.equals("qrCode", ignoreCase = true) && msg.isNotBlank() -> {
                                val cleanBase64 = msg.substringAfter("base64,", msg).trim()
                                val bytes = try {
                                    Base64.decode(cleanBase64, Base64.DEFAULT)
                                } catch (_: Exception) {
                                    null
                                }
                                if (bytes != null && bytes.isNotEmpty()) {
                                    GreenApiQrResult(
                                        ok = true,
                                        pngBytes = bytes,
                                        message = "QR Code pronto! Escaneie pelo WhatsApp → Aparelhos Conectados.",
                                        suggestedApiUrl = suggested
                                    )
                                } else {
                                    GreenApiQrResult(
                                        ok = false,
                                        message = "QR Code recebido em formato inválido. Tente atualizar."
                                    )
                                }
                            }
                            else -> GreenApiQrResult(
                                ok = false,
                                message = msg.ifBlank { "A instância retornou '$type'. Toque em atualizar QR Code." }
                            )
                        }
                    } else {
                        lastError = translateHttpError(response.code, body, parsed.apiToken)
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "qr fetch failed on $baseUrl: ${e.javaClass.simpleName}")
                lastError = (e.localizedMessage ?: "Falha de rede ao gerar QR Code.")
                    .replace(parsed.apiToken, "***")
            }
        }

        GreenApiQrResult(ok = false, message = lastError)
    }

    suspend fun requestAuthorizationCode(
        client: OkHttpClient,
        rawUrl: String,
        instanceId: String,
        apiToken: String,
        phoneNumber: String
    ): GreenApiAuthCodeResult = withContext(Dispatchers.IO) {
        val parsed = parseIfFullUrlProvided(rawUrl, instanceId, apiToken)
        val validationError = validateBasicCredentials(parsed.apiUrl, parsed.instanceId, parsed.apiToken)
        if (validationError != null) {
            return@withContext GreenApiAuthCodeResult(ok = false, message = validationError)
        }

        val digitsOnly = phoneNumber.filter { it.isDigit() }
        val normalizedPhone = when {
            digitsOnly.length in 10..11 && !digitsOnly.startsWith("55") -> "55$digitsOnly"
            else -> digitsOnly
        }
        if (normalizedPhone.length !in 10..15) {
            return@withContext GreenApiAuthCodeResult(
                ok = false,
                message = "Informe o número do SEU WhatsApp com DDD (ex: 11999998888 ou 5511999998888)."
            )
        }

        val (candidates, resolveError) = resolveSafeCandidateUrlsOrError(parsed.apiUrl, parsed.instanceId)
        if (candidates.isEmpty()) {
            return@withContext GreenApiAuthCodeResult(
                ok = false,
                message = resolveError ?: "Não foi possível resolver o servidor Green-API."
            )
        }
        var lastError = "Não foi possível gerar o código de pareamento."

        for ((index, baseUrl) in candidates.withIndex()) {
            val endpoint = "$baseUrl/waInstance${parsed.instanceId}/getAuthorizationCode/${parsed.apiToken}"
            val payload = JSONObject().apply {
                val numeric = normalizedPhone.toLongOrNull()
                if (numeric != null) put("phoneNumber", numeric) else put("phoneNumber", normalizedPhone)
            }
            try {
                val request = Request.Builder()
                    .url(endpoint)
                    .header("Content-Type", "application/json")
                    .header("User-Agent", "AchadinhosVIP/2.0 (Android; Automation)")
                    .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .build()

                client.newCall(request).execute().use { response ->
                    val body = response.body?.string().orEmpty()
                    if (response.isSuccessful) {
                        val json = try {
                            JSONObject(body)
                        } catch (_: Exception) {
                            null
                        }
                        val statusOk = json?.optBoolean("status", false) == true
                        val code = json?.optString("code").orEmpty().trim()
                        val suggested = if (index > 0) baseUrl else null

                        return@withContext if (statusOk && code.isNotBlank()) {
                            GreenApiAuthCodeResult(
                                ok = true,
                                code = code,
                                message = "Código gerado! Digite no seu WhatsApp em Aparelhos Conectados → Conectar com número de telefone.",
                                suggestedApiUrl = suggested
                            )
                        } else {
                            GreenApiAuthCodeResult(
                                ok = false,
                                message = "A Green-API não retornou o código. Verifique se a instância está no estado 'notAuthorized'."
                            )
                        }
                    } else {
                        lastError = translateHttpError(response.code, body, parsed.apiToken)
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "getAuthorizationCode failed on $baseUrl: ${e.javaClass.simpleName}")
                lastError = (e.localizedMessage ?: "Falha de rede ao pedir código de pareamento.")
                    .replace(parsed.apiToken, "***")
            }
        }

        GreenApiAuthCodeResult(ok = false, message = lastError)
    }

    suspend fun fetchChatsAndGroups(
        client: OkHttpClient,
        rawUrl: String,
        instanceId: String,
        apiToken: String
    ): GreenApiChatsResult = withContext(Dispatchers.IO) {
        val parsed = parseIfFullUrlProvided(rawUrl, instanceId, apiToken)
        val validationError = validateBasicCredentials(parsed.apiUrl, parsed.instanceId, parsed.apiToken)
        if (validationError != null) {
            return@withContext GreenApiChatsResult(ok = false, message = validationError)
        }

        val (candidates, resolveError) = resolveSafeCandidateUrlsOrError(parsed.apiUrl, parsed.instanceId)
        if (candidates.isEmpty()) {
            return@withContext GreenApiChatsResult(
                ok = false,
                message = resolveError ?: "Não foi possível resolver o servidor Green-API."
            )
        }
        var lastError = "Não foi possível carregar seus grupos e contatos."

        for ((index, baseUrl) in candidates.withIndex()) {
            val chatsEndpoint = "$baseUrl/waInstance${parsed.instanceId}/getChats/${parsed.apiToken}"
            try {
                val request = Request.Builder()
                    .url(chatsEndpoint)
                    .header("User-Agent", "AchadinhosVIP/2.0 (Android; Automation)")
                    .get()
                    .build()

                client.newCall(request).execute().use { response ->
                    val body = response.body?.string().orEmpty()
                    if (response.isSuccessful) {
                        val contactsNames = fetchContactNamesMap(client, baseUrl, parsed.instanceId, parsed.apiToken)
                        val items = parseChatsArray(body, contactsNames)
                        val suggested = if (index > 0) baseUrl else null
                        val groupCount = items.count { it.isGroup }
                        val contactCount = items.count { !it.isGroup }
                        val summary = if (items.isEmpty()) {
                            "Nenhum chat encontrado ainda. Envie ou receba uma mensagem no seu grupo do WhatsApp e toque em atualizar."
                        } else {
                            "$groupCount grupo(s) e $contactCount contato(s) encontrados."
                        }
                        return@withContext GreenApiChatsResult(
                            ok = true,
                            chats = items,
                            message = summary,
                            suggestedApiUrl = suggested
                        )
                    } else {
                        lastError = translateHttpError(response.code, body, parsed.apiToken)
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "getChats failed on $baseUrl: ${e.javaClass.simpleName}")
                lastError = (e.localizedMessage ?: "Falha de rede ao buscar grupos.")
                    .replace(parsed.apiToken, "***")
            }
        }

        GreenApiChatsResult(ok = false, message = lastError)
    }

    private fun fetchContactNamesMap(
        client: OkHttpClient,
        baseUrl: String,
        instanceId: String,
        apiToken: String
    ): Map<String, String> {
        val contactsEndpoint = "$baseUrl/waInstance$instanceId/getContacts/$apiToken"
        return try {
            val request = Request.Builder()
                .url(contactsEndpoint)
                .header("User-Agent", "AchadinhosVIP/2.0 (Android; Automation)")
                .get()
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return emptyMap()
                val body = response.body?.string().orEmpty()
                val arr = JSONArray(body)
                val map = HashMap<String, String>(arr.length())
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = obj.optString("id").trim()
                    if (id.isBlank()) continue
                    val name = obj.optString("name").trim()
                        .ifBlank { obj.optString("contactName").trim() }
                    if (name.isNotBlank()) {
                        map[id] = name
                    }
                }
                map
            }
        } catch (_: Exception) {
            emptyMap()
        }
    }

    internal fun parseChatsArray(
        rawJsonArray: String,
        fallbackNames: Map<String, String> = emptyMap()
    ): List<GreenApiChatItem> {
        val trimmed = rawJsonArray.trim()
        if (!trimmed.startsWith("[")) return emptyList()

        val objects = splitTopLevelJsonObjects(trimmed)
        val seenIds = HashSet<String>()
        val result = ArrayList<GreenApiChatItem>(objects.size)

        fun addEntry(id: String, rawName: String, type: String) {
            val cleanId = id.trim()
            if (cleanId.isBlank() || !seenIds.add(cleanId)) return
            val lower = cleanId.lowercase()
            if (lower == "status@broadcast" || lower.endsWith("@newsletter")) return
            if (!lower.endsWith("@g.us") && !lower.endsWith("@c.us")) return

            val isGroup = lower.endsWith("@g.us") || type.equals("group", ignoreCase = true)
            val fallbackName = fallbackNames[cleanId].orEmpty()
            val displayName = rawName.trim()
                .ifBlank { fallbackName }
                .ifBlank {
                    if (isGroup) "Grupo WhatsApp (${cleanId.substringBefore("@").takeLast(6)})"
                    else "+${cleanId.substringBefore("@")}"
                }
            result.add(GreenApiChatItem(id = cleanId, name = displayName, isGroup = isGroup))
        }

        for (objText in objects) {
            addEntry(
                id = extractJsonStringField(objText, "id"),
                rawName = extractJsonStringField(objText, "name")
                    .ifBlank { extractJsonStringField(objText, "contactName") },
                type = extractJsonStringField(objText, "type")
            )
        }

        fallbackNames.forEach { (id, name) ->
            if (id.endsWith("@g.us", ignoreCase = true) || id.endsWith("@c.us", ignoreCase = true)) {
                addEntry(
                    id = id,
                    rawName = name,
                    type = if (id.endsWith("@g.us", ignoreCase = true)) "group" else "user"
                )
            }
        }

        return result.sortedWith(
            compareByDescending<GreenApiChatItem> { it.isGroup }
                .thenBy { it.name.lowercase() }
        )
    }

    private fun splitTopLevelJsonObjects(arrayText: String): List<String> {
        val objects = mutableListOf<String>()
        var depth = 0
        var inString = false
        var escaped = false
        var startIdx = -1

        for (i in arrayText.indices) {
            val ch = arrayText[i]
            if (escaped) {
                escaped = false
                continue
            }
            if (ch == '\\' && inString) {
                escaped = true
                continue
            }
            if (ch == '"') {
                inString = !inString
                continue
            }
            if (inString) continue

            if (ch == '{') {
                if (depth == 0) startIdx = i
                depth++
            } else if (ch == '}') {
                if (depth > 0) depth--
                if (depth == 0 && startIdx >= 0) {
                    objects.add(arrayText.substring(startIdx, i + 1))
                    startIdx = -1
                }
            }
        }
        return objects
    }

    internal fun parseIfFullUrlProvided(
        rawUrl: String,
        instanceId: String,
        apiToken: String
    ): ParsedGreenApiCredentials {
        val trimmedUrl = rawUrl.trim()
        val parsedFromUrl = if (trimmedUrl.contains("/waInstance", ignoreCase = true)) {
            parseGreenApiCredentials(trimmedUrl)
        } else {
            ParsedGreenApiCredentials(apiUrl = normalizeBaseApiUrl(trimmedUrl))
        }
        return ParsedGreenApiCredentials(
            apiUrl = parsedFromUrl.apiUrl.ifBlank { DEFAULT_API_URL },
            instanceId = instanceId.trim().ifBlank { parsedFromUrl.instanceId },
            apiToken = apiToken.trim().ifBlank { parsedFromUrl.apiToken }
        )
    }
}
