package com.example.data.local

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.example.data.model.CloudCredentialsSummary
import com.example.data.model.FirebaseClientConfig
import com.example.data.model.ServiceAccountConfig
import com.google.firebase.FirebaseOptions
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class KeystoreCipherStore(private val context: Context) {

    companion object {
        private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        private const val KEY_ALIAS = "trovali_cloud_credentials_aes"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128

        private const val FILE_FIREBASE_CONFIG = "trovali_firebase_config.enc"
        private const val FILE_SERVICE_ACCOUNT = "trovali_service_account.enc"
    }

    fun loadSummary(): CloudCredentialsSummary {
        val bundledProjectId = runCatching {
            FirebaseOptions.fromResource(context)?.projectId
        }.getOrNull()
        return CloudCredentialsSummary(
            firebaseConfig = loadFirebaseConfig(),
            serviceAccountConfig = loadServiceAccountConfig(),
            bundledFirebaseProjectId = bundledProjectId
        )
    }

    fun importGoogleServicesJson(rawJson: String): Result<FirebaseClientConfig> = runCatching {
        val root = JSONObject(rawJson)
        val projectInfo = root.optJSONObject("project_info")
            ?: throw IllegalArgumentException("File non valido: manca la sezione project_info.")

        val projectId = projectInfo.optString("project_id", "").trim()
        val projectNumber = projectInfo.optString("project_number", "").trim()
        require(projectId.isNotEmpty() && projectNumber.isNotEmpty()) {
            "File google-services.json incompleto (project_id o project_number mancante)."
        }

        val clients = root.optJSONArray("client")
            ?: throw IllegalArgumentException("File non valido: manca l'elenco client.")
        require(clients.length() > 0) {
            "Nessuna app Android trovata nel file google-services.json."
        }

        var selectedClient: JSONObject? = null
        for (i in 0 until clients.length()) {
            val candidate = clients.optJSONObject(i) ?: continue
            val pkg = candidate.optJSONObject("client_info")
                ?.optJSONObject("android_client_info")
                ?.optString("package_name", "")
                .orEmpty()
            if (pkg == context.packageName) {
                selectedClient = candidate
                break
            }
            if (selectedClient == null) {
                selectedClient = candidate
            }
        }

        val client = selectedClient
            ?: throw IllegalArgumentException("Nessun client valido trovato in google-services.json.")
        val clientInfo = client.optJSONObject("client_info")
            ?: throw IllegalArgumentException("client_info mancante in google-services.json.")

        val appId = clientInfo.optString("mobilesdk_app_id", "").trim()
        val packageName = clientInfo.optJSONObject("android_client_info")
            ?.optString("package_name", "")
            ?.trim()
            .orEmpty()
        val apiKey = client.optJSONArray("api_key")
            ?.optJSONObject(0)
            ?.optString("current_key", "")
            ?.trim()
            .orEmpty()

        require(appId.isNotEmpty() && apiKey.isNotEmpty()) {
            "mobilesdk_app_id o current_key mancante in google-services.json."
        }

        val config = FirebaseClientConfig(
            projectId = projectId,
            projectNumber = projectNumber,
            applicationId = appId,
            apiKey = apiKey,
            packageName = packageName,
            importedAtMillis = System.currentTimeMillis()
        )
        saveFirebaseConfig(config)
        config
    }

    fun importServiceAccountJson(rawJson: String): Result<ServiceAccountConfig> = runCatching {
        val root = JSONObject(rawJson)
        val type = root.optString("type", "").trim()
        require(type == "service_account") {
            "Il file selezionato non è una chiave Google Cloud Service Account valida."
        }

        val projectId = root.optString("project_id", "").trim()
        val clientEmail = root.optString("client_email", "").trim()
        val privateKeyPem = root.optString("private_key", "").trim()
        val tokenUri = root.optString("token_uri", "https://oauth2.googleapis.com/token")
            .trim()
            .ifEmpty { "https://oauth2.googleapis.com/token" }
        val privateKeyId = root.optString("private_key_id", "").trim()

        require(projectId.isNotEmpty()) { "project_id mancante nel Service Account." }
        require(clientEmail.isNotEmpty()) { "client_email mancante nel Service Account." }
        require(privateKeyPem.contains("PRIVATE KEY")) {
            "private_key non valida nel file Service Account."
        }

        val config = ServiceAccountConfig(
            projectId = projectId,
            clientEmail = clientEmail,
            privateKeyPem = privateKeyPem,
            tokenUri = tokenUri,
            privateKeyId = privateKeyId,
            importedAtMillis = System.currentTimeMillis()
        )
        saveServiceAccountConfig(config)
        config
    }

    fun saveFirebaseConfig(config: FirebaseClientConfig) {
        val json = JSONObject().apply {
            put("projectId", config.projectId)
            put("projectNumber", config.projectNumber)
            put("applicationId", config.applicationId)
            put("apiKey", config.apiKey)
            put("packageName", config.packageName)
            put("importedAtMillis", config.importedAtMillis)
        }.toString()
        writeEncrypted(FILE_FIREBASE_CONFIG, json)
    }

    fun loadFirebaseConfig(): FirebaseClientConfig? {
        val json = readEncrypted(FILE_FIREBASE_CONFIG) ?: return null
        return runCatching {
            val obj = JSONObject(json)
            FirebaseClientConfig(
                projectId = obj.getString("projectId"),
                projectNumber = obj.getString("projectNumber"),
                applicationId = obj.getString("applicationId"),
                apiKey = obj.getString("apiKey"),
                packageName = obj.optString("packageName", ""),
                importedAtMillis = obj.optLong("importedAtMillis", 0L)
            )
        }.getOrNull()
    }

    fun clearFirebaseConfig() {
        File(context.filesDir, FILE_FIREBASE_CONFIG).delete()
    }

    fun saveServiceAccountConfig(config: ServiceAccountConfig) {
        val json = JSONObject().apply {
            put("projectId", config.projectId)
            put("clientEmail", config.clientEmail)
            put("privateKeyPem", config.privateKeyPem)
            put("tokenUri", config.tokenUri)
            put("privateKeyId", config.privateKeyId)
            put("importedAtMillis", config.importedAtMillis)
        }.toString()
        writeEncrypted(FILE_SERVICE_ACCOUNT, json)
    }

    fun loadServiceAccountConfig(): ServiceAccountConfig? {
        val json = readEncrypted(FILE_SERVICE_ACCOUNT) ?: return null
        return runCatching {
            val obj = JSONObject(json)
            ServiceAccountConfig(
                projectId = obj.getString("projectId"),
                clientEmail = obj.getString("clientEmail"),
                privateKeyPem = obj.getString("privateKeyPem"),
                tokenUri = obj.optString("tokenUri", "https://oauth2.googleapis.com/token"),
                privateKeyId = obj.optString("privateKeyId", ""),
                importedAtMillis = obj.optLong("importedAtMillis", 0L)
            )
        }.getOrNull()
    }

    fun clearServiceAccountConfig() {
        File(context.filesDir, FILE_SERVICE_ACCOUNT).delete()
    }

    @Synchronized
    private fun writeEncrypted(fileName: String, plaintext: String) {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
        val iv = cipher.iv
        val encrypted = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))

        val outBytes = ByteArrayOutputStream().use { baos ->
            DataOutputStream(baos).use { dos ->
                dos.writeInt(iv.size)
                dos.write(iv)
                dos.writeInt(encrypted.size)
                dos.write(encrypted)
            }
            baos.toByteArray()
        }
        context.openFileOutput(fileName, Context.MODE_PRIVATE).use { fos ->
            fos.write(outBytes)
        }
    }

    @Synchronized
    private fun readEncrypted(fileName: String): String? {
        val file = File(context.filesDir, fileName)
        if (!file.exists()) return null
        return runCatching {
            file.inputStream().use { fis ->
                DataInputStream(fis).use { dis ->
                    val ivLen = dis.readInt()
                    val iv = ByteArray(ivLen)
                    dis.readFully(iv)
                    val dataLen = dis.readInt()
                    val encrypted = ByteArray(dataLen)
                    dis.readFully(encrypted)

                    val cipher = Cipher.getInstance(TRANSFORMATION)
                    cipher.init(
                        Cipher.DECRYPT_MODE,
                        getOrCreateSecretKey(),
                        GCMParameterSpec(GCM_TAG_BITS, iv)
                    )
                    String(cipher.doFinal(encrypted), Charsets.UTF_8)
                }
            }
        }.getOrNull()
    }

    private fun getOrCreateSecretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        keyGen.init(spec)
        return keyGen.generateKey()
    }
}
