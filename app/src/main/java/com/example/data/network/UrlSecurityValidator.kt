package com.example.data.network

import androidx.core.net.toUri
import java.net.InetAddress
import java.util.Locale

object UrlSecurityValidator {

    private val ALLOWED_SHOPEE_HOSTS = setOf(
        "shopee.com.br",
        "www.shopee.com.br",
        "s.shopee.com.br",
        "shp.ee",
        "shopee.com",
        "www.shopee.com"
    )

    private fun extractSchemeAndHost(rawUrl: String): Pair<String, String> {
        val trimmed = rawUrl.trim()
        val androidUri = try {
            trimmed.toUri()
        } catch (_: Exception) {
            null
        }
        val androidScheme = androidUri?.scheme?.lowercase(Locale.ROOT).orEmpty()
        val androidHost = androidUri?.host?.lowercase(Locale.ROOT)?.trim()?.trimEnd('.').orEmpty()
        if (androidScheme.isNotBlank() && androidHost.isNotBlank()) {
            return androidScheme to androidHost
        }
        return try {
            val javaUri = java.net.URI(trimmed)
            val scheme = javaUri.scheme?.lowercase(Locale.ROOT).orEmpty()
            val host = javaUri.host?.lowercase(Locale.ROOT)?.trim()?.trimEnd('.').orEmpty()
            scheme to host
        } catch (_: Exception) {
            "" to ""
        }
    }

    fun extractNormalizedHost(rawUrl: String): String {
        return extractSchemeAndHost(rawUrl).second
    }

    fun isPublicHttpsUrl(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        if (!trimmed.startsWith("https://", ignoreCase = true)) return false
        val (scheme, host) = extractSchemeAndHost(trimmed)
        if (scheme != "https") return false
        if (host.isBlank()) return false
        if (isBlockedHostOrIp(host)) return false
        if (host == "httpbin.org" || host.endsWith(".httpbin.org")) return false
        return true
    }

    fun isAllowedShopeeUrl(rawUrl: String): Boolean {
        val (scheme, host) = extractSchemeAndHost(rawUrl)
        if (scheme != "https" && scheme != "http") return false
        if (host.isBlank() || isBlockedHostOrIp(host)) return false
        return ALLOWED_SHOPEE_HOSTS.any { allowed ->
            host == allowed || host.endsWith(".$allowed")
        }
    }

    fun upgradeToHttps(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        val withScheme = if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            trimmed
        } else {
            "https://$trimmed"
        }
        return if (withScheme.startsWith("http://", ignoreCase = true)) {
            "https://" + withScheme.substring(7)
        } else {
            withScheme
        }
    }

    fun isSafeWebNavigationUrl(rawUrl: String): Boolean {
        val (scheme, host) = extractSchemeAndHost(rawUrl)
        if (scheme != "https" && scheme != "http") return false
        return host.isNotBlank() && !isBlockedHostOrIp(host)
    }

    fun isBlockedHostOrIp(rawHost: String): Boolean {
        val host = rawHost.lowercase(Locale.ROOT).trim().removeSurrounding("[", "]")
        if (host.isBlank()) return true
        if (host == "localhost" ||
            host.endsWith(".localhost") ||
            host.endsWith(".local") ||
            host.endsWith(".internal") ||
            host.endsWith(".arpa")
        ) {
            return true
        }
        if (host == "0.0.0.0" ||
            host == "::" ||
            host == "::1" ||
            host.startsWith("127.") ||
            host.startsWith("10.") ||
            host.startsWith("192.168.") ||
            host.startsWith("169.254.") ||
            (host.contains(":") && (host.startsWith("fe80:") || host.startsWith("fc") || host.startsWith("fd")))
        ) {
            return true
        }
        val ipv4Match = Regex("""^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$""").matchEntire(host)
        if (ipv4Match != null) {
            val oct1 = ipv4Match.groupValues[1].toIntOrNull() ?: return true
            val oct2 = ipv4Match.groupValues[2].toIntOrNull() ?: return true
            val oct3 = ipv4Match.groupValues[3].toIntOrNull() ?: return true
            val oct4 = ipv4Match.groupValues[4].toIntOrNull() ?: return true
            if (oct1 !in 0..255 || oct2 !in 0..255 || oct3 !in 0..255 || oct4 !in 0..255) return true
            if (oct1 == 0 || oct1 == 10 || oct1 == 127) return true
            if (oct1 == 169 && oct2 == 254) return true
            if (oct1 == 172 && oct2 in 16..31) return true
            if (oct1 == 192 && oct2 == 168) return true
            if (oct1 == 100 && oct2 in 64..127) return true
        }
        return false
    }

    fun isSafeResolvedAddress(host: String): Boolean {
        if (isBlockedHostOrIp(host)) return false
        return try {
            val addresses = InetAddress.getAllByName(host)
            addresses.isNotEmpty() && addresses.none { isNonPublicAddress(it) }
        } catch (_: Exception) {
            false
        }
    }

    private fun isNonPublicAddress(addr: InetAddress): Boolean {
        if (addr.isAnyLocalAddress ||
            addr.isLoopbackAddress ||
            addr.isLinkLocalAddress ||
            addr.isSiteLocalAddress ||
            addr.isMulticastAddress
        ) {
            return true
        }
        val bytes = addr.address
        if (bytes.size == 4) {
            return isNonPublicIpv4Bytes(bytes)
        }
        if (bytes.size == 16) {
            val firstByte = bytes[0].toInt() and 0xFF
            // IPv6 Unique Local (fc00::/7) or Link-Local (fe80::/10)
            if ((firstByte and 0xFE) == 0xFC) return true
            if (firstByte == 0xFE && (bytes[1].toInt() and 0xC0) == 0x80) return true
            // IPv4-mapped IPv6 (::ffff:0:0/96)
            val isIpv4Mapped = (0..9).all { bytes[it].toInt() == 0 } &&
                (bytes[10].toInt() and 0xFF) == 0xFF &&
                (bytes[11].toInt() and 0xFF) == 0xFF
            if (isIpv4Mapped) {
                return isNonPublicIpv4Bytes(bytes.copyOfRange(12, 16))
            }
        }
        return false
    }

    private fun isNonPublicIpv4Bytes(bytes: ByteArray): Boolean {
        val oct1 = bytes[0].toInt() and 0xFF
        val oct2 = bytes[1].toInt() and 0xFF
        if (oct1 == 0 || oct1 == 10 || oct1 == 127) return true
        if (oct1 == 169 && oct2 == 254) return true
        if (oct1 == 172 && oct2 in 16..31) return true
        if (oct1 == 192 && oct2 == 168) return true
        if (oct1 == 100 && oct2 in 64..127) return true
        return false
    }
}
