package com.example.worker

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.R
import com.example.auth.AuthPreferences
import com.example.data.ai.GeminiPromoAssistant
import com.example.data.local.LocalSecretsStore
import com.example.data.model.BotConfig
import com.example.data.network.ShopeeAffiliateService
import com.example.data.network.WhatsAppDispatcher
import com.example.data.repository.AffiliateBotRepository
import com.example.security.configureAppCheck
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

class PromoMonitorWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    companion object {
        private const val TAG = "PromoMonitorWorker"
    }

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        try {
            if (FirebaseApp.getApps(applicationContext).isEmpty()) {
                configureAppCheck(applicationContext, null)
            }

            if (!AuthPreferences.isRememberAccountEnabled(applicationContext)) {
                BotWorkScheduler.syncSchedule(
                    applicationContext,
                    enabled = false,
                    intervalMinutes = BotConfig.DEFAULT_NEW_CHIP_MINUTES
                )
                return@withContext Result.success()
            }

            val userId = Firebase.auth.currentUser?.uid
            if (userId.isNullOrBlank()) {
                Log.d(TAG, "Skipping background scan: no signed-in Firebase user.")
                return@withContext Result.success()
            }

            val dbId = applicationContext.getString(R.string.firestore_database_id)
            val repository = AffiliateBotRepository(FirebaseFirestore.getInstance(dbId))
            val config = repository.getBotConfigOnce(userId)

            if (config != null && !config.botEnabled) {
                BotWorkScheduler.syncSchedule(
                    applicationContext,
                    enabled = false,
                    intervalMinutes = config.effectiveIntervalMinutes
                )
                return@withContext Result.success()
            }
            if (config != null && config.botEnabled) {
                BotWorkScheduler.syncSchedule(
                    applicationContext,
                    enabled = true,
                    intervalMinutes = config.effectiveIntervalMinutes
                )
            }

            val summary = BotScanEngine.runScan(
                appContext = applicationContext,
                repository = repository,
                secretsStore = LocalSecretsStore(applicationContext),
                shopeeService = ShopeeAffiliateService(),
                whatsAppDispatcher = WhatsAppDispatcher(),
                userId = userId,
                isAutomatic = true,
                preloadedConfig = config,
                geminiAssistant = GeminiPromoAssistant()
            )

            Log.d(
                TAG,
                "Background scan complete: checked=${summary.checkedCount}, deals=${summary.dealsHit}, dispatched=${summary.autoDispatched}, reserve1=${summary.reservedCountSlot1}, reserve2=${summary.reservedCountSlot2}"
            )
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            Log.w(TAG, "Transient network error in background worker, retrying: ${e.javaClass.simpleName}")
            Result.retry()
        } catch (e: Exception) {
            Log.e(TAG, "Background promo check failed: ${e.javaClass.simpleName}")
            Result.success()
        }
    }
}
