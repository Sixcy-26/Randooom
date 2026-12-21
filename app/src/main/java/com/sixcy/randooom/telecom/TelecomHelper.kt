package com.sixcy.randooom.telecom

import android.content.ComponentName
import android.content.Context
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.telecom.PhoneAccount
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import androidx.annotation.RequiresApi

object TelecomHelper {
    private const val ACCOUNT_ID = "randooom_calls"

    fun registerPhoneAccount(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val tm = context.getSystemService(Context.TELECOM_SERVICE) as TelecomManager
        val handle = getHandle(context)
        val account = PhoneAccount.builder(handle, "Randooom Calls")
            .setCapabilities(PhoneAccount.CAPABILITY_SELF_MANAGED)
            .setHighlightColor(Color.parseColor("#7C5CFC"))
            .addSupportedUriScheme(PhoneAccount.SCHEME_SIP)
            .build()
        runCatching { tm.registerPhoneAccount(account) }
    }

    @RequiresApi(Build.VERSION_CODES.O)
    fun getHandle(context: Context): PhoneAccountHandle {
        return PhoneAccountHandle(ComponentName(context, RandooomConnectionService::class.java), ACCOUNT_ID)
    }

    fun addIncomingCall(context: Context, peerName: String, video: Boolean) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val tm = context.getSystemService(Context.TELECOM_SERVICE) as TelecomManager
        val extras = Bundle().apply {
            putString("peer_name", peerName)
            putInt(TelecomManager.EXTRA_INCOMING_VIDEO_STATE, if (video) 1 else 0)
        }
        runCatching { tm.addNewIncomingCall(getHandle(context), extras) }
    }

    fun placeOutgoingCall(context: Context, peerName: String) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val tm = context.getSystemService(Context.TELECOM_SERVICE) as TelecomManager
        val extras = Bundle().apply {
            putString("peer_name", peerName)
            putParcelable(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, getHandle(context))
        }
        runCatching { tm.placeCall(Uri.fromParts("sip", peerName, null), extras) }
    }
}
