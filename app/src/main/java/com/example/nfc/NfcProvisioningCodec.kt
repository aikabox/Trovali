package com.example.nfc

import com.example.data.model.DeviceRole
import com.example.data.model.FirebaseClientConfig
import com.example.data.model.ServiceAccountConfig
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import java.util.zip.InflaterInputStream
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

data class NfcProvisionedBundle(
    val firebaseConfig: FirebaseClientConfig,
    val serviceAccountConfig: ServiceAccountConfig,
    val senderId: String,
    val senderName: String,
    val senderToken: String,
    val senderQrSecret: String,
    val assignedRole: DeviceRole,
    val nfcProvisioningToken: String
)

data class ParsedCommandApdu(
    val cla: Byte,
    val ins: Byte,
    val p1: Int,
    val p2: Int,
    val data: ByteArray
)

object NfcProvisioningCodec {

    // Proprietary AID "TROVALI1" (F0 + "TROVALI1" in ASCII)
    val AID_BYTES: ByteArray = byteArrayOf(
        0xF0.toByte(),
        0x54, 0x52, 0x4F, 0x56, 0x41, 0x4C, 0x49, 0x31
    )

    const val CLA_TROVALI: Byte = 0x80.toByte()
    const val INS_HELLO: Byte = 0x10
    const val INS_READ_CHUNK: Byte = 0x20
    const val INS_ACK_COMPLETE: Byte = 0x30

    val SW_OK: ByteArray = byteArrayOf(0x90.toByte(), 0x00)
    val SW_CONDITIONS_NOT_SATISFIED: ByteArray = byteArrayOf(0x69, 0x85.toByte())
    val SW_WRONG_DATA: ByteArray = byteArrayOf(0x6A, 0x80.toByte())
    val SW_WRONG_P1P2: ByteArray = byteArrayOf(0x6A, 0x86.toByte())
    val SW_INS_NOT_SUPPORTED: ByteArray = byteArrayOf(0x6D, 0x00)
    val SW_UNKNOWN: ByteArray = byteArrayOf(0x6F, 0x00)

    const val CHUNK_SIZE_BYTES = 220

    private val MAGIC = byteArrayOf('T'.code.toByte(), 'R'.code.toByte(), 'N'.code.toByte(), 'F'.code.toByte(), 'C'.code.toByte(), 1)
    private const val PEM_BEGIN = "-----BEGIN PRIVATE KEY-----"
    private const val PEM_END = "-----END PRIVATE KEY-----"
    private const val GCM_IV_BYTES = 12
    private const val GCM_TAG_BITS = 128

    fun generateEphemeralKeyPair(): KeyPair {
        val kpg = KeyPairGenerator.getInstance("EC")
        kpg.initialize(ECGenParameterSpec("secp256r1"))
        return kpg.generateKeyPair()
    }

    fun deriveAesKey(
        localPrivateKey: PrivateKey,
        peerPublicKeyBytes: ByteArray,
        contextSalt: ByteArray
    ): SecretKeySpec {
        val kf = KeyFactory.getInstance("EC")
        val peerPublicKey = kf.generatePublic(X509EncodedKeySpec(peerPublicKeyBytes))
        val ka = KeyAgreement.getInstance("ECDH")
        ka.init(localPrivateKey)
        ka.doPhase(peerPublicKey, true)
        val sharedSecret = ka.generateSecret()

        val md = MessageDigest.getInstance("SHA-256")
        md.update(sharedSecret)
        md.update("TROVALI_NFC_AES_V1".toByteArray(Charsets.UTF_8))
        md.update(contextSalt)
        return SecretKeySpec(md.digest(), "AES")
    }

    fun encryptBundle(
        bundle: NfcProvisionedBundle,
        senderPrivateKey: PrivateKey,
        receiverPublicKeyBytes: ByteArray,
        contextSalt: ByteArray
    ): ByteArray {
        val compressed = compressBundle(bundle)
        val aesKey = deriveAesKey(senderPrivateKey, receiverPublicKeyBytes, contextSalt)
        val iv = ByteArray(GCM_IV_BYTES).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, aesKey, GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.updateAAD(contextSalt)
        val ciphertext = cipher.doFinal(compressed)

        return ByteArray(iv.size + ciphertext.size).apply {
            System.arraycopy(iv, 0, this, 0, iv.size)
            System.arraycopy(ciphertext, 0, this, iv.size, ciphertext.size)
        }
    }

    fun decryptBundle(
        encryptedBytes: ByteArray,
        receiverPrivateKey: PrivateKey,
        senderPublicKeyBytes: ByteArray,
        contextSalt: ByteArray,
        nowMillis: Long = System.currentTimeMillis()
    ): NfcProvisionedBundle {
        require(encryptedBytes.size > GCM_IV_BYTES + 16) { "Dati NFC cifrati incompleti." }
        val iv = encryptedBytes.copyOfRange(0, GCM_IV_BYTES)
        val ciphertext = encryptedBytes.copyOfRange(GCM_IV_BYTES, encryptedBytes.size)
        val aesKey = deriveAesKey(receiverPrivateKey, senderPublicKeyBytes, contextSalt)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, aesKey, GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.updateAAD(contextSalt)
        val compressed = cipher.doFinal(ciphertext)
        return decompressBundle(compressed, nowMillis)
    }

    fun compressBundle(bundle: NfcProvisionedBundle): ByteArray {
        val compact = encodeCompactBytes(bundle)
        val baos = ByteArrayOutputStream(compact.size)
        val deflater = Deflater(Deflater.BEST_COMPRESSION)
        try {
            DeflaterOutputStream(baos, deflater).use { dos ->
                dos.write(compact)
            }
        } finally {
            deflater.end()
        }
        return baos.toByteArray()
    }

    fun decompressBundle(
        compressed: ByteArray,
        nowMillis: Long = System.currentTimeMillis()
    ): NfcProvisionedBundle {
        val raw = InflaterInputStream(ByteArrayInputStream(compressed)).use { iis ->
            iis.readBytes()
        }
        return decodeCompactBytes(raw, nowMillis)
    }

    fun encodeCompactBytes(bundle: NfcProvisionedBundle): ByteArray {
        val baos = ByteArrayOutputStream(2048)
        DataOutputStream(baos).use { dos ->
            dos.write(MAGIC)
            // FirebaseClientConfig
            writeLenString(dos, bundle.firebaseConfig.projectId)
            writeLenString(dos, bundle.firebaseConfig.projectNumber)
            writeLenString(dos, bundle.firebaseConfig.applicationId)
            writeLenString(dos, bundle.firebaseConfig.apiKey)
            writeLenString(dos, bundle.firebaseConfig.packageName)

            // ServiceAccountConfig (private key converted from PEM Base64 to raw PKCS#8 DER bytes when possible)
            writeLenString(dos, bundle.serviceAccountConfig.projectId)
            writeLenString(dos, bundle.serviceAccountConfig.clientEmail)
            writeLenString(dos, bundle.serviceAccountConfig.tokenUri)
            writeLenString(dos, bundle.serviceAccountConfig.privateKeyId)
            val derBytes = tryExtractPkcs8Der(bundle.serviceAccountConfig.privateKeyPem)
            if (derBytes != null) {
                dos.writeByte(1)
                dos.writeShort(derBytes.size)
                dos.write(derBytes)
            } else {
                val utf8 = bundle.serviceAccountConfig.privateKeyPem.toByteArray(Charsets.UTF_8)
                dos.writeByte(0)
                dos.writeShort(utf8.size)
                dos.write(utf8)
            }

            // Sender & pairing metadata
            writeLenString(dos, bundle.senderId)
            writeLenString(dos, bundle.senderName)
            writeLenString(dos, bundle.senderToken)
            writeLenString(dos, bundle.senderQrSecret)
            dos.writeByte(if (bundle.assignedRole == DeviceRole.FAMILY) 1 else 0)
            writeLenString(dos, bundle.nfcProvisioningToken)
        }
        return baos.toByteArray()
    }

    fun decodeCompactBytes(
        bytes: ByteArray,
        nowMillis: Long = System.currentTimeMillis()
    ): NfcProvisionedBundle {
        DataInputStream(ByteArrayInputStream(bytes)).use { dis ->
            val header = ByteArray(MAGIC.size)
            dis.readFully(header)
            require(header.contentEquals(MAGIC)) { "Formato payload NFC non valido." }

            val fbProjectId = readLenString(dis)
            val fbProjectNumber = readLenString(dis)
            val fbAppId = readLenString(dis)
            val fbApiKey = readLenString(dis)
            val fbPackage = readLenString(dis)

            val saProjectId = readLenString(dis)
            val saClientEmail = readLenString(dis)
            val saTokenUri = readLenString(dis)
            val saPrivateKeyId = readLenString(dis)
            val keyMode = dis.readUnsignedByte()
            val keyLen = dis.readUnsignedShort()
            val keyBytes = ByteArray(keyLen)
            dis.readFully(keyBytes)
            val privateKeyPem = if (keyMode == 1) {
                rebuildPkcs8Pem(keyBytes)
            } else {
                String(keyBytes, Charsets.UTF_8)
            }

            val senderId = readLenString(dis)
            val senderName = readLenString(dis)
            val senderToken = readLenString(dis)
            val senderQrSecret = readLenString(dis)
            val roleByte = dis.readUnsignedByte()
            val assignedRole = if (roleByte == 1) DeviceRole.FAMILY else DeviceRole.GUEST
            val nfcToken = readLenString(dis)

            return NfcProvisionedBundle(
                firebaseConfig = FirebaseClientConfig(
                    projectId = fbProjectId,
                    projectNumber = fbProjectNumber,
                    applicationId = fbAppId,
                    apiKey = fbApiKey,
                    packageName = fbPackage,
                    importedAtMillis = nowMillis
                ),
                serviceAccountConfig = ServiceAccountConfig(
                    projectId = saProjectId,
                    clientEmail = saClientEmail,
                    privateKeyPem = privateKeyPem,
                    tokenUri = saTokenUri,
                    privateKeyId = saPrivateKeyId,
                    importedAtMillis = nowMillis
                ),
                senderId = senderId,
                senderName = senderName,
                senderToken = senderToken,
                senderQrSecret = senderQrSecret,
                assignedRole = assignedRole,
                nfcProvisioningToken = nfcToken
            )
        }
    }

    internal fun tryExtractPkcs8Der(pem: String): ByteArray? {
        val normalized = pem.replace("\\n", "\n").trim()
        val startIdx = normalized.indexOf(PEM_BEGIN)
        val endIdx = normalized.indexOf(PEM_END)
        if (startIdx < 0 || endIdx <= startIdx) return null
        val base64Body = normalized
            .substring(startIdx + PEM_BEGIN.length, endIdx)
            .replace(Regex("\\s+"), "")
        if (base64Body.isEmpty()) return null
        return runCatching { Base64.getDecoder().decode(base64Body) }
            .getOrNull()
            ?.takeIf { it.size in 64..65000 }
    }

    internal fun rebuildPkcs8Pem(derBytes: ByteArray): String {
        val base64 = Base64.getEncoder().encodeToString(derBytes)
        val sb = StringBuilder(base64.length + 64)
        sb.append(PEM_BEGIN).append('\n')
        var idx = 0
        while (idx < base64.length) {
            val end = minOf(idx + 64, base64.length)
            sb.append(base64, idx, end).append('\n')
            idx = end
        }
        sb.append(PEM_END).append('\n')
        return sb.toString()
    }

    fun isSelectAidApdu(apdu: ByteArray): Boolean {
        val parsed = parseCommandApdu(apdu) ?: return false
        return parsed.cla == 0x00.toByte() &&
            parsed.ins == 0xA4.toByte() &&
            parsed.p1 == 0x04 &&
            parsed.p2 == 0x00 &&
            parsed.data.contentEquals(AID_BYTES)
    }

    fun buildSelectAidApdu(): ByteArray = buildCommandApdu(
        cla = 0x00,
        ins = 0xA4.toByte(),
        p1 = 0x04,
        p2 = 0x00,
        data = AID_BYTES,
        includeLeZero = true
    )

    fun buildCommandApdu(
        cla: Byte,
        ins: Byte,
        p1: Int,
        p2: Int,
        data: ByteArray = ByteArray(0),
        includeLeZero: Boolean = true
    ): ByteArray {
        require(data.size <= 255) { "APDU data length exceeds 255 bytes (${data.size})." }
        val hasData = data.isNotEmpty()
        val extra = (if (hasData) 1 + data.size else 0) + (if (includeLeZero) 1 else 0)
        return ByteArray(4 + extra).apply {
            this[0] = cla
            this[1] = ins
            this[2] = (p1 and 0xFF).toByte()
            this[3] = (p2 and 0xFF).toByte()
            var pos = 4
            if (hasData) {
                this[pos++] = data.size.toByte()
                System.arraycopy(data, 0, this, pos, data.size)
                pos += data.size
            }
            if (includeLeZero) {
                this[pos] = 0x00
            }
        }
    }

    fun parseCommandApdu(apdu: ByteArray): ParsedCommandApdu? {
        if (apdu.size < 4) return null
        val cla = apdu[0]
        val ins = apdu[1]
        val p1 = apdu[2].toInt() and 0xFF
        val p2 = apdu[3].toInt() and 0xFF

        if (apdu.size == 4) {
            return ParsedCommandApdu(cla, ins, p1, p2, ByteArray(0))
        }
        // Case 2: 4 + Le (size == 5)
        if (apdu.size == 5) {
            return ParsedCommandApdu(cla, ins, p1, p2, ByteArray(0))
        }
        // Case 3 or 4: 4 + Lc + data [+ Le]
        val lc = apdu[4].toInt() and 0xFF
        if (lc == 0 || apdu.size < 5 + lc) return null
        if (apdu.size != 5 + lc && apdu.size != 5 + lc + 1) return null
        val data = apdu.copyOfRange(5, 5 + lc)
        return ParsedCommandApdu(cla, ins, p1, p2, data)
    }

    fun splitIntoChunks(bytes: ByteArray, chunkSize: Int = CHUNK_SIZE_BYTES): List<ByteArray> {
        require(chunkSize > 0)
        if (bytes.isEmpty()) return listOf(ByteArray(0))
        val result = ArrayList<ByteArray>((bytes.size + chunkSize - 1) / chunkSize)
        var offset = 0
        while (offset < bytes.size) {
            val end = minOf(offset + chunkSize, bytes.size)
            result.add(bytes.copyOfRange(offset, end))
            offset = end
        }
        return result
    }

    fun isStatusOk(response: ByteArray): Boolean {
        return response.size >= 2 &&
            response[response.size - 2] == SW_OK[0] &&
            response[response.size - 1] == SW_OK[1]
    }

    fun statusWord(response: ByteArray): Int {
        if (response.size < 2) return -1
        val sw1 = response[response.size - 2].toInt() and 0xFF
        val sw2 = response[response.size - 1].toInt() and 0xFF
        return (sw1 shl 8) or sw2
    }

    fun responsePayload(response: ByteArray): ByteArray {
        return if (response.size <= 2) ByteArray(0) else response.copyOfRange(0, response.size - 2)
    }

    fun encodeBase64Url(bytes: ByteArray): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    fun decodeBase64Url(text: String): ByteArray =
        Base64.getUrlDecoder().decode(text)

    private fun writeLenString(dos: DataOutputStream, value: String) {
        val utf8 = value.toByteArray(Charsets.UTF_8)
        require(utf8.size <= 65535) { "String too long for compact NFC frame." }
        dos.writeShort(utf8.size)
        dos.write(utf8)
    }

    private fun readLenString(dis: DataInputStream): String {
        val len = dis.readUnsignedShort()
        val buf = ByteArray(len)
        dis.readFully(buf)
        return String(buf, Charsets.UTF_8)
    }
}
