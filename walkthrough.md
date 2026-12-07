# Security Summary

**Reviewed Files**: 22
**Issues Resolved**: 6

### Issues Resolved
| Area | File | Line | What Was Happening | Impact | Status | How It Was Fixed |
|---|---|---|---|---|---|---|
| Cross-App Intent Authentication | `app/src/main/java/com/example/MainActivity.kt` & `app/src/main/java/com/example/data/network/WhatsAppDispatcher.kt` | 60 / 160 | External apps could launch `MainActivity` with forged share extras (`extra_auto_share_offer`) and even hijack valid product IDs to inject spoofed messages or image links. | High | Fixed | Added an app-private 256-bit HMAC-SHA256 verification token (`extra_internal_share_token`) generated for internal notifications and verified via constant-time comparison before processing any share intent. |
| OTA Update Package & Signature Verification | `app/src/main/java/com/example/data/update/AppUpdateManager.kt` | 287 | The self-updater checked only ZIP header bytes (`PK`) and final host strings without validating redirect network hops, file size limits, package ID, version downgrade, or the APK's signing certificate. | High | Fixed | Added a network interceptor validating HTTPS + public DNS on every redirect hop, enforced a 150 MB size cap, and verified matching package ID, version code, and SHA-256 signing certificate digest before launching Android PackageInstaller. |
| Untrusted Intent Payload Binding | `app/src/main/java/com/example/ui/viewmodel/BotDashboardViewModel.kt` | 508 | Captured offer dispatches could still persist caller-supplied message text into Firestore (`generatedCopy`) and fall back to unvalidated URLs when handling product alerts. | Medium | Fixed | Strictly bound captured offer messages, target groups, affiliate links, and product image URLs exclusively to the authenticated database product record and validated URLs in `saveProduct` and `saveSettings`. |
| Admin Rule Email Verification & URL Schemes | `firestore.rules` | 222 | Global `/system/app_update` write rules checked only the admin email string without confirming `email_verified == true`, and URL fields lacked strict `^https://.*` format rules. | Medium | Fixed | Added `request.auth.token.email_verified == true` to admin update writes, added `versionCode` upper bounds, and enforced `^https://.*` rules on `apkUrl`, `webhookUrl`, `productUrl`, `affiliateUrl`, and `imageUrl`. |
| Unvalidated Image Downloads & Response Logging | `app/src/main/java/com/example/data/network/WhatsAppDispatcher.kt` | 300 / 839 | Share image downloads checked only `https://` prefix without DNS/IP checks, `Content-Type`, size cap, or bitmap decoding, and Green-API errors logged raw HTTP response bodies to Logcat. | Medium | Fixed | Switched all image URL checks to `UrlSecurityValidator.isPublicHttpsUrl`, enforced `image/*` content type + 10 MB limit + `BitmapFactory` validation + cache cleanup, and removed raw HTTP body logging. |
| Network Transport Security | `app/src/main/AndroidManifest.xml` | 23 | Cleartext traffic wasn't explicitly disabled at the Android OS application level. | Medium | Fixed | Added `android:usesCleartextTraffic="false"` so the Android OS strictly prohibits non-HTTPS cleartext traffic. |

### Safeguards Verified
| Area | File | How It's Protected |
|---|---|---|
| Credentials & Secrets | `app/src/main/java/com/example/data/local/LocalSecretsStore.kt` | API keys, tokens, and secrets are encrypted with hardware-backed Android KeyStore AES-GCM (256-bit) before saving to private storage and excluded from backups. |
| Cloud Database Access | `firestore.rules` | Zero-trust default-deny rules enforce strict user-ownership, verified admin update access, schema bounds, key whitelisting, and cross-user isolation. |
| Outbound Request Protection | `app/src/main/java/com/example/data/network/UrlSecurityValidator.kt` | Outbound HTTP requests are restricted to HTTPS and validate target domains and resolved IP addresses to block private networks, carrier NAT, and loopbacks. |
| Server-Side AI Logic | `app/src/main/java/com/example/data/ai/GeminiPromoAssistant.kt` & `app/src/main/java/com/example/security/AppCheckHelper.kt` | Gemini AI operates via Firebase AI Logic with App Check attestation; no API keys are stored or exposed on the client. |
| Zero-Permission Photo Selection & Biometrics | `app/src/main/java/com/example/ui/screens/SettingsScreen.kt` & `app/src/main/java/com/example/auth/BiometricHelper.kt` | Custom background selection uses Android Photo Picker without broad storage permissions, and biometric unlock gates Credential Manager + Firebase Auth sign-in. |
| Anti-Ban WhatsApp Rate Limiting | `app/src/main/java/com/example/worker/BotScanEngine.kt` & `app/src/main/java/com/example/data/model/Models.kt` | Enforces a strict 20-minute spacing per active account slot to safeguard WhatsApp numbers against ban triggers. |

## PoC Verification

### Forged Cross-App Intent Hijacking Prevention

#### Summary
| Field | Value |
|---|---|
| Issue Type | Cross-App Intent Forgery / Unauthorized WhatsApp Trigger |
| Impact | High |
| Affected File | `app/src/main/java/com/example/MainActivity.kt:60` |
| Test Scenario | External rogue app sends an Intent to `MainActivity` with `extra_auto_share_offer = true`, a valid `productId`, and `extra_internal_share_token = "forged"` (or omitted) |

#### How It Was Fixed
Notification PendingIntents now embed an HMAC-SHA256 signature generated from a per-install 256-bit `SecureRandom` secret kept in private app storage. `MainActivity` strips incoming share extras and requires constant-time token verification (`MessageDigest.isEqual`) before publishing to `WhatsAppShareTriggerBus`, while `BotDashboardViewModel` builds the final dispatch exclusively from the stored product record.

#### Step-by-Step Trace
| Step | What Happens in the Code | Outcome |
|---|---|---|
| 1 | Rogue Intent reaches `MainActivity.handleShareIntent(intent)` | Reads `productId`, `affiliateUrl`, `message`, and `token` |
| 2 | Calls `WhatsAppDispatcher.verifyInternalShareToken(this, productId, affiliateUrl, token)` | Constant-time `MessageDigest.isEqual` returns `false` |
| 3 | Guard aborts and logs `"Rejected unauthenticated external share intent."` | **Handled Safely** (WhatsApp is never opened) |

#### Conclusion
**Fix Verified** - External apps cannot forge notifications or inject custom WhatsApp messages or links into Achadinhos VIP.

---

### Malicious OTA APK Substitution & Redirect Prevention

#### Summary
| Field | Value |
|---|---|
| Issue Type | Unsigned or Swapped APK Package Installation / Redirect Bypass |
| Impact | High |
| Affected File | `app/src/main/java/com/example/data/update/AppUpdateManager.kt:287` |
| Test Scenario | Compromised update URL redirects to a private IP, serves a >150 MB payload, or serves a valid ZIP/APK signed by a different key or with a different package name |

#### How It Was Fixed
Added an OkHttp network interceptor enforcing HTTPS and public IP resolution on every redirect hop, enforced a 150 MB download limit, and verified via Android `PackageManager` that any downloaded APK matches `context.packageName`, has `versionCode >= expectedVersion`, and shares the installed app's SHA-256 signing certificate digest before prompting installation.

#### Step-by-Step Trace
| Step | What Happens in the Code | Outcome |
|---|---|---|
| 1 | Download request or HTTP redirect targets a non-HTTPS or private IP | Network interceptor throws `IOException` immediately |
| 2 | Downloaded APK exceeds 150 MB or fails ZIP signature check | Stream aborts and partial file is deleted |
| 3 | `verifyDownloadedApkIdentity` compares package ID, version code, and SHA-256 signing certificate | Mismatched APK is deleted (`targetApk.delete()`) before `triggerPackageInstaller` |

#### Conclusion
**Fix Verified** - Redirect attacks, oversized payloads, package substitution, and unauthorized APK updates are automatically blocked and deleted.

---

### Unverified Admin Claim & Insecure Update URL in Cloud Rules

#### Summary
| Field | Value |
|---|---|
| Issue Type | Weak Admin Claim Verification & Unvalidated URL Scheme in Database Rules |
| Impact | Medium |
| Affected File | `firestore.rules:222` |
| Test Scenario | Caller authenticated with `email = "ranox853@gmail.com"` and `email_verified = false`, or verified admin attempting to write `apkUrl = "http://malicious.example.com/app.apk"` |

#### How It Was Fixed
Updated `/system/{docId}` create/update rules to require `request.auth.token.email_verified == true` and added `isHttpsUrl` / `isHttpsUrlOrEmpty` regex enforcement across `AppUpdateInfo`, `BotConfig`, `TrackedProduct`, and `DispatchLog`.

#### Step-by-Step Trace
| Step | What Happens in the Code | Outcome |
|---|---|---|
| 1 | Unverified token or regular user sends write to `/system/app_update` | Fails `request.auth.token.email == '...' && request.auth.token.email_verified == true` |
| 2 | Write includes `apkUrl = "http://..."` or `webhookUrl = "http://192.168.1.50"` | Fails `isHttpsUrl` / `isHttpsUrlOrEmpty` rule check |
| 3 | Firestore denies the request | **Handled Safely** |

#### Conclusion
**Fix Verified** - Unverified accounts and non-HTTPS update or product links are rejected at the cloud database boundary.
