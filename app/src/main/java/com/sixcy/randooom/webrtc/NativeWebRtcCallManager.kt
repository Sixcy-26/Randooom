package com.sixcy.randooom.webrtc

import android.content.Context
import org.webrtc.*

class NativeWebRtcCallManager(
    private val context: Context,
    private val onLocalSdp: (type: String, sdp: String, targetId: String, video: Boolean) -> Unit,
    private val onIce: (candidate: String, targetId: String) -> Unit,
    private val onState: (state: String) -> Unit
) {
    private var factory: PeerConnectionFactory? = null
    private var peerConnection: PeerConnection? = null
    private var localVideoTrack: VideoTrack? = null
    private var localAudioTrack: AudioTrack? = null
    private var localAudioSource: AudioSource? = null
    private var localVideoSource: VideoSource? = null
    private var videoCapturer: CameraVideoCapturer? = null
    private var surfaceTextureHelper: SurfaceTextureHelper? = null
    private var eglBase: EglBase? = null
    private var localSink: ProxyVideoSink? = null
    private var remoteSink: ProxyVideoSink? = null
    private var pendingLocalRenderer: VideoSink? = null
    private var pendingRemoteRenderer: VideoSink? = null
    private var targetId: String = ""
    private val pendingIce = mutableListOf<IceCandidate>()
    @Volatile private var hasRemoteDesc = false

    fun eglContext(): EglBase.Context? = eglBase?.eglBaseContext

    fun init() {
        if (factory != null) return
        val initOptions = PeerConnectionFactory.InitializationOptions.builder(context)
            .setEnableInternalTracer(false)
            .createInitializationOptions()
        PeerConnectionFactory.initialize(initOptions)
        eglBase = EglBase.create()
        factory = PeerConnectionFactory.builder()
            .setVideoEncoderFactory(DefaultVideoEncoderFactory(eglBase!!.eglBaseContext, true, true))
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(eglBase!!.eglBaseContext))
            .createPeerConnectionFactory()
    }

    fun attachLocalRenderer(renderer: VideoSink) {
        pendingLocalRenderer = renderer
        localSink?.target = renderer
    }
    fun attachRemoteRenderer(renderer: VideoSink) {
        pendingRemoteRenderer = renderer
        remoteSink?.target = renderer
    }

    private fun createPeerConnection(video: Boolean) {
        closePeerConnectionOnly()
        hasRemoteDesc = false
        pendingIce.clear()
        val iceServers = listOf(
            PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer(),
            PeerConnection.IceServer.builder("stun:stun1.l.google.com:19302").createIceServer(),
            PeerConnection.IceServer.builder("stun:global.stun.twilio.com:3478?transport=udp").createIceServer(),
            PeerConnection.IceServer.builder("turn:openrelay.metered.ca:80")
                .setUsername("openrelayproject")
                .setPassword("openrelayproject")
                .createIceServer(),
            PeerConnection.IceServer.builder("turn:openrelay.metered.ca:443")
                .setUsername("openrelayproject")
                .setPassword("openrelayproject")
                .createIceServer(),
            PeerConnection.IceServer.builder("turn:openrelay.metered.ca:443?transport=tcp")
                .setUsername("openrelayproject")
                .setPassword("openrelayproject")
                .createIceServer()
        )
        val rtcConfig = PeerConnection.RTCConfiguration(iceServers).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
        }
        peerConnection = factory?.createPeerConnection(rtcConfig, object : PeerConnection.Observer {
            override fun onIceCandidate(candidate: IceCandidate) {
                val json = org.json.JSONObject().apply {
                    put("sdpMid", candidate.sdpMid)
                    put("sdpMLineIndex", candidate.sdpMLineIndex)
                    put("candidate", candidate.sdp)
                }.toString()
                onIce(json, targetId)
            }
            override fun onConnectionChange(newState: PeerConnection.PeerConnectionState) { onState(newState.name.lowercase()) }
            override fun onSignalingChange(p0: PeerConnection.SignalingState?) {}
            override fun onIceConnectionChange(p0: PeerConnection.IceConnectionState?) {}
            override fun onIceConnectionReceivingChange(p0: Boolean) {}
            override fun onIceGatheringChange(p0: PeerConnection.IceGatheringState?) {}
            override fun onIceCandidatesRemoved(p0: Array<out IceCandidate>?) {}
            override fun onAddStream(p0: MediaStream?) {}
            override fun onRemoveStream(p0: MediaStream?) {}
            override fun onDataChannel(p0: DataChannel?) {}
            override fun onRenegotiationNeeded() {}
            override fun onAddTrack(receiver: RtpReceiver?, streams: Array<out MediaStream>?) {
                val track = receiver?.track()
                if (track is VideoTrack) {
                    remoteSink = remoteSink ?: ProxyVideoSink()
                    pendingRemoteRenderer?.let { remoteSink?.target = it }
                    track.addSink(remoteSink)
                }
            }
        })
        localAudioSource = factory?.createAudioSource(MediaConstraints())
        localAudioTrack = factory?.createAudioTrack("AUDIO", localAudioSource)
        localAudioTrack?.let { peerConnection?.addTrack(it, listOf("ARDAMS")) }

        if (video) {
            val capturer = createCameraCapturer()
            if (capturer != null) {
                videoCapturer = capturer
                localVideoSource = factory?.createVideoSource(capturer.isScreencast)
                surfaceTextureHelper = SurfaceTextureHelper.create("CaptureThread", eglBase?.eglBaseContext)
                capturer.initialize(surfaceTextureHelper, context, localVideoSource?.capturerObserver)
                capturer.startCapture(640, 480, 24)
                localVideoTrack = factory?.createVideoTrack("VIDEO", localVideoSource)
                localSink = localSink ?: ProxyVideoSink()
                pendingLocalRenderer?.let { localSink?.target = it }
                localVideoTrack?.addSink(localSink)
                localVideoTrack?.let { peerConnection?.addTrack(it, listOf("ARDAMS")) }
            }
        }
    }

    private fun createCameraCapturer(): CameraVideoCapturer? {
        val enumerator = Camera2Enumerator(context)
        val deviceNames = enumerator.deviceNames
        deviceNames.firstOrNull { enumerator.isFrontFacing(it) }?.let { return enumerator.createCapturer(it, null) }
        deviceNames.firstOrNull { enumerator.isBackFacing(it) }?.let { return enumerator.createCapturer(it, null) }
        return null
    }

    fun startCall(target: String, video: Boolean) {
        init()
        targetId = target
        createPeerConnection(video)
        val constraints = MediaConstraints().apply {
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", video.toString()))
        }
        peerConnection?.createOffer(object : SdpObserverAdapter() {
            override fun onCreateSuccess(desc: SessionDescription) {
                peerConnection?.setLocalDescription(SdpObserverAdapter(), desc)
                onLocalSdp("offer", desc.description, targetId, video)
            }
            override fun onCreateFailure(error: String?) {
                android.util.Log.e("NativeWebRtc", "createOffer failed: $error")
            }
        }, constraints)
    }

    fun acceptOffer(target: String, sdp: String, video: Boolean) {
        init()
        targetId = target
        createPeerConnection(video)
        val remote = SessionDescription(SessionDescription.Type.OFFER, sdp)
        peerConnection?.setRemoteDescription(object : SdpObserverAdapter() {
            override fun onSetSuccess() {
                hasRemoteDesc = true
                drainPendingIce()
                val constraints = MediaConstraints()
                peerConnection?.createAnswer(object : SdpObserverAdapter() {
                    override fun onCreateSuccess(desc: SessionDescription) {
                        peerConnection?.setLocalDescription(SdpObserverAdapter(), desc)
                        onLocalSdp("answer", desc.description, targetId, video)
                    }
                    override fun onCreateFailure(error: String?) {
                        android.util.Log.e("NativeWebRtc", "createAnswer failed: $error")
                    }
                }, constraints)
            }
            override fun onSetFailure(error: String?) {
                android.util.Log.e("NativeWebRtc", "setRemoteOffer failed: $error")
            }
        }, remote)
    }

    fun setRemoteAnswer(sdp: String) {
        val remote = SessionDescription(SessionDescription.Type.ANSWER, sdp)
        peerConnection?.setRemoteDescription(object : SdpObserverAdapter() {
            override fun onSetSuccess() {
                hasRemoteDesc = true
                drainPendingIce()
            }
        }, remote)
    }

    fun addIce(candidate: String, sdpMid: String = "0", sdpMLineIndex: Int = 0) {
        val ice = IceCandidate(sdpMid, sdpMLineIndex, candidate)
        if (peerConnection == null || !hasRemoteDesc) {
            pendingIce.add(ice)
            return
        }
        runCatching { peerConnection?.addIceCandidate(ice) }
    }

    private fun drainPendingIce() {
        val pc = peerConnection ?: return
        pendingIce.forEach { ice -> runCatching { pc.addIceCandidate(ice) } }
        pendingIce.clear()
    }

    fun close() {
        closePeerConnectionOnly()
        localSink?.target = null
        remoteSink?.target = null
        pendingLocalRenderer = null
        pendingRemoteRenderer = null
        pendingIce.clear()
        hasRemoteDesc = false
        targetId = ""
    }

    private fun closePeerConnectionOnly() {
        runCatching { videoCapturer?.stopCapture() }
        runCatching { videoCapturer?.dispose() }
        runCatching { surfaceTextureHelper?.dispose() }
        runCatching { localAudioTrack?.setEnabled(false) }
        runCatching { localVideoTrack?.setEnabled(false) }
        runCatching { localAudioTrack?.dispose() }
        runCatching { localVideoTrack?.dispose() }
        runCatching { localAudioSource?.dispose() }
        runCatching { localVideoSource?.dispose() }
        runCatching { peerConnection?.close() }
        runCatching { peerConnection?.dispose() }
        videoCapturer = null
        surfaceTextureHelper = null
        localAudioTrack = null
        localVideoTrack = null
        localAudioSource = null
        localVideoSource = null
        peerConnection = null
    }
}

open class SdpObserverAdapter : SdpObserver {
    override fun onCreateSuccess(sessionDescription: SessionDescription) {}
    override fun onSetSuccess() {}
    override fun onCreateFailure(error: String?) {}
    override fun onSetFailure(error: String?) {}
}

class ProxyVideoSink : VideoSink {
    @Volatile var target: VideoSink? = null
    override fun onFrame(frame: VideoFrame) { target?.onFrame(frame) }
}




