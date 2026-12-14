package com.example.nfc

import android.nfc.cardemulation.HostApduService
import android.os.Bundle

class TrovaliNfcProvisioningService : HostApduService() {

    override fun processCommandApdu(commandApdu: ByteArray?, extras: Bundle?): ByteArray {
        if (commandApdu == null || commandApdu.isEmpty()) {
            return NfcProvisioningCodec.SW_WRONG_DATA
        }
        return NfcProvisioningSessionManager.processApdu(commandApdu)
    }

    override fun onDeactivated(reason: Int) {
        NfcProvisioningSessionManager.onDeactivated()
    }
}
