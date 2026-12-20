package com.sixcy.randooom.peer

import android.webkit.JavascriptInterface

interface PeerBridgeListener {
    fun onEngineReady()
    fun onPeerOpened(peerId: String, name: String)
    fun onPeerDiscovered(peerId: String, name: String)
    fun onConnectionStatusChanged(peerId: String, isConnected: Boolean)
    fun onMessageReceived(jsonStr: String)
    fun onError(errorType: String, message: String)
    fun onIncomingCall(peerId: String, isVideo: Boolean)
    fun onCallState(peerId: String, state: String, isVideo: Boolean)
}

class PeerBridge(private val listener: PeerBridgeListener) {

    @JavascriptInterface
    fun onEngineReady() {
        listener.onEngineReady()
    }

    @JavascriptInterface
    fun onPeerOpened(peerId: String, name: String) {
        listener.onPeerOpened(peerId, name)
    }

    @JavascriptInterface
    fun onPeerDiscovered(peerId: String, name: String) {
        listener.onPeerDiscovered(peerId, name)
    }

    @JavascriptInterface
    fun onConnectionStatusChanged(peerId: String, isConnected: Boolean) {
        listener.onConnectionStatusChanged(peerId, isConnected)
    }

    @JavascriptInterface
    fun onMessageReceived(jsonStr: String) {
        listener.onMessageReceived(jsonStr)
    }

    @JavascriptInterface
    fun onPeerError(errorType: String, message: String) {
        listener.onError(errorType, message)
    }

    @JavascriptInterface
    fun onIncomingCall(peerId: String, isVideo: Boolean) {
        listener.onIncomingCall(peerId, isVideo)
    }

    @JavascriptInterface
    fun onCallState(peerId: String, state: String, isVideo: Boolean) {
        listener.onCallState(peerId, state, isVideo)
    }
}
