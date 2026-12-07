package com.example.data.repository

import android.content.Context
import com.example.R
import com.example.data.firebase.OperationType
import com.example.data.firebase.handleFirestoreError
import com.example.data.model.BotConfig
import com.example.data.model.DispatchChannel
import com.example.data.model.DispatchLog
import com.example.data.model.DispatchStatus
import com.example.data.model.ProductStatus
import com.example.data.model.TrackedProduct
import com.example.data.model.WhatsappChannelMode
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

class AffiliateBotRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private fun requireMatchingUser(expectedUserId: String): String {
        val uid = auth.currentUser?.uid
            ?: throw IllegalStateException("Usuário deve estar conectado com o Google.")
        check(uid == expectedUserId) { "Sessão alterada; operação recusada." }
        return uid
    }

    fun observeBotConfig(userId: String): Flow<BotConfig?> {
        require(userId.isNotBlank()) { "userId must not be blank" }
        return db.collection("users")
            .document(userId)
            .collection("botConfig")
            .document("settings")
            .snapshots()
            .map { snapshot ->
                if (!snapshot.exists()) null
                else snapshot.toObject(
                    BotConfig::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                )
            }
    }

    suspend fun getBotConfigOnce(userId: String): BotConfig? {
        val uid = requireMatchingUser(userId)
        val snapshot = db.collection("users")
            .document(uid)
            .collection("botConfig")
            .document("settings")
            .get()
            .await()
        return if (!snapshot.exists()) null
        else snapshot.toObject(
            BotConfig::class.java,
            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
        )
    }

    suspend fun saveBotConfig(userId: String, config: BotConfig): Result<Unit> {
        val docPath = "users/$userId/botConfig/settings"
        return try {
            val uid = requireMatchingUser(userId)
            val channel = WhatsappChannelMode.fromRaw(config.whatsappChannel).name
            val template = config.messageTemplate.trim().ifBlank { BotConfig.DEFAULT_TEMPLATE }.take(1000)
            val minDiscount = config.minDiscountPercent.coerceIn(0L, 99L)
            val interval = BotConfig.sanitizeCheckIntervalMinutes(config.checkIntervalMinutes)

            val docRef = db.collection("users")
                .document(uid)
                .collection("botConfig")
                .document("settings")

            val exists = docRef.get().await().exists()
            if (!exists) {
                val payload = mapOf(
                    "userId" to uid,
                    "affiliateId" to config.affiliateId.trim().take(64),
                    "affiliateId2" to config.affiliateId2.trim().take(64),
                    "subId" to config.subId.trim().take(64),
                    "shopeeAppId" to config.shopeeAppId.trim().take(64),
                    "shopeeAppId2" to config.shopeeAppId2.trim().take(64),
                    "whatsappChannel" to channel,
                    "whatsappRecipient" to config.whatsappRecipient.trim().take(128),
                    "whatsappRecipient2" to config.whatsappRecipient2.trim().take(128),
                    "whatsappRecipient3" to config.whatsappRecipient3.trim().take(128),
                    "whatsappPhoneNumberId" to config.whatsappPhoneNumberId.trim().take(64),
                    "webhookUrl" to config.webhookUrl.trim().take(500),
                    "minDiscountPercent" to minDiscount,
                    "checkIntervalMinutes" to interval,
                    "botEnabled" to config.botEnabled,
                    "messageTemplate" to template,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                docRef.set(payload).await()
            } else {
                val updatePayload = mapOf(
                    "affiliateId" to config.affiliateId.trim().take(64),
                    "affiliateId2" to config.affiliateId2.trim().take(64),
                    "subId" to config.subId.trim().take(64),
                    "shopeeAppId" to config.shopeeAppId.trim().take(64),
                    "shopeeAppId2" to config.shopeeAppId2.trim().take(64),
                    "whatsappChannel" to channel,
                    "whatsappRecipient" to config.whatsappRecipient.trim().take(128),
                    "whatsappRecipient2" to config.whatsappRecipient2.trim().take(128),
                    "whatsappRecipient3" to config.whatsappRecipient3.trim().take(128),
                    "whatsappPhoneNumberId" to config.whatsappPhoneNumberId.trim().take(64),
                    "webhookUrl" to config.webhookUrl.trim().take(500),
                    "minDiscountPercent" to minDiscount,
                    "checkIntervalMinutes" to interval,
                    "botEnabled" to config.botEnabled,
                    "messageTemplate" to template,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                docRef.update(updatePayload).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }

    fun observeProducts(userId: String): Flow<List<TrackedProduct>> {
        require(userId.isNotBlank()) { "userId must not be blank" }
        return db.collection("users")
            .document(userId)
            .collection("products")
            .orderBy("updatedAt", Query.Direction.DESCENDING)
            .snapshots()
            .map { snapshot ->
                snapshot.toObjects(
                    TrackedProduct::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                )
            }
    }

    suspend fun getProductsOnce(userId: String): List<TrackedProduct> {
        val uid = requireMatchingUser(userId)
        val snapshot = db.collection("users")
            .document(uid)
            .collection("products")
            .orderBy("updatedAt", Query.Direction.DESCENDING)
            .get()
            .await()
        return snapshot.toObjects(
            TrackedProduct::class.java,
            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
        )
    }

    suspend fun addProduct(userId: String, product: TrackedProduct): Result<String> {
        var docPath = "users/$userId/products"
        return try {
            val uid = requireMatchingUser(userId)
            val title = product.title.trim().take(240)
            val productUrl = product.productUrl.trim().take(1000)
            val affiliateUrl = product.affiliateUrl.trim().ifBlank { productUrl }.take(1200)
            require(title.isNotEmpty()) { "Título do produto é obrigatório." }
            require(productUrl.isNotEmpty()) { "URL do produto é obrigatória." }

            val docRef = db.collection("users")
                .document(uid)
                .collection("products")
                .document()
            docPath = docRef.path

            val payload = mapOf(
                "userId" to uid,
                "title" to title,
                "productUrl" to productUrl,
                "affiliateUrl" to affiliateUrl,
                "imageUrl" to product.imageUrl.trim().take(1000),
                "category" to product.category.trim().ifBlank { "Geral" }.take(80),
                "currentPrice" to product.currentPrice.coerceIn(0.0, 1_000_000.0),
                "originalPrice" to product.originalPrice.coerceIn(0.0, 1_000_000.0),
                "targetPrice" to product.targetPrice.coerceIn(0.0, 1_000_000.0),
                "discountPercent" to product.discountPercent.coerceIn(0L, 99L),
                "commissionPercent" to product.commissionPercent.coerceIn(0.0, 100.0),
                "status" to ProductStatus.fromRaw(product.status).name,
                "autoSend" to product.autoSend,
                "generatedCopy" to product.generatedCopy.trim().take(2000),
                "accountSlot" to product.effectiveAccountSlot,
                "targetRecipient" to product.targetRecipient.trim().take(128),
                "clicksCount" to product.clicksCount.coerceIn(0L, 100_000_000L),
                "purchasesCount" to product.purchasesCount.coerceIn(0L, 100_000_000L),
                "earnedProfit" to product.earnedProfit.coerceIn(0.0, 100_000_000.0),
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            docRef.set(payload).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updateProduct(userId: String, product: TrackedProduct): Result<Unit> {
        val productId = product.id
        val docPath = "users/$userId/products/$productId"
        return try {
            val uid = requireMatchingUser(userId)
            require(productId.isNotBlank()) { "ID do produto inválido." }
            val title = product.title.trim().take(240)
            val productUrl = product.productUrl.trim().take(1000)
            val affiliateUrl = product.affiliateUrl.trim().ifBlank { productUrl }.take(1200)
            require(title.isNotEmpty()) { "Título do produto é obrigatório." }
            require(productUrl.isNotEmpty()) { "URL do produto é obrigatória." }

            val docRef = db.collection("users")
                .document(uid)
                .collection("products")
                .document(productId)

            val payload = mapOf(
                "title" to title,
                "productUrl" to productUrl,
                "affiliateUrl" to affiliateUrl,
                "imageUrl" to product.imageUrl.trim().take(1000),
                "category" to product.category.trim().ifBlank { "Geral" }.take(80),
                "currentPrice" to product.currentPrice.coerceIn(0.0, 1_000_000.0),
                "originalPrice" to product.originalPrice.coerceIn(0.0, 1_000_000.0),
                "targetPrice" to product.targetPrice.coerceIn(0.0, 1_000_000.0),
                "discountPercent" to product.discountPercent.coerceIn(0L, 99L),
                "commissionPercent" to product.commissionPercent.coerceIn(0.0, 100.0),
                "status" to ProductStatus.fromRaw(product.status).name,
                "autoSend" to product.autoSend,
                "generatedCopy" to product.generatedCopy.trim().take(2000),
                "accountSlot" to product.effectiveAccountSlot,
                "targetRecipient" to product.targetRecipient.trim().take(128),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            docRef.update(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun recordCheckResult(
        userId: String,
        productId: String,
        title: String,
        imageUrl: String,
        currentPrice: Double,
        originalPrice: Double,
        discountPercent: Long,
        status: ProductStatus,
        generatedCopy: String,
        markSentNow: Boolean
    ): Result<Unit> {
        val docPath = "users/$userId/products/$productId"
        return try {
            val uid = requireMatchingUser(userId)
            require(productId.isNotBlank()) { "ID do produto inválido." }
            val docRef = db.collection("users")
                .document(uid)
                .collection("products")
                .document(productId)

            val updateMap = mutableMapOf<String, Any>(
                "title" to title.trim().ifBlank { "Produto Shopee" }.take(240),
                "imageUrl" to imageUrl.trim().take(1000),
                "currentPrice" to currentPrice.coerceIn(0.0, 1_000_000.0),
                "originalPrice" to originalPrice.coerceIn(0.0, 1_000_000.0),
                "discountPercent" to discountPercent.coerceIn(0L, 99L),
                "status" to status.name,
                "generatedCopy" to generatedCopy.trim().take(2000),
                "lastCheckedAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            if (markSentNow) {
                updateMap["lastSentAt"] = FieldValue.serverTimestamp()
            }
            docRef.update(updateMap).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updateProductMetrics(
        userId: String,
        productId: String,
        clicksCount: Long,
        purchasesCount: Long,
        earnedProfit: Double
    ): Result<Unit> {
        val docPath = "users/$userId/products/$productId"
        return try {
            val uid = requireMatchingUser(userId)
            require(productId.isNotBlank()) { "ID do produto inválido." }
            val docRef = db.collection("users")
                .document(uid)
                .collection("products")
                .document(productId)
            docRef.update(
                mapOf(
                    "clicksCount" to clicksCount.coerceIn(0L, 100_000_000L),
                    "purchasesCount" to purchasesCount.coerceIn(0L, 100_000_000L),
                    "earnedProfit" to earnedProfit.coerceIn(0.0, 100_000_000.0),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun incrementProductClick(
        userId: String,
        productId: String
    ): Result<Unit> {
        val docPath = "users/$userId/products/$productId"
        return try {
            val uid = requireMatchingUser(userId)
            require(productId.isNotBlank()) { "ID do produto inválido." }
            val docRef = db.collection("users")
                .document(uid)
                .collection("products")
                .document(productId)
            docRef.update(
                mapOf(
                    "clicksCount" to FieldValue.increment(1L),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteProduct(userId: String, productId: String): Result<Unit> {
        val docPath = "users/$userId/products/$productId"
        return try {
            val uid = requireMatchingUser(userId)
            require(productId.isNotBlank()) { "ID do produto inválido." }
            db.collection("users")
                .document(uid)
                .collection("products")
                .document(productId)
                .delete()
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    fun observeDispatchLogs(userId: String): Flow<List<DispatchLog>> {
        require(userId.isNotBlank()) { "userId must not be blank" }
        return db.collection("users")
            .document(userId)
            .collection("dispatchLogs")
            .orderBy("createdAt", Query.Direction.DESCENDING)
            .limit(80)
            .snapshots()
            .map { snapshot ->
                snapshot.toObjects(
                    DispatchLog::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                )
            }
    }

    suspend fun addDispatchLog(userId: String, log: DispatchLog): Result<Unit> {
        var docPath = "users/$userId/dispatchLogs"
        return try {
            val uid = requireMatchingUser(userId)
            val docRef = db.collection("users")
                .document(uid)
                .collection("dispatchLogs")
                .document()
            docPath = docRef.path
            val payload = mapOf(
                "userId" to uid,
                "productId" to log.productId.trim().ifBlank { "manual" }.take(128),
                "productTitle" to log.productTitle.trim().ifBlank { "Oferta Shopee" }.take(240),
                "affiliateUrl" to log.affiliateUrl.trim().ifBlank { "https://shopee.com.br" }.take(1200),
                "channel" to DispatchChannel.fromRaw(log.channel).name,
                "recipient" to log.recipient.trim().take(128),
                "messagePreview" to log.messagePreview.trim().ifBlank { "Oferta enviada" }.take(2000),
                "status" to DispatchStatus.fromRaw(log.status).name,
                "errorMessage" to log.errorMessage.trim().take(500),
                "createdAt" to FieldValue.serverTimestamp()
            )
            docRef.set(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun clearDispatchLogs(userId: String, logIds: List<String>): Result<Unit> {
        val basePath = "users/$userId/dispatchLogs"
        return try {
            val uid = requireMatchingUser(userId)
            if (logIds.isEmpty()) return Result.success(Unit)
            val batch = db.batch()
            logIds.take(400).forEach { logId ->
                if (logId.isNotBlank()) {
                    val ref = db.collection("users")
                        .document(uid)
                        .collection("dispatchLogs")
                        .document(logId)
                    batch.delete(ref)
                }
            }
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, basePath)
            Result.failure(e)
        }
    }
}
