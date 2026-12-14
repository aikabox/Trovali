package com.example.nfc

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.nfc.NfcAdapter
import android.nfc.cardemulation.CardEmulation
import android.nfc.tech.IsoDep
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.io.ByteArrayOutputStream

enum class NfcHardwareStatus {
    UNSUPPORTED,
    DISABLED,
    READY
}

object NfcReaderController {

    private val mainHandler = Handler(Looper.getMainLooper())

    fun getStatus(context: Context): NfcHardwareStatus {
        val adapter = NfcAdapter.getDefaultAdapter(context) ?: return NfcHardwareStatus.UNSUPPORTED
        return if (adapter.isEnabled) NfcHardwareStatus.READY else NfcHardwareStatus.DISABLED
    }

    fun findActivity(context: Context): Activity? {
        var current: Context? = context
        while (current is ContextWrapper) {
            if (current is Activity) return current
            current = current.baseContext
        }
        return null
    }

    fun setPreferredHceService(activity: Activity, enable: Boolean) {
        runCatching {
            val adapter = NfcAdapter.getDefaultAdapter(activity) ?: return
            val cardEmulation = CardEmulation.getInstance(adapter) ?: return
            val component = ComponentName(activity, TrovaliNfcProvisioningService::class.java)
            if (enable) {
                cardEmulation.setPreferredService(activity, component)
            } else {
                cardEmulation.unsetPreferredService(activity)
            }
        }
    }

    fun enableReaderMode(
        activity: Activity,
        installationId: String,
        deviceName: String,
        onTransferStarted: () -> Unit,
        onSuccess: (NfcProvisionedBundle) -> Unit,
        onError: (String) -> Unit
    ): Boolean {
        val adapter = NfcAdapter.getDefaultAdapter(activity) ?: return false
        if (!adapter.isEnabled) return false

        val flags = NfcAdapter.FLAG_READER_NFC_A or
            NfcAdapter.FLAG_READER_NFC_B or
            NfcAdapter.FLAG_READER_SKIP_NDEF_CHECK

        adapter.enableReaderMode(activity, { tag ->
            val isoDep = IsoDep.get(tag)
            if (isoDep == null) {
                mainHandler.post {
                    onError("Dispositivo NFC non compatibile con lo scambio diretto Trovali.")
                }
                return@enableReaderMode
            }

            mainHandler.post { onTransferStarted() }

            try {
                isoDep.connect()
                isoDep.timeout = 5_000

                // 1) Select Trovali AID
                val selectResp = isoDep.transceive(NfcProvisioningCodec.buildSelectAidApdu())
                val selectSw = NfcProvisioningCodec.statusWord(selectResp)
                if (selectSw == 0x6985) {
                    throw IllegalStateException(
                        "L'altro telefono non ha autorizzato l'invio NFC. Apri Impostazioni → Configura nuovo telefono (NFC) e premi Autorizza."
                    )
                }
                if (!NfcProvisioningCodec.isStatusOk(selectResp)) {
                    throw IllegalStateException("Trovali non rilevato sull'altro dispositivo (SW ${selectSw.toString(16)}).")
                }

                // 2) Generate ephemeral ECDH keypair and send HELLO
                val receiverKeyPair = NfcProvisioningCodec.generateEphemeralKeyPair()
                val helloPayload = JSONObject().apply {
                    put("id", installationId)
                    put("name", deviceName.trim().ifEmpty { "Dispositivo Trovali" })
                    put("pk", NfcProvisioningCodec.encodeBase64Url(receiverKeyPair.public.encoded))
                }.toString().toByteArray(Charsets.UTF_8)

                val helloChunks = NfcProvisioningCodec.splitIntoChunks(helloPayload, chunkSize = 200)
                var manifestResp: ByteArray? = null
                for (i in helloChunks.indices) {
                    val cmd = NfcProvisioningCodec.buildCommandApdu(
                        cla = NfcProvisioningCodec.CLA_TROVALI,
                        ins = NfcProvisioningCodec.INS_HELLO,
                        p1 = i,
                        p2 = helloChunks.size,
                        data = helloChunks[i],
                        includeLeZero = true
                    )
                    val resp = isoDep.transceive(cmd)
                    if (!NfcProvisioningCodec.isStatusOk(resp)) {
                        throw IllegalStateException("Handshake NFC rifiutato dall'altro dispositivo.")
                    }
                    if (i == helloChunks.lastIndex) {
                        manifestResp = NfcProvisioningCodec.responsePayload(resp)
                    }
                }

                val manifestBytes = manifestResp ?: throw IllegalStateException("Manifest NFC mancante.")
                val manifestJson = JSONObject(String(manifestBytes, Charsets.UTF_8))
                val senderPubKeyBytes = NfcProvisioningCodec.decodeBase64Url(manifestJson.getString("pk"))
                val sessionId = manifestJson.getString("sid")
                val totalLen = manifestJson.getInt("len")
                val chunkCount = manifestJson.getInt("chunks")
                require(totalLen in 32..65_536 && chunkCount in 1..512) {
                    "Dimensione payload NFC non valida."
                }

                // 3) Read encrypted & compressed chunks
                val buffer = ByteArrayOutputStream(totalLen)
                for (chunkIdx in 0 until chunkCount) {
                    val p1 = chunkIdx and 0xFF
                    val p2 = (chunkIdx ushr 8) and 0xFF
                    val cmd = NfcProvisioningCodec.buildCommandApdu(
                        cla = NfcProvisioningCodec.CLA_TROVALI,
                        ins = NfcProvisioningCodec.INS_READ_CHUNK,
                        p1 = p1,
                        p2 = p2,
                        includeLeZero = true
                    )
                    val resp = isoDep.transceive(cmd)
                    if (!NfcProvisioningCodec.isStatusOk(resp)) {
                        throw IllegalStateException("Lettura blocco NFC $chunkIdx non riuscita.")
                    }
                    buffer.write(NfcProvisioningCodec.responsePayload(resp))
                }

                val encryptedBytes = buffer.toByteArray()
                val contextSalt = "$sessionId|$installationId".toByteArray(Charsets.UTF_8)
                val bundle = NfcProvisioningCodec.decryptBundle(
                    encryptedBytes = encryptedBytes,
                    receiverPrivateKey = receiverKeyPair.private,
                    senderPublicKeyBytes = senderPubKeyBytes,
                    contextSalt = contextSalt
                )

                // 4) Acknowledge completion so sender marks single-use session complete
                runCatching {
                    val ackCmd = NfcProvisioningCodec.buildCommandApdu(
                        cla = NfcProvisioningCodec.CLA_TROVALI,
                        ins = NfcProvisioningCodec.INS_ACK_COMPLETE,
                        p1 = 0,
                        p2 = 0,
                        includeLeZero = false
                    )
                    isoDep.transceive(ackCmd)
                }

                mainHandler.post { onSuccess(bundle) }
            } catch (t: Throwable) {
                val msg = t.message?.takeIf { it.isNotBlank() }
                    ?: "Tocco NFC interrotto. Tieni i telefoni fermi sul retro per 1 secondo."
                mainHandler.post { onError(msg) }
            } finally {
                runCatching { isoDep.close() }
            }
        }, flags, null)
        return true
    }

    fun disableReaderMode(activity: Activity) {
        runCatching {
            NfcAdapter.getDefaultAdapter(activity)?.disableReaderMode(activity)
        }
    }
}
