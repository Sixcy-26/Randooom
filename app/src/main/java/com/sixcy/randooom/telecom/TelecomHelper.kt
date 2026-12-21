package com.sixcy.randooom.telecom

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.telecom.PhoneAccount
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import androidx.core.graphics.toColorInt

object TelecomHelper {
    private const val ACCOUNT_ID = "randooom_calls"

    @SuppressLint("MissingPermission")
    fun registerPhoneAccount(context: Context) {
        val tm = context.getSystemService(Context.TELECOM_SERVICE) as TelecomManager
        val handle = getHandle(context)
        val account = PhoneAccount.builder(handle, "Randooom Calls")
            .setCapabilities(PhoneAccount.CAPABILITY_SELF_MANAGED)
            .setHighlightColor("#7C5CFC".toColorInt())
            .addSupportedUriScheme(PhoneAccount.SCHEME_SIP)
            .build()
        runCatching { tm.registerPhoneAccount(account) }
    }

    fun getHandle(context: Context): PhoneAccountHandle {
        return PhoneAccountHandle(ComponentName(context, RandooomConnectionService::class.java), ACCOUNT_ID)
    }

    fun addIncomingCall(context: Context, peerName: String, video: Boolean) {
        val tm = context.getSystemService(Context.TELECOM_SERVICE) as TelecomManager
        val extras = Bundle().apply {
            putString("peer_name", peerName)
            putInt(TelecomManager.EXTRA_INCOMING_VIDEO_STATE, if (video) 1 else 0)
        }
        runCatching { tm.addNewIncomingCall(getHandle(context), extras) }
    }

    @SuppressLint("MissingPermission")
    fun placeOutgoingCall(context: Context, peerName: String) {
        val tm = context.getSystemService(Context.TELECOM_SERVICE) as TelecomManager
        val extras = Bundle().apply {
            putString("peer_name", peerName)
            putParcelable(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, getHandle(context))
        }
        runCatching { tm.placeCall(Uri.fromParts("sip", peerName, null), extras) }
    }

    fun endConnection() {
        runCatching {
            val conn = RandooomConnectionService.currentConnection ?: return
            conn.setDisconnected(android.telecom.DisconnectCause(android.telecom.DisconnectCause.LOCAL))
            conn.destroy()
            RandooomConnectionService.currentConnection = null
        }
    }
}
