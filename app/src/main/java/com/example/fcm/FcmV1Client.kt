package com.example.fcm

import android.util.Base64
import com.example.BuildConfig
import com.example.data.model.LocationProtocol
import com.example.data.model.ServiceAccountConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.security.KeyFactory
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.PKCS8EncodedKeySpec
import java.util.concurrent.TimeUnit

object FcmV1Client {

    private const val FCM_SCOPE = "https://www.googleapis.com/auth/firebase.messaging"
    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    private val tokenMutex = Mutex()
    private var cachedToken: String? = null
    private var cachedTokenExpiresAtEpochSec: Long = 0L
    private var cachedForEmail: String? = null

    suspend fun sendDataMessage(
        serviceAccount: ServiceAccountConfig,
        targetFcmToken: String,
        data: Map<String, String>,
        ttlSeconds: Long = 120L
    ): Result<Unit> = sendFcmTargetMessage(
        serviceAccount = serviceAccount,
        targetField = "token",
        targetValue = targetFcmToken,
        emptyTargetError = "Token FCM del destinatario mancante.",
        data = data,
        ttlSeconds = ttlSeconds
    )

    suspend fun sendTopicDataMessage(
        serviceAccount: ServiceAccountConfig,
        topic: String,
        data: Map<String, String>,
        ttlSeconds: Long = 86_400L
    ): Result<Unit> = sendFcmTargetMessage(
        serviceAccount = serviceAccount,
        targetField = "topic",
        targetValue = topic,
        emptyTargetError = "Topic FCM mancante.",
        data = data,
        ttlSeconds = ttlSeconds
    )

    private suspend fun sendFcmTargetMessage(
        serviceAccount: ServiceAccountConfig,
        targetField: String,
        targetValue: String,
        emptyTargetError: String,
        data: Map<String, String>,
        ttlSeconds: Long
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            require(targetValue.isNotBlank()) { emptyTargetError }
            var accessToken = getOrRefreshAccessToken(serviceAccount, forceRefresh = false)
            var responseResult = executeFcmPost(
                projectId = serviceAccount.projectId,
                accessToken = accessToken,
                targetField = targetField,
                targetValue = targetValue,
                data = data,
                ttlSeconds = ttlSeconds
            )
            if (responseResult.code == 401) {
                accessToken = getOrRefreshAccessToken(serviceAccount, forceRefresh = true)
                responseResult = executeFcmPost(
                    projectId = serviceAccount.projectId,
                    accessToken = accessToken,
                    targetField = targetField,
                    targetValue = targetValue,
                    data = data,
                    ttlSeconds = ttlSeconds
                )
            }
            if (!responseResult.isSuccess) {
                throw IllegalStateException(
                    "Invio FCM fallito (HTTP ${responseResult.code}): ${responseResult.errorMessage}"
                )
            }
        }
    }

    private data class FcmPostResult(
        val isSuccess: Boolean,
        val code: Int,
        val errorMessage: String
    )

    private fun executeFcmPost(
        projectId: String,
        accessToken: String,
        targetField: String,
        targetValue: String,
        data: Map<String, String>,
        ttlSeconds: Long
    ): FcmPostResult {
        val clampedTtl = ttlSeconds.coerceIn(0L, 2_419_200L)
        val dataJson = JSONObject().apply {
            data.forEach { (k, v) -> put(k, v) }
            if (!data.containsKey(LocationProtocol.KEY_APP_VERSION_CODE)) {
                put(LocationProtocol.KEY_APP_VERSION_CODE, BuildConfig.VERSION_CODE.toString())
            }
            if (!data.containsKey(LocationProtocol.KEY_APP_VERSION_NAME)) {
                put(LocationProtocol.KEY_APP_VERSION_NAME, BuildConfig.VERSION_NAME)
            }
        }
        val androidJson = JSONObject().apply {
            put("priority", "HIGH")
            put("ttl", "${clampedTtl}s")
        }
        val messageJson = JSONObject().apply {
            put(targetField, targetValue)
            put("data", dataJson)
            put("android", androidJson)
        }
        val rootJson = JSONObject().apply {
            put("message", messageJson)
        }

        val url = "https://fcm.googleapis.com/v1/projects/$projectId/messages:send"
        val request = Request.Builder()
            .url(url)
            .addHeader("Authorization", "Bearer $accessToken")
            .post(rootJson.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        httpClient.newCall(request).execute().use { response ->
            val bodyStr = response.body?.string().orEmpty()
            if (response.isSuccessful) {
                return FcmPostResult(true, response.code, "")
            }
            val parsedError = runCatching {
                JSONObject(bodyStr).optJSONObject("error")?.optString("message").orEmpty()
            }.getOrDefault("")
            return FcmPostResult(
                isSuccess = false,
                code = response.code,
                errorMessage = parsedError.ifBlank { bodyStr.take(240).ifBlank { response.message } }
            )
        }
    }

    private suspend fun getOrRefreshAccessToken(
        serviceAccount: ServiceAccountConfig,
        forceRefresh: Boolean
    ): String = tokenMutex.withLock {
        val nowSec = System.currentTimeMillis() / 1000L
        if (!forceRefresh &&
            cachedToken != null &&
            cachedForEmail == serviceAccount.clientEmail &&
            nowSec < cachedTokenExpiresAtEpochSec - 60L
        ) {
            return@withLock cachedToken!!
        }

        val jwt = createSignedJwt(serviceAccount, nowSec)
        val formBody = FormBody.Builder()
            .add("grant_type", "urn:ietf:params:oauth:grant-type:jwt-bearer")
            .add("assertion", jwt)
            .build()

        val request = Request.Builder()
            .url(serviceAccount.tokenUri)
            .post(formBody)
            .build()

        httpClient.newCall(request).execute().use { response ->
            val bodyStr = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw IllegalStateException(
                    "Autenticazione Service Account fallita (HTTP ${response.code}): ${bodyStr.take(220)}"
                )
            }
            val obj = JSONObject(bodyStr)
            val token = obj.optString("access_token", "").trim()
            val expiresIn = obj.optLong("expires_in", 3600L)
            require(token.isNotEmpty()) { "Risposta OAuth2 priva di access_token." }
            cachedToken = token
            cachedTokenExpiresAtEpochSec = nowSec + expiresIn
            cachedForEmail = serviceAccount.clientEmail
            token
        }
    }

    private fun createSignedJwt(serviceAccount: ServiceAccountConfig, nowSec: Long): String {
        val header = JSONObject().apply {
            put("alg", "RS256")
            put("typ", "JWT")
            if (serviceAccount.privateKeyId.isNotBlank()) {
                put("kid", serviceAccount.privateKeyId)
            }
        }.toString()

        val payload = JSONObject().apply {
            put("iss", serviceAccount.clientEmail)
            put("scope", FCM_SCOPE)
            put("aud", serviceAccount.tokenUri)
            put("iat", nowSec)
            put("exp", nowSec + 3600L)
        }.toString()

        val encodedHeader = base64Url(header.toByteArray(Charsets.UTF_8))
        val encodedPayload = base64Url(payload.toByteArray(Charsets.UTF_8))
        val signingInput = "$encodedHeader.$encodedPayload"

        val privateKey = parsePkcs8PrivateKey(serviceAccount.privateKeyPem)
        val signature = Signature.getInstance("SHA256withRSA").apply {
            initSign(privateKey)
            update(signingInput.toByteArray(Charsets.UTF_8))
        }.sign()

        return "$signingInput.${base64Url(signature)}"
    }

    private fun parsePkcs8PrivateKey(pem: String): PrivateKey {
        val cleaned = pem
            .replace("-----BEGIN PRIVATE KEY-----", "")
            .replace("-----END PRIVATE KEY-----", "")
            .replace("\\n", "")
            .replace("\n", "")
            .replace("\r", "")
            .replace(" ", "")
            .trim()
        val keyBytes = Base64.decode(cleaned, Base64.DEFAULT)
        val spec = PKCS8EncodedKeySpec(keyBytes)
        return KeyFactory.getInstance("RSA").generatePrivate(spec)
    }

    private fun base64Url(bytes: ByteArray): String {
        return Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }
}
