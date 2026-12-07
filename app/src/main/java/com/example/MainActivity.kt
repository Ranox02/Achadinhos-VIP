package com.example

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.fragment.app.FragmentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import com.example.data.network.CapturedIntentOffer
import com.example.data.network.WhatsAppDispatcher
import com.example.data.network.WhatsAppShareTriggerBus
import com.example.security.configureAppCheck
import com.example.ui.AppNavigation
import com.example.ui.theme.AfiliaBotTheme

class MainActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)

        // Configure Firebase App Check before Compose UI, ViewModels, or Firebase operations.
        configureAppCheck(this, intent)
        handleShareIntent(intent)

        setContent {
            AfiliaBotTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    AppNavigation()
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShareIntent(intent)
    }

    private fun handleShareIntent(intent: Intent?) {
        if (intent == null) return
        val shouldShare = intent.getBooleanExtra(WhatsAppDispatcher.EXTRA_AUTO_SHARE_OFFER, false)
        if (!shouldShare) return

        val productId = intent.getStringExtra(WhatsAppDispatcher.EXTRA_SHARE_PRODUCT_ID).orEmpty()
        val affiliateUrl = intent.getStringExtra(WhatsAppDispatcher.EXTRA_SHARE_AFFILIATE_URL).orEmpty()
        val message = intent.getStringExtra(WhatsAppDispatcher.EXTRA_SHARE_MESSAGE).orEmpty()
        val token = intent.getStringExtra(WhatsAppDispatcher.EXTRA_INTERNAL_SHARE_TOKEN)

        intent.removeExtra(WhatsAppDispatcher.EXTRA_AUTO_SHARE_OFFER)
        intent.removeExtra(WhatsAppDispatcher.EXTRA_INTERNAL_SHARE_TOKEN)

        if (message.isBlank() ||
            productId.isBlank() ||
            !WhatsAppDispatcher.verifyInternalShareToken(this, productId, affiliateUrl, token)
        ) {
            android.util.Log.w("MainActivity", "Rejected unauthenticated external share intent.")
            return
        }

        val offer = CapturedIntentOffer(
            productId = productId,
            productTitle = intent.getStringExtra(WhatsAppDispatcher.EXTRA_SHARE_PRODUCT_TITLE).orEmpty(),
            affiliateUrl = affiliateUrl,
            message = message,
            recipient = intent.getStringExtra(WhatsAppDispatcher.EXTRA_SHARE_RECIPIENT).orEmpty(),
            imageUrl = intent.getStringExtra(WhatsAppDispatcher.EXTRA_SHARE_IMAGE_URL).orEmpty(),
            isAutomaticCapture = true
        )
        WhatsAppShareTriggerBus.publish(offer)
    }
}
