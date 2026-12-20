package com.sixcy.randooom.ui

import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sixcy.randooom.notif.ChatNotifications
import com.sixcy.randooom.peer.PeerUser
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    currentUser: PeerUser?,
    onBack: () -> Unit,
    onUpdateFullName: (String) -> Unit,
    onUpdateStatus: (String) -> Unit,
    onUpdateProfilePhoto: (String) -> Unit,
    onExportBackup: () -> String,
    onRestoreBackup: (String) -> Boolean,
    onCheckUpdate: (((Boolean, String, String, String) -> Unit) -> Unit)? = null
) {
    val context = LocalContext.current
    var fullNameInput by remember { mutableStateOf(currentUser?.fullName ?: "") }
    var statusInput by remember { mutableStateOf(currentUser?.statusMessage ?: "") }
    var mutePrivate by remember { mutableStateOf(ChatNotifications.isMuted(context, "private")) }
    var muteGroup by remember { mutableStateOf(ChatNotifications.isMuted(context, "group")) }
    var muteGlobal by remember { mutableStateOf(ChatNotifications.isMuted(context, "global")) }
    var muteCalls by remember { mutableStateOf(ChatNotifications.isMuted(context, "calls")) }
    var soundPrivate by remember { mutableStateOf(ChatNotifications.getSoundName(context, "private")) }
    var soundGroup by remember { mutableStateOf(ChatNotifications.getSoundName(context, "group")) }
    var soundGlobal by remember { mutableStateOf(ChatNotifications.getSoundName(context, "global")) }
    var soundCalls by remember { mutableStateOf(ChatNotifications.getSoundName(context, "calls")) }
    var vibratePrivate by remember { mutableStateOf(ChatNotifications.isVibrationEnabled(context, "private")) }
    var vibrateGroup by remember { mutableStateOf(ChatNotifications.isVibrationEnabled(context, "group")) }
    var vibrateGlobal by remember { mutableStateOf(ChatNotifications.isVibrationEnabled(context, "global")) }
    var vibrateCalls by remember { mutableStateOf(ChatNotifications.isVibrationEnabled(context, "calls")) }
    var editingSoundType by remember { mutableStateOf("private") }
    var vibrationEnabled by remember { mutableStateOf(true) }
    var typingIndicatorEnabled by remember { mutableStateOf(true) }
    var readReceiptsEnabled by remember { mutableStateOf(true) }
    var biometricLockEnabled by remember {
        mutableStateOf(
            context.getSharedPreferences("randooom_prefs", android.content.Context.MODE_PRIVATE)
                .getBoolean("biometric_lock_enabled", false)
        )
    }
    var savedMessage by remember { mutableStateOf("") }

    val ringtonePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            val uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                result.data?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                result.data?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
            }
            val type = editingSoundType
            if (uri != null) {
                val title = RingtoneManager.getRingtone(context, uri)?.getTitle(context) ?: "Custom"
                ChatNotifications.setSound(context, type, uri.toString(), title)
                when (type) {
                    "private" -> soundPrivate = title
                    "group" -> soundGroup = title
                    "global" -> soundGlobal = title
                    "calls" -> soundCalls = title
                }
                savedMessage = "Nada / Ringtone berhasil diubah."
            } else {
                ChatNotifications.setSound(context, type, "none", "Silent")
                when (type) {
                    "private" -> soundPrivate = "Silent"
                    "group" -> soundGroup = "Silent"
                    "global" -> soundGlobal = "Silent"
                    "calls" -> soundCalls = "Silent"
                }
                savedMessage = "Nada dimatikan (silent)."
            }
        }
    }

    val backupExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        try {
            val output = context.contentResolver.openOutputStream(uri)
            if (output == null) {
                savedMessage = "❌ Gagal menyimpan backup: file tidak dapat dibuka."
                return@rememberLauncherForActivityResult
            }
            output.use { stream ->
                stream.write(onExportBackup().toByteArray(Charsets.UTF_8))
                stream.flush()
            }
            savedMessage = "✓ Backup chat tersimpan di perangkat (${uri.lastPathSegment ?: "file"})."
        } catch (e: Exception) {
            savedMessage = "❌ Gagal menyimpan backup: ${e.message ?: "error tidak diketahui"}"
        }
    }

    val backupRestoreLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        try {
            val input = context.contentResolver.openInputStream(uri)
            if (input == null) {
                savedMessage = "❌ Gagal membaca file backup."
                return@rememberLauncherForActivityResult
            }
            val json = input.use { it.readBytes().toString(Charsets.UTF_8) }
            val success = onRestoreBackup(json)
            savedMessage = if (success) {
                "✓ Riwayat chat berhasil direstore dari ${uri.lastPathSegment ?: "file"}."
            } else {
                "❌ File backup tidak valid atau rusak."
            }
        } catch (e: Exception) {
            savedMessage = "❌ Gagal restore: ${e.message ?: "error tidak diketahui"}"
        }
    }

    var selectedImageUri by remember { mutableStateOf<Uri?>(null) }
    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            selectedImageUri = uri
        }
    }

    val currentUri = selectedImageUri
    if (currentUri != null) {
        ProfilePhotoCropDialog(
            imageUri = currentUri,
            onDismiss = { selectedImageUri = null },
            onCropped = { compressed ->
                onUpdateProfilePhoto(compressed.base64)
                selectedImageUri = null
                savedMessage = "✓ Foto profil berhasil diperbarui & dikompres (${compressed.sizeBytes / 1024} KB)!"
            },
            onError = { err ->
                savedMessage = "❌ $err"
                selectedImageUri = null
            }
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Pengaturan & Backup", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(imageVector = Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Kembali")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = AuroraColors.Glass,
                    titleContentColor = AuroraColors.Ink
                )
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            if (savedMessage.isNotEmpty()) {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = savedMessage,
                        modifier = Modifier.padding(12.dp),
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        fontWeight = FontWeight.Medium
                    )
                }
            }

            // Section: Profile
            AuroraCard(
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(imageVector = Icons.Default.Person, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(text = "Profil Pengguna", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            UserAvatar(
                                name = currentUser?.fullName ?: "User",
                                photoBase64 = currentUser?.photoBase64,
                                size = 88.dp,
                                fontSize = 32.sp
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            OutlinedButton(
                                onClick = { photoPickerLauncher.launch("image/*") },
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text("Ganti Foto Profil (1:1)")
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    OutlinedTextField(
                        value = currentUser?.username ?: "",
                        onValueChange = {},
                        enabled = false,
                        label = { Text("Username (ID Login)") },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp)
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    OutlinedTextField(
                        value = fullNameInput,
                        onValueChange = { fullNameInput = it },
                        label = { Text("Nama Lengkap") },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp)
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    OutlinedTextField(
                        value = statusInput,
                        onValueChange = { statusInput = it },
                        label = { Text("Pesan Status") },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp)
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    Button(
                        onClick = {
                            onUpdateFullName(fullNameInput)
                            onUpdateStatus(statusInput)
                            savedMessage = "✓ Profil berhasil diperbarui!"
                        },
                        modifier = Modifier.align(Alignment.End),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("Simpan Profil")
                    }
                }
            }

            // Section: Chat Backup & Restore
            AuroraCard(
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(imageVector = Icons.Default.Backup, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(text = "Backup & Restore Riwayat Chat", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Simpan seluruh riwayat chat grup dan privat sebagai file JSON di perangkat, lalu pulihkan dengan memilih file backup-nya.",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
                                backupExportLauncher.launch("randooom_chat_backup_$timestamp.json")
                            },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("Simpan Backup")
                        }
                        OutlinedButton(
                            onClick = {
                                backupRestoreLauncher.launch(
                                    arrayOf("application/json", "text/plain", "*/*")
                                )
                            },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("Pulihkan File")
                        }
                    }
                }
            }

            // Section: Notifications & Sound
            AuroraCard(
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(imageVector = Icons.Default.Notifications, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(text = "Notifikasi & Suara", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    @Composable
                    fun NotifRow(
                        label: String,
                        muted: Boolean,
                        vibrate: Boolean,
                        sound: String,
                        onMuteChange: (Boolean) -> Unit,
                        onVibrateChange: (Boolean) -> Unit,
                        onPickSound: (() -> Unit)? = null
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = AuroraColors.Ink)
                                    if (sound.isNotEmpty()) {
                                        Text("Nada: $sound", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                                if (onPickSound != null) {
                                    TextButton(onClick = onPickSound) {
                                        Text("Nada", color = AuroraColors.Cyan, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 2.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("Getar", fontSize = 12.sp, color = AuroraColors.Muted)
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Switch(
                                        checked = vibrate,
                                        onCheckedChange = onVibrateChange
                                    )
                                }
                                if (onPickSound != null) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text("Silent", fontSize = 12.sp, color = AuroraColors.Muted)
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Switch(
                                            checked = muted,
                                            onCheckedChange = onMuteChange
                                        )
                                    }
                                }
                            }
                        }
                    }

                    fun openPicker(type: String) {
                        editingSoundType = type
                        val existing = ChatNotifications.getSoundUri(context, type)
                        val rType = if (type == "calls") RingtoneManager.TYPE_RINGTONE else RingtoneManager.TYPE_NOTIFICATION
                        val title = if (type == "calls") "Pilih ringtone panggilan" else "Pilih nada notifikasi"
                        val intent = Intent(RingtoneManager.ACTION_RINGTONE_PICKER).apply {
                            putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, rType)
                            putExtra(RingtoneManager.EXTRA_RINGTONE_TITLE, title)
                            putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, true)
                            putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
                            if (existing.isNotBlank() && existing != "none") {
                                putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, Uri.parse(existing))
                            }
                        }
                        ringtonePickerLauncher.launch(intent)
                    }

                    NotifRow(
                        label = "Chat Pribadi",
                        muted = mutePrivate,
                        vibrate = vibratePrivate,
                        sound = soundPrivate,
                        onMuteChange = { mutePrivate = it; ChatNotifications.setMuted(context, "private", it) },
                        onVibrateChange = { vibratePrivate = it; ChatNotifications.setVibrationEnabled(context, "private", it) },
                        onPickSound = { openPicker("private") }
                    )
                    HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp), color = AuroraColors.Line)
                    NotifRow(
                        label = "Chat Grup",
                        muted = muteGroup,
                        vibrate = vibrateGroup,
                        sound = soundGroup,
                        onMuteChange = { muteGroup = it; ChatNotifications.setMuted(context, "group", it) },
                        onVibrateChange = { vibrateGroup = it; ChatNotifications.setVibrationEnabled(context, "group", it) },
                        onPickSound = { openPicker("group") }
                    )
                    HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp), color = AuroraColors.Line)
                    NotifRow(
                        label = "Pesan Randooom",
                        muted = muteGlobal,
                        vibrate = vibrateGlobal,
                        sound = soundGlobal,
                        onMuteChange = { muteGlobal = it; ChatNotifications.setMuted(context, "global", it) },
                        onVibrateChange = { vibrateGlobal = it; ChatNotifications.setVibrationEnabled(context, "global", it) },
                        onPickSound = { openPicker("global") }
                    )
                    HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp), color = AuroraColors.Line)
                    NotifRow(
                        label = "Panggilan Masuk",
                        muted = muteCalls,
                        vibrate = vibrateCalls,
                        sound = soundCalls,
                        onMuteChange = { muteCalls = it; ChatNotifications.setMuted(context, "calls", it) },
                        onVibrateChange = { vibrateCalls = it; ChatNotifications.setVibrationEnabled(context, "calls", it) },
                        onPickSound = { openPicker("calls") }
                    )
                }
            }

            // Section: Privacy & P2P
            AuroraCard(
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(imageVector = Icons.Default.Security, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(text = "Privasi P2P", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Kirim Status Mengetik (Typing)")
                        Switch(checked = typingIndicatorEnabled, onCheckedChange = { typingIndicatorEnabled = it })
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Kirim Tanda Dibaca (Read Receipts)")
                        Switch(checked = readReceiptsEnabled, onCheckedChange = { readReceiptsEnabled = it })
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Keamanan Biometrik (Sidik Jari / Wajah)")
                            Text("Kunci aplikasi saat dibuka", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(
                            checked = biometricLockEnabled,
                            onCheckedChange = {
                                biometricLockEnabled = it
                                context.getSharedPreferences("randooom_prefs", android.content.Context.MODE_PRIVATE)
                                    .edit().putBoolean("biometric_lock_enabled", it).apply()
                                savedMessage = if (it) "✓ Kunci biometrik diaktifkan." else "Kunci biometrik dimatikan."
                            }
                        )
                    }
                }
            }

            // Section: About
            AuroraCard(
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(imageVector = Icons.Default.Info, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(text = "Tentang Randooom", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    Text("Nikmati keRandoooman dengan Randooom!", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        "Versi Aplikasi: v${com.sixcy.randooom.BuildConfig.VERSION_NAME}",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text("Dev. Sixcy", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)

                    if (onCheckUpdate != null) {
                        Spacer(modifier = Modifier.height(12.dp))
                        var updateMsg by remember { mutableStateOf("") }
                        var downloadUrl by remember { mutableStateOf("") }
                        var hasNewVersion by remember { mutableStateOf(false) }
                        var showUpdateDialog by remember { mutableStateOf(false) }
                        var isCheckingUpdate by remember { mutableStateOf(false) }

                        OutlinedButton(
                            onClick = {
                                isCheckingUpdate = true
                                onCheckUpdate { hasUp, _, msg, url ->
                                    isCheckingUpdate = false
                                    hasNewVersion = hasUp
                                    updateMsg = msg
                                    downloadUrl = url
                                    showUpdateDialog = true
                                }
                            },
                            enabled = !isCheckingUpdate,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            if (isCheckingUpdate) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(Icons.Default.SystemUpdate, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Cek Update dari GitHub")
                            }
                        }

                        if (showUpdateDialog) {
                            AlertDialog(
                                onDismissRequest = { showUpdateDialog = false },
                                containerColor = Color(0xFF13183B),
                                titleContentColor = AuroraColors.Ink,
                                textContentColor = AuroraColors.Muted,
                                shape = RoundedCornerShape(24.dp),
                                title = { Text("Pemeriksaan Pembaruan GitHub", fontWeight = FontWeight.Bold, color = AuroraColors.Ink) },
                                text = { Text(updateMsg) },
                                confirmButton = {
                                    if (hasNewVersion && downloadUrl.isNotBlank()) {
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Button(onClick = {
                                                try {
                                                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(downloadUrl)).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                                    context.startActivity(intent)
                                                } catch (_: Exception) {}
                                                showUpdateDialog = false
                                            }) {
                                                Text("Unduh & Update")
                                            }
                                            TextButton(onClick = { showUpdateDialog = false }) {
                                                Text("Nanti")
                                            }
                                        }
                                    } else {
                                        Button(onClick = { showUpdateDialog = false }) {
                                            Text("OK")
                                        }
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}
