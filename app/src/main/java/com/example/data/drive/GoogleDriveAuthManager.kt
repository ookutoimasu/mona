package com.example.data.drive

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.browser.customtabs.CustomTabsIntent
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private val Context.driveTokenStore: DataStore<Preferences> by preferencesDataStore(name = "mono_drive_tokens")

data class DriveAccountInfo(
    val displayName: String,
    val email: String,
    val photoUrl: String = "",
)

sealed interface DriveAuthResult {
    data class Success(val account: DriveAccountInfo) : DriveAuthResult
    data class Error(val message: String) : DriveAuthResult
}

/**
 * Handles Google OAuth 2.0 + PKCE (S256) via Chrome Custom Tabs with Android Keystore AES-GCM
 * encrypted token persistence and automatic refresh-token renewal.
 */
class GoogleDriveAuthManager private constructor(
    private val context: Context,
) {
    private val tokenMutex = Mutex()
    private val okHttp = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(25, TimeUnit.SECONDS)
        .build()

    private object Keys {
        val ENC_ACCESS_TOKEN = stringPreferencesKey("enc_access_token")
        val ENC_REFRESH_TOKEN = stringPreferencesKey("enc_refresh_token")
        val EXPIRES_AT_MS = longPreferencesKey("expires_at_ms")
        val ACTIVE_CLIENT_ID = stringPreferencesKey("active_client_id")
        val PENDING_VERIFIER = stringPreferencesKey("pending_pkce_verifier")
        val PENDING_STATE = stringPreferencesKey("pending_oauth_state")
        val PENDING_CLIENT_ID = stringPreferencesKey("pending_client_id")
    }

    /**
     * Initiates Google OAuth 2.0 + PKCE in Chrome Custom Tabs.
     */
    suspend fun launchSignIn(activityContext: Context, rawClientId: String): Result<Unit> {
        val clientId = resolveClientId(rawClientId)
        if (clientId.isBlank()) {
            return Result.failure(IllegalArgumentException("Enter your Google OAuth Client ID first"))
        }

        val verifier = generateCodeVerifier()
        val challenge = computeCodeChallenge(verifier)
        val state = generateRandomUrlSafe(24)

        context.driveTokenStore.edit { prefs ->
            prefs[Keys.PENDING_VERIFIER] = encrypt(verifier)
            prefs[Keys.PENDING_STATE] = state
            prefs[Keys.PENDING_CLIENT_ID] = clientId
        }

        val authUrl = AUTH_ENDPOINT.toHttpUrl().newBuilder()
            .addQueryParameter("client_id", clientId)
            .addQueryParameter("redirect_uri", REDIRECT_URI)
            .addQueryParameter("response_type", "code")
            .addQueryParameter("scope", OAUTH_SCOPES)
            .addQueryParameter("code_challenge", challenge)
            .addQueryParameter("code_challenge_method", "S256")
            .addQueryParameter("state", state)
            .addQueryParameter("access_type", "offline")
            .addQueryParameter("prompt", "consent")
            .build()
            .toString()

        val uri = Uri.parse(authUrl)
        return runCatching {
            val customTabs = CustomTabsIntent.Builder()
                .setShowTitle(true)
                .build()
            customTabs.launchUrl(activityContext, uri)
        }.recoverCatching {
            val fallback = Intent(Intent.ACTION_VIEW, uri).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            activityContext.startActivity(fallback)
        }
    }

    /**
     * Validates OAuth redirect callback, verifies PKCE state, exchanges authorization code for tokens,
     * encrypts and stores tokens, and fetches the Google account profile.
     */
    suspend fun handleAuthRedirect(callbackUri: Uri): DriveAuthResult = withContext(Dispatchers.IO) {
        if (!isOAuthRedirectUri(callbackUri)) {
            return@withContext DriveAuthResult.Error("Invalid OAuth callback")
        }

        val errorParam = callbackUri.getQueryParameter("error")
        if (!errorParam.isNullOrBlank()) {
            clearPendingPkce()
            return@withContext DriveAuthResult.Error("Google sign-in cancelled ($errorParam)")
        }

        val code = callbackUri.getQueryParameter("code")
        val returnedState = callbackUri.getQueryParameter("state")
        if (code.isNullOrBlank() || returnedState.isNullOrBlank()) {
            clearPendingPkce()
            return@withContext DriveAuthResult.Error("Missing authorization code")
        }

        val stored = context.driveTokenStore.data.first()
        val expectedState = stored[Keys.PENDING_STATE].orEmpty()
        val encVerifier = stored[Keys.PENDING_VERIFIER].orEmpty()
        val clientId = stored[Keys.PENDING_CLIENT_ID].orEmpty()
        clearPendingPkce()

        if (expectedState.isBlank() || expectedState != returnedState) {
            return@withContext DriveAuthResult.Error("OAuth state verification failed")
        }
        val verifier = decrypt(encVerifier)
        if (verifier.isNullOrBlank() || clientId.isBlank()) {
            return@withContext DriveAuthResult.Error("PKCE session expired — please try again")
        }

        val formBody = FormBody.Builder()
            .add("client_id", clientId)
            .add("code", code)
            .add("code_verifier", verifier)
            .add("grant_type", "authorization_code")
            .add("redirect_uri", REDIRECT_URI)
            .build()

        val request = Request.Builder()
            .url(TOKEN_ENDPOINT)
            .post(formBody)
            .build()

        val tokenJson = runCatching {
            okHttp.newCall(request).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val errDesc = runCatching { JSONObject(raw).optString("error_description") }.getOrNull()
                    return@withContext DriveAuthResult.Error(
                        errDesc?.takeIf { it.isNotBlank() } ?: "Token exchange failed (${resp.code})",
                    )
                }
                JSONObject(raw)
            }
        }.getOrElse { e ->
            return@withContext DriveAuthResult.Error("Network error during sign-in: ${e.message ?: "failed"}")
        }

        val accessToken = tokenJson.optString("access_token", "")
        val refreshToken = tokenJson.optString("refresh_token", "")
        val expiresInSec = tokenJson.optLong("expires_in", 3600L)
        if (accessToken.isBlank()) {
            return@withContext DriveAuthResult.Error("Google did not return an access token")
        }

        val expiresAtMs = System.currentTimeMillis() + (expiresInSec.coerceAtLeast(60L) * 1000L)
        saveTokens(
            accessToken = accessToken,
            refreshToken = refreshToken.takeIf { it.isNotBlank() },
            expiresAtMs = expiresAtMs,
            clientId = clientId,
        )

        val account = fetchAccountInfo(accessToken)
        DriveAuthResult.Success(account)
    }

    /**
     * Returns a fresh OAuth access token, automatically renewing via refresh_token when near expiry.
     */
    suspend fun getValidAccessToken(): String? = tokenMutex.withLock {
        withContext(Dispatchers.IO) {
            val prefs = context.driveTokenStore.data.first()
            val encAccess = prefs[Keys.ENC_ACCESS_TOKEN].orEmpty()
            val encRefresh = prefs[Keys.ENC_REFRESH_TOKEN].orEmpty()
            val expiresAt = prefs[Keys.EXPIRES_AT_MS] ?: 0L
            val clientId = prefs[Keys.ACTIVE_CLIENT_ID].orEmpty()

            val accessToken = decrypt(encAccess)
            val now = System.currentTimeMillis()
            if (!accessToken.isNullOrBlank() && expiresAt - 60_000L > now) {
                return@withContext accessToken
            }

            val refreshToken = decrypt(encRefresh)
            if (refreshToken.isNullOrBlank() || clientId.isBlank()) {
                return@withContext accessToken?.takeIf { expiresAt > now }
            }

            refreshAccessTokenLocked(clientId, refreshToken)
        }
    }

    /**
     * Synchronous helper for Media3 ResolvingDataSource (invoked on ExoPlayer's background loader thread).
     */
    fun getValidAccessTokenBlocking(): String? = runBlocking { getValidAccessToken() }

    suspend fun hasStoredCredentials(): Boolean = withContext(Dispatchers.IO) {
        val prefs = context.driveTokenStore.data.first()
        !prefs[Keys.ENC_ACCESS_TOKEN].isNullOrBlank() || !prefs[Keys.ENC_REFRESH_TOKEN].isNullOrBlank()
    }

    suspend fun signOut() = withContext(Dispatchers.IO) {
        tokenMutex.withLock {
            val prefs = context.driveTokenStore.data.first()
            val tokenToRevoke = decrypt(prefs[Keys.ENC_REFRESH_TOKEN].orEmpty())
                ?: decrypt(prefs[Keys.ENC_ACCESS_TOKEN].orEmpty())

            context.driveTokenStore.edit { it.clear() }

            if (!tokenToRevoke.isNullOrBlank()) {
                runCatching {
                    val body = FormBody.Builder().add("token", tokenToRevoke).build()
                    val req = Request.Builder().url(REVOKE_ENDPOINT).post(body).build()
                    okHttp.newCall(req).execute().close()
                }
            }
        }
    }

    private suspend fun refreshAccessTokenLocked(clientId: String, refreshToken: String): String? {
        val formBody = FormBody.Builder()
            .add("client_id", clientId)
            .add("refresh_token", refreshToken)
            .add("grant_type", "refresh_token")
            .build()

        val request = Request.Builder()
            .url(TOKEN_ENDPOINT)
            .post(formBody)
            .build()

        return runCatching {
            okHttp.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val json = JSONObject(resp.body?.string().orEmpty())
                val newAccess = json.optString("access_token", "")
                val newRefresh = json.optString("refresh_token", "").takeIf { it.isNotBlank() }
                val expiresIn = json.optLong("expires_in", 3600L)
                if (newAccess.isBlank()) return@use null
                val expiresAt = System.currentTimeMillis() + (expiresIn.coerceAtLeast(60L) * 1000L)
                saveTokens(newAccess, newRefresh ?: refreshToken, expiresAt, clientId)
                newAccess
            }
        }.getOrNull()
    }

    private suspend fun saveTokens(
        accessToken: String,
        refreshToken: String?,
        expiresAtMs: Long,
        clientId: String,
    ) {
        context.driveTokenStore.edit { prefs ->
            prefs[Keys.ENC_ACCESS_TOKEN] = encrypt(accessToken)
            if (!refreshToken.isNullOrBlank()) {
                prefs[Keys.ENC_REFRESH_TOKEN] = encrypt(refreshToken)
            }
            prefs[Keys.EXPIRES_AT_MS] = expiresAtMs
            prefs[Keys.ACTIVE_CLIENT_ID] = clientId
        }
    }

    private suspend fun clearPendingPkce() {
        context.driveTokenStore.edit { prefs ->
            prefs.remove(Keys.PENDING_VERIFIER)
            prefs.remove(Keys.PENDING_STATE)
            prefs.remove(Keys.PENDING_CLIENT_ID)
        }
    }

    suspend fun fetchConnectedAccountInfo(): DriveAccountInfo? = withContext(Dispatchers.IO) {
        val token = getValidAccessToken() ?: return@withContext null
        fetchAccountInfo(token)
    }

    private fun fetchAccountInfo(accessToken: String): DriveAccountInfo {
        // Primary: Drive v3 about?fields=user(displayName,emailAddress,photoLink) (no extra scopes required)
        val driveReq = Request.Builder()
            .url("https://www.googleapis.com/drive/v3/about?fields=user(displayName,emailAddress,photoLink)")
            .header("Authorization", "Bearer $accessToken")
            .get()
            .build()
        val fromDrive = runCatching {
            okHttp.newCall(driveReq).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val user = JSONObject(resp.body?.string().orEmpty()).optJSONObject("user") ?: return@use null
                val name = user.optString("displayName", "").trim()
                val email = user.optString("emailAddress", "").trim()
                val rawPhoto = user.optString("photoLink", "").trim()
                val safePhoto = rawPhoto.takeIf { it.startsWith("https://", ignoreCase = true) }.orEmpty()
                if (name.isNotBlank() || email.isNotBlank()) {
                    DriveAccountInfo(
                        displayName = name.ifBlank { email.substringBefore("@").ifBlank { "Google Account" } },
                        email = email,
                        photoUrl = safePhoto,
                    )
                } else null
            }
        }.getOrNull()
        if (fromDrive != null) return fromDrive

        // Fallback: OpenID userinfo
        val infoReq = Request.Builder()
            .url("https://www.googleapis.com/oauth2/v3/userinfo")
            .header("Authorization", "Bearer $accessToken")
            .get()
            .build()
        return runCatching {
            okHttp.newCall(infoReq).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val json = JSONObject(resp.body?.string().orEmpty())
                val name = json.optString("name", "").trim()
                val email = json.optString("email", "").trim()
                val rawPhoto = json.optString("picture", "").trim()
                val safePhoto = rawPhoto.takeIf { it.startsWith("https://", ignoreCase = true) }.orEmpty()
                DriveAccountInfo(
                    displayName = name.ifBlank { email.substringBefore("@").ifBlank { "Google Account" } },
                    email = email,
                    photoUrl = safePhoto,
                )
            }
        }.getOrNull() ?: DriveAccountInfo(displayName = "Google Drive", email = "")
    }

    // --- Android Keystore AES/GCM Token Encryption ---

    private fun getOrCreateAesKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(KEYSTORE_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEYSTORE_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    private fun encrypt(plainText: String): String {
        if (plainText.isEmpty()) return ""
        return runCatching {
            val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateAesKey())
            val iv = cipher.iv
            val encrypted = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
            val ivB64 = Base64.encodeToString(iv, Base64.NO_WRAP)
            val dataB64 = Base64.encodeToString(encrypted, Base64.NO_WRAP)
            "v1:$ivB64:$dataB64"
        }.getOrDefault("")
    }

    private fun decrypt(payload: String): String? {
        if (payload.isBlank()) return null
        if (!payload.startsWith("v1:")) return null
        return runCatching {
            val parts = payload.split(":")
            if (parts.size != 3) return null
            val iv = Base64.decode(parts[1], Base64.NO_WRAP)
            val data = Base64.decode(parts[2], Base64.NO_WRAP)
            val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateAesKey(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(data), Charsets.UTF_8)
        }.getOrNull()
    }

    // --- PKCE Helpers ---

    private fun generateCodeVerifier(): String = generateRandomUrlSafe(64)

    private fun generateRandomUrlSafe(byteCount: Int): String {
        val bytes = ByteArray(byteCount)
        SecureRandom().nextBytes(bytes)
        return Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    private fun computeCodeChallenge(verifier: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII))
        return Base64.encodeToString(digest, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    companion object {
        // Public Android OAuth Client ID (no client secret; bound to APK package + signing SHA-1)
        const val DEFAULT_GOOGLE_OAUTH_CLIENT_ID =
            "962575859927-aliq6srckicivbpa7rdhpo251v99lss7.apps.googleusercontent.com"

        const val APP_PACKAGE_SCHEME = "com.aistudio.monomusic.qrvkxm"
        const val REDIRECT_URI = "$APP_PACKAGE_SCHEME:/oauth2redirect"
        const val SCOPE_DRIVE = "https://www.googleapis.com/auth/drive"
        const val SCOPE_DRIVE_READONLY = "https://www.googleapis.com/auth/drive.readonly"
        const val SCOPE_DRIVE_FILE = "https://www.googleapis.com/auth/drive.file"
        const val OAUTH_SCOPES = "$SCOPE_DRIVE openid email profile"

        fun resolveClientId(customClientId: String): String =
            customClientId.trim().ifBlank { DEFAULT_GOOGLE_OAUTH_CLIENT_ID }

        private const val AUTH_ENDPOINT = "https://accounts.google.com/o/oauth2/v2/auth"
        private const val TOKEN_ENDPOINT = "https://oauth2.googleapis.com/token"
        private const val REVOKE_ENDPOINT = "https://oauth2.googleapis.com/revoke"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEYSTORE_ALIAS = "mono_drive_oauth_aes_v1"
        private const val AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding"

        @Volatile
        private var instance: GoogleDriveAuthManager? = null

        fun getInstance(context: Context): GoogleDriveAuthManager {
            return instance ?: synchronized(this) {
                instance ?: GoogleDriveAuthManager(context.applicationContext).also { instance = it }
            }
        }

        fun isOAuthRedirectUri(uri: Uri?): Boolean {
            if (uri == null) return false
            if (uri.scheme != APP_PACKAGE_SCHEME) return false
            return uri.path == "/oauth2redirect" || uri.host == "oauth2redirect"
        }

        /**
         * Computes the real SHA-1 signing certificate fingerprint of the currently installed APK
         * for easy pasting into Google Cloud Console's Android OAuth Client ID setup.
         */
        fun computeApkSha1Fingerprint(context: Context): String {
            return runCatching {
                val pm = context.packageManager
                val pkg = context.packageName
                val certBytes: ByteArray? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    val info = pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES)
                    val signingInfo = info.signingInfo
                    val sigs = if (signingInfo?.hasMultipleSigners() == true) {
                        signingInfo.apkContentsSigners
                    } else {
                        signingInfo?.signingCertificateHistory
                    }
                    sigs?.firstOrNull()?.toByteArray()
                } else {
                    @Suppress("DEPRECATION")
                    val info = pm.getPackageInfo(pkg, PackageManager.GET_SIGNATURES)
                    @Suppress("DEPRECATION")
                    info.signatures?.firstOrNull()?.toByteArray()
                }
                if (certBytes == null) return@runCatching "Unavailable"
                val sha1 = MessageDigest.getInstance("SHA-1").digest(certBytes)
                sha1.joinToString(":") { "%02X".format(it) }
            }.getOrDefault("Unavailable")
        }
    }
}
