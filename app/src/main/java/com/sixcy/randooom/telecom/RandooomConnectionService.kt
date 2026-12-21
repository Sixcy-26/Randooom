package com.sixcy.randooom.telecom

import android.os.Build
import android.telecom.Connection
import android.telecom.ConnectionRequest
import android.telecom.ConnectionService
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import androidx.annotation.RequiresApi

@RequiresApi(Build.VERSION_CODES.O)
class RandooomConnectionService : ConnectionService() {

    override fun onCreateIncomingConnection(
        connectionManagerPhoneAccount: PhoneAccountHandle?,
        request: ConnectionRequest?
    ): Connection {
        val name = request?.extras?.getString("peer_name") ?: "Randooom Call"
        val conn = RandooomConnection(
            onAnswerAction = { CallActionReceiver.onAnswer?.invoke() },
            onRejectAction = { CallActionReceiver.onReject?.invoke() },
            onEndAction = { CallActionReceiver.onEnd?.invoke() }
        )
        conn.setCallAddress(name)
        conn.setRinging()
        currentConnection = conn
        return conn
    }

    override fun onCreateOutgoingConnection(
        connectionManagerPhoneAccount: PhoneAccountHandle?,
        request: ConnectionRequest?
    ): Connection {
        val name = request?.extras?.getString("peer_name") ?: "Randooom Call"
        val conn = RandooomConnection(
            onAnswerAction = { CallActionReceiver.onAnswer?.invoke() },
            onRejectAction = { CallActionReceiver.onReject?.invoke() },
            onEndAction = { CallActionReceiver.onEnd?.invoke() }
        )
        conn.setCallAddress(name)
        conn.setDialing()
        currentConnection = conn
        return conn
    }

    override fun onCreateIncomingConnectionFailed(connectionManagerPhoneAccount: PhoneAccountHandle?, request: ConnectionRequest?) {
        currentConnection = null
    }

    override fun onCreateOutgoingConnectionFailed(connectionManagerPhoneAccount: PhoneAccountHandle?, request: ConnectionRequest?) {
        currentConnection = null
    }

    companion object {
        var currentConnection: RandooomConnection? = null
    }
}

object CallActionReceiver {
    var onAnswer: (() -> Unit)? = null
    var onReject: (() -> Unit)? = null
    var onEnd: (() -> Unit)? = null
}
