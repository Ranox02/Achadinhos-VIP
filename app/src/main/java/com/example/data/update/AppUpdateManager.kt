package com.example.data.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import com.example.data.network.UrlSecurityValidator
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.Timestamp
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import com.google.firebase.storage.StorageException
import com.google.firebase.storage.storage
import com.google.firebase.storage.storageMetadata
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit

class AppUpdateManager(
    private val firestore: FirebaseFirestore
) {
    companion object {
        private const val MAX_APK_BYTES = 150L * 1024L * 1024L

        internal fun sha256Hex(bytes: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
            val hex = StringBuilder(digest.size * 2)
            for (b in digest) {
                hex.append(String.format(Locale.ROOT, "%02x", b))
            }
            return hex.toString()
        }

        internal fun isValidApkArchiveIdentity(
            expectedPackageName: String,
            minimumVersionCode: Long,
            archivePackageName: String?,
            archiveVersionCode: Long,
            expectedCertDigests: Set<String>,
            archiveCertDigests: Set<String>
        ): Boolean {
            if (expectedPackageName.isBlank() || archivePackageName != expectedPackageName) return false
            if (archiveVersionCode < minimumVersionCode) return false
            if (expectedCertDigests.isEmpty() || archiveCertDigests.isEmpty()) return false
            return archiveCertDigests.any { it in expectedCertDigests }
        }

        internal fun isValidCatalogApkIdentity(
            expectedPackageName: String,
            minimumVersionCode: Long,
            archivePackageName: String?,
            archiveVersionCode: Long,
            installedCertDigestsIfPresent: Set<String>,
            archiveCertDigests: Set<String>
        ): Boolean {
            if (expectedPackageName.isBlank() || archivePackageName != expectedPackageName) return false
            if (archiveVersionCode < minimumVersionCode) return false
            if (archiveCertDigests.isEmpty()) return false
            if (installedCertDigestsIfPresent.isNotEmpty()) {
                return archiveCertDigests.any { it in installedCertDigestsIfPresent }
            }
            return true
        }

        internal fun parseGitHubLatestReleaseJson(
            jsonBody: String,
            owner: String,
            repo: String
        ): Result<GitHubLatestApkRelease> {
            return try {
                val trimmed = jsonBody.trim()
                if (!trimmed.startsWith("{")) {
                    return Result.failure(IOException("Resposta inválida do GitHub."))
                }

                val tagName = extractTopLevelJsonString(trimmed, "tag_name").orEmpty().trim()
                val cleanVersion = tagName.removePrefix("v").removePrefix("V").trim().ifBlank { "1.0" }
                val htmlUrl = extractTopLevelJsonString(trimmed, "html_url")
                    ?.trim()
                    ?.takeIf { it.isNotBlank() }
                    ?: "https://github.com/$owner/$repo/releases"
                val releaseNotes = extractTopLevelJsonString(trimmed, "body").orEmpty().trim().take(1500)
                val assetsArrayText = extractTopLevelJsonArray(trimmed, "assets").orEmpty()
                val assetObjects = splitJsonArrayObjects(assetsArrayText)

                var apkUrl: String? = null
                for (assetObj in assetObjects) {
                    val name = extractTopLevelJsonString(assetObj, "name").orEmpty()
                    val url = extractTopLevelJsonString(assetObj, "browser_download_url").orEmpty().trim()
                    if (name.endsWith(".apk", ignoreCase = true) && UrlSecurityValidator.isPublicHttpsUrl(url)) {
                        apkUrl = url
                        break
                    }
                }

                if (apkUrl == null) {
                    Result.failure(
                        IllegalStateException(
                            "O Release '${tagName.ifBlank { "mais recente" }}' de $owner/$repo existe, mas não tem arquivo .apk anexado em Assets. Edite o Release no GitHub e anexe o .apk."
                        )
                    )
                } else {
                    Result.success(
                        GitHubLatestApkRelease(
                            owner = owner,
                            repo = repo,
                            tagName = tagName,
                            versionName = cleanVersion,
                            apkUrl = apkUrl,
                            releaseNotes = releaseNotes,
                            htmlUrl = htmlUrl
                        )
                    )
                }
            } catch (e: Exception) {
                Result.failure(IOException("Não foi possível ler os dados do GitHub: ${e.message ?: "formato inválido"}"))
            }
        }

        internal fun parseGitHubReleasesListJson(
            jsonArrayBody: String,
            owner: String,
            repo: String
        ): Result<GitHubLatestApkRelease> {
            val trimmed = jsonArrayBody.trim()
            if (!trimmed.startsWith("[")) {
                return Result.failure(IOException("Resposta inválida da lista de Releases do GitHub."))
            }
            val objects = splitJsonArrayObjects(trimmed)
            if (objects.isEmpty()) {
                return Result.failure(
                    IllegalStateException(
                        "O repositório $owner/$repo está acessível, mas não tem nenhum Release publicado (apenas Tag ou Rascunho não serve). No GitHub, abra Releases → Draft a new release, anexe o .apk e clique em Publish release."
                    )
                )
            }
            var firstFailure: Throwable? = null
            for (obj in objects) {
                val parsed = parseGitHubLatestReleaseJson(obj, owner, repo)
                if (parsed.isSuccess) return parsed
                if (firstFailure == null) firstFailure = parsed.exceptionOrNull()
            }
            return Result.failure(
                firstFailure ?: IllegalStateException(
                    "Os Releases encontrados em $owner/$repo não possuem nenhum arquivo .apk anexado em Assets."
                )
            )
        }

        private fun extractTopLevelJsonString(objText: String, targetKey: String): String? {
            var i = 0
            var depth = 0
            while (i < objText.length) {
                val ch = objText[i]
                when (ch) {
                    '{' -> {
                        depth++
                        i++
                    }
                    '}' -> {
                        depth--
                        i++
                    }
                    '[' -> {
                        depth++
                        i++
                    }
                    ']' -> {
                        depth--
                        i++
                    }
                    '"' -> {
                        val (strVal, nextIdx) = readJsonString(objText, i)
                        i = nextIdx
                        if (depth == 1) {
                            var j = i
                            while (j < objText.length && objText[j].isWhitespace()) j++
                            if (j < objText.length && objText[j] == ':') {
                                j++
                                while (j < objText.length && objText[j].isWhitespace()) j++
                                if (strVal == targetKey) {
                                    return if (j < objText.length && objText[j] == '"') {
                                        readJsonString(objText, j).first
                                    } else {
                                        null
                                    }
                                }
                            }
                        }
                    }
                    else -> i++
                }
            }
            return null
        }

        private fun extractTopLevelJsonArray(objText: String, targetKey: String): String? {
            var i = 0
            var depth = 0
            while (i < objText.length) {
                val ch = objText[i]
                when (ch) {
                    '{', '[' -> {
                        depth++
                        i++
                    }
                    '}', ']' -> {
                        depth--
                        i++
                    }
                    '"' -> {
                        val (strVal, nextIdx) = readJsonString(objText, i)
                        i = nextIdx
                        if (depth == 1 && strVal == targetKey) {
                            var j = i
                            while (j < objText.length && objText[j].isWhitespace()) j++
                            if (j < objText.length && objText[j] == ':') {
                                j++
                                while (j < objText.length && objText[j].isWhitespace()) j++
                                if (j < objText.length && objText[j] == '[') {
                                    val arrStart = j
                                    var arrDepth = 0
                                    var k = j
                                    while (k < objText.length) {
                                        val c = objText[k]
                                        if (c == '"') {
                                            k = readJsonString(objText, k).second
                                            continue
                                        }
                                        if (c == '[') arrDepth++
                                        else if (c == ']') {
                                            arrDepth--
                                            if (arrDepth == 0) {
                                                return objText.substring(arrStart, k + 1)
                                            }
                                        }
                                        k++
                                    }
                                }
                            }
                        }
                    }
                    else -> i++
                }
            }
            return null
        }

        private fun splitJsonArrayObjects(arrayText: String): List<String> {
            val result = mutableListOf<String>()
            var depth = 0
            var startIdx = -1
            var i = 0
            while (i < arrayText.length) {
                val ch = arrayText[i]
                if (ch == '"') {
                    i = readJsonString(arrayText, i).second
                    continue
                }
                if (ch == '{') {
                    if (depth == 0) startIdx = i
                    depth++
                } else if (ch == '}') {
                    if (depth > 0) depth--
                    if (depth == 0 && startIdx >= 0) {
                        result.add(arrayText.substring(startIdx, i + 1))
                        startIdx = -1
                    }
                }
                i++
            }
            return result
        }

        private fun readJsonString(text: String, quoteStartIdx: Int): Pair<String, Int> {
            val sb = StringBuilder()
            var i = quoteStartIdx + 1
            while (i < text.length) {
                val ch = text[i]
                if (ch == '\\' && i + 1 < text.length) {
                    val next = text[i + 1]
                    when (next) {
                        '"' -> sb.append('"')
                        '\\' -> sb.append('\\')
                        '/' -> sb.append('/')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        else -> sb.append(next)
                    }
                    i += 2
                } else if (ch == '"') {
                    return sb.toString() to (i + 1)
                } else {
                    sb.append(ch)
                    i++
                }
            }
            return sb.toString() to i
        }
    }
    fun observeLatestUpdate(): Flow<AppUpdateInfo?> = callbackFlow {
        val docRef = firestore
            .collection(AppUpdateInfo.COLLECTION_SYSTEM)
            .document(AppUpdateInfo.DOC_APP_UPDATE)

        val listener = docRef.addSnapshotListener { snapshot, error ->
            if (error != null) {
                trySend(null)
                return@addSnapshotListener
            }
            if (snapshot != null && snapshot.exists()) {
                val versionCode = snapshot.getLong("versionCode") ?: 1L
                val versionName = snapshot.getString("versionName") ?: "1.0"
                val apkUrl = snapshot.getString("apkUrl") ?: ""
                val changelog = snapshot.getString("changelog") ?: ""
                val isMandatory = snapshot.getBoolean("isMandatory") ?: false
                val publishedAt = snapshot.getTimestamp("publishedAt")
                val publishedBy = snapshot.getString("publishedBy") ?: ""

                trySend(
                    AppUpdateInfo(
                        versionCode = versionCode,
                        versionName = versionName,
                        apkUrl = apkUrl,
                        changelog = changelog,
                        isMandatory = isMandatory,
                        publishedAt = publishedAt,
                        publishedBy = publishedBy
                    )
                )
            } else {
                trySend(null)
            }
        }
        awaitClose { listener.remove() }
    }

    suspend fun fetchLatestUpdateOnce(): AppUpdateInfo? = withContext(Dispatchers.IO) {
        try {
            val snapshot = firestore
                .collection(AppUpdateInfo.COLLECTION_SYSTEM)
                .document(AppUpdateInfo.DOC_APP_UPDATE)
                .get()
                .await()
            if (snapshot.exists()) {
                AppUpdateInfo(
                    versionCode = snapshot.getLong("versionCode") ?: 1L,
                    versionName = snapshot.getString("versionName") ?: "1.0",
                    apkUrl = snapshot.getString("apkUrl") ?: "",
                    changelog = snapshot.getString("changelog") ?: "",
                    isMandatory = snapshot.getBoolean("isMandatory") ?: false,
                    publishedAt = snapshot.getTimestamp("publishedAt"),
                    publishedBy = snapshot.getString("publishedBy") ?: ""
                )
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    suspend fun publishUpdate(
        versionCode: Long,
        versionName: String,
        apkUrl: String,
        changelog: String,
        isMandatory: Boolean,
        publishedBy: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val normalizedUrl = AppUpdateInfo.normalizeApkDownloadUrl(apkUrl)
            if (!UrlSecurityValidator.isPublicHttpsUrl(normalizedUrl)) {
                return@withContext Result.failure(
                    IllegalArgumentException("Use um link público seguro começando com https://.")
                )
            }
            val data = hashMapOf<String, Any>(
                "versionCode" to versionCode,
                "versionName" to versionName.trim(),
                "apkUrl" to normalizedUrl,
                "changelog" to changelog.trim(),
                "isMandatory" to isMandatory,
                "publishedAt" to Timestamp.now(),
                "publishedBy" to publishedBy.trim()
            )
            firestore.collection(AppUpdateInfo.COLLECTION_SYSTEM)
                .document(AppUpdateInfo.DOC_APP_UPDATE)
                .set(data)
                .await()
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun observeManagedApps(): Flow<List<ManagedAppRelease>> = callbackFlow {
        val listener = firestore
            .collection(ManagedAppRelease.COLLECTION_MANAGED_APPS)
            .orderBy("updatedAt", Query.Direction.DESCENDING)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    trySend(emptyList())
                    return@addSnapshotListener
                }
                val list = snapshot?.documents.orEmpty().mapNotNull { doc ->
                    val pkg = doc.getString("packageName").orEmpty()
                    val name = doc.getString("appName").orEmpty()
                    if (name.isBlank() || pkg.isBlank()) return@mapNotNull null
                    ManagedAppRelease(
                        id = doc.id,
                        appName = name,
                        packageName = pkg,
                        versionCode = doc.getLong("versionCode") ?: 1L,
                        versionName = doc.getString("versionName") ?: "1.0",
                        apkUrl = doc.getString("apkUrl") ?: "",
                        changelog = doc.getString("changelog") ?: "",
                        isMandatory = doc.getBoolean("isMandatory") ?: false,
                        updatedAt = doc.getTimestamp("updatedAt"),
                        updatedBy = doc.getString("updatedBy") ?: ""
                    )
                }
                trySend(list)
            }
        awaitClose { listener.remove() }
    }

    suspend fun saveManagedApp(
        appId: String?,
        appName: String,
        packageName: String,
        versionCode: Long,
        versionName: String,
        apkUrl: String,
        changelog: String,
        isMandatory: Boolean,
        adminEmail: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val cleanName = appName.trim().take(80)
            val cleanPkg = packageName.trim()
            if (cleanName.isBlank()) {
                return@withContext Result.failure(IllegalArgumentException("Informe o nome do aplicativo."))
            }
            if (!ManagedAppRelease.isValidPackageName(cleanPkg)) {
                return@withContext Result.failure(
                    IllegalArgumentException("Informe um ID de pacote válido (ex: com.suaempresa.meuapp).")
                )
            }
            val normalizedUrl = AppUpdateInfo.normalizeApkDownloadUrl(apkUrl)
            if (!UrlSecurityValidator.isPublicHttpsUrl(normalizedUrl)) {
                return@withContext Result.failure(
                    IllegalArgumentException("Use um link público seguro começando com https://.")
                )
            }
            val safeVersionCode = versionCode.coerceIn(1L, 100_000_000L)
            val safeVersionName = versionName.trim().ifBlank { "1.${(safeVersionCode - 1L).coerceAtLeast(0L)}" }.take(32)
            val safeChangelog = changelog.trim().ifBlank {
                "Nova versão v$safeVersionName disponível."
            }.take(2000)

            val docRef = if (!appId.isNullOrBlank()) {
                firestore.collection(ManagedAppRelease.COLLECTION_MANAGED_APPS).document(appId.trim())
            } else {
                firestore.collection(ManagedAppRelease.COLLECTION_MANAGED_APPS).document()
            }

            val data = hashMapOf<String, Any>(
                "appName" to cleanName,
                "packageName" to cleanPkg,
                "versionCode" to safeVersionCode,
                "versionName" to safeVersionName,
                "apkUrl" to normalizedUrl,
                "changelog" to safeChangelog,
                "isMandatory" to isMandatory,
                "updatedAt" to Timestamp.now(),
                "updatedBy" to adminEmail.trim()
            )
            docRef.set(data).await()
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun deleteManagedApp(appId: String): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            if (appId.isBlank()) return@withContext Result.failure(IllegalArgumentException("ID inválido."))
            firestore.collection(ManagedAppRelease.COLLECTION_MANAGED_APPS)
                .document(appId.trim())
                .delete()
                .await()
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun getInstalledVersionCode(context: Context, packageName: String): Long? {
        return try {
            val pm = context.packageManager
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(packageName, 0)
            }
            PackageInfoCompat.getLongVersionCode(info)
        } catch (_: Exception) {
            null
        }
    }

    suspend fun downloadAndInstallApk(
        context: Context,
        apkUrl: String,
        versionCode: Long,
        onProgress: (Float) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        val downloadResult = downloadApkToCache(
            context = context,
            apkUrl = apkUrl,
            fileNamePrefix = "achadinhos_vip_v${versionCode}",
            onProgress = onProgress
        )
        val targetApk = downloadResult.getOrElse { return@withContext Result.failure(it) }

        if (!verifyDownloadedApkIdentity(context, targetApk, context.packageName, versionCode, requireInstalledCertMatch = true)) {
            targetApk.delete()
            return@withContext Result.failure(
                SecurityException("O APK baixado não possui a mesma assinatura digital oficial do aplicativo e foi bloqueado por segurança.")
            )
        }

        withContext(Dispatchers.Main) {
            onProgress(1f)
            triggerPackageInstaller(context, targetApk)
        }

        Result.success(targetApk)
    }

    suspend fun downloadAndInstallCatalogApp(
        context: Context,
        expectedPackageName: String,
        apkUrl: String,
        versionCode: Long,
        onProgress: (Float) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        if (!ManagedAppRelease.isValidPackageName(expectedPackageName)) {
            return@withContext Result.failure(SecurityException("ID de pacote inválido."))
        }
        val requireSameCert = expectedPackageName == context.packageName
        val safePrefix = expectedPackageName.replace(Regex("[^a-zA-Z0-9_]"), "_").take(36)
        val downloadResult = downloadApkToCache(
            context = context,
            apkUrl = apkUrl,
            fileNamePrefix = "${safePrefix}_v${versionCode}",
            onProgress = onProgress
        )
        val targetApk = downloadResult.getOrElse { return@withContext Result.failure(it) }

        if (!verifyDownloadedApkIdentity(context, targetApk, expectedPackageName, versionCode, requireInstalledCertMatch = requireSameCert)) {
            targetApk.delete()
            return@withContext Result.failure(
                SecurityException("O APK baixado não corresponde ao pacote ou assinatura esperada e foi bloqueado por segurança.")
            )
        }

        withContext(Dispatchers.Main) {
            onProgress(1f)
            triggerPackageInstaller(context, targetApk)
        }

        Result.success(targetApk)
    }

    private suspend fun downloadApkToCache(
        context: Context,
        apkUrl: String,
        fileNamePrefix: String,
        onProgress: (Float) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        try {
            val normalizedUrl = AppUpdateInfo.normalizeApkDownloadUrl(apkUrl)
            val bareDriveUrl = normalizedUrl.trimEnd('/').equals("https://drive.google.com", ignoreCase = true)
            if (bareDriveUrl) {
                return@withContext Result.failure(
                    IllegalArgumentException("Nenhum arquivo .apk foi enviado ainda. Na Central ADM, escolha o .apk pelo botão 'Nuvem App' para liberar o download.")
                )
            }
            if (normalizedUrl.contains("drive.google.com/drive/folders", ignoreCase = true)) {
                return@withContext Result.failure(
                    IllegalArgumentException("Você colou o link de uma PASTA do Google Drive. Abra a pasta, toque nos 3 pontinhos do arquivo .apk → Compartilhar → Qualquer pessoa com o link → Copiar link.")
                )
            }
            if (!UrlSecurityValidator.isPublicHttpsUrl(normalizedUrl)) {
                return@withContext Result.failure(
                    SecurityException("Link do APK inválido ou inseguro. É necessário HTTPS público.")
                )
            }
            val host = UrlSecurityValidator.extractNormalizedHost(normalizedUrl)
            if (!UrlSecurityValidator.isSafeResolvedAddress(host)) {
                return@withContext Result.failure(
                    SecurityException("Endereço do servidor de atualização bloqueado por segurança.")
                )
            }

            val apkDir = File(context.cacheDir, "apks").apply { mkdirs() }
            apkDir.listFiles()?.forEach { oldFile ->
                if (oldFile.isFile && oldFile.name.endsWith(".apk")) {
                    oldFile.delete()
                }
            }
            val targetApk = File(apkDir, "${fileNamePrefix}.apk")

            val client = OkHttpClient.Builder()
                .followRedirects(true)
                .followSslRedirects(true)
                .addNetworkInterceptor { chain ->
                    val netReq = chain.request()
                    val netUrl = netReq.url
                    if (!netUrl.scheme.equals("https", ignoreCase = true) ||
                        !UrlSecurityValidator.isSafeResolvedAddress(netUrl.host)
                    ) {
                        throw IOException("Conexão bloqueada por segurança: apenas servidores públicos HTTPS são permitidos.")
                    }
                    chain.proceed(netReq)
                }
                .connectTimeout(30, TimeUnit.SECONDS)
                .readTimeout(120, TimeUnit.SECONDS)
                .build()

            val request = Request.Builder()
                .url(normalizedUrl)
                .header("User-Agent", "AchadinhosVIP-AppUpdater/1.0")
                .build()

            val response = client.newCall(request).execute()
            if (!response.isSuccessful) {
                response.close()
                return@withContext Result.failure(
                    IOException("Servidor retornou erro HTTP ${response.code} ao baixar o APK.")
                )
            }

            val finalUrl = response.request.url
            if (!finalUrl.scheme.equals("https", ignoreCase = true) ||
                !UrlSecurityValidator.isSafeResolvedAddress(finalUrl.host)
            ) {
                response.close()
                return@withContext Result.failure(
                    SecurityException("Redirecionamento inseguro bloqueado.")
                )
            }

            val contentType = response.header("Content-Type").orEmpty().lowercase()
            if (contentType.startsWith("text/html")) {
                response.close()
                val msg = if (normalizedUrl.contains("drive.google.com", ignoreCase = true)) {
                    "O Google Drive abriu uma página HTML em vez do .apk. Confira se o arquivo está como 'Qualquer pessoa com o link' (não 'Restrito') ou use o GitHub Releases."
                } else {
                    "O link informado aponta para uma página web (HTML) e não diretamente para o arquivo .apk. Verifique se o link está público para download direto."
                }
                return@withContext Result.failure(IOException(msg))
            }

            val body = response.body
                ?: return@withContext Result.failure(IOException("Resposta de download vazia."))
            val contentLength = body.contentLength()
            if (contentLength > MAX_APK_BYTES) {
                response.close()
                return@withContext Result.failure(
                    SecurityException("O arquivo APK ultrapassa o limite máximo permitido de 150 MB.")
                )
            }

            body.byteStream().use { input ->
                FileOutputStream(targetApk).use { output ->
                    val buffer = ByteArray(8192)
                    var bytesRead: Long = 0
                    var firstChunkChecked = false
                    var read: Int
                    while (input.read(buffer).also { read = it } != -1) {
                        if (bytesRead + read > MAX_APK_BYTES) {
                            targetApk.delete()
                            return@withContext Result.failure(
                                SecurityException("Download interrompido: o arquivo APK ultrapassou o limite de 150 MB.")
                            )
                        }
                        if (!firstChunkChecked && read >= 2) {
                            firstChunkChecked = true
                            val isZipSignature = buffer[0] == 0x50.toByte() && buffer[1] == 0x4B.toByte()
                            if (!isZipSignature) {
                                targetApk.delete()
                                return@withContext Result.failure(
                                    IOException("O arquivo baixado não é um instalador Android (.apk) válido. Use um link direto do GitHub Releases ou Google Drive público.")
                                )
                            }
                        }
                        output.write(buffer, 0, read)
                        bytesRead += read
                        if (contentLength > 0) {
                            val progress = (bytesRead.toFloat() / contentLength.toFloat()).coerceIn(0f, 1f)
                            withContext(Dispatchers.Main) {
                                onProgress(progress)
                            }
                        }
                    }
                    output.flush()
                }
            }

            if (!targetApk.exists() || targetApk.length() < 1024L) {
                targetApk.delete()
                return@withContext Result.failure(
                    IOException("O arquivo APK baixado está incompleto ou corrompido.")
                )
            }

            Result.success(targetApk)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun verifyDownloadedApkIdentity(
        context: Context,
        apkFile: File,
        expectedPackageName: String,
        minimumVersionCode: Long,
        requireInstalledCertMatch: Boolean
    ): Boolean {
        return try {
            val pm = context.packageManager
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                PackageManager.GET_SIGNING_CERTIFICATES
            } else {
                @Suppress("DEPRECATION")
                PackageManager.GET_SIGNATURES
            }
            val installedInfo: PackageInfo? = try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.getPackageInfo(expectedPackageName, PackageManager.PackageInfoFlags.of(flags.toLong()))
                } else {
                    @Suppress("DEPRECATION")
                    pm.getPackageInfo(expectedPackageName, flags)
                }
            } catch (_: Exception) {
                null
            }
            if (requireInstalledCertMatch && installedInfo == null) return false

            val archiveInfo: PackageInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageArchiveInfo(apkFile.absolutePath, PackageManager.PackageInfoFlags.of(flags.toLong()))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageArchiveInfo(apkFile.absolutePath, flags)
            } ?: return false

            val installedDigests = installedInfo?.let { extractSigningDigests(it) }.orEmpty()
            val archiveDigests = extractSigningDigests(archiveInfo)
            val archiveVersion = PackageInfoCompat.getLongVersionCode(archiveInfo)

            if (requireInstalledCertMatch) {
                isValidApkArchiveIdentity(
                    expectedPackageName = expectedPackageName,
                    minimumVersionCode = minimumVersionCode,
                    archivePackageName = archiveInfo.packageName,
                    archiveVersionCode = archiveVersion,
                    expectedCertDigests = installedDigests,
                    archiveCertDigests = archiveDigests
                )
            } else {
                isValidCatalogApkIdentity(
                    expectedPackageName = expectedPackageName,
                    minimumVersionCode = minimumVersionCode,
                    archivePackageName = archiveInfo.packageName,
                    archiveVersionCode = archiveVersion,
                    installedCertDigestsIfPresent = installedDigests,
                    archiveCertDigests = archiveDigests
                )
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun extractSigningDigests(packageInfo: PackageInfo): Set<String> {
        val signatures: Array<Signature> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signingInfo = packageInfo.signingInfo
            when {
                signingInfo == null -> emptyArray()
                signingInfo.hasMultipleSigners() -> signingInfo.apkContentsSigners
                else -> signingInfo.signingCertificateHistory ?: signingInfo.apkContentsSigners
            }
        } else {
            @Suppress("DEPRECATION")
            packageInfo.signatures ?: emptyArray()
        }
        return signatures.map { sha256Hex(it.toByteArray()) }.toSet()
    }

    fun triggerPackageInstaller(context: Context, apkFile: File) {
        if (!apkFile.exists() || apkFile.length() == 0L) return

        val apkUri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )

        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(apkUri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (!context.packageManager.canRequestPackageInstalls()) {
                val permissionIntent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                    data = Uri.parse("package:${context.packageName}")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                try {
                    context.startActivity(permissionIntent)
                } catch (_: Exception) {
                    context.startActivity(installIntent)
                }
                return
            }
        }

        context.startActivity(installIntent)
    }

    suspend fun fetchLatestGitHubApkRelease(repoInput: String): Result<GitHubLatestApkRelease> = withContext(Dispatchers.IO) {
        val (owner, repo) = AppUpdateInfo.parseGitHubRepo(repoInput)
            ?: return@withContext Result.failure(
                IllegalArgumentException("Informe o repositório do GitHub no formato usuario/repositorio ou https://github.com/usuario/repositorio.")
            )
        val requestedTag = AppUpdateInfo.parseGitHubTag(repoInput)

        try {
            if (!UrlSecurityValidator.isSafeResolvedAddress("api.github.com")) {
                return@withContext Result.failure(SecurityException("Endereço do GitHub bloqueado."))
            }
            val client = OkHttpClient.Builder()
                .followRedirects(true)
                .followSslRedirects(true)
                .addNetworkInterceptor { chain ->
                    val netUrl = chain.request().url
                    if (!netUrl.scheme.equals("https", ignoreCase = true) ||
                        !UrlSecurityValidator.isSafeResolvedAddress(netUrl.host)
                    ) {
                        throw IOException("Redirecionamento bloqueado por segurança.")
                    }
                    chain.proceed(chain.request())
                }
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(20, TimeUnit.SECONDS)
                .build()

            fun getGitHubJson(url: String): Pair<Int, String> {
                val req = Request.Builder()
                    .url(url)
                    .header("Accept", "application/vnd.github+json")
                    .header("User-Agent", "AchadinhosVIP-AppUpdater/1.0")
                    .build()
                client.newCall(req).execute().use { resp ->
                    return resp.code to resp.body?.string().orEmpty()
                }
            }

            // 1. If user pasted .../releases/tag/<tag>, try that exact tag first
            if (requestedTag != null) {
                val (tagCode, tagBody) = getGitHubJson("https://api.github.com/repos/$owner/$repo/releases/tags/$requestedTag")
                if (tagCode in 200..299 && tagBody.isNotBlank()) {
                    return@withContext parseGitHubLatestReleaseJson(tagBody, owner, repo)
                }
            }

            // 2. Try /releases/latest (published non-prerelease)
            val (latestCode, latestBody) = getGitHubJson("https://api.github.com/repos/$owner/$repo/releases/latest")
            if (latestCode in 200..299 && latestBody.isNotBlank()) {
                return@withContext parseGitHubLatestReleaseJson(latestBody, owner, repo)
            }

            // 3. Fallback to /releases?per_page=10 (catches Pre-releases & distinguishes empty Releases from Private/Missing repo)
            if (latestCode == 404) {
                val (listCode, listBody) = getGitHubJson("https://api.github.com/repos/$owner/$repo/releases?per_page=10")
                return@withContext when {
                    listCode in 200..299 -> parseGitHubReleasesListJson(listBody, owner, repo)
                    listCode == 404 -> Result.failure(
                        IllegalStateException(
                            "Repositório $owner/$repo não encontrado ou está Privado. Verifique o nome e deixe o repositório como Público (Public) no GitHub."
                        )
                    )
                    else -> Result.failure(
                        IOException("GitHub retornou erro HTTP $listCode. Verifique se o repositório é público.")
                    )
                }
            }

            Result.failure(
                IOException("GitHub retornou erro HTTP $latestCode. Verifique se o repositório é público.")
            )
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun inspectPickedApkFile(context: Context, uri: Uri): Result<LocalApkMetadata> = withContext(Dispatchers.IO) {
        try {
            val apkDir = File(context.cacheDir, "apks").apply { mkdirs() }
            val targetApk = File(apkDir, "picked_upload.apk")
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(targetApk).use { output ->
                    val buffer = ByteArray(8192)
                    var total = 0L
                    var checked = false
                    var read: Int
                    while (input.read(buffer).also { read = it } != -1) {
                        if (total + read > MAX_APK_BYTES) {
                            targetApk.delete()
                            return@withContext Result.failure(SecurityException("Arquivo ultrapassa o limite de 150 MB."))
                        }
                        if (!checked && read >= 2) {
                            checked = true
                            if (buffer[0] != 0x50.toByte() || buffer[1] != 0x4B.toByte()) {
                                targetApk.delete()
                                return@withContext Result.failure(
                                    IllegalArgumentException("O arquivo escolhido não é um instalador Android (.apk) válido.")
                                )
                            }
                        }
                        output.write(buffer, 0, read)
                        total += read
                    }
                    output.flush()
                }
            } ?: return@withContext Result.failure(IOException("Não foi possível ler o arquivo selecionado."))

            val pm = context.packageManager
            val archiveInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageArchiveInfo(targetApk.absolutePath, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageArchiveInfo(targetApk.absolutePath, 0)
            } ?: run {
                targetApk.delete()
                return@withContext Result.failure(
                    IllegalArgumentException("Não foi possível ler os dados internos desse arquivo .apk.")
                )
            }

            archiveInfo.applicationInfo?.let { appInfo ->
                appInfo.sourceDir = targetApk.absolutePath
                appInfo.publicSourceDir = targetApk.absolutePath
            }
            val label = archiveInfo.applicationInfo?.loadLabel(pm)?.toString()?.trim()
                ?.takeIf { it.isNotBlank() }
                ?: archiveInfo.packageName.substringAfterLast('.')

            val versionCode = PackageInfoCompat.getLongVersionCode(archiveInfo).coerceAtLeast(1L)
            val versionName = archiveInfo.versionName?.trim()?.takeIf { it.isNotBlank() } ?: "1.0"

            Result.success(
                LocalApkMetadata(
                    appName = label,
                    packageName = archiveInfo.packageName.orEmpty(),
                    versionCode = versionCode,
                    versionName = versionName,
                    cachedFilePath = targetApk.absolutePath
                )
            )
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun prepareOwnAppApkForShare(context: Context, versionName: String): Result<File> = withContext(Dispatchers.IO) {
        try {
            val sourcePath = context.applicationInfo?.sourceDir
                ?: return@withContext Result.failure(IOException("APK do app não encontrado neste dispositivo."))
            val sourceFile = File(sourcePath)
            if (!sourceFile.exists() || !sourceFile.canRead()) {
                return@withContext Result.failure(IOException("Não foi possível acessar o APK instalado."))
            }
            val apkDir = File(context.cacheDir, "apks").apply { mkdirs() }
            val safeVer = versionName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            val destFile = File(apkDir, "AchadinhosVIP_v$safeVer.apk")
            FileInputStream(sourceFile).use { input ->
                FileOutputStream(destFile).use { output ->
                    input.copyTo(output)
                }
            }
            Result.success(destFile)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun uploadApkToFirebaseStorage(
        apkFile: File,
        packageName: String,
        versionCode: Long,
        onProgress: (Float) -> Unit
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            if (!apkFile.exists() || !apkFile.canRead() || apkFile.length() < 1024L) {
                return@withContext Result.failure(
                    IllegalArgumentException("Arquivo .apk inválido ou não encontrado no celular.")
                )
            }
            if (apkFile.length() > MAX_APK_BYTES) {
                return@withContext Result.failure(
                    SecurityException("O arquivo .apk ultrapassa o limite de 150 MB.")
                )
            }
            val bucket = runCatching { FirebaseApp.getInstance().options.storageBucket }.getOrNull().orEmpty()
            if (bucket.isBlank()) {
                return@withContext Result.failure(
                    IllegalStateException(
                        "Bucket do Firebase Storage não encontrado no projeto. Ative o Storage no Console do Firebase."
                    )
                )
            }

            val storagePath = AppUpdateInfo.buildFirebaseStorageApkPath(packageName, versionCode)
            val storageRef = Firebase.storage.reference.child(storagePath)
            val metadata = storageMetadata {
                contentType = "application/vnd.android.package-archive"
            }

            val uploadTask = storageRef.putFile(Uri.fromFile(apkFile), metadata)
            uploadTask.addOnProgressListener { snapshot ->
                val total = snapshot.totalByteCount
                if (total > 0L) {
                    val progress = (snapshot.bytesTransferred.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                    onProgress(progress)
                }
            }

            uploadTask.await()
            val downloadUri = storageRef.downloadUrl.await()
            val finalUrl = downloadUri.toString().trim()
            if (!UrlSecurityValidator.isPublicHttpsUrl(finalUrl)) {
                return@withContext Result.failure(
                    SecurityException("URL gerada pelo Firebase Storage não é HTTPS público válido.")
                )
            }
            withContext(Dispatchers.Main) {
                onProgress(1f)
            }
            Result.success(finalUrl)
        } catch (e: CancellationException) {
            throw e
        } catch (e: StorageException) {
            val friendly = when (e.errorCode) {
                StorageException.ERROR_NOT_AUTHENTICATED,
                StorageException.ERROR_NOT_AUTHORIZED ->
                    "Permissão negada no Firebase Storage. No Console do Firebase (Storage → Rules), cole a regra do administrador (${AppUpdateInfo.ADMIN_EMAIL}) e publique."
                StorageException.ERROR_BUCKET_NOT_FOUND,
                StorageException.ERROR_PROJECT_NOT_FOUND,
                StorageException.ERROR_OBJECT_NOT_FOUND ->
                    "O Firebase Storage ainda não foi ativado neste projeto (${AppUpdateInfo.FIREBASE_PROJECT_ID}). Abra Storage → Começar no Console do Firebase."
                StorageException.ERROR_QUOTA_EXCEEDED ->
                    "Limite de armazenamento ou tráfego do Firebase Storage atingido."
                else ->
                    "Erro no envio para a nuvem do Firebase (código ${e.errorCode}): ${e.localizedMessage ?: "tente novamente"}"
            }
            Result.failure(IOException(friendly, e))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun shareApkFile(context: Context, apkFile: File, chooserTitle: String) {
        if (!apkFile.exists() || apkFile.length() == 0L) return
        val apkUri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "application/vnd.android.package-archive"
            putExtra(Intent.EXTRA_STREAM, apkUri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(shareIntent, chooserTitle).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(chooser)
        } catch (_: Exception) {
            // Fallback to generic binary MIME type if no handler accepts package-archive
            val fallback = Intent(Intent.ACTION_SEND).apply {
                type = "*/*"
                putExtra(Intent.EXTRA_STREAM, apkUri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            runCatching {
                context.startActivity(Intent.createChooser(fallback, chooserTitle).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                })
            }
        }
    }
}
