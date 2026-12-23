package com.sixcy.randooom.webrtc

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.util.Log
import org.json.JSONObject
import org.webrtc.*

class GroupCallManager(
    private val context: Context,
    private val onLocalSdp: (type: String, sdp: String, targetId: String, groupId: String, video: Boolean) -> Unit,
    private val onIce: (candidate: String, targetId: String, groupId: String) -> Unit,
    private val onSpeaking: (speaking: Boolean) -> Unit
) {
    companion object { private const val TAG = "RandooomGroupCall" }
    private val appContext = context.applicationContext
    private var factory: PeerConnectionFactory? = null
    private var eglBase: EglBase? = null
    private var localAudioSource: AudioSource? = null
    private var localAudioTrack: AudioTrack? = null
    private var localVideoSource: VideoSource? = null
    private var localVideoTrack: VideoTrack? = null
    private var videoCapturer: CameraVideoCapturer? = null
    private var surfaceTextureHelper: SurfaceTextureHelper? = null
    private val pcs = mutableMapOf<String, PeerConnection>()
    private val pendingIce = mutableMapOf<String, MutableList<IceCandidate>>()
    private val hasRemoteDesc = mutableMapOf<String, Boolean>()
    private var audioFocusRequest: AudioFocusRequest? = null
    private var previousAudioMode: Int = AudioManager.MODE_NORMAL
    private var previousSpeakerOn: Boolean = false
    private var audioFocusGranted: Boolean = false
    var groupId: String = ""
        private set
    var video: Boolean = false
        private set

    fun init() {
        if (factory != null) return
        val initOptions = PeerConnectionFactory.InitializationOptions.builder(appContext)
            .setEnableInternalTracer(false)
            .createInitializationOptions()
        PeerConnectionFactory.initialize(initOptions)
        eglBase = EglBase.create()
        factory = PeerConnectionFactory.builder()
            .setVideoEncoderFactory(DefaultVideoEncoderFactory(eglBase!!.eglBaseContext, true, true))
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(eglBase!!.eglBaseContext))
            .createPeerConnectionFactory()
    }

    fun start(groupId: String, video: Boolean) {
        init()
        this.groupId = groupId
        this.video = video
        prepareAudio(video)
        ensureLocalTracks(video)
        Log.i(TAG, "start groupId=$groupId video=$video")
    }

    private fun prepareAudio(video: Boolean) {
        val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        previousAudioMode = audioManager.mode
        previousSpeakerOn = audioManager.isSpeakerphoneOn
        if (!audioFocusGranted) {
            val result = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
                    .setAudioAttributes(AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build())
                    .setOnAudioFocusChangeListener { }
                    .build()
                audioFocusRequest = req
                audioManager.requestAudioFocus(req)
            } else {
                @Suppress("DEPRECATION")
                audioManager.requestAudioFocus(null, AudioManager.STREAM_VOICE_CALL, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            }
            audioFocusGranted = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }
        audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
        audioManager.isSpeakerphoneOn = video
    }

    private fun restoreAudio() {
        val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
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
    }

    private fun ensureLocalTracks(video: Boolean) {
        if (localAudioTrack == null) {
            localAudioSource = factory?.createAudioSource(MediaConstraints())
            localAudioTrack = factory?.createAudioTrack("GAUDIO", localAudioSource)
            localAudioTrack?.setEnabled(true)
        }
        if (video && localVideoTrack == null) {
            val capturer = createCameraCapturer() ?: return
            videoCapturer = capturer
            localVideoSource = factory?.createVideoSource(capturer.isScreencast)
            val base = eglBase ?: return
            surfaceTextureHelper = SurfaceTextureHelper.create("GCapture", base.eglBaseContext)
            capturer.initialize(surfaceTextureHelper, appContext, localVideoSource?.capturerObserver)
            runCatching { capturer.startCapture(320, 240, 15) }
            localVideoTrack = factory?.createVideoTrack("GVIDEO", localVideoSource)
            localVideoTrack?.setEnabled(true)
        }
    }

    private fun createCameraCapturer(): CameraVideoCapturer? {
        val enumerator = runCatching { Camera2Enumerator(appContext) }.getOrNull() ?: return null
        val names = enumerator.deviceNames
        names.firstOrNull { enumerator.isFrontFacing(it) }?.let { return enumerator.createCapturer(it, null) }
        names.firstOrNull { enumerator.isBackFacing(it) }?.let { return enumerator.createCapturer(it, null) }
        return names.firstOrNull()?.let { enumerator.createCapturer(it, null) }
    }

    private fun iceServers() = listOf(
        PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer(),
        PeerConnection.IceServer.builder("stun:global.stun.twilio.com:3478?transport=udp").createIceServer(),
        PeerConnection.IceServer.builder("turn:openrelay.metered.ca:80").setUsername("openrelayproject").setPassword("openrelayproject").createIceServer(),
        PeerConnection.IceServer.builder("turn:openrelay.metered.ca:443").setUsername("openrelayproject").setPassword("openrelayproject").createIceServer(),
        PeerConnection.IceServer.builder("turn:openrelay.metered.ca:443?transport=tcp").setUsername("openrelayproject").setPassword("openrelayproject").createIceServer()
    )

    private fun pcFor(peerId: String): PeerConnection {
        pcs[peerId]?.let { return it }
        val config = PeerConnection.RTCConfiguration(iceServers()).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
        }
        val pc = factory!!.createPeerConnection(config, object : PeerConnection.Observer {
            override fun onIceCandidate(candidate: IceCandidate) {
                val json = JSONObject().apply {
                    put("sdpMid", candidate.sdpMid ?: "")
                    put("sdpMLineIndex", candidate.sdpMLineIndex)
                    put("candidate", candidate.sdp)
                }.toString()
                onIce(json, peerId, groupId)
            }
            override fun onAddTrack(receiver: RtpReceiver?, streams: Array<out MediaStream>?) {
                val track = receiver?.track()
                if (track is AudioTrack) track.setEnabled(true)
                if (track is VideoTrack) track.setEnabled(true)
            }
            override fun onConnectionChange(newState: PeerConnection.PeerConnectionState) { Log.i(TAG, "pc[$peerId] state=$newState") }
            override fun onSignalingChange(p0: PeerConnection.SignalingState?) {}
            override fun onIceConnectionChange(p0: PeerConnection.IceConnectionState?) { Log.i(TAG, "pc[$peerId] ice=$p0") }
            override fun onIceConnectionReceivingChange(p0: Boolean) {}
            override fun onIceGatheringChange(p0: PeerConnection.IceGatheringState?) {}
            override fun onIceCandidatesRemoved(p0: Array<out IceCandidate>?) {}
            override fun onAddStream(p0: MediaStream?) {}
            override fun onRemoveStream(p0: MediaStream?) {}
            override fun onDataChannel(p0: DataChannel?) {}
            override fun onRenegotiationNeeded() {}
        })!!
        localAudioTrack?.let { pc.addTrack(it, listOf("RANDOOM_GROUP")) }
        localVideoTrack?.let { pc.addTrack(it, listOf("RANDOOM_GROUP")) }
        pcs[peerId] = pc
        return pc
    }

    fun createOfferTo(peerId: String) {
        val pc = pcFor(peerId)
        val constraints = MediaConstraints().apply {
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", "true"))
        }
        pc.createOffer(object : SdpObserverAdapter() {
            override fun onCreateSuccess(desc: SessionDescription) {
                pc.setLocalDescription(SdpObserverAdapter(), desc)
                onLocalSdp("offer", desc.description, peerId, groupId, video)
            }
        }, constraints)
    }

    fun handleOffer(from: String, sdp: String) {
        val pc = pcFor(from)
        val remote = SessionDescription(SessionDescription.Type.OFFER, sdp)
        pc.setRemoteDescription(object : SdpObserverAdapter() {
            override fun onSetSuccess() {
                hasRemoteDesc[from] = true
                drainIce(from)
                pc.createAnswer(object : SdpObserverAdapter() {
                    override fun onCreateSuccess(desc: SessionDescription) {
                        pc.setLocalDescription(SdpObserverAdapter(), desc)
                        onLocalSdp("answer", desc.description, from, groupId, video)
                    }
                }, MediaConstraints())
            }
        }, remote)
    }

    fun handleAnswer(from: String, sdp: String) {
        val pc = pcs[from] ?: return
        pc.setRemoteDescription(object : SdpObserverAdapter() {
            override fun onSetSuccess() {
                hasRemoteDesc[from] = true
                drainIce(from)
            }
        }, SessionDescription(SessionDescription.Type.ANSWER, sdp))
    }

    fun addIce(from: String, candidate: String, sdpMid: String, sdpMLineIndex: Int) {
        val ice = IceCandidate(sdpMid, sdpMLineIndex, candidate)
        val pc = pcs[from]
        if (pc == null || hasRemoteDesc[from] != true) {
            pendingIce.getOrPut(from) { mutableListOf() }.add(ice)
            return
        }
        runCatching { pc.addIceCandidate(ice) }
    }

    private fun drainIce(peerId: String) {
        val pc = pcs[peerId] ?: return
        val list = pendingIce.remove(peerId) ?: return
        list.forEach { runCatching { pc.addIceCandidate(it) } }
    }

    fun removePeer(peerId: String) {
        val pc = pcs.remove(peerId)
        runCatching { pc?.close() }
        runCatching { pc?.dispose() }
        pendingIce.remove(peerId)
        hasRemoteDesc.remove(peerId)
    }

    fun close() {
        pcs.keys.toList().forEach { removePeer(it) }
        runCatching { videoCapturer?.stopCapture() }
        runCatching { videoCapturer?.dispose() }
        runCatching { surfaceTextureHelper?.dispose() }
        runCatching { localAudioTrack?.dispose() }
        runCatching { localVideoTrack?.dispose() }
        runCatching { localAudioSource?.dispose() }
        runCatching { localVideoSource?.dispose() }
        restoreAudio()
        videoCapturer = null; surfaceTextureHelper = null
        localAudioTrack = null; localVideoTrack = null
        localAudioSource = null; localVideoSource = null
        groupId = ""; video = false
        Log.i(TAG, "closed")
    }
}
