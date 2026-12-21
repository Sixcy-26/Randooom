package com.sixcy.randooom.telecom

import android.net.Uri
import android.os.Build
import android.telecom.Connection
import android.telecom.DisconnectCause
import android.telecom.TelecomManager
import androidx.annotation.RequiresApi

@RequiresApi(Build.VERSION_CODES.O)
class RandooomConnection(
    private val onAnswerAction: () -> Unit,
    private val onRejectAction: () -> Unit,
    private val onEndAction: () -> Unit
) : Connection() {

    init {
        connectionProperties = PROPERTY_SELF_MANAGED
        connectionCapabilities = CAPABILITY_SUPPORT_HOLD or CAPABILITY_HOLD
        audioModeIsVoip = true
    }

    fun setCallAddress(name: String) {
        setAddress(Uri.fromParts("sip", name, null), TelecomManager.PRESENTATION_ALLOWED)
        setCallerDisplayName(name, TelecomManager.PRESENTATION_ALLOWED)
    }

    override fun onAnswer() {
        setActive()
        onAnswerAction()
    }

    override fun onReject() {
        setDisconnected(DisconnectCause(DisconnectCause.REJECTED))
        destroy()
        onRejectAction()
    }

    override fun onDisconnect() {
        setDisconnected(DisconnectCause(DisconnectCause.LOCAL))
        destroy()
        onEndAction()
    }
}
