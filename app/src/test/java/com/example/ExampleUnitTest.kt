package com.example

import com.example.auth.SavedGoogleAccount
import com.example.auth.mergeSavedGoogleAccounts
import com.example.auth.removeSavedGoogleAccountFromList
import com.example.data.model.AntiBanProfile
import com.example.data.model.BotConfig
import com.example.data.model.ProductStatus
import com.example.data.model.TrackedProduct
import com.example.data.model.WebhookProvider
import com.example.data.model.WhatsappChannelMode
import com.example.data.network.GreenApiTools
import com.example.data.network.IntentTarget
import com.example.data.network.ShopeeAffiliateService
import com.example.data.network.UrlSecurityValidator
import com.example.data.network.WhatsAppDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExampleUnitTest {

    @Test
    fun `anti ban profiles validate 17 to 24 min aged chip and 40 to 45 min new chip ranges`() {
        assertEquals(BotConfig.DEFAULT_NEW_CHIP_MINUTES, BotConfig().checkIntervalMinutes)
        assertEquals(AntiBanProfile.NEW_CHIP, BotConfig().antiBanProfile)

        // Aged chip range (17..24 min)
        assertEquals(17L, BotConfig.sanitizeCheckIntervalMinutes(17L))
        assertEquals(20L, BotConfig.sanitizeCheckIntervalMinutes(20L))
        assertEquals(24L, BotConfig.sanitizeCheckIntervalMinutes(24L))
        assertEquals(AntiBanProfile.AGED_CHIP, BotConfig(checkIntervalMinutes = 17L).antiBanProfile)
        assertEquals(AntiBanProfile.AGED_CHIP, BotConfig(checkIntervalMinutes = 24L).antiBanProfile)

        // New chip range (40..45 min)
        assertEquals(40L, BotConfig.sanitizeCheckIntervalMinutes(40L))
        assertEquals(42L, BotConfig.sanitizeCheckIntervalMinutes(42L))
        assertEquals(45L, BotConfig.sanitizeCheckIntervalMinutes(45L))
        assertEquals(AntiBanProfile.NEW_CHIP, BotConfig(checkIntervalMinutes = 40L).antiBanProfile)
        assertEquals(AntiBanProfile.NEW_CHIP, BotConfig(checkIntervalMinutes = 45L).antiBanProfile)

        // Out-of-range values clamp safely into one of the two allowed anti-ban ranges
        assertEquals(17L, BotConfig.sanitizeCheckIntervalMinutes(5L))
        assertEquals(45L, BotConfig.sanitizeCheckIntervalMinutes(90L))
        val midSanitized = BotConfig.sanitizeCheckIntervalMinutes(30L)
        assertTrue(midSanitized in 17L..24L || midSanitized in 40L..45L)
    }

    @Test
    fun `host security validator blocks internal addresses and permits public domains`() {
        assertTrue(UrlSecurityValidator.isBlockedHostOrIp("localhost"))
        assertTrue(UrlSecurityValidator.isBlockedHostOrIp("127.0.0.1"))
        assertTrue(UrlSecurityValidator.isBlockedHostOrIp("169.254.169.254"))
        assertTrue(UrlSecurityValidator.isBlockedHostOrIp("10.0.0.5"))
        assertTrue(UrlSecurityValidator.isBlockedHostOrIp("172.16.0.1"))
        assertTrue(UrlSecurityValidator.isBlockedHostOrIp("192.168.1.1"))
        assertTrue(UrlSecurityValidator.isBlockedHostOrIp("100.64.0.1"))
        assertTrue(UrlSecurityValidator.isBlockedHostOrIp("::1"))
        assertTrue(UrlSecurityValidator.isBlockedHostOrIp("fc00::1"))
        assertTrue(UrlSecurityValidator.isBlockedHostOrIp("fe80::1"))

        assertFalse(UrlSecurityValidator.isBlockedHostOrIp("shopee.com.br"))
        assertFalse(UrlSecurityValidator.isBlockedHostOrIp("fcdn.shopee.com.br"))
        assertFalse(UrlSecurityValidator.isBlockedHostOrIp("api.green-api.com"))
    }

    @Test
    fun `upgrade to https upgrades cleartext and schemeless urls`() {
        assertEquals("https://shopee.com.br/item", UrlSecurityValidator.upgradeToHttps("http://shopee.com.br/item"))
        assertEquals("https://s.shopee.com.br/abc", UrlSecurityValidator.upgradeToHttps("s.shopee.com.br/abc"))
        assertEquals("https://api.green-api.com", UrlSecurityValidator.upgradeToHttps("https://api.green-api.com"))
    }

    @Test
    fun `discount calculation clamps correctly`() {
        val service = ShopeeAffiliateService()
        assertEquals(50L, service.computeDiscountPercent(50.0, 100.0))
        assertEquals(0L, service.computeDiscountPercent(100.0, 80.0))
        assertEquals(0L, service.computeDiscountPercent(null, 100.0))
        assertEquals(99L, service.computeDiscountPercent(0.01, 1000.0))
    }

    @Test
    fun `model enum parsers fallback safely on unknown values`() {
        assertEquals(WhatsappChannelMode.INTENT, WhatsappChannelMode.fromRaw("UNKNOWN"))
        assertEquals(WebhookProvider.GREEN_API, WebhookProvider.fromRaw("UNKNOWN"))
        assertEquals(ProductStatus.ACTIVE, ProductStatus.fromRaw("UNKNOWN"))
    }

    @Test
    fun `whatsapp intent recipient classifier distinguishes contacts groups and picker`() {
        assertEquals(
            IntentTarget.PhoneContact("5511999998888"),
            WhatsAppDispatcher.classifyIntentRecipient("(11) 99999-8888")
        )
        assertEquals(
            IntentTarget.PhoneContact("5521987654321"),
            WhatsAppDispatcher.classifyIntentRecipient("+55 21 98765-4321")
        )
        assertEquals(
            IntentTarget.SpecificGroup("https://chat.whatsapp.com/AbCd1234567890", isInviteLink = true),
            WhatsAppDispatcher.classifyIntentRecipient("https://chat.whatsapp.com/AbCd1234567890")
        )
        assertEquals(
            IntentTarget.SpecificGroup("1203630123456789@g.us", isInviteLink = false),
            WhatsAppDispatcher.classifyIntentRecipient("1203630123456789@g.us")
        )
        assertEquals(
            IntentTarget.SpecificGroup("Grupo VIP Ofertas", isInviteLink = false),
            WhatsAppDispatcher.classifyIntentRecipient("Grupo VIP Ofertas")
        )
        assertEquals(
            IntentTarget.Picker,
            WhatsAppDispatcher.classifyIntentRecipient("   ")
        )
    }

    @Test
    fun `green api credential parser extracts full url json and multiline snippets`() {
        val fromFullUrl = GreenApiTools.parseGreenApiCredentials(
            "https://7103.api.greenapi.com/waInstance7103123456/sendMessage/abcdef1234567890abcdef1234567890"
        )
        assertEquals("https://7103.api.greenapi.com", fromFullUrl.apiUrl)
        assertEquals("7103123456", fromFullUrl.instanceId)
        assertEquals("abcdef1234567890abcdef1234567890", fromFullUrl.apiToken)

        val fromSnippet = GreenApiTools.parseGreenApiCredentials(
            """
            apiUrl: "https://7105.api.greenapi.com/"
            idInstance = 7105998877
            apiTokenInstance: "99887766554433221100aabbccddeeff11223344"
            """.trimIndent()
        )
        assertEquals("https://7105.api.greenapi.com", fromSnippet.apiUrl)
        assertEquals("7105998877", fromSnippet.instanceId)
        assertEquals("99887766554433221100aabbccddeeff11223344", fromSnippet.apiToken)
    }

    @Test
    fun `green api url normalizer strips waInstance path and adds cluster fallback`() {
        assertEquals(
            "https://7103.api.greenapi.com",
            GreenApiTools.normalizeBaseApiUrl("https://7103.api.greenapi.com/waInstance7103123456/getStateInstance/token")
        )
        val candidates = GreenApiTools.rawCandidateBaseUrls("https://api.green-api.com", "7103456789")
        assertTrue(candidates.contains("https://api.green-api.com"))
        assertTrue(candidates.contains("https://7103.api.greenapi.com"))

        assertEquals(
            null,
            GreenApiTools.validateBasicCredentials(
                "https://7103.api.greenapi.com",
                "7103456789",
                "abcdef1234567890abcdef1234567890"
            )
        )
        assertTrue(
            GreenApiTools.validateBasicCredentials(
                "https://localhost",
                "7103456789",
                "abcdef1234567890abcdef1234567890"
            ) != null
        )
    }

    @Test
    fun `green api chats parser prioritizes groups ignores broadcast and masks secrets`() {
        val json = """
            [
              {"id":"status@broadcast","name":"Status","type":"user"},
              {"id":"5511999998888@c.us","name":"","type":"user"},
              {"id":"1203630123456789@g.us","name":"Ofertas Shopee VIP","type":"group"}
            ]
        """.trimIndent()
        val parsed = GreenApiTools.parseChatsArray(
            json,
            fallbackNames = mapOf("5511999998888@c.us" to "Maria Silva")
        )
        assertEquals(2, parsed.size)
        assertTrue(parsed[0].isGroup)
        assertEquals("Ofertas Shopee VIP", parsed[0].name)
        assertFalse(parsed[1].isGroup)
        assertEquals("Maria Silva", parsed[1].name)

        val err = GreenApiTools.translateHttpError(401, "Unauthorized secret_token_123", "secret_token_123")
        assertFalse(err.contains("secret_token_123"))
        assertTrue(err.contains("HTTP 401"))
    }

    @Test
    fun `saved google accounts merge preserves previous accounts and dedupes case-insensitively`() {
        val acc1 = SavedGoogleAccount("Conta Um", "conta1@gmail.com")
        val acc2 = SavedGoogleAccount("Conta Dois", "conta2@gmail.com")

        val merged = mergeSavedGoogleAccounts(primary = acc2, existing = listOf(acc1))
        assertEquals(listOf(acc2, acc1), merged)

        val reordered = mergeSavedGoogleAccounts(
            primary = SavedGoogleAccount("Conta Um Atualizada", "CONTA1@GMAIL.COM"),
            existing = merged
        )
        assertEquals(2, reordered.size)
        assertEquals("CONTA1@GMAIL.COM", reordered[0].email)
        assertEquals("conta2@gmail.com", reordered[1].email)

        val afterRemove = removeSavedGoogleAccountFromList(reordered, "conta1@gmail.com")
        assertEquals(listOf(acc2), afterRemove)
    }

    @Test
    fun `shopee discovery parser filters unsafe urls computes metrics and extracts itemId`() {
        val service = ShopeeAffiliateService()
        assertEquals(99887766L, service.extractItemIdFromUrl("https://shopee.com.br/product/12345/99887766"))
        assertEquals(55443322L, service.extractItemIdFromUrl("https://shopee.com.br/Fone-Bluetooth-i.12345.55443322"))
        assertEquals(null, service.extractItemIdFromUrl("https://shopee.com.br/flash_sale"))

        val parsed = service.parseProductOfferRawNodes(
            nodes = listOf(
                ShopeeAffiliateService.ProductOfferRawNode(
                    itemId = 99887766L,
                    shopId = 12345L,
                    productName = "Fone Bluetooth Pro",
                    productLink = "https://shopee.com.br/product/12345/99887766",
                    offerLink = "https://s.shopee.com.br/short123",
                    imageUrl = "https://cf.shopee.com.br/file/abc",
                    priceMin = 59.90,
                    priceSingle = null,
                    priceMax = 119.80,
                    priceDiscountRate = 50L,
                    commissionRate = 0.12,
                    salesCount = 1500L,
                    ratingStar = 4.9
                ),
                ShopeeAffiliateService.ProductOfferRawNode(
                    itemId = 112233L,
                    shopId = 4455L,
                    productName = "Link Malicioso",
                    productLink = "https://evil.example.com/item",
                    offerLink = "https://evil.example.com/offer",
                    imageUrl = "",
                    priceMin = 10.0,
                    priceSingle = null,
                    priceMax = null,
                    priceDiscountRate = 10L,
                    commissionRate = 0.05,
                    salesCount = 5L,
                    ratingStar = 4.0
                )
            ),
            affiliateId = "1839201920"
        )
        assertEquals(1, parsed.size)
        val deal = parsed[0]
        assertEquals(99887766L, deal.itemId)
        assertEquals(59.90, deal.currentPrice, 0.01)
        assertEquals(50L, deal.discountPercent)
        assertEquals(12.0, deal.commissionPercent, 0.01)
        assertEquals("https://s.shopee.com.br/short123", deal.affiliateUrl)
    }

    @Test
    fun `dual account config and product routing resolve slots and recipients independently`() {
        assertEquals(10, BotConfig.MIN_RESERVE_PER_ACCOUNT)
        assertEquals(ProductStatus.RESERVED, ProductStatus.fromRaw("RESERVED"))

        val dualConfig = BotConfig(
            affiliateId = "1111111111",
            affiliateId2 = "2222222222",
            shopeeAppId = "app1",
            shopeeAppId2 = "",
            whatsappRecipient = "1203630001@g.us",
            whatsappRecipient2 = "1203630002@g.us",
            whatsappRecipient3 = "1203630003@g.us"
        )
        assertTrue(dualConfig.hasAccount1Configured(shopeeSecret1 = "sec1"))
        assertTrue(dualConfig.hasAccount2Configured(shopeeSecret2 = ""))
        assertEquals("1203630001@g.us", dualConfig.recipientForSlot(1))
        assertEquals("1203630002@g.us", dualConfig.recipientForSlot(2))
        assertEquals("1203630003@g.us", dualConfig.recipientForSlot(3))

        val fallbackConfig = dualConfig.copy(whatsappRecipient2 = "   ")
        assertEquals("1203630001@g.us", fallbackConfig.recipientForSlot(2))

        val productSlot2 = TrackedProduct(
            accountSlot = 2,
            targetRecipient = "",
            status = ProductStatus.RESERVED.name
        )
        assertEquals(2, productSlot2.effectiveAccountSlot)
        assertEquals("1203630002@g.us", productSlot2.resolvedRecipient(dualConfig))

        val productExplicitGroup3 = TrackedProduct(
            accountSlot = 2,
            targetRecipient = "1203630003@g.us"
        )
        assertEquals("1203630003@g.us", productExplicitGroup3.resolvedRecipient(dualConfig))
    }

    @Test
    fun `shopee parser forces universal affiliate link for slot 2 when fallback catalog api is used`() {
        val service = ShopeeAffiliateService()
        val parsed = service.parseProductOfferRawNodes(
            nodes = listOf(
                ShopeeAffiliateService.ProductOfferRawNode(
                    itemId = 99887766L,
                    shopId = 12345L,
                    productName = "Air Fryer Digital 5L",
                    productLink = "https://shopee.com.br/product/12345/99887766",
                    offerLink = "https://s.shopee.com.br/conta1short",
                    imageUrl = "https://cf.shopee.com.br/file/airfryer",
                    priceMin = 199.90,
                    priceSingle = null,
                    priceMax = 399.80,
                    priceDiscountRate = 50L,
                    commissionRate = 0.10,
                    salesCount = 850L,
                    ratingStar = 4.8
                )
            ),
            affiliateId = "2222222222",
            subId = "conta2_vip",
            accountSlot = 2,
            forceUniversalLink = true
        )
        assertEquals(1, parsed.size)
        val offer = parsed[0]
        assertEquals(2, offer.accountSlot)
        assertTrue(offer.affiliateUrl.startsWith("https://s.shopee.com.br/an_redir?"))
        assertTrue(offer.affiliateUrl.contains("affiliate_id=2222222222"))
        assertTrue(offer.affiliateUrl.contains("sub_id=conta2_vip"))
    }

    @Test
    fun `biometric statuses map availability and portuguese messages accurately`() {
        val ready = com.example.auth.BiometricStatus.Ready
        val noneEnrolled = com.example.auth.BiometricStatus.NoneEnrolled
        val noHardware = com.example.auth.BiometricStatus.NoHardware
        val unavailable = com.example.auth.BiometricStatus.Unavailable
        val unsupported = com.example.auth.BiometricStatus.Unsupported

        assertTrue(ready.isAvailable)
        assertFalse(noneEnrolled.isAvailable)
        assertFalse(noHardware.isAvailable)
        assertFalse(unavailable.isAvailable)
        assertFalse(unsupported.isAvailable)

        assertTrue(ready.userMessagePt.contains("disponível"))
        assertTrue(noneEnrolled.userMessagePt.contains("Nenhuma digital cadastrada"))
        assertTrue(noHardware.userMessagePt.contains("não possui leitor de digital"))
        assertTrue(unavailable.userMessagePt.contains("indisponível"))
        assertTrue(unsupported.userMessagePt.contains("não suportada"))
    }

    @Test
    fun `biometric auth results handle success cancel and errors`() {
        val success: com.example.auth.BiometricAuthResult = com.example.auth.BiometricAuthResult.Success
        val cancel: com.example.auth.BiometricAuthResult = com.example.auth.BiometricAuthResult.Cancelled
        val error: com.example.auth.BiometricAuthResult = com.example.auth.BiometricAuthResult.Error(10, "Sensor sujo")

        assertEquals(com.example.auth.BiometricAuthResult.Success, success)
        assertEquals(com.example.auth.BiometricAuthResult.Cancelled, cancel)
        assertTrue(error is com.example.auth.BiometricAuthResult.Error)
        assertEquals(10, (error as com.example.auth.BiometricAuthResult.Error).code)
        assertEquals("Sensor sujo", error.message)
    }

    @Test
    fun `captured intent offer retains product image url`() {
        val offer = com.example.data.network.CapturedIntentOffer(
            productId = "123",
            productTitle = "Fone Bluetooth",
            affiliateUrl = "https://s.shopee.com.br/abc",
            message = "Super oferta!",
            recipient = "5511999999999",
            imageUrl = "https://cf.shopee.com.br/file/fone.jpg"
        )
        assertEquals("https://cf.shopee.com.br/file/fone.jpg", offer.imageUrl)
        assertEquals("extra_share_image_url", com.example.data.network.WhatsAppDispatcher.EXTRA_SHARE_IMAGE_URL)
    }

    @Test
    fun `app update info checks version code admin email and normalizes cloud urls`() {
        assertTrue(com.example.data.update.AppUpdateInfo.isAdmin("ranox853@gmail.com"))
        assertTrue(com.example.data.update.AppUpdateInfo.isAdmin("  RANOX853@GMAIL.COM "))
        assertFalse(com.example.data.update.AppUpdateInfo.isAdmin("pacotaodarc2011@gmail.com"))
        assertFalse(com.example.data.update.AppUpdateInfo.isAdmin("outro@gmail.com"))
        assertFalse(com.example.data.update.AppUpdateInfo.isAdmin(null))

        val available = com.example.data.update.AppUpdateInfo(
            versionCode = 2L,
            versionName = "1.1",
            apkUrl = "https://github.com/user/repo/releases/download/v1.1/app.apk"
        )
        assertTrue(available.isUpdateAvailable(currentVersionCode = 1L))
        assertFalse(available.isUpdateAvailable(currentVersionCode = 2L))
        assertFalse(available.isUpdateAvailable(currentVersionCode = 3L))
        assertFalse(available.copy(apkUrl = "").isUpdateAvailable(currentVersionCode = 1L))

        assertEquals(
            "https://drive.google.com/uc?export=download&confirm=t&id=1AbCdEfGhIjKlMnOpQrStUvWxYz",
            com.example.data.update.AppUpdateInfo.normalizeApkDownloadUrl(
                "https://drive.google.com/file/d/1AbCdEfGhIjKlMnOpQrStUvWxYz/view?usp=sharing"
            )
        )
        assertEquals(
            "https://drive.google.com/uc?export=download&confirm=t&id=XYZ123",
            com.example.data.update.AppUpdateInfo.normalizeApkDownloadUrl(
                "https://drive.google.com/open?id=XYZ123"
            )
        )
        assertEquals(
            "https://www.dropbox.com/s/abc/app.apk?dl=1",
            com.example.data.update.AppUpdateInfo.normalizeApkDownloadUrl(
                "https://www.dropbox.com/s/abc/app.apk?dl=0"
            )
        )
    }

    @Test
    fun `internal share intent token blocks forged external intent extras`() {
        val secret = ByteArray(32) { (it + 7).toByte() }
        val productId = "prod_abc_123"
        val affiliateUrl = "https://s.shopee.com.br/an_redir?origin_link=test"
        val validToken = WhatsAppDispatcher.computeShareHmac(secret, productId, affiliateUrl)

        assertTrue(WhatsAppDispatcher.verifyShareHmac(secret, productId, affiliateUrl, validToken))
        assertFalse(WhatsAppDispatcher.verifyShareHmac(secret, "forged_id", affiliateUrl, validToken))
        assertFalse(WhatsAppDispatcher.verifyShareHmac(secret, productId, "https://evil.com", validToken))
        assertFalse(WhatsAppDispatcher.verifyShareHmac(secret, productId, affiliateUrl, null))
        assertFalse(WhatsAppDispatcher.verifyShareHmac(secret, productId, affiliateUrl, ""))
        assertFalse(WhatsAppDispatcher.verifyShareHmac(secret, productId, affiliateUrl, "deadbeef"))
    }

    @Test
    fun `apk archive identity verification enforces package name version and signing digest`() {
        val officialDigest = "a1b2c3d4e5f60708091011121314151617181920212223242526272829303132"
        val attackerDigest = "ffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff"
        val pkg = "com.aistudio.afiliabot.kxmzpq"

        assertTrue(
            com.example.data.update.AppUpdateManager.isValidApkArchiveIdentity(
                expectedPackageName = pkg,
                minimumVersionCode = 2L,
                archivePackageName = pkg,
                archiveVersionCode = 2L,
                expectedCertDigests = setOf(officialDigest),
                archiveCertDigests = setOf(officialDigest)
            )
        )

        // Blocks spoofed package name even with matching cert
        assertFalse(
            com.example.data.update.AppUpdateManager.isValidApkArchiveIdentity(
                expectedPackageName = pkg,
                minimumVersionCode = 2L,
                archivePackageName = "com.evil.trojan",
                archiveVersionCode = 2L,
                expectedCertDigests = setOf(officialDigest),
                archiveCertDigests = setOf(officialDigest)
            )
        )

        // Blocks version downgrade
        assertFalse(
            com.example.data.update.AppUpdateManager.isValidApkArchiveIdentity(
                expectedPackageName = pkg,
                minimumVersionCode = 5L,
                archivePackageName = pkg,
                archiveVersionCode = 2L,
                expectedCertDigests = setOf(officialDigest),
                archiveCertDigests = setOf(officialDigest)
            )
        )

        // Blocks differently signed APK
        assertFalse(
            com.example.data.update.AppUpdateManager.isValidApkArchiveIdentity(
                expectedPackageName = pkg,
                minimumVersionCode = 2L,
                archivePackageName = pkg,
                archiveVersionCode = 2L,
                expectedCertDigests = setOf(officialDigest),
                archiveCertDigests = setOf(attackerDigest)
            )
        )
    }

    @Test
    fun `public https url validator blocks non https and local hosts for images and apk downloads`() {
        assertTrue(UrlSecurityValidator.isPublicHttpsUrl("https://cf.shopee.com.br/file/abc.jpg"))
        assertTrue(UrlSecurityValidator.isPublicHttpsUrl("https://github.com/user/repo/releases/download/v2/app.apk"))

        assertFalse(UrlSecurityValidator.isPublicHttpsUrl("http://cf.shopee.com.br/file/abc.jpg"))
        assertFalse(UrlSecurityValidator.isPublicHttpsUrl("file:///etc/passwd"))
        assertFalse(UrlSecurityValidator.isPublicHttpsUrl("javascript:alert(1)"))
        assertFalse(UrlSecurityValidator.isPublicHttpsUrl("https://127.0.0.1/app.apk"))
        assertFalse(UrlSecurityValidator.isPublicHttpsUrl("https://192.168.1.10/img.jpg"))
        assertFalse(UrlSecurityValidator.isPublicHttpsUrl("https://169.254.169.254/latest/meta-data"))
        assertFalse(UrlSecurityValidator.isPublicHttpsUrl("https://localhost/webhook"))
    }

    @Test
    fun `version bump helper and managed app release model validate packages and availability`() {
        assertEquals("1.2", com.example.data.update.AppUpdateInfo.bumpVersionName("1.1", 3L))
        assertEquals("2.0.5", com.example.data.update.AppUpdateInfo.bumpVersionName("2.0.4", 10L))
        assertEquals("1.4", com.example.data.update.AppUpdateInfo.bumpVersionName("beta", 5L))

        assertTrue(com.example.data.update.ManagedAppRelease.isValidPackageName("com.suaempresa.outroapp"))
        assertTrue(com.example.data.update.ManagedAppRelease.isValidPackageName("br.com.achadinhos.vip_2"))
        assertFalse(com.example.data.update.ManagedAppRelease.isValidPackageName("invalid"))
        assertFalse(com.example.data.update.ManagedAppRelease.isValidPackageName("123.bad.pkg"))
        assertFalse(com.example.data.update.ManagedAppRelease.isValidPackageName("com.evil/path"))

        val release = com.example.data.update.ManagedAppRelease(
            id = "app_1",
            appName = "Outro App",
            packageName = "com.suaempresa.outroapp",
            versionCode = 5L,
            versionName = "1.4",
            apkUrl = "https://github.com/user/repo/releases/latest/download/app.apk"
        )
        assertTrue(release.isNewerThan(installedVersionCode = null))
        assertTrue(release.isNewerThan(installedVersionCode = 4L))
        assertFalse(release.isNewerThan(installedVersionCode = 5L))
        assertFalse(release.isNewerThan(installedVersionCode = 6L))
    }

    @Test
    fun `catalog apk identity verification checks package name version and existing signature when installed`() {
        val officialDigest = "a1b2c3d4e5f60708091011121314151617181920212223242526272829303132"
        val attackerDigest = "ffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff"
        val companionPkg = "com.suaempresa.outroapp"

        // Fresh install (not installed yet): allows valid non-empty cert & exact packageName & version
        assertTrue(
            com.example.data.update.AppUpdateManager.isValidCatalogApkIdentity(
                expectedPackageName = companionPkg,
                minimumVersionCode = 3L,
                archivePackageName = companionPkg,
                archiveVersionCode = 3L,
                installedCertDigestsIfPresent = emptySet(),
                archiveCertDigests = setOf(officialDigest)
            )
        )

        // Updating already-installed companion app with matching cert succeeds
        assertTrue(
            com.example.data.update.AppUpdateManager.isValidCatalogApkIdentity(
                expectedPackageName = companionPkg,
                minimumVersionCode = 3L,
                archivePackageName = companionPkg,
                archiveVersionCode = 4L,
                installedCertDigestsIfPresent = setOf(officialDigest),
                archiveCertDigests = setOf(officialDigest)
            )
        )

        // Rejects tampered cert when companion app is already installed
        assertFalse(
            com.example.data.update.AppUpdateManager.isValidCatalogApkIdentity(
                expectedPackageName = companionPkg,
                minimumVersionCode = 3L,
                archivePackageName = companionPkg,
                archiveVersionCode = 4L,
                installedCertDigestsIfPresent = setOf(officialDigest),
                archiveCertDigests = setOf(attackerDigest)
            )
        )

        // Rejects spoofed package name
        assertFalse(
            com.example.data.update.AppUpdateManager.isValidCatalogApkIdentity(
                expectedPackageName = companionPkg,
                minimumVersionCode = 3L,
                archivePackageName = "com.evil.spoof",
                archiveVersionCode = 4L,
                installedCertDigestsIfPresent = emptySet(),
                archiveCertDigests = setOf(officialDigest)
            )
        )

        // Rejects version downgrade
        assertFalse(
            com.example.data.update.AppUpdateManager.isValidCatalogApkIdentity(
                expectedPackageName = companionPkg,
                minimumVersionCode = 5L,
                archivePackageName = companionPkg,
                archiveVersionCode = 4L,
                installedCertDigestsIfPresent = emptySet(),
                archiveCertDigests = setOf(officialDigest)
            )
        )
    }

    @Test
    fun `github repo parser extracts owner and repo safely`() {
        assertEquals(
            "ranox" to "achadinhos-vip",
            com.example.data.update.AppUpdateInfo.parseGitHubRepo("ranox/achadinhos-vip")
        )
        assertEquals(
            "ranox" to "achadinhos-vip",
            com.example.data.update.AppUpdateInfo.parseGitHubRepo("https://github.com/ranox/achadinhos-vip/releases/latest")
        )
        assertEquals(
            null,
            com.example.data.update.AppUpdateInfo.parseGitHubRepo("onlyonepart")
        )
        assertEquals(
            null,
            com.example.data.update.AppUpdateInfo.parseGitHubRepo("../etc/passwd")
        )

        val validReleaseJson = """
            {
              "tag_name": "v2.3",
              "html_url": "https://github.com/ranox/achadinhos-vip/releases/tag/v2.3",
              "body": "Correções e melhoria no envio",
              "assets": [
                {
                  "name": "notes.txt",
                  "browser_download_url": "https://github.com/ranox/achadinhos-vip/releases/download/v2.3/notes.txt"
                },
                {
                  "name": "achadinhos-vip-release.apk",
                  "browser_download_url": "https://github.com/ranox/achadinhos-vip/releases/download/v2.3/achadinhos-vip-release.apk"
                }
              ]
            }
        """.trimIndent()

        val parsed = com.example.data.update.AppUpdateManager.parseGitHubLatestReleaseJson(
            jsonBody = validReleaseJson,
            owner = "ranox",
            repo = "achadinhos-vip"
        )
        assertTrue(parsed.isSuccess)
        val rel = parsed.getOrThrow()
        assertEquals("2.3", rel.versionName)
        assertEquals(
            "https://github.com/ranox/achadinhos-vip/releases/download/v2.3/achadinhos-vip-release.apk",
            rel.apkUrl
        )
        assertEquals("Correções e melhoria no envio", rel.releaseNotes)

        val noApkJson = """
            {
              "tag_name": "v1.0",
              "assets": [
                {
                  "name": "source.zip",
                  "browser_download_url": "https://github.com/ranox/achadinhos-vip/archive/v1.0.zip"
                }
              ]
            }
        """.trimIndent()
        assertTrue(
            com.example.data.update.AppUpdateManager.parseGitHubLatestReleaseJson(
                jsonBody = noApkJson,
                owner = "ranox",
                repo = "achadinhos-vip"
            ).isFailure
        )

        assertEquals(
            "buscador",
            com.example.data.update.AppUpdateInfo.parseGitHubTag(
                "https://github.com/ranox02/achadinho-vip/releases/tag/buscador"
            )
        )
        assertEquals(
            "ranox02" to "achadinho-vip",
            com.example.data.update.AppUpdateInfo.parseGitHubRepo(
                "https://github.com/ranox02/achadinho-vip/releases/tag/buscador"
            )
        )
        assertEquals(
            "https://raw.githubusercontent.com/ranox02/achadinho-vip/main/app.apk",
            com.example.data.update.AppUpdateInfo.normalizeApkDownloadUrl(
                "https://github.com/ranox02/achadinho-vip/blob/main/app.apk"
            )
        )

        val prereleaseListJson = """
            [
              {
                "tag_name": "buscador",
                "prerelease": true,
                "html_url": "https://github.com/ranox02/achadinho-vip/releases/tag/buscador",
                "body": "Versão inicial",
                "assets": [
                  {
                    "name": "achadinho-vip.apk",
                    "browser_download_url": "https://github.com/ranox02/achadinho-vip/releases/download/buscador/achadinho-vip.apk"
                  }
                ]
              }
            ]
        """.trimIndent()
        val parsedList = com.example.data.update.AppUpdateManager.parseGitHubReleasesListJson(
            jsonArrayBody = prereleaseListJson,
            owner = "ranox02",
            repo = "achadinho-vip"
        )
        assertTrue(parsedList.isSuccess)
        assertEquals("buscador", parsedList.getOrThrow().tagName)
        assertEquals(
            "https://github.com/ranox02/achadinho-vip/releases/download/buscador/achadinho-vip.apk",
            parsedList.getOrThrow().apkUrl
        )

        assertTrue(
            com.example.data.update.AppUpdateManager.parseGitHubReleasesListJson(
                jsonArrayBody = "[]",
                owner = "ranox02",
                repo = "achadinho-vip"
            ).isFailure
        )
    }
}


