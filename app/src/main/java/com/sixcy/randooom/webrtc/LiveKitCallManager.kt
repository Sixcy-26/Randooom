package com.sixcy.randooom.webrtc

import android.content.Context
import android.media.AudioManager
import android.os.PowerManager
import android.util.Log
import com.sixcy.randooom.backend.RandooomBackend
import com.sixcy.randooom.notif.CallForegroundService
import io.livekit.android.LiveKit
import io.livekit.android.LiveKitOverrides
import io.livekit.android.RoomOptions
import io.livekit.android.events.RoomEvent
import io.livekit.android.events.collect
import io.livekit.android.room.Room
import io.livekit.android.room.track.LocalVideoTrack
import io.livekit.android.room.track.RemoteVideoTrack
import io.livekit.android.room.track.Track
import io.livekit.android.room.track.VideoTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class RemoteVideoParticipant(
    val identity: String,
    val track: VideoTrack,
    val isSpeaking: Boolean = false
)

/**
 * LiveKit-based call manager (1-on-1 and group). Replaces legacy P2P WebRTC mesh.
 * Lazy-join: call backend for token only when call is ACCEPTED/ACTIVE.
 */
class LiveKitCallManager(
    private val context: Context,
    private val backend: RandooomBackend
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    @Volatile private var room: Room? = null
    @Volatile private var currentRoomName: String? = null
    @Volatile private var currentCallId: String? = null
    private var eventsJob: Job? = null
    private var proximityWakeLock: PowerManager.WakeLock? = null

    private val _localVideoTrack = MutableStateFlow<VideoTrack?>(null)
    val localVideoTrack: StateFlow<VideoTrack?> = _localVideoTrack.asStateFlow()
    private val _remoteVideoTracks = MutableStateFlow<List<RemoteVideoParticipant>>(emptyList())
    val remoteVideoTracks: StateFlow<List<RemoteVideoParticipant>> = _remoteVideoTracks.asStateFlow()
    private val _isSpeakerOn = MutableStateFlow(false)
    val isSpeakerOnFlow: StateFlow<Boolean> = _isSpeakerOn.asStateFlow()

    fun connectVoiceCall(callId: String, roomNameHint: String? = null, onConnected: (() -> Unit)? = null, onError: ((Throwable) -> Unit)? = null) {
        connect(callId = callId, scopeType = "call", video = false, roomNameHint = roomNameHint, onConnected = onConnected, onError = onError)
    }

    fun connectVideoCall(callId: String, roomNameHint: String? = null, onConnected: (() -> Unit)? = null, onError: ((Throwable) -> Unit)? = null) {
        connect(callId = callId, scopeType = "call", video = true, roomNameHint = roomNameHint, onConnected = onConnected, onError = onError)
    }

    fun connect(
        callId: String,
        scopeType: String = "call",
        video: Boolean = false,
        roomNameHint: String? = null,
        onConnected: (() -> Unit)? = null,
        onError: ((Throwable) -> Unit)? = null
    ) {
        scope.launch {
            try {
                // Lazy join: fetch token only now (call must already be ACCEPTED/ACTIVE on backend)
                val tokenRes = backend.fetchLiveKitToken(scope = scopeType, callId = callId)
                val token = tokenRes.optString("token")
                val url = tokenRes.optString("url").ifBlank { com.sixcy.randooom.BuildConfig.LIVEKIT_URL }
                val roomName = tokenRes.optString("roomName").ifBlank { roomNameHint ?: "randooom-call-callId" }
                if (token.isBlank() || url.isBlank()) error("LiveKit token/url missing")

                val lkRoom = LiveKit.create(
                    appContext = context.applicationContext,
                    options = RoomOptions(
                        adaptiveStream = true,
                        dynacast = true,
                    ),
                    overrides = LiveKitOverrides()
                )
                room = lkRoom
                currentRoomName = roomName
                currentCallId = callId

                // Set preferred audio route before connect so AudioSwitchHandler picks correctly.
                lkRoom.audioSwitchHandler?.let { handler ->
                    handler.preferredDeviceList = if (video) {
                        listOf(
                            com.twilio.audioswitch.AudioDevice.BluetoothHeadset::class.java,
                            com.twilio.audioswitch.AudioDevice.WiredHeadset::class.java,
                            com.twilio.audioswitch.AudioDevice.Speakerphone::class.java,
                            com.twilio.audioswitch.AudioDevice.Earpiece::class.java,
                        )
                    } else {
                        listOf(
                            com.twilio.audioswitch.AudioDevice.BluetoothHeadset::class.java,
                            com.twilio.audioswitch.AudioDevice.WiredHeadset::class.java,
                            com.twilio.audioswitch.AudioDevice.Earpiece::class.java,
                            com.twilio.audioswitch.AudioDevice.Speakerphone::class.java,
                        )
                    }
                }

                CallForegroundService.start(
                    context = context.applicationContext,
                    callId = callId,
                    mode = if (video) "video" else "voice",
                    title = if (video) "Video call aktif" else "Panggilan suara aktif",
                    text = "Terhubung ke LiveKit"
                )

                lkRoom.connect(url = url, token = token)
                observeRoom(lkRoom)
                lkRoom.localParticipant.setMicrophoneEnabled(true)
                if (video) {
                    lkRoom.localParticipant.setCameraEnabled(true)
                }
                // Voice mode defaults: audio-only; video upgrade can enable camera track later.
                _isSpeakerOn.value = video
                applyAudioRoute(speaker = video)
                updateProximityForCurrentCall(isVideo = video)
                updateLocalTrackState(lkRoom)
                refreshRemoteTracks(lkRoom)
                Log.i(TAG, "Connected to LiveKit room=roomName video=video")
                onConnected?.invoke()
            } catch (t: Throwable) {
                Log.e(TAG, "LiveKit connect failed: {t.message}", t)
                onError?.invoke(t)
            }
        }
    }

    private fun observeRoom(room: Room) {
        eventsJob?.cancel()
        eventsJob = scope.launch {
            room.events.collect { event ->
                when (event) {
                    is RoomEvent.TrackSubscribed,
                    is RoomEvent.TrackUnsubscribed,
                    is RoomEvent.TrackPublished,
                    is RoomEvent.TrackUnpublished,
                    is RoomEvent.ParticipantConnected,
                    is RoomEvent.ParticipantDisconnected,
                    is RoomEvent.ActiveSpeakersChanged,
                    is RoomEvent.TrackMuted,
                    is RoomEvent.TrackUnmuted -> {
                        updateLocalTrackState(room)
                        refreshRemoteTracks(room)
                    }
                    else -> {
                        // keep state fresh for local publish/mute changes across SDK variants
                        if (event is RoomEvent.ParticipantStateChanged || event is RoomEvent.RoomMetadataChanged) {
                            updateLocalTrackState(room); refreshRemoteTracks(room)
                        }
                    }
                }
            }
        }
    }

    private fun updateLocalTrackState(room: Room) {
        val pub = room.localParticipant.getTrackPublication(Track.Source.CAMERA)
        _localVideoTrack.value = pub?.track as? VideoTrack
    }

    private fun refreshRemoteTracks(room: Room) {
        val activeSpeakers = room.activeSpeakers.map { it.identity?.value.orEmpty() }.toSet()
        val remotes = room.remoteParticipants.values.flatMap { p ->
            p.trackPublications.values.mapNotNull { pub ->
                val t = pub.track as? VideoTrack ?: return@mapNotNull null
                val subscribed = runCatching { (pub as? io.livekit.android.room.track.RemoteTrackPublication)?.subscribed == true }.getOrDefault(false)
                if (!subscribed) return@mapNotNull null
                val ident = p.identity?.value.orEmpty()
                RemoteVideoParticipant(identity = ident, track = t, isSpeaking = activeSpeakers.contains(ident))
            }
        }
        // Prioritize active speakers, then stable order by identity; cap to 6 to limit active cameras/render work.
        val ordered = remotes.sortedWith(compareByDescending<RemoteVideoParticipant> { it.isSpeaking }.thenBy { it.identity })
            .take(6)
        _remoteVideoTracks.value = ordered
    }

    suspend fun setMicrophoneEnabled(enabled: Boolean) {
        room?.localParticipant?.setMicrophoneEnabled(enabled)
    }

    suspend fun setCameraEnabled(enabled: Boolean) {
        room?.localParticipant?.setCameraEnabled(enabled)
        room?.let { updateLocalTrackState(it); refreshRemoteTracks(it) }
    }

    fun setSpeakerphone(enabled: Boolean, isVideoCall: Boolean = false) {
        _isSpeakerOn.value = enabled
        applyAudioRoute(enabled)
        updateProximityForCurrentCall(isVideo = isVideoCall)
    }

    private fun applyAudioRoute(speaker: Boolean) {
        try {
            val handler = room?.audioSwitchHandler
            if (handler != null) {
                val devices = handler.availableAudioDevices
                val target = if (speaker) {
                    devices.firstOrNull { it is com.twilio.audioswitch.AudioDevice.Speakerphone }
                        ?: devices.firstOrNull { it.name.equals("Speakerphone", ignoreCase = true) }
                } else {
                    devices.firstOrNull { it is com.twilio.audioswitch.AudioDevice.BluetoothHeadset }
                        ?: devices.firstOrNull { it is com.twilio.audioswitch.AudioDevice.WiredHeadset }
                        ?: devices.firstOrNull { it is com.twilio.audioswitch.AudioDevice.Earpiece }
                        ?: devices.firstOrNull { it.name.equals("Earpiece", ignoreCase = true) }
                }
                if (target != null) {
                    handler.selectDevice(target)
                } else {
                    // Device list may not be ready yet; let AudioSwitchHandler preferred list decide.
                    handler.preferredDeviceList = if (speaker) {
                        listOf(
                            com.twilio.audioswitch.AudioDevice.BluetoothHeadset::class.java,
                            com.twilio.audioswitch.AudioDevice.WiredHeadset::class.java,
                            com.twilio.audioswitch.AudioDevice.Speakerphone::class.java,
                            com.twilio.audioswitch.AudioDevice.Earpiece::class.java,
                        )
                    } else {
                        listOf(
                            com.twilio.audioswitch.AudioDevice.BluetoothHeadset::class.java,
                            com.twilio.audioswitch.AudioDevice.WiredHeadset::class.java,
                            com.twilio.audioswitch.AudioDevice.Earpiece::class.java,
                            com.twilio.audioswitch.AudioDevice.Speakerphone::class.java,
                        )
                    }
                }
            } else {
                val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                am.mode = AudioManager.MODE_IN_COMMUNICATION
                @Suppress("DEPRECATION")
                am.isSpeakerphoneOn = speaker
            }
        } catch (e: Exception) {
            Log.w(TAG, "applyAudioRoute failed: ${e.message}")
        }
        updateProximityLock(shouldEnable = !speaker && (_localVideoTrack.value == null))
    }

    fun updateProximityForCurrentCall(isVideo: Boolean) {
        updateProximityLock(shouldEnable = !isVideo && !_isSpeakerOn.value)
    }

    private fun updateProximityLock(shouldEnable: Boolean) {
        try {
            val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
            if (shouldEnable) {
                if (proximityWakeLock?.isHeld == true) return
                if (!pm.isWakeLockLevelSupported(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK)) return
                val wl = proximityWakeLock ?: pm.newWakeLock(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, "randooom:call-proximity").also {
                    it.setReferenceCounted(false)
                    proximityWakeLock = it
                }
                if (!wl.isHeld) wl.acquire(10 * 60 * 1000L)
            } else {
                proximityWakeLock?.let { if (it.isHeld) it.release() }
            }
        } catch (e: Exception) {
            Log.w(TAG, "proximity lock failed: {e.message}")
        }
    }

    suspend fun switchCamera() {
        try {
            val lp = room?.localParticipant ?: return
            val pub = lp.getTrackPublication(Track.Source.CAMERA) ?: return
            val track = pub.track as? LocalVideoTrack ?: return
            track.switchCamera()
        } catch (e: Exception) {
            Log.w(TAG, "switchCamera failed: {e.message}")
        }
    }

    fun disconnect() {
        val r = room
        eventsJob?.cancel(); eventsJob = null
        room = null
        currentRoomName = null
        currentCallId = null
        _localVideoTrack.value = null
        _remoteVideoTracks.value = emptyList()
        runCatching { r?.disconnect() }
        runCatching { r?.release() }
        runCatching { CallForegroundService.stop(context.applicationContext) }
        updateProximityLock(false)
        try {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            @Suppress("DEPRECATION")
            am.isSpeakerphoneOn = false
            am.mode = AudioManager.MODE_NORMAL
        } catch (_: Exception) {}
    }

    fun currentRoom(): Room? = room

    companion object { private const val TAG = "LiveKitCallManager" }
}
