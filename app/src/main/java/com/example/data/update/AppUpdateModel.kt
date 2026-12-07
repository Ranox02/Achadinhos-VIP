package com.example.data.update

import com.google.firebase.Timestamp

data class AppUpdateInfo(
    val versionCode: Long = 1L,
    val versionName: String = "1.0",
    val apkUrl: String = "",
    val changelog: String = "",
    val isMandatory: Boolean = false,
    val publishedAt: Timestamp? = null,
    val publishedBy: String = ""
) {
    fun isUpdateAvailable(currentVersionCode: Long): Boolean {
        val trimmedUrl = apkUrl.trim()
        val hasValidUrl = trimmedUrl.isNotBlank() &&
                          (trimmedUrl.startsWith("http://", ignoreCase = true) || trimmedUrl.startsWith("https://", ignoreCase = true)) &&
                          !trimmedUrl.contains("nenhum", ignoreCase = true) &&
                          !trimmedUrl.contains("erro", ignoreCase = true)
        return versionCode > currentVersionCode && hasValidUrl
    }

    companion object {
        const val ADMIN_EMAIL = "ranox853@gmail.com"
        const val COLLECTION_SYSTEM = "system"
        const val DOC_APP_UPDATE = "app_update"
        const val FIREBASE_PROJECT_ID = "gen-lang-client-0642953007"
        const val FIREBASE_CONSOLE_STORAGE_URL =
            "https://console.firebase.google.com/project/$FIREBASE_PROJECT_ID/storage"

        val FIREBASE_STORAGE_RULES_SNIPPET = """
            rules_version = '2';
            service firebase.storage {
              match /b/{bucket}/o {
                match /apk_updates/{allPaths=**} {
                  allow read: if request.auth != null;
                  allow write: if request.auth != null
                               && request.auth.token.email == '$ADMIN_EMAIL'
                               && request.auth.token.email_verified == true
                               && request.resource.size < 150 * 1024 * 1024;
                }
              }
            }
        """.trimIndent()

        fun buildFirebaseStorageApkPath(packageName: String, versionCode: Long): String {
            val safePkg = packageName.trim()
                .replace(Regex("[^a-zA-Z0-9._-]"), "_")
                .ifBlank { "app" }
                .take(80)
            val safeCode = versionCode.coerceAtLeast(1L)
            return "apk_updates/$safePkg/v$safeCode.apk"
        }

        fun isAdmin(email: String?): Boolean {
            return email?.trim().equals(ADMIN_EMAIL, ignoreCase = true)
        }

        fun normalizeApkDownloadUrl(rawUrl: String): String {
            val trimmed = rawUrl.trim()
            if (trimmed.isBlank()) return ""

            // Convert Google Drive file/d/<ID>/view to direct download URL
            val driveFileRegex = Regex("""https?://drive\.google\.com/file/d/([a-zA-Z0-9_-]+).*""")
            driveFileRegex.matchEntire(trimmed)?.let { match ->
                val fileId = match.groupValues[1]
                return "https://drive.google.com/uc?export=download&confirm=t&id=$fileId"
            }

            // Convert Google Drive open?id=<ID> to direct download URL
            val driveOpenRegex = Regex("""https?://drive\.google\.com/open\?id=([a-zA-Z0-9_-]+).*""")
            driveOpenRegex.matchEntire(trimmed)?.let { match ->
                val fileId = match.groupValues[1]
                return "https://drive.google.com/uc?export=download&confirm=t&id=$fileId"
            }

            // Normalize Google Drive uc?id=<ID> (even if confirm=t is missing)
            val driveUcRegex = Regex("""https?://drive\.google\.com/uc\?([^#]*&)?id=([a-zA-Z0-9_-]+).*""")
            driveUcRegex.matchEntire(trimmed)?.let { match ->
                val fileId = match.groupValues[2]
                return "https://drive.google.com/uc?export=download&confirm=t&id=$fileId"
            }

            // Convert GitHub blob APK URL to raw download URL
            val githubBlobApkRegex = Regex("""https?://github\.com/([^/]+)/([^/]+)/blob/([^?#]+\.apk)(\?.*)?""", RegexOption.IGNORE_CASE)
            githubBlobApkRegex.matchEntire(trimmed)?.let { match ->
                val owner = match.groupValues[1]
                val repo = match.groupValues[2]
                val branchAndPath = match.groupValues[3]
                return "https://raw.githubusercontent.com/$owner/$repo/$branchAndPath"
            }

            // Convert Dropbox dl=0 to dl=1
            if (trimmed.contains("dropbox.com", ignoreCase = true) && trimmed.contains("dl=0")) {
                return trimmed.replace("dl=0", "dl=1")
            }

            return trimmed
        }

        fun bumpVersionName(currentName: String?, nextCode: Long): String {
            val clean = currentName?.trim().orEmpty()
            val dotIdx = clean.lastIndexOf('.')
            if (dotIdx in 1 until clean.lastIndex) {
                val prefix = clean.substring(0, dotIdx + 1)
                val lastNum = clean.substring(dotIdx + 1).toLongOrNull()
                if (lastNum != null) {
                    return "$prefix${lastNum + 1L}"
                }
            }
            return "1.${(nextCode - 1L).coerceAtLeast(1L)}"
        }

        private val GITHUB_SEGMENT_REGEX = Regex("""^[a-zA-Z0-9._-]{1,100}$""")

        fun parseGitHubRepo(rawInput: String): Pair<String, String>? {
            val trimmed = rawInput.trim().removeSuffix("/")
            if (trimmed.isBlank()) return null

            val pathPart = when {
                trimmed.startsWith("https://github.com/", ignoreCase = true) ->
                    trimmed.substringAfter("github.com/", "")
                trimmed.startsWith("http://github.com/", ignoreCase = true) ->
                    trimmed.substringAfter("github.com/", "")
                trimmed.startsWith("github.com/", ignoreCase = true) ->
                    trimmed.substringAfter("github.com/", "")
                else -> trimmed
            }.trimStart('/')

            val segments = pathPart.split('/').filter { it.isNotBlank() }
            if (segments.size < 2) return null
            val owner = segments[0]
            val repo = segments[1].removeSuffix(".git")
            if (owner == ".." || repo == ".." || owner == "." || repo == ".") return null
            if (!GITHUB_SEGMENT_REGEX.matches(owner) || !GITHUB_SEGMENT_REGEX.matches(repo)) return null
            return owner to repo
        }

        fun parseGitHubTag(rawInput: String): String? {
            val trimmed = rawInput.trim().removeSuffix("/")
            val tagMarker = "/releases/tag/"
            val idx = trimmed.indexOf(tagMarker, ignoreCase = true)
            if (idx < 0) return null
            val after = trimmed.substring(idx + tagMarker.length)
                .substringBefore('?')
                .substringBefore('#')
                .substringBefore('/')
                .trim()
            return after.takeIf { it.isNotBlank() && GITHUB_SEGMENT_REGEX.matches(it) }
        }
    }
}

data class GitHubLatestApkRelease(
    val owner: String,
    val repo: String,
    val tagName: String,
    val versionName: String,
    val apkUrl: String,
    val releaseNotes: String,
    val htmlUrl: String
)

data class LocalApkMetadata(
    val appName: String,
    val packageName: String,
    val versionCode: Long,
    val versionName: String,
    val cachedFilePath: String
)

data class ManagedAppRelease(
    val id: String = "",
    val appName: String = "",
    val packageName: String = "",
    val versionCode: Long = 1L,
    val versionName: String = "1.0",
    val apkUrl: String = "",
    val changelog: String = "",
    val isMandatory: Boolean = false,
    val updatedAt: Timestamp? = null,
    val updatedBy: String = ""
) {
    fun isNewerThan(installedVersionCode: Long?): Boolean {
        return apkUrl.isNotBlank() && (installedVersionCode == null || versionCode > installedVersionCode)
    }

    companion object {
        const val COLLECTION_MANAGED_APPS = "managedApps"
        private val PACKAGE_REGEX = Regex("""^[a-zA-Z][a-zA-Z0-9_]*(\.[a-zA-Z0-9_]+)+$""")

        fun isValidPackageName(pkg: String): Boolean {
            val trimmed = pkg.trim()
            return trimmed.length in 3..128 && PACKAGE_REGEX.matches(trimmed)
        }
    }
}

