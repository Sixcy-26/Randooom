package com.sixcy.randooom.ui

import android.annotation.SuppressLint
import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.BatterySaver
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.sixcy.randooom.peer.PeerUser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import com.sixcy.randooom.peer.ProfilePhotoHelper
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class SettingsPage(val title: String) {
    MAIN("Setelan"),
    ACCOUNT("Akun"),
    APPEARANCE("Tampilan"),
    CHATS("Chat"),
    NOTIFICATIONS("Notifikasi"),
    PRIVACY("Privasi & Keamanan"),
    APP("Aplikasi"),
    BLOCKED_USERS("Teman Diblokir")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    currentUser: PeerUser?,
    currentThemeMode: AppThemeMode = AppThemeMode.MODS_SOLID,
    onThemeChange: (AppThemeMode) -> Unit = {},
    friends: List<PeerUser> = emptyList(),
    chatGroups: List<com.sixcy.randooom.peer.ChatGroup> = emptyList(),
    blockedUsers: List<PeerUser> = emptyList(),
    onBack: () -> Unit,
    onUpdateFullName: (String) -> Unit,
    onUpdateStatus: (String) -> Unit,
    onUpdateProfilePhoto: (String) -> Unit,
    onExportBackup: () -> String,
    onRestoreBackup: (String) -> Boolean,
    onClearAllChats: () -> Unit = {},
    onRequestAppPermissions: () -> Unit = {},
    onUnblockUser: (String) -> Unit = {},
    onCheckUpdate: (((Boolean, String, String, String) -> Unit) -> Unit)? = null
) {
    var page by remember { mutableStateOf(SettingsPage.MAIN) }
    val backAction = {
        if (page == SettingsPage.MAIN) onBack() else page = SettingsPage.MAIN
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(page.title, fontWeight = FontWeight.Bold, color = AuroraColors.HeaderInk) },
                navigationIcon = {
                    IconButton(onClick = backAction) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Kembali", tint = AuroraColors.HeaderInk)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = AuroraColors.HeaderBg)
            )
        }
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
            when (page) {
                SettingsPage.MAIN -> SettingsMainMenu(currentUser = currentUser, onOpen = { page = it })
                SettingsPage.ACCOUNT -> AccountSettings(currentUser, blockedUsers, onUpdateFullName, onUpdateStatus, onUpdateProfilePhoto, onUnblockUser)
                SettingsPage.APPEARANCE -> AppearanceSettings(currentThemeMode, onThemeChange)
                SettingsPage.CHATS -> ChatsSettings(onExportBackup, onRestoreBackup, onClearAllChats)
                SettingsPage.NOTIFICATIONS -> NotificationSettings(friends = friends, chatGroups = chatGroups)
                SettingsPage.PRIVACY -> PrivacySettings(onRequestAppPermissions, onOpenBlocked = { page = SettingsPage.BLOCKED_USERS })
                SettingsPage.APP -> AppSettings(onCheckUpdate, onRequestAppPermissions)
                SettingsPage.BLOCKED_USERS -> BlockedUsersScreen(blockedUsers = blockedUsers, onBack = { page = SettingsPage.PRIVACY }, onUnblock = onUnblockUser)
            }
        }
    }
}

@Composable
private fun SettingsMainMenu(currentUser: PeerUser?, onOpen: (SettingsPage) -> Unit) {
    Surface(color = AuroraColors.HeaderBg, modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            UserAvatar(
                name = currentUser?.fullName ?: "R",
                photoBase64 = currentUser?.photoBase64,
                size = 64.dp,
                fontSize = 24.sp
            )
            Spacer(modifier = Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(currentUser?.fullName ?: "Pengguna", fontWeight = FontWeight.Bold, fontSize = 18.sp, color = AuroraColors.HeaderInk)
                Text(currentUser?.statusMessage ?: "Available", fontSize = 13.sp, color = AuroraColors.HeaderInk.copy(alpha = 0.8f), maxLines = 1)
                Text("@${currentUser?.username ?: "-"}", fontSize = 12.sp, color = AuroraColors.HeaderInk.copy(alpha = 0.7f))
            }
        }
    }
    Spacer(modifier = Modifier.height(8.dp))
    SettingsMenuItem(Icons.Default.Person, "Akun", "Nama, status, foto profil") { onOpen(SettingsPage.ACCOUNT) }
    SettingsMenuItem(Icons.Default.Palette, "Tampilan", "Tema aplikasi") { onOpen(SettingsPage.APPEARANCE) }
    SettingsMenuItem(Icons.Default.Chat, "Chat", "Backup, restore, bersihkan chat") { onOpen(SettingsPage.CHATS) }
    SettingsMenuItem(Icons.Default.Notifications, "Notifikasi", "Nada dering, getar, notifikasi pesan") { onOpen(SettingsPage.NOTIFICATIONS) }
    SettingsMenuItem(Icons.Default.Shield, "Privasi & Keamanan", "Kunci biometrik, optimasi baterai") { onOpen(SettingsPage.PRIVACY) }
    SettingsMenuItem(Icons.Default.Info, "Aplikasi", "Versi dan pembaruan") { onOpen(SettingsPage.APP) }
}

@Composable
private fun SettingsMenuItem(icon: ImageVector, title: String, subtitle: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
        Spacer(modifier = Modifier.width(18.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontSize = 16.sp, color = AuroraColors.Ink)
            Text(subtitle, fontSize = 13.sp, color = AuroraColors.Muted)
        }
    }
    HorizontalDivider(modifier = Modifier.padding(start = 56.dp), color = AuroraColors.Line)
}

@Composable
private fun AccountSettings(
    currentUser: PeerUser?,
    blockedUsers: List<PeerUser>,
    onUpdateFullName: (String) -> Unit,
    onUpdateStatus: (String) -> Unit,
    onUpdateProfilePhoto: (String) -> Unit,
    onUnblockUser: (String) -> Unit
) {
    val context = LocalContext.current
    var fullNameInput by remember { mutableStateOf(currentUser?.fullName ?: "") }
    var statusInput by remember { mutableStateOf(currentUser?.statusMessage ?: "") }
    var savedMessage by remember { mutableStateOf("") }
    var photoMessage by remember { mutableStateOf("") }
    var isSaving by remember { mutableStateOf(false) }
    var isProcessingPhoto by remember { mutableStateOf(false) }

    var localPhoto by remember(currentUser?.photoBase64) { mutableStateOf(currentUser?.photoBase64) }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent(),
        onResult = { uri: Uri? ->
            if (uri == null) return@rememberLauncherForActivityResult
            isProcessingPhoto = true
            photoMessage = ""
            val bitmap = ProfilePhotoHelper.decodeOrientedBitmap(context, uri)
            val compressed = bitmap?.let {
                val side = minOf(it.width, it.height)
                val left = ((it.width - side) / 2).coerceAtLeast(0)
                val top = ((it.height - side) / 2).coerceAtLeast(0)
                ProfilePhotoHelper.cropSquareAndCompress(it, left, top, side)
            }
            isProcessingPhoto = false
            if (compressed == null) { photoMessage = "Gagal memproses foto profil."; return@rememberLauncherForActivityResult }
            localPhoto = compressed.base64
            onUpdateProfilePhoto(compressed.base64)
            val sizeKb = (compressed.sizeBytes + 1023) / 1024
            photoMessage = "✓ Foto profil diperbarui (${sizeKb} KB)."
        }
    )

    SectionHeader("Profil")
    SettingsGroup {
        Row(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            UserAvatar(name = fullNameInput.ifBlank { currentUser?.fullName ?: "R" }, photoBase64 = localPhoto, size = 72.dp, fontSize = 28.sp)
            Spacer(modifier = Modifier.width(14.dp))
            Column {
                Text("Foto profil", fontWeight = FontWeight.SemiBold, color = AuroraColors.Ink)
                Text("Lihat preview sebelum/sesudah diganti.", fontSize = 12.sp, color = AuroraColors.Muted)
            }
        }
        SettingsDivider()
        SettingsTextFieldRow("Nama", fullNameInput, { fullNameInput = it }, "Nama lengkap")
        SettingsDivider()
        SettingsTextFieldRow("Status", statusInput, { statusInput = it }, "Status")
        SettingsDivider()
        Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = {
                isSaving = true
                onUpdateFullName(fullNameInput)
                onUpdateStatus(statusInput)
                isSaving = false
                savedMessage = "✓ Profil disimpan."
            }, enabled = !isSaving, shape = RoundedCornerShape(10.dp)) { Text(if (isSaving) "Menyimpan..." else "Simpan") }
            Spacer(modifier = Modifier.width(10.dp))
            OutlinedButton(onClick = { photoPickerLauncher.launch("image/*") }, enabled = !isProcessingPhoto, shape = RoundedCornerShape(10.dp)) {
                Text(if (isProcessingPhoto) "Memproses..." else "Ganti Foto")
            }
        }
        if (savedMessage.isNotBlank()) InfoText(savedMessage)
        if (photoMessage.isNotBlank()) InfoText(photoMessage)
    }
}

@Composable
private fun AppearanceSettings(currentThemeMode: AppThemeMode, onThemeChange: (AppThemeMode) -> Unit) {
    SectionHeader("Tema")
    SettingsGroup {
        AppThemeMode.entries.forEachIndexed { index, mode ->
            val selected = currentThemeMode == mode
            Row(
                modifier = Modifier.fillMaxWidth().clickable { onThemeChange(mode) }.padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                RadioButton(selected = selected, onClick = { onThemeChange(mode) })
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(mode.title, fontWeight = FontWeight.SemiBold, color = AuroraColors.Ink)
                    Text(mode.description, fontSize = 12.sp, color = AuroraColors.Muted)
                    Spacer(modifier = Modifier.height(8.dp))
                    ThemePreview(mode)
                }
            }
            if (index != AppThemeMode.entries.lastIndex) SettingsDivider()
        }
    }
}

@Composable
private fun ThemePreview(mode: AppThemeMode) {
    val colors = when (mode) {
        AppThemeMode.MODS_SOLID -> listOf(Color(0xFFFFFFFF), Color(0xFF0B1957), Color(0xFFD32F2F), Color(0xFF1976D2))
        AppThemeMode.AURORA -> listOf(Color(0xFF070B1C), Color(0xFF7C5CFC), Color(0xFFFF6B81), Color(0xFF38D0F5))
        AppThemeMode.MIDNIGHT -> listOf(Color(0xFF0B132B), Color(0xFF1C2541), Color(0xFF5BC0BE), Color(0xFFEDF2F4))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        colors.forEach { c ->
            Box(
                modifier = Modifier
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(c)
                    .border(androidx.compose.foundation.BorderStroke(1.dp, AuroraColors.Line), CircleShape)
            )
        }
    }
}

@Composable
private fun ChatsSettings(onExportBackup: () -> String, onRestoreBackup: (String) -> Boolean, onClearAllChats: () -> Unit) {
    val context = LocalContext.current
    var backupMessage by remember { mutableStateOf("") }
    var isExporting by remember { mutableStateOf(false) }
    var isRestoring by remember { mutableStateOf(false) }
    var showClearDialog by remember { mutableStateOf(false) }

    val restoreLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
        onResult = { uri: Uri? ->
            if (uri == null) return@rememberLauncherForActivityResult
            isRestoring = true
            backupMessage = ""
            try {
                val json = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: ""
                val ok = onRestoreBackup(json)
                backupMessage = if (ok) "✓ Backup chat berhasil dipulihkan." else "Gagal memulihkan backup. Pastikan file valid."
            } catch (e: Exception) { backupMessage = "Error: ${e.message}" } finally { isRestoring = false }
        }
    )

    SectionHeader("Riwayat Chat")
    SettingsGroup {
        SettingsActionRow(Icons.Default.Backup, "Backup chat", "Simpan riwayat chat ke file") {
            isExporting = true; backupMessage = ""
            try {
                val json = onExportBackup()
                val fileName = "randooom_backup_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())}.json"
                val downloadsDir = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS)
                val file = java.io.File(downloadsDir, fileName)
                file.writeText(json)
                backupMessage = "✓ Backup disimpan: ${file.absolutePath}"
            } catch (e: Exception) { backupMessage = "Gagal backup: ${e.message}" } finally { isExporting = false }
        }
        SettingsDivider()
        SettingsActionRow(Icons.Default.Restore, "Pulihkan backup", if (isRestoring) "Memulihkan..." else "Pilih file backup JSON") { restoreLauncher.launch(arrayOf("application/json", "*/*")) }
        SettingsDivider()
        SettingsActionRow(Icons.Default.DeleteSweep, "Bersihkan semua chat", "Hapus riwayat privat, grup, dan global", tint = AuroraColors.Red) { showClearDialog = true }
        if (backupMessage.isNotBlank()) InfoText(backupMessage)
        if (isExporting) InfoText("Mengekspor backup...")
    }

    if (showClearDialog) {
        AlertDialog(
            onDismissRequest = { showClearDialog = false },
            title = { Text("Bersihkan semua chat", fontWeight = FontWeight.Bold) },
            text = { Text("Hapus seluruh riwayat pesan privat, grup, dan global?") },
            confirmButton = {
                Button(onClick = { onClearAllChats(); showClearDialog = false; backupMessage = "✓ Seluruh riwayat chat dibersihkan." }, colors = ButtonDefaults.buttonColors(containerColor = AuroraColors.Red)) { Text("Hapus") }
            },
            dismissButton = { TextButton(onClick = { showClearDialog = false }) { Text("Batal") } }
        )
    }
}

@Composable
private fun NotificationSettings(
    friends: List<PeerUser>,
    chatGroups: List<com.sixcy.randooom.peer.ChatGroup>
) {
    val context = LocalContext.current
    var selectedType by remember { mutableStateOf<String?>(null) }
    var selectedLabel by remember { mutableStateOf("") }

    val ringtonePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
        onResult = { result ->
            val type = selectedType ?: return@rememberLauncherForActivityResult
            if (result.resultCode == android.app.Activity.RESULT_OK) {
                val uri: Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    result.data?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    result.data?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
                }
                val uriStr = uri?.toString() ?: ""
                val title = if (uri == null) "Silent" else runCatching { RingtoneManager.getRingtone(context, uri)?.getTitle(context) ?: "Custom" }.getOrDefault("Custom")
                com.sixcy.randooom.notif.ChatNotifications.setSound(context, type, uriStr, title)
            }
        }
    )

    fun openPicker(type: String, label: String) {
        selectedType = type
        selectedLabel = label
        val existing = com.sixcy.randooom.notif.ChatNotifications.getSoundUri(context, type)
        val isCall = type == "calls" || type == "video_calls"
        val intent = Intent(RingtoneManager.ACTION_RINGTONE_PICKER).apply {
            putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, if (isCall) RingtoneManager.TYPE_RINGTONE else RingtoneManager.TYPE_NOTIFICATION)
            putExtra(RingtoneManager.EXTRA_RINGTONE_TITLE, "Nada dering: $label")
            putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, true)
            putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
            if (existing.isNotBlank()) putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, Uri.parse(existing))
        }
        ringtonePickerLauncher.launch(intent)
    }

    @Composable
    fun CategoryRow(type: String, title: String, subtitle: String) {
        var muted by remember(type) { mutableStateOf(com.sixcy.randooom.notif.ChatNotifications.isMuted(context, type)) }
        var vibrate by remember(type) { mutableStateOf(com.sixcy.randooom.notif.ChatNotifications.isVibrationEnabled(context, type)) }
        val toneName = com.sixcy.randooom.notif.ChatNotifications.getSoundName(context, type)
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
            Text(title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            Text(subtitle, fontSize = 12.sp, color = AuroraColors.Muted)
            Spacer(modifier = Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Silent", fontSize = 13.sp)
                    Text("Matikan suara/getar notifikasi", fontSize = 11.sp, color = AuroraColors.Muted)
                }
                Switch(checked = muted, onCheckedChange = {
                    muted = it
                    com.sixcy.randooom.notif.ChatNotifications.setMuted(context, type, it)
                })
            }
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Getar", fontSize = 13.sp)
                    Text("Getarkan perangkat", fontSize = 11.sp, color = AuroraColors.Muted)
                }
                Switch(checked = vibrate, onCheckedChange = {
                    vibrate = it
                    com.sixcy.randooom.notif.ChatNotifications.setVibrationEnabled(context, type, it)
                })
            }
            Spacer(modifier = Modifier.height(6.dp))
            OutlinedButton(onClick = { openPicker(type, title) }, modifier = Modifier.fillMaxWidth()) {
                Text("Ganti nada ($toneName)")
            }
        }
    }

    SectionHeader("Notifikasi")
    SettingsGroup {
        CategoryRow("private", "Chat pribadi", "Pesan chat pribadi")
        SettingsDivider()
        CategoryRow("group", "Chat grup", "Pesan grup buatan user")
        SettingsDivider()
        CategoryRow("global", "Chat global", "Pesan chat global")
        SettingsDivider()
        CategoryRow("cuy", "CUY!!", "Notifikasi ping CUY!!")
        SettingsDivider()
        CategoryRow("calls", "Telepon", "Nada dering panggilan suara masuk")
        SettingsDivider()
        CategoryRow("video_calls", "Video call", "Nada dering video call masuk")
    }
}
@android.annotation.SuppressLint("BatteryLife")
@Composable
private fun PrivacySettings(onRequestAppPermissions: () -> Unit = {}, onOpenBlocked: () -> Unit = {}) {
    val context = LocalContext.current
    val prefs = context.getSharedPreferences("randooom_prefs", android.content.Context.MODE_PRIVATE)
    var biometricLockEnabled by remember { mutableStateOf(prefs.getBoolean("biometric_lock_enabled", false)) }
    var msg by remember { mutableStateOf("") }

    SectionHeader("Privasi")
    SettingsGroup {
        SettingsActionRow(Icons.Default.Block, "Teman diblokir", "Lihat dan buka blokir teman", onClick = onOpenBlocked)
    }

    SectionHeader("Keamanan")
    SettingsGroup {
        SettingsSwitchRow("Kunci biometrik", "Kunci aplikasi saat dibuka", biometricLockEnabled) {
            biometricLockEnabled = it
            prefs.edit().putBoolean("biometric_lock_enabled", it).apply()
            msg = if (it) "✓ Kunci biometrik diaktifkan." else "Kunci biometrik dimatikan."
        }
        if (msg.isNotBlank()) InfoText(msg)
    }

    SectionHeader("Background")
    SettingsGroup {
        SettingsActionRow(Icons.Default.BatterySaver, "Optimasi baterai", "Buka pengaturan agar app tetap aktif di background") {
            try {
                val pm = context.getSystemService(android.content.Context.POWER_SERVICE) as android.os.PowerManager
                val pkg = context.packageName
                val intent = if (!pm.isIgnoringBatteryOptimizations(pkg)) {
                    Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$pkg"))
                } else {
                    Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                }
                context.startActivity(intent)
            } catch (_: Exception) {
                try { context.startActivity(Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) } catch (_: Exception) {}
            }
        }
    }

    SectionHeader("Izin")
    SettingsGroup {
        SettingsActionRow(Icons.Default.Shield, "Izin mic, kamera, dan telepon", "Minta izin yang dibutuhkan untuk panggilan/video call") {
            onRequestAppPermissions()
        }
        SettingsActionRow(Icons.Default.Info, "Buka pengaturan aplikasi", "Jika izin ditolak, aktifkan manual dari Pengaturan Android") {
            try {
                context.startActivity(
                    Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
                )
            } catch (_: Exception) {}
        }
    }
}

@Composable
private fun AppSettings(
    onCheckUpdate: (((Boolean, String, String, String) -> Unit) -> Unit)?,
    onRequestAppPermissions: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val version = "v${com.sixcy.randooom.BuildConfig.VERSION_NAME}"
    var updateMsg by remember { mutableStateOf("") }
    var downloadUrl by remember { mutableStateOf("") }
    var showUpdateDialog by remember { mutableStateOf(false) }
    var hasNewVersion by remember { mutableStateOf(false) }
    var isCheckingUpdate by remember { mutableStateOf(false) }
    var isDownloadingUpdate by remember { mutableStateOf(false) }
    var downloadProgress by remember { mutableIntStateOf(0) }
    var downloadedApk by remember { mutableStateOf<File?>(null) }
    var installError by remember { mutableStateOf<String?>(null) }

    fun startDownloadInstall(url: String) {
        if (isDownloadingUpdate) return
        val isApk = url.contains(".apk", ignoreCase = true)
        if (!isApk) {
            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            return
        }
        val existing = downloadedApk
        if (existing != null && existing.exists()) {
            installError = installDownloadedApk(context, existing)
            return
        }
        isDownloadingUpdate = true
        downloadProgress = 0
        installError = null
        scope.launch {
            try {
                val file = withContext(Dispatchers.IO) {
                    downloadApk(context, url) { p -> downloadProgress = p }
                }
                downloadedApk = file
                installError = installDownloadedApk(context, file)
            } catch (e: Exception) {
                installError = e.message ?: "Gagal mengunduh update."
            } finally {
                isDownloadingUpdate = false
            }
        }
    }

    SectionHeader("Info")
    SettingsGroup {
        SettingsActionRow(Icons.Default.Info, "Versi aplikasi", version) {
            if (onCheckUpdate != null && !isCheckingUpdate && !isDownloadingUpdate) {
                isCheckingUpdate = true
                installError = null
                onCheckUpdate { hasUp, _, msg, url ->
                    isCheckingUpdate = false
                    hasNewVersion = hasUp
                    updateMsg = msg
                    downloadUrl = url
                    showUpdateDialog = true
                    if (hasUp && url.contains(".apk", ignoreCase = true)) {
                        startDownloadInstall(url)
                    }
                }
            }
        }
        if (isCheckingUpdate) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text("Memeriksa update...", fontSize = 12.sp, color = AuroraColors.Muted)
            }
        }
        if (isDownloadingUpdate) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text("Mengunduh update... $downloadProgress%", fontSize = 12.sp, color = AuroraColors.Muted)
                Spacer(Modifier.height(6.dp))
                LinearProgressIndicator(progress = { downloadProgress / 100f }, modifier = Modifier.fillMaxWidth())
            }
        }
        if (installError != null) {
            Text(installError ?: "", fontSize = 12.sp, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        }
    }

    if (showUpdateDialog) {
        AlertDialog(
            onDismissRequest = { if (!isDownloadingUpdate) showUpdateDialog = false },
            containerColor = AuroraColors.Bg1,
            title = { Text("Pembaruan", fontWeight = FontWeight.Bold, color = AuroraColors.Ink) },
            text = {
                Column {
                    Text(updateMsg, color = AuroraColors.Muted)
                    if (isDownloadingUpdate) {
                        Spacer(Modifier.height(12.dp))
                        LinearProgressIndicator(progress = { downloadProgress / 100f }, modifier = Modifier.fillMaxWidth())
                        Spacer(Modifier.height(6.dp))
                        Text("Mengunduh... $downloadProgress%", fontSize = 12.sp, color = AuroraColors.Muted)
                    }
                    if (installError != null) {
                        Spacer(Modifier.height(8.dp))
                        Text(installError ?: "", fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = {
                if (hasNewVersion && downloadUrl.isNotBlank()) {
                    TextButton(
                        onClick = { startDownloadInstall(downloadUrl) },
                        enabled = !isDownloadingUpdate
                    ) {
                        Text(
                            when {
                                downloadedApk?.exists() == true -> "Install Update"
                                downloadUrl.contains(".apk", ignoreCase = true) -> "Download & Install"
                                else -> "Buka Halaman Update"
                            }
                        )
                    }
                } else {
                    TextButton(onClick = { showUpdateDialog = false }) { Text("OK") }
                }
            },
            dismissButton = {
                if (!isDownloadingUpdate) {
                    TextButton(onClick = { showUpdateDialog = false }) { Text("Tutup") }
                }
            }
        )
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title,
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, top = 18.dp, bottom = 8.dp)
    )
}

@Composable
private fun SettingsGroup(content: @Composable ColumnScope.() -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surface, tonalElevation = 0.dp, shadowElevation = 0.dp, modifier = Modifier.fillMaxWidth()) {
        Column(content = content)
    }
}

@Composable
private fun SettingsDivider() {
    HorizontalDivider(modifier = Modifier.padding(start = 56.dp), color = AuroraColors.Line)
}

@Composable
private fun SettingsActionRow(icon: ImageVector, title: String, subtitle: String, tint: Color = MaterialTheme.colorScheme.primary, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
        Spacer(modifier = Modifier.width(18.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp, color = AuroraColors.Ink)
            Text(subtitle, fontSize = 12.sp, color = AuroraColors.Muted)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = AuroraColors.Muted)
    }
}

@Composable
private fun SettingsSwitchRow(title: String, subtitle: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Spacer(modifier = Modifier.width(40.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp, color = AuroraColors.Ink)
            Text(subtitle, fontSize = 12.sp, color = AuroraColors.Muted)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun SettingsTextFieldRow(label: String, value: String, onValueChange: (String) -> Unit, placeholder: String) {
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
        Text(label, fontSize = 13.sp, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Medium)
        Spacer(modifier = Modifier.height(6.dp))
        OutlinedTextField(
            value = value, onValueChange = onValueChange, placeholder = { Text(placeholder) },
            modifier = Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(10.dp)
        )
    }
}

@Composable
private fun InfoText(text: String) {
    Text(text, fontSize = 12.sp, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
}
@Composable
private fun BlockedUsersScreen(
    blockedUsers: List<PeerUser>,
    onBack: () -> Unit,
    onUnblock: (String) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Kembali") }
            Text("Teman diblokir", fontWeight = FontWeight.Bold, fontSize = 18.sp)
        }
        Spacer(modifier = Modifier.height(8.dp))
        if (blockedUsers.isEmpty()) {
            Text("Tidak ada teman yang diblokir.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            blockedUsers.forEach { user ->
                SettingsGroup {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(user.fullName.ifBlank { user.id }, fontWeight = FontWeight.SemiBold)
                            Text("@${user.username.ifBlank { user.id }}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        TextButton(onClick = { onUnblock(user.id) }) { Text("Buka blokir") }
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
            }
        }
    }
}
