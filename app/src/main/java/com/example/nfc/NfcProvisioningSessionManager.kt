package com.example.nfc

import com.example.data.model.DeviceRole
import com.example.data.model.FirebaseClientConfig
import com.example.data.model.ServiceAccountConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.security.SecureRandom

enum class NfcSenderPhase {
    IDLE,
    ARMED,
    TRANSFERRING,
    TRANSFERRED_AWAITING_PAIR,
    PAIRED,
    ERROR
}

data class NfcSenderSessionUiState(
    val phase: NfcSenderPhase = NfcSenderPhase.IDLE,
    val assignedRole: DeviceRole = DeviceRole.FAMILY,
    val expiresAtMillis: Long = 0L,
    val receiverId: String = "",
    val receiverName: String = "",
    val errorMessage: String? = null
)

data class PendingNfcPairing(
    val token: String,
    val expectedReceiverId: String,
    val expectedReceiverName: String,
    val assignedRole: DeviceRole,
    val expiresAtMillis: Long
)

object NfcProvisioningSessionManager {

    private const val ARMED_WINDOW_MILLIS = 120_000L
    private const val PAIRING_TOKEN_TTL_MILLIS = 300_000L

    private val lock = Any()
    private val secureRandom = SecureRandom()

    private val _uiState = MutableStateFlow(NfcSenderSessionUiState())
    val uiState: StateFlow<NfcSenderSessionUiState> = _uiState.asStateFlow()

    private var activeBundle: NfcProvisionedBundle? = null
    private var armedExpiresAtMillis: Long = 0L
    private var currentSessionId: String = ""
    private var helloChunks: MutableMap<Int, ByteArray> = mutableMapOf()
    private var expectedHelloChunks: Int = 0
    private var activeEncryptedChunks: List<ByteArray> = emptyList()
    private var activeReceiverId: String = ""
    private var activeReceiverName: String = ""
    private var transferInProgress: Boolean = false

    private val pendingPairings = LinkedHashMap<String, PendingNfcPairing>()

    fun armSession(
        firebaseConfig: FirebaseClientConfig,
        serviceAccountConfig: ServiceAccountConfig,
        senderId: String,
        senderName: String,
        senderToken: String,
        senderQrSecret: String,
        assignedRole: DeviceRole
    ): NfcSenderSessionUiState = synchronized(lock) {
        val now = System.currentTimeMillis()
        pruneExpiredPairingsLocked(now)

        val tokenBytes = ByteArray(18).also { secureRandom.nextBytes(it) }
        val provisioningToken = NfcProvisioningCodec.encodeBase64Url(tokenBytes)
        val sessionIdBytes = ByteArray(12).also { secureRandom.nextBytes(it) }
        currentSessionId = NfcProvisioningCodec.encodeBase64Url(sessionIdBytes)

        activeBundle = NfcProvisionedBundle(
            firebaseConfig = firebaseConfig,
            serviceAccountConfig = serviceAccountConfig,
            senderId = senderId,
            senderName = senderName,
            senderToken = senderToken,
            senderQrSecret = senderQrSecret,
            assignedRole = assignedRole,
            nfcProvisioningToken = provisioningToken
        )
        armedExpiresAtMillis = now + ARMED_WINDOW_MILLIS
        helloChunks.clear()
        expectedHelloChunks = 0
        activeEncryptedChunks = emptyList()
        activeReceiverId = ""
        activeReceiverName = ""
        transferInProgress = false

        val next = NfcSenderSessionUiState(
            phase = NfcSenderPhase.ARMED,
            assignedRole = assignedRole,
            expiresAtMillis = armedExpiresAtMillis
        )
        _uiState.value = next
        next
    }

    fun disarmAndReset() = synchronized(lock) {
        clearArmedStateLocked()
        _uiState.value = NfcSenderSessionUiState()
    }

    fun expireIfNeeded(nowMillis: Long = System.currentTimeMillis()): Boolean = synchronized(lock) {
        val current = _uiState.value
        if (current.phase == NfcSenderPhase.ARMED && nowMillis > armedExpiresAtMillis) {
            clearArmedStateLocked()
            _uiState.value = NfcSenderSessionUiState(
                phase = NfcSenderPhase.ERROR,
                assignedRole = current.assignedRole,
                errorMessage = "Tempo scaduto (2 minuti). Premi Autorizza per avviare una nuova finestra NFC."
            )
            true
        } else {
            false
        }
    }

    fun processApdu(apdu: ByteArray, nowMillis: Long = System.currentTimeMillis()): ByteArray = synchronized(lock) {
        if (NfcProvisioningCodec.isSelectAidApdu(apdu)) {
            val bundle = activeBundle
            if (bundle == null || nowMillis > armedExpiresAtMillis) {
                if (bundle != null && nowMillis > armedExpiresAtMillis) {
                    clearArmedStateLocked()
                    _uiState.value = NfcSenderSessionUiState(
                        phase = NfcSenderPhase.ERROR,
                        assignedRole = bundle.assignedRole,
                        errorMessage = "Sessione NFC scaduta. Autorizza di nuovo l'invio."
                    )
                }
                return@synchronized NfcProvisioningCodec.SW_CONDITIONS_NOT_SATISFIED
            }
            helloChunks.clear()
            expectedHelloChunks = 0
            activeEncryptedChunks = emptyList()
            transferInProgress = true
            return@synchronized NfcProvisioningCodec.SW_OK
        }

        val parsed = NfcProvisioningCodec.parseCommandApdu(apdu)
            ?: return@synchronized NfcProvisioningCodec.SW_WRONG_DATA
        if (parsed.cla != NfcProvisioningCodec.CLA_TROVALI) {
            return@synchronized NfcProvisioningCodec.SW_INS_NOT_SUPPORTED
        }

        val bundle = activeBundle
        if (bundle == null || nowMillis > armedExpiresAtMillis) {
            return@synchronized NfcProvisioningCodec.SW_CONDITIONS_NOT_SATISFIED
        }

        when (parsed.ins) {
            NfcProvisioningCodec.INS_HELLO -> handleHelloLocked(parsed.p1, parsed.p2, parsed.data, bundle)
            NfcProvisioningCodec.INS_READ_CHUNK -> handleReadChunkLocked(parsed.p1, parsed.p2)
            NfcProvisioningCodec.INS_ACK_COMPLETE -> handleAckCompleteLocked(bundle, nowMillis)
            else -> NfcProvisioningCodec.SW_INS_NOT_SUPPORTED
        }
    }

    fun onDeactivated() = synchronized(lock) {
        val current = _uiState.value
        if (transferInProgress && activeBundle != null && current.phase == NfcSenderPhase.TRANSFERRING) {
            // Link dropped before ACK_COMPLETE -> keep armed if still within window so user can tap again
            transferInProgress = false
            helloChunks.clear()
            expectedHelloChunks = 0
            activeEncryptedChunks = emptyList()
            if (System.currentTimeMillis() <= armedExpiresAtMillis) {
                _uiState.value = current.copy(phase = NfcSenderPhase.ARMED)
            } else {
                clearArmedStateLocked()
                _uiState.value = current.copy(
                    phase = NfcSenderPhase.ERROR,
                    errorMessage = "Tocco NFC interrotto prima della fine. Riprova."
                )
            }
        }
    }

    fun consumePendingPairing(
        originId: String,
        nfcToken: String,
        nowMillis: Long = System.currentTimeMillis()
    ): PendingNfcPairing? = synchronized(lock) {
        pruneExpiredPairingsLocked(nowMillis)
        if (nfcToken.isBlank()) return@synchronized null
        val entry = pendingPairings[nfcToken] ?: return@synchronized null
        if (nowMillis > entry.expiresAtMillis) {
            pendingPairings.remove(nfcToken)
            return@synchronized null
        }
        if (entry.expectedReceiverId.isNotBlank() && entry.expectedReceiverId != originId) {
            return@synchronized null
        }
        pendingPairings.remove(nfcToken)
        entry
    }

    fun markPaired(receiverId: String, receiverName: String, role: DeviceRole) = synchronized(lock) {
        val current = _uiState.value
        if (current.phase == NfcSenderPhase.TRANSFERRED_AWAITING_PAIR ||
            current.phase == NfcSenderPhase.TRANSFERRING ||
            (current.phase == NfcSenderPhase.ARMED && current.receiverId == receiverId)
        ) {
            _uiState.value = current.copy(
                phase = NfcSenderPhase.PAIRED,
                assignedRole = role,
                receiverId = receiverId,
                receiverName = receiverName.ifBlank { current.receiverName },
                errorMessage = null
            )
        }
    }

    private fun handleHelloLocked(
        chunkIdx: Int,
        totalChunks: Int,
        data: ByteArray,
        bundle: NfcProvisionedBundle
    ): ByteArray {
        if (totalChunks <= 0 || chunkIdx < 0 || chunkIdx >= totalChunks || totalChunks > 16) {
            return NfcProvisioningCodec.SW_WRONG_P1P2
        }
        if (chunkIdx == 0) {
            helloChunks.clear()
            expectedHelloChunks = totalChunks
        } else if (expectedHelloChunks != totalChunks) {
            return NfcProvisioningCodec.SW_WRONG_P1P2
        }
        helloChunks[chunkIdx] = data
        if (helloChunks.size < totalChunks) {
            return NfcProvisioningCodec.SW_OK
        }

        val fullHello = ByteArray(helloChunks.values.sumOf { it.size })
        var offset = 0
        for (i in 0 until totalChunks) {
            val part = helloChunks[i] ?: return NfcProvisioningCodec.SW_WRONG_DATA
            System.arraycopy(part, 0, fullHello, offset, part.size)
            offset += part.size
        }

        return runCatching {
            val obj = JSONObject(String(fullHello, Charsets.UTF_8))
            val receiverId = obj.getString("id").trim()
            val receiverName = obj.optString("name", "").trim().ifEmpty { "Nuovo dispositivo" }
            val clientPubKeyBytes = NfcProvisioningCodec.decodeBase64Url(obj.getString("pk"))
            require(receiverId.isNotEmpty() && receiverId != bundle.senderId)

            val senderKeyPair = NfcProvisioningCodec.generateEphemeralKeyPair()
            val contextSalt = "$currentSessionId|$receiverId".toByteArray(Charsets.UTF_8)
            val encrypted = NfcProvisioningCodec.encryptBundle(
                bundle = bundle,
                senderPrivateKey = senderKeyPair.private,
                receiverPublicKeyBytes = clientPubKeyBytes,
                contextSalt = contextSalt
            )
            activeEncryptedChunks = NfcProvisioningCodec.splitIntoChunks(encrypted)
            activeReceiverId = receiverId
            activeReceiverName = receiverName
            transferInProgress = true

            _uiState.value = _uiState.value.copy(
                phase = NfcSenderPhase.TRANSFERRING,
                receiverId = receiverId,
                receiverName = receiverName,
                errorMessage = null
            )

            val manifestJson = JSONObject().apply {
                put("pk", NfcProvisioningCodec.encodeBase64Url(senderKeyPair.public.encoded))
                put("sid", currentSessionId)
                put("len", encrypted.size)
                put("chunks", activeEncryptedChunks.size)
            }.toString().toByteArray(Charsets.UTF_8)

            manifestJson + NfcProvisioningCodec.SW_OK
        }.getOrElse {
            NfcProvisioningCodec.SW_WRONG_DATA
        }
    }

    private fun handleReadChunkLocked(p1: Int, p2: Int): ByteArray {
        val index = p1 or (p2 shl 8)
        if (index < 0 || index >= activeEncryptedChunks.size) {
            return NfcProvisioningCodec.SW_WRONG_P1P2
        }
        return activeEncryptedChunks[index] + NfcProvisioningCodec.SW_OK
    }

    private fun handleAckCompleteLocked(bundle: NfcProvisionedBundle, nowMillis: Long): ByteArray {
        pendingPairings[bundle.nfcProvisioningToken] = PendingNfcPairing(
            token = bundle.nfcProvisioningToken,
            expectedReceiverId = activeReceiverId,
            expectedReceiverName = activeReceiverName,
            assignedRole = bundle.assignedRole,
            expiresAtMillis = nowMillis + PAIRING_TOKEN_TTL_MILLIS
        )
        val recId = activeReceiverId
        val recName = activeReceiverName
        val role = bundle.assignedRole
        clearArmedStateLocked()
        _uiState.value = NfcSenderSessionUiState(
            phase = NfcSenderPhase.TRANSFERRED_AWAITING_PAIR,
            assignedRole = role,
            receiverId = recId,
            receiverName = recName
        )
        return NfcProvisioningCodec.SW_OK
    }

    private fun clearArmedStateLocked() {
        activeBundle = null
        armedExpiresAtMillis = 0L
        currentSessionId = ""
        helloChunks.clear()
        expectedHelloChunks = 0
        activeEncryptedChunks = emptyList()
        activeReceiverId = ""
        activeReceiverName = ""
        transferInProgress = false
    }

    private fun pruneExpiredPairingsLocked(nowMillis: Long) {
        val it = pendingPairings.entries.iterator()
        while (it.hasNext()) {
            if (nowMillis > it.next().value.expiresAtMillis) {
                it.remove()
            }
        }
    }
}
