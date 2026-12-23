package com.sixcy.randooom.webrtc

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.util.Log
import org.json.JSONObject
import org.webrtc.*
import org.webrtc.audio.JavaAudioDeviceModule

class NativeWebRtcCallManager(
    private val context: Context,
    private val onLocalSdp: (type: String, sdp: String, targetId: String, callId: String, video: Boolean) -> Unit,
    private val onIce: (candidateJson: String, targetId: String, callId: String) -> Unit,
    private val onState: (state: String) -> Unit,
    private val onError: (message: String) -> Unit = {}
) {
    companion object {
        private const val TAG = "RandooomCall"
    }

    private val appContext = context.applicationContext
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
    private var audioDeviceModule: JavaAudioDeviceModule? = null
    private var targetId: String = ""
    private var callId: String = ""
    private var isVideoCall: Boolean = false
    private var speakerEnabled: Boolean = false
    private var isFrontCamera: Boolean = true
    private val pendingIce = mutableListOf<IceCandidate>()
    @Volatile private var hasRemoteDesc = false
    @Volatile private var disposed = false
    @Volatile private var isCleaningUp = false

    private var audioFocusRequest: AudioFocusRequest? = null
    private var previousAudioMode: Int = AudioManager.MODE_NORMAL
    private var previousSpeakerOn: Boolean = false
    private var audioFocusGranted: Boolean = false

    fun eglContext(): EglBase.Context? = eglBase?.eglBaseContext

    @Synchronized
    fun init() {
        if (disposed) disposed = false
        if (factory != null) return
        Log.i(TAG, "Initializing WebRTC factory")
        val initOptions = PeerConnectionFactory.InitializationOptions.builder(appContext)
            .setEnableInternalTracer(false)
            .setFieldTrials("WebRTC-H264HighProfile/Enabled/")
            .createInitializationOptions()
        PeerConnectionFactory.initialize(initOptions)
        eglBase = EglBase.create()

        audioDeviceModule = JavaAudioDeviceModule.builder(appContext)
            .setUseHardwareAcousticEchoCanceler(true)
            .setUseHardwareNoiseSuppressor(true)
            .setAudioAttributes(
                android.media.AudioAttributes.Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .createAudioDeviceModule()

        factory = PeerConnectionFactory.builder()
            .setAudioDeviceModule(audioDeviceModule)
            .setVideoEncoderFactory(DefaultVideoEncoderFactory(eglBase!!.eglBaseContext, true, true))
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(eglBase!!.eglBaseContext))
            .setOptions(PeerConnectionFactory.Options())
            .createPeerConnectionFactory()
    }

    fun attachLocalRenderer(renderer: VideoSink) {
        pendingLocalRenderer = renderer
        localSink?.target = renderer
        Log.i(TAG, "Local renderer attached callId=$callId")
    }

    fun attachRemoteRenderer(renderer: VideoSink) {
        pendingRemoteRenderer = renderer
        remoteSink?.target = renderer
        Log.i(TAG, "Remote renderer attached callId=$callId")
    }

    fun detachLocalRenderer(renderer: VideoSink) {
        if (pendingLocalRenderer === renderer) pendingLocalRenderer = null
        if (localSink?.target === renderer) localSink?.target = null
    }

    fun detachRemoteRenderer(renderer: VideoSink) {
        if (pendingRemoteRenderer === renderer) pendingRemoteRenderer = null
        if (remoteSink?.target === renderer) remoteSink?.target = null
    }

    fun isSpeakerEnabled(): Boolean = speakerEnabled
    fun isMuted(): Boolean = localAudioTrack?.enabled() == false
    fun isVideoEnabled(): Boolean = localVideoTrack?.enabled() == true

    fun setSpeakerphone(enabled: Boolean) {
        speakerEnabled = enabled
        val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        runCatching {
            audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
            audioManager.isSpeakerphoneOn = enabled
        }
        Log.i(TAG, "Speakerphone set=$enabled callId=$callId")
    }

    fun setMuted(muted: Boolean) {
        localAudioTrack?.setEnabled(!muted)
        Log.i(TAG, "Mic muted=$muted callId=$callId")
    }

    fun setVideoEnabled(enabled: Boolean) {
        localVideoTrack?.setEnabled(enabled)
        Log.i(TAG, "Local video enabled=$enabled callId=$callId")
    }

    fun switchCamera(onDone: ((front: Boolean) -> Unit)? = null) {
        val capturer = videoCapturer ?: return
        capturer.switchCamera(object : CameraVideoCapturer.CameraSwitchHandler {
            override fun onCameraSwitchDone(isFront: Boolean) {
                isFrontCamera = isFront
                Log.i(TAG, "Camera switched front=$isFront callId=$callId")
                onDone?.invoke(isFront)
            }

            override fun onCameraSwitchError(error: String?) {
                Log.w(TAG, "Camera switch failed: $error callId=$callId")
            }
        })
    }

    fun isFrontCamera(): Boolean = isFrontCamera

    private fun prepareAudio(video: Boolean) {
        val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        previousAudioMode = audioManager.mode
        previousSpeakerOn = audioManager.isSpeakerphoneOn
        requestAudioFocus(audioManager)
        audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
        speakerEnabled = video
        audioManager.isSpeakerphoneOn = video
        audioManager.isMicrophoneMute = false
        Log.i(TAG, "Audio prepared video=$video callId=$callId")
    }

    private fun requestAudioFocus(audioManager: AudioManager) {
        if (audioFocusGranted) return
        val result = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setOnAudioFocusChangeListener { /* keep call alive; no-op */ }
                .build()
            audioFocusRequest = req
            audioManager.requestAudioFocus(req)
        } else {
            @Suppress("DEPRECATION")
            audioManager.requestAudioFocus(null, AudioManager.STREAM_VOICE_CALL, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
        }
        audioFocusGranted = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        Log.i(TAG, "Audio focus granted=$audioFocusGranted callId=$callId")
    }

    private fun restoreAudioMode() {
        val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        runCatching { audioManager.isMicrophoneMute = false }
        runCatching { audioManager.isSpeakerphoneOn = previousSpeakerOn }
        runCatching { audioManager.mode = previousAudioMode }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                audioFocusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
            } else {
                @Suppress("DEPRECATION")
                audioManager.abandonAudioFocus(null)
            }
        }
        audioFocusRequest = null
        audioFocusGranted = false
        Log.i(TAG, "Audio restored callId=$callId")
    }

    private fun createPeerConnection(video: Boolean) {
        closePeerConnectionOnly()
        prepareAudio(video)
        hasRemoteDesc = false
        pendingIce.clear()
        val iceServers = buildIceServers()
        val rtcConfig = PeerConnection.RTCConfiguration(iceServers).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
            bundlePolicy = PeerConnection.BundlePolicy.MAXBUNDLE
            rtcpMuxPolicy = PeerConnection.RtcpMuxPolicy.REQUIRE
            tcpCandidatePolicy = PeerConnection.TcpCandidatePolicy.ENABLED
        }

        peerConnection = factory?.createPeerConnection(rtcConfig, object : PeerConnection.Observer {
            override fun onIceCandidate(candidate: IceCandidate) {
                val payload = JSONObject().apply {
                    put("sdpMid", candidate.sdpMid ?: "")
                    put("sdpMLineIndex", candidate.sdpMLineIndex)
                    put("candidate", candidate.sdp)
                    put("callId", callId)
                }.toString()
                Log.i(TAG, "Local ICE candidate mid=${candidate.sdpMid} mline=${candidate.sdpMLineIndex} type=${candidateType(candidate.sdp)} callId=$callId")
                onIce(payload, targetId, callId)
            }

            override fun onConnectionChange(newState: PeerConnection.PeerConnectionState) {
                Log.i(TAG, "PC connectionState=$newState callId=$callId")
                onState(newState.name.lowercase())
            }

            override fun onSignalingChange(newState: PeerConnection.SignalingState?) {
                Log.i(TAG, "PC signalingState=$newState callId=$callId")
            }

            override fun onIceConnectionChange(newState: PeerConnection.IceConnectionState?) {
                Log.i(TAG, "PC iceConnectionState=$newState callId=$callId")
                when (newState) {
                    PeerConnection.IceConnectionState.CHECKING -> onState("checking")
                    PeerConnection.IceConnectionState.CONNECTED -> onState("connected")
                    PeerConnection.IceConnectionState.COMPLETED -> onState("completed")
                    PeerConnection.IceConnectionState.DISCONNECTED -> onState("disconnected")
                    PeerConnection.IceConnectionState.FAILED -> onState("failed")
                    PeerConnection.IceConnectionState.CLOSED -> onState("closed")
                    else -> Unit
                }
            }

            override fun onIceConnectionReceivingChange(receiving: Boolean) {
                Log.i(TAG, "PC iceReceiving=$receiving callId=$callId")
            }

            override fun onIceGatheringChange(newState: PeerConnection.IceGatheringState?) {
                Log.i(TAG, "PC iceGatheringState=$newState callId=$callId")
            }

            override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>?) {
                Log.i(TAG, "PC iceCandidatesRemoved count=${candidates?.size ?: 0} callId=$callId")
            }

            override fun onAddStream(p0: MediaStream?) {}
            override fun onRemoveStream(p0: MediaStream?) {}
            override fun onDataChannel(p0: DataChannel?) {}
            override fun onRenegotiationNeeded() {
                Log.i(TAG, "PC renegotiationNeeded callId=$callId")
            }

            override fun onAddTrack(receiver: RtpReceiver?, streams: Array<out MediaStream>?) {
                val track = receiver?.track()
                Log.i(TAG, "Remote track added kind=${track?.kind()} callId=$callId")
                if (track is VideoTrack) {
                    remoteSink = remoteSink ?: ProxyVideoSink()
                    pendingRemoteRenderer?.let { remoteSink?.target = it }
                    track.setEnabled(true)
                    track.addSink(remoteSink)
                } else if (track is AudioTrack) {
                    track.setEnabled(true)
                }
            }
        })

        if (peerConnection == null) {
            onError("Gagal membuat koneksi panggilan.")
            return
        }

        localAudioSource = factory?.createAudioSource(MediaConstraints())
        localAudioTrack = factory?.createAudioTrack("AUDIO", localAudioSource)
        localAudioTrack?.setEnabled(true)
        localAudioTrack?.let { peerConnection?.addTrack(it, listOf("ARDAMS")) }

        if (video) {
            startLocalVideo()
        }
        Log.i(TAG, "PeerConnection created video=$video target=${safeId(targetId)} callId=$callId")
    }

    private fun startLocalVideo() {
        val capturer = createCameraCapturer()
        if (capturer == null) {
            Log.w(TAG, "No camera capturer available callId=$callId")
            onError("Kamera tidak tersedia. Coba panggilan suara.")
            return
        }
        val base = eglBase ?: run {
            onError("Kamera belum siap. Coba lagi.")
            return
        }
        videoCapturer = capturer
        localVideoSource = factory?.createVideoSource(capturer.isScreencast)
        surfaceTextureHelper = SurfaceTextureHelper.create("CaptureThread", base.eglBaseContext)
        capturer.initialize(surfaceTextureHelper, appContext, localVideoSource?.capturerObserver)
        try {
            capturer.startCapture(960, 540, 30)
        } catch (e: Exception) {
            Log.w(TAG, "startCapture 960x540 failed, fallback 640x480: ${e.message}")
            runCatching { capturer.startCapture(640, 480, 24) }
                .onFailure {
                    Log.e(TAG, "Camera start failed: ${it.message}", it)
                    onError("Gagal membuka kamera: ${it.message ?: "unknown"}")
                    return
                }
        }
        localVideoTrack = factory?.createVideoTrack("VIDEO", localVideoSource)
        localSink = localSink ?: ProxyVideoSink()
        pendingLocalRenderer?.let { localSink?.target = it }
        localVideoTrack?.setEnabled(true)
        localVideoTrack?.addSink(localSink)
        localVideoTrack?.let { peerConnection?.addTrack(it, listOf("ARDAMS")) }
    }

    private fun buildIceServers(): List<PeerConnection.IceServer> = listOf(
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
            .createIceServer(),
        PeerConnection.IceServer.builder("turns:openrelay.metered.ca:443?transport=tcp")
            .setUsername("openrelayproject")
            .setPassword("openrelayproject")
            .createIceServer()
    )

    private fun candidateType(sdp: String): String {
        val m = Regex(" typ ([a-z]+)").find(sdp)?.groupValues?.getOrNull(1)
        return m ?: "unknown"
    }

    private fun createCameraCapturer(): CameraVideoCapturer? {
        val enumerator = runCatching { Camera2Enumerator(appContext) }.getOrNull() ?: return null
        val deviceNames = enumerator.deviceNames
        // Prefer front camera for video calls
        deviceNames.firstOrNull { enumerator.isFrontFacing(it) }?.let {
            isFrontCamera = true
            return enumerator.createCapturer(it, null)
        }
        deviceNames.firstOrNull { enumerator.isBackFacing(it) }?.let {
            isFrontCamera = false
            return enumerator.createCapturer(it, null)
        }
        deviceNames.firstOrNull()?.let {
            isFrontCamera = false
            return enumerator.createCapturer(it, null)
        }
        return null
    }

    fun startCall(target: String, callId: String, video: Boolean) {
        init()
        this.targetId = target.trim().lowercase()
        this.callId = callId
        this.isVideoCall = video
        isCleaningUp = false
        Log.i(TAG, "startCall target=${safeId(targetId)} callId=$callId video=$video")
        createPeerConnection(video)
        val pc = peerConnection ?: return
        val constraints = MediaConstraints().apply {
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", "true"))
        }
        pc.createOffer(object : SdpObserverAdapter() {
            override fun onCreateSuccess(desc: SessionDescription) {
                val pc2 = peerConnection ?: return
                pc2.setLocalDescription(object : SdpObserverAdapter() {
                    override fun onSetSuccess() {
                        Log.i(TAG, "Local offer set callId=$callId")
                        onLocalSdp("offer", desc.description, targetId, callId, video)
                    }
                    override fun onSetFailure(error: String?) {
                        Log.e(TAG, "setLocalOffer failed: $error callId=$callId")
                        onError("Gagal menyiapkan panggilan (local offer).")
                    }
                }, desc)
            }

            override fun onCreateFailure(error: String?) {
                Log.e(TAG, "createOffer failed: $error callId=$callId")
                onError("Gagal membuat penawaran panggilan.")
            }
        }, constraints)
    }

    fun acceptOffer(target: String, callId: String, sdp: String, video: Boolean) {
        init()
        this.targetId = target.trim().lowercase()
        this.callId = callId
        this.isVideoCall = video
        isCleaningUp = false
        Log.i(TAG, "acceptOffer target=${safeId(targetId)} callId=$callId video=$video sdpLen=${sdp.length}")
        createPeerConnection(video)
        val pc = peerConnection ?: return
        val remote = SessionDescription(SessionDescription.Type.OFFER, sdp)
        pc.setRemoteDescription(object : SdpObserverAdapter() {
            override fun onSetSuccess() {
                hasRemoteDesc = true
                Log.i(TAG, "Remote offer set callId=$callId")
                drainPendingIce()
                val constraints = MediaConstraints().apply {
                    mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "true"))
                    mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", "true"))
                }
                pc.createAnswer(object : SdpObserverAdapter() {
                    override fun onCreateSuccess(desc: SessionDescription) {
                        val pc2 = peerConnection ?: return
                        pc2.setLocalDescription(object : SdpObserverAdapter() {
                            override fun onSetSuccess() {
                                Log.i(TAG, "Local answer set callId=$callId")
                                onLocalSdp("answer", desc.description, targetId, callId, video)
                            }
                            override fun onSetFailure(error: String?) {
                                Log.e(TAG, "setLocalAnswer failed: $error callId=$callId")
                                onError("Gagal menyiapkan jawaban panggilan.")
                            }
                        }, desc)
                    }

                    override fun onCreateFailure(error: String?) {
                        Log.e(TAG, "createAnswer failed: $error callId=$callId")
                        onError("Gagal membuat jawaban panggilan.")
                    }
                }, constraints)
            }

            override fun onSetFailure(error: String?) {
                Log.e(TAG, "setRemoteOffer failed: $error callId=$callId")
                onError("Gagal memproses penawaran panggilan.")
            }
        }, remote)
    }

    fun setRemoteAnswer(sdp: String, callId: String? = null) {
        if (!callId.isNullOrBlank() && this.callId.isNotBlank() && callId != this.callId) {
            Log.w(TAG, "Ignoring remote answer for stale callId=$callId current=${this.callId}")
            return
        }
        val pc = peerConnection ?: run {
            Log.w(TAG, "setRemoteAnswer but pc is null callId=${this.callId}")
            return
        }
        val remote = SessionDescription(SessionDescription.Type.ANSWER, sdp)
        pc.setRemoteDescription(object : SdpObserverAdapter() {
            override fun onSetSuccess() {
                hasRemoteDesc = true
                Log.i(TAG, "Remote answer set callId=${this@NativeWebRtcCallManager.callId}")
                drainPendingIce()
            }

            override fun onSetFailure(error: String?) {
                Log.e(TAG, "setRemoteAnswer failed: $error callId=${this@NativeWebRtcCallManager.callId}")
                onError("Gagal memproses jawaban panggilan.")
            }
        }, remote)
    }

    fun addIce(candidate: String, sdpMid: String = "0", sdpMLineIndex: Int = 0, callId: String? = null) {
        if (!callId.isNullOrBlank() && this.callId.isNotBlank() && callId != this.callId) {
            Log.w(TAG, "Ignoring ICE for stale callId=$callId current=${this.callId}")
            return
        }
        val ice = IceCandidate(sdpMid, sdpMLineIndex, candidate)
        if (peerConnection == null || !hasRemoteDesc) {
            pendingIce.add(ice)
            Log.i(TAG, "Queued ICE type=${candidateType(candidate)} queue=${pendingIce.size} callId=${this.callId}")
            return
        }
        val ok = runCatching { peerConnection?.addIceCandidate(ice) }.getOrDefault(false)
        Log.i(TAG, "Added ICE type=${candidateType(candidate)} ok=$ok callId=${this.callId}")
    }

    private fun drainPendingIce() {
        val pc = peerConnection ?: return
        if (pendingIce.isEmpty()) return
        Log.i(TAG, "Draining ${pendingIce.size} queued ICE candidates callId=$callId")
        pendingIce.forEach { ice ->
            runCatching { pc.addIceCandidate(ice) }
                .onFailure { Log.w(TAG, "drain ICE failed: ${it.message} callId=$callId") }
        }
        pendingIce.clear()
    }

    fun restartIce(onDone: ((String?) -> Unit)? = null) {
        val pc = peerConnection ?: run {
            onDone?.invoke("PeerConnection tidak aktif")
            return
        }
        val constraints = MediaConstraints().apply {
            mandatory.add(MediaConstraints.KeyValuePair("IceRestart", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", "true"))
        }
        Log.i(TAG, "ICE restart requested callId=$callId")
        pc.createOffer(object : SdpObserverAdapter() {
            override fun onCreateSuccess(desc: SessionDescription) {
                pc.setLocalDescription(object : SdpObserverAdapter() {
                    override fun onSetSuccess() {
                        Log.i(TAG, "ICE restart offer set callId=$callId")
                        onLocalSdp("offer", desc.description, targetId, callId, isVideoCall)
                        onDone?.invoke(null)
                    }

                    override fun onSetFailure(error: String?) {
                        Log.w(TAG, "ICE restart setLocal failed: $error")
                        onDone?.invoke(error)
                    }
                }, desc)
            }

            override fun onCreateFailure(error: String?) {
                Log.w(TAG, "ICE restart createOffer failed: $error")
                onDone?.invoke(error)
            }
        }, constraints)
    }

    fun close() {
        if (isCleaningUp) return
        isCleaningUp = true
        Log.i(TAG, "close() callId=$callId target=${safeId(targetId)}")
        closePeerConnectionOnly()
        localSink?.target = null
        remoteSink?.target = null
        pendingLocalRenderer = null
        pendingRemoteRenderer = null
        pendingIce.clear()
        hasRemoteDesc = false
        targetId = ""
        callId = ""
        isVideoCall = false
        isCleaningUp = false
    }

    private fun closePeerConnectionOnly() {
        Log.i(TAG, "closePeerConnectionOnly callId=$callId")
        restoreAudioMode()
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

    fun dispose() {
        close()
        runCatching { audioDeviceModule?.release() }
        runCatching { factory?.dispose() }
        runCatching { eglBase?.release() }
        audioDeviceModule = null
        factory = null
        eglBase = null
        disposed = true
        Log.i(TAG, "dispose() complete")
    }

    private fun safeId(id: String): String {
        if (id.length <= 12) return id
        return id.take(6) + "..." + id.takeLast(6)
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
