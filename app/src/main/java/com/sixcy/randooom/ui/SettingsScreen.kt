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
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.BatterySaver
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Lock
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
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
    feedBlockedPubkeys: List<String> = emptyList(),
    onUnblockFeedUser: (String) -> Unit = {},
    resolveFeedName: (String) -> String = { it.take(10) },
    onBack: () -> Unit,
    onUpdateFullName: (String) -> Unit,
    onUpdateStatus: (String) -> Unit,
    onUpdateProfilePhoto: (String) -> Unit,
    onExportBackup: () -> String,
    onRestoreBackup: (String) -> Boolean,
    onClearAllChats: () -> Unit = {},
    isDeletingEvents: Boolean = false,
    onRequestDeleteMyRelayEvents: (((String) -> Unit) -> Unit)? = null,
    onCreateEncryptedBackup: suspend (String) -> String = { "" },
    onGetBackupFileName: () -> String = { "cadangan-akun-randooom.json" },
    isCreatingBackup: Boolean = false,
    onRequestAppPermissions: () -> Unit = {},
    onUnblockUser: (String) -> Unit = {},
    onCheckUpdate: (((Boolean, String, String, String) -> Unit) -> Unit)? = null,
    firebaseName: String = "",
    firebaseEmail: String = "",
    firebaseProvider: String = "",
    firebaseUid: String = "",
    onResetPassword: () -> Unit = {},
    onLogout: () -> Unit = {},
    onChangeBackupPin: suspend (currentPin: CharArray, newPin: CharArray, confirmNewPin: CharArray) -> Unit = { _, _, _ -> },
    onClearAllDataAndReset: () -> Unit = {},
    onOnlineVisibilityChanged: (Boolean) -> Unit = {}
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
                SettingsPage.ACCOUNT -> AccountSettings(currentUser, blockedUsers, onUpdateFullName, onUpdateStatus, onUpdateProfilePhoto, onUnblockUser, firebaseName, firebaseEmail, firebaseProvider, firebaseUid, onResetPassword, onLogout, onChangeBackupPin, onClearAllDataAndReset)
                SettingsPage.APPEARANCE -> AppearanceSettings(currentThemeMode, onThemeChange)
                SettingsPage.CHATS -> ChatsSettings(onExportBackup, onRestoreBackup, onClearAllChats, isDeletingEvents, onRequestDeleteMyRelayEvents)
                SettingsPage.NOTIFICATIONS -> NotificationSettings(friends = friends, chatGroups = chatGroups)
                SettingsPage.PRIVACY -> PrivacySettings(onRequestAppPermissions, onOpenBlocked = { page = SettingsPage.BLOCKED_USERS }, onOnlineVisibilityChanged = onOnlineVisibilityChanged)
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
            val displayName = currentUser?.fullName?.takeIf { it.isNotBlank() }
                ?: currentUser?.username?.takeIf { it.isNotBlank() }
                ?: "Pengguna"
            val username = currentUser?.username?.trim()?.removePrefix("@").orEmpty()
            UserAvatar(
                name = displayName,
                photoBase64 = currentUser?.photoBase64,
                size = 64.dp,
                fontSize = 24.sp
            )
            Spacer(modifier = Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(displayName, fontWeight = FontWeight.Bold, fontSize = 18.sp, color = AuroraColors.HeaderInk)
                if (username.isNotBlank()) {
                    Text("@$username", fontSize = 12.sp, color = AuroraColors.HeaderInk.copy(alpha = 0.75f), maxLines = 1)
                }
                Text(currentUser?.statusMessage ?: "Available", fontSize = 13.sp, color = AuroraColors.HeaderInk.copy(alpha = 0.8f), maxLines = 1)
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
    onUnblockUser: (String) -> Unit,
    firebaseName: String = "",
    firebaseEmail: String = "",
    firebaseProvider: String = "",
    firebaseUid: String = "",
    onResetPassword: () -> Unit = {},
    onLogout: () -> Unit = {},
    onChangeBackupPin: suspend (currentPin: CharArray, newPin: CharArray, confirmNewPin: CharArray) -> Unit = { _, _, _ -> },
    onClearAllDataAndReset: () -> Unit = {},
    onOnlineVisibilityChanged: (Boolean) -> Unit = {}
) {
    val context = LocalContext.current
    var fullNameInput by remember { mutableStateOf(currentUser?.fullName ?: firebaseName) }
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
            photoMessage = "Foto profil diperbarui (" + sizeKb + " KB)."
        }
    )

    SectionHeader("Profil")
    SettingsGroup {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            UserAvatar(name = fullNameInput.ifBlank { currentUser?.fullName ?: "R" }, photoBase64 = localPhoto, size = 72.dp, fontSize = 28.sp)
            Spacer(modifier = Modifier.width(14.dp))
            Column {
                Text("Foto profil", fontWeight = FontWeight.SemiBold, color = AuroraColors.Ink)
                Text("Pilih foto untuk akun kamu.", fontSize = 12.sp, color = AuroraColors.Muted)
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
                savedMessage = "Profil disimpan."
            }, enabled = !isSaving, shape = RoundedCornerShape(10.dp)) { Text(if (isSaving) "Menyimpan..." else "Simpan") }
            Spacer(modifier = Modifier.width(10.dp))
            OutlinedButton(onClick = { photoPickerLauncher.launch("image/*") }, enabled = !isProcessingPhoto, shape = RoundedCornerShape(10.dp)) {
                Text(if (isProcessingPhoto) "Memproses..." else "Ganti Foto")
            }
        }
        if (savedMessage.isNotBlank()) InfoText(savedMessage)
        if (photoMessage.isNotBlank()) InfoText(photoMessage)
    }

    Spacer(modifier = Modifier.height(14.dp))
    SectionHeader("Akun Masuk")
    SettingsGroup {
        InfoRow("Nama", currentUser?.fullName?.takeIf { it.isNotBlank() } ?: firebaseName.ifBlank { "-" })
        SettingsDivider()
        InfoRow("Email", firebaseEmail.ifBlank { "-" })
        SettingsDivider()
        InfoRow("Metode masuk", firebaseProvider.ifBlank { "Email" })
    }

    Spacer(modifier = Modifier.height(14.dp))
    SectionHeader("Keamanan Akun")
    SettingsGroup {
        if (!firebaseProvider.contains("google", ignoreCase = true)) {
            SettingsActionRow(Icons.Default.Lock, "Ganti / Reset kata sandi", "Kirim link reset ke email kamu") { onResetPassword() }
            SettingsDivider()
        }
        SettingsActionRow(Icons.Default.DeleteForever, "Keluar akun", "Keluar dari akun di perangkat ini", tint = Color(0xFFE53935)) { onLogout() }
    }

    Spacer(modifier = Modifier.height(14.dp))
    PinBackupSection(firebaseUid = firebaseUid, onChangeBackupPin = onChangeBackupPin)

    Spacer(modifier = Modifier.height(14.dp))
    SectionHeader("Zona Berbahaya")
    SettingsGroup {
        var showResetDialog by remember { mutableStateOf(false) }
        SettingsActionRow(Icons.Default.DeleteForever, "Hapus & Bersihkan Semua Data Nostr", "Hapus akun, kunci, dan seluruh data dari perangkat ini", tint = Color(0xFFE53935)) {
            showResetDialog = true
        }
        if (showResetDialog) {
            AlertDialog(
                onDismissRequest = { showResetDialog = false },
                containerColor = Color(0xFF13183B),
                titleContentColor = Color.White,
                textContentColor = Color.White,
                title = { Text("Hapus & Bersihkan Semua Data Nostr", fontWeight = FontWeight.Bold) },
                text = { Text("Tindakan ini akan menghapus total kunci akun, riwayat chat, dan seluruh data dari perangkat ini. Tindakan ini tidak dapat dibatalkan.") },
                confirmButton = {
                    Button(onClick = {
                        showResetDialog = false
                        onClearAllDataAndReset()
                    }, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFE53935))) {
                        Text("Hapus Total")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showResetDialog = false }) { Text("Batal", color = Color.White) }
                }
            )
        }
    }
}

@Composable
private fun PinBackupSection(
    firebaseUid: String,
    onChangeBackupPin: suspend (currentPin: CharArray, newPin: CharArray, confirmNewPin: CharArray) -> Unit
) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var showDialog by remember { mutableStateOf(false) }

    SectionHeader("Cadangan Akun")
    SettingsGroup {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
            Text("Cadangan PIN Aktif", fontWeight = FontWeight.SemiBold, color = AuroraColors.Ink)
            Spacer(Modifier.height(6.dp))
            Text(
                "Cadangan akunmu dilindungi dengan PIN. Jika lupa PIN, cadangan tidak bisa dipulihkan.",
                fontSize = 13.sp,
                color = AuroraColors.Muted
            )
        }
        SettingsDivider()
        SettingsActionRow(Icons.Default.Lock, "Ganti PIN Cadangan", if (busy) "Sedang memproses..." else "Perbarui PIN cadangan akunmu") {
            if (!busy) { message = null; showDialog = true }
        }
        if (!message.isNullOrBlank()) InfoText(message!!)
    }

    if (showDialog) {
        var currentPin by remember { mutableStateOf("") }
        var newPin by remember { mutableStateOf("") }
        var confirmPin by remember { mutableStateOf("") }
        var localError by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { if (!busy) showDialog = false },
            containerColor = Color(0xFF13183B),
            titleContentColor = Color.White,
            textContentColor = Color.White,
            title = { Text("Ganti PIN Cadangan", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Masukkan PIN saat ini lalu buat PIN baru. Jika belum pernah membuat PIN cadangan, isi PIN baru saja.", fontSize = 13.sp, color = Color.White.copy(alpha = 0.8f))
                    OutlinedTextField(
                        value = currentPin,
                        onValueChange = { if (it.length <= 32) currentPin = it.filter { c -> c.isDigit() }; localError = null },
                        label = { Text("PIN saat ini (kosongkan jika belum ada)") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.NumberPassword),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = newPin,
                        onValueChange = { if (it.length <= 32) newPin = it.filter { c -> c.isDigit() }; localError = null },
                        label = { Text("PIN baru (minimal 6 angka)") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.NumberPassword),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = confirmPin,
                        onValueChange = { if (it.length <= 32) confirmPin = it.filter { c -> c.isDigit() }; localError = null },
                        label = { Text("Konfirmasi PIN baru") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.NumberPassword),
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (!localError.isNullOrBlank()) Text(localError!!, color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                }
            },
            confirmButton = {
                TextButton(enabled = !busy, onClick = {
                    val cur = currentPin.trim()
                    val np = newPin.trim()
                    val cp = confirmPin.trim()
                    when {
                        firebaseUid.isBlank() -> localError = "Sesi akun tidak valid. Silakan masuk lagi."
                        cur.isNotEmpty() && cur.length < 6 -> localError = "PIN saat ini minimal 6 angka."
                        np.length < 6 -> localError = "PIN baru minimal 6 angka."
                        np != cp -> localError = "PIN baru dan konfirmasi tidak sama."
                        else -> {
                            busy = true
                            localError = null
                            scope.launch {
                                val result = runCatching { onChangeBackupPin(cur.toCharArray(), np.toCharArray(), cp.toCharArray()) }
                                busy = false
                                result.onSuccess {
                                    message = "PIN cadangan berhasil diperbarui."
                                    showDialog = false
                                }.onFailure { e ->
                                    localError = e.message ?: "Gagal memperbarui PIN cadangan."
                                }
                            }
                        }
                    }
                }) { Text(if (busy) "Menyimpan..." else "Simpan", color = Color.White) }
            },
            dismissButton = {
                TextButton(enabled = !busy, onClick = { showDialog = false }) { Text("Batal", color = Color.White) }
            }
        )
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
private fun ChatsSettings(
    onExportBackup: () -> String,
    onRestoreBackup: (String) -> Boolean,
    onClearAllChats: () -> Unit,
    isDeletingEvents: Boolean = false,
    onRequestDeleteMyRelayEvents: (((String) -> Unit) -> Unit)? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var backupMessage by remember { mutableStateOf("") }
    var isExporting by remember { mutableStateOf(false) }
    var isRestoring by remember { mutableStateOf(false) }
    var showClearDialog by remember { mutableStateOf(false) }
    var showDeleteServerDialog by remember { mutableStateOf(false) }
    var pendingBackupJson by remember { mutableStateOf<String?>(null) }

    val saveBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json"),
        onResult = { uri: Uri? ->
            val json = pendingBackupJson
            pendingBackupJson = null
            if (uri == null || json.isNullOrBlank()) { isExporting = false; backupMessage = "Penyimpanan backup dibatalkan."; return@rememberLauncherForActivityResult }
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(json.toByteArray(Charsets.UTF_8)); it.flush() } ?: error("fail")
                    }.isSuccess
                }
                isExporting = false
                backupMessage = if (ok) "✓ Backup chat berhasil disimpan." else "Gagal menyimpan backup."
            }
        }
    )

    val restoreLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
        onResult = { uri: Uri? ->
            if (uri == null) return@rememberLauncherForActivityResult
            isRestoring = true
            backupMessage = ""
            scope.launch {
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
                            val out = java.io.ByteArrayOutputStream()
                            val buf = ByteArray(4096)
                            var total = 0
                            while (true) {
                                val n = input.read(buf); if (n <= 0) break; total += n
                                if (total > 5_000_000) error("File backup terlalu besar.")
                                out.write(buf, 0, n)
                            }
                            out.toByteArray()
                        } ?: ByteArray(0)
                        String(bytes, Charsets.UTF_8)
                    }
                }
                val ok = result.mapCatching { onRestoreBackup(it) }.getOrDefault(false)
                backupMessage = if (ok) "✓ Backup chat berhasil dipulihkan." else "Gagal memulihkan backup. Pastikan file valid."
                isRestoring = false
            }
        }
    )

    SectionHeader("Riwayat Chat")
    SettingsGroup {
        SettingsActionRow(Icons.Default.Backup, "Backup chat", "Simpan riwayat chat ke file") {
            isExporting = true; backupMessage = ""
            runCatching {
                val json = onExportBackup()
                pendingBackupJson = json
                val fileName = "randooom_backup_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())}.json"
                saveBackupLauncher.launch(fileName)
            }.onFailure { backupMessage = "Gagal menyimpan backup."; isExporting = false }
        }
        SettingsDivider()
        SettingsActionRow(Icons.Default.Restore, "Pulihkan backup", if (isRestoring) "Memulihkan..." else "Pilih file backup JSON") { restoreLauncher.launch(arrayOf("application/json", "text/plain", "application/octet-stream", "*/*")) }
        SettingsDivider()
        SettingsActionRow(Icons.Default.DeleteSweep, "Bersihkan semua chat", "Hapus riwayat privat, grup, dan global", tint = AuroraColors.Red) { showClearDialog = true }
        if (onRequestDeleteMyRelayEvents != null) {
            SettingsDivider()
            SettingsActionRow(
                Icons.Default.DeleteForever,
                "Minta hapus data saya di server",
                if (isDeletingEvents) "Sedang mengirim permintaan..." else "Kirim permintaan penghapusan untuk data milik Anda",
                tint = AuroraColors.Red
            ) { if (!isDeletingEvents) showDeleteServerDialog = true }
        }
        if (backupMessage.isNotBlank()) InfoText(backupMessage)
        if (isExporting) InfoText("Mengekspor backup...")
        if (isDeletingEvents) InfoText("Sedang mengirim permintaan penghapusan ke server...")
    }

    if (showClearDialog) {
        AlertDialog(
            onDismissRequest = { if (!isDeletingEvents) showClearDialog = false },
            title = { Text("Bersihkan semua chat", fontWeight = FontWeight.Bold) },
            text = { Text("Riwayat pesan privat, grup, dan global di perangkat ini akan dihapus. Aplikasi juga akan mengirim permintaan penghapusan ke server untuk pesan yang bisa dihapus. Salinan yang sudah diterima perangkat lain atau disimpan server arsip tertentu mungkin tidak langsung atau tidak sepenuhnya hilang.") },
            confirmButton = {
                Button(
                    onClick = {
                        onClearAllChats()
                        showClearDialog = false
                        backupMessage = "Permintaan penghapusan dikirim. Riwayat chat di perangkat ini dibersihkan."
                    },
                    enabled = !isDeletingEvents,
                    colors = ButtonDefaults.buttonColors(containerColor = AuroraColors.Red)
                ) { Text(if (isDeletingEvents) "Memproses..." else "Hapus") }
            },
            dismissButton = { TextButton(onClick = { showClearDialog = false }, enabled = !isDeletingEvents) { Text("Batal") } }
        )
    }

    if (showDeleteServerDialog) {
        AlertDialog(
            onDismissRequest = { if (!isDeletingEvents) showDeleteServerDialog = false },
            title = { Text("Minta hapus data saya di server", fontWeight = FontWeight.Bold) },
            text = { Text("Aplikasi akan mencari data milik akun Anda di server lalu mengirim permintaan penghapusan. Ini adalah permintaan, jadi salinan yang sudah diterima perangkat lain atau disimpan server arsip tertentu mungkin tidak langsung atau tidak sepenuhnya hilang. Lanjutkan?") },
            confirmButton = {
                Button(
                    onClick = {
                        showDeleteServerDialog = false
                        onRequestDeleteMyRelayEvents?.invoke { msg -> backupMessage = msg }
                    },
                    enabled = !isDeletingEvents,
                    colors = ButtonDefaults.buttonColors(containerColor = AuroraColors.Red)
                ) { Text(if (isDeletingEvents) "Memproses..." else "Kirim permintaan") }
            },
            dismissButton = { TextButton(onClick = { showDeleteServerDialog = false }, enabled = !isDeletingEvents) { Text("Batal") } }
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
            Row(modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text("Silent", fontSize = 13.sp)
                    Text("Matikan suara/getar notifikasi", fontSize = 11.sp, color = AuroraColors.Muted)
                }
                Switch(checked = muted, onCheckedChange = {
                    muted = it
                    com.sixcy.randooom.notif.ChatNotifications.setMuted(context, type, it)
                })
            }
            Row(modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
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

    var showServiceNotifDialog by remember { mutableStateOf(false) }
    var serviceNotifEnabled by remember { mutableStateOf(false) }
    var appNotificationsEnabled by remember { mutableStateOf(true) }

    fun refreshServiceNotifState() {
        com.sixcy.randooom.notif.ChatNotifications.ensureServiceNotificationChannel(context)
        appNotificationsEnabled = androidx.core.app.NotificationManagerCompat.from(context).areNotificationsEnabled()
        serviceNotifEnabled = com.sixcy.randooom.notif.ChatNotifications.isServiceNotificationEnabled(context)
    }

    LaunchedEffect(Unit) { refreshServiceNotifState() }

    val lifecycleOwner = androidx.compose.ui.platform.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                refreshServiceNotifState()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun openServiceNotificationSettings() {
        com.sixcy.randooom.notif.ChatNotifications.ensureServiceNotificationChannel(context)
        val pkg = context.packageName
        val channelIntent = Intent(android.provider.Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).apply {
            putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, pkg)
            putExtra(android.provider.Settings.EXTRA_CHANNEL_ID, com.sixcy.randooom.notif.ChatNotifications.CHANNEL_SERVICE)
        }
        val appNotifIntent = Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
            putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, pkg)
        }
        val detailsIntent = Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg"))
        val opened = runCatching {
            if (appNotificationsEnabled) context.startActivity(channelIntent) else context.startActivity(appNotifIntent)
            true
        }.getOrDefault(false)
        if (!opened) {
            val fallbackOpened = runCatching { context.startActivity(appNotifIntent); true }.getOrDefault(false)
            if (!fallbackOpened) runCatching { context.startActivity(detailsIntent) }
        }
    }

    if (showServiceNotifDialog) {
        val (dialogTitle, dialogText) = when {
            !appNotificationsEnabled -> "Izin notifikasi aplikasi mati" to
                "Izin notifikasi aplikasi sedang mati. Buka pengaturan notifikasi aplikasi untuk mengaktifkannya. Aplikasi dan pesan masuk tetap berjalan normal."
            serviceNotifEnabled -> "Sembunyikan penanda aktif" to
                "Di halaman berikutnya, matikan opsi notifikasi agar penanda tersembunyi. Aplikasi dan pesan masuk tetap berjalan normal."
            else -> "Tampilkan penanda aktif" to
                "Di halaman berikutnya, aktifkan kembali opsi notifikasi penanda aktif."
        }
        AlertDialog(
            onDismissRequest = { showServiceNotifDialog = false },
            title = { Text(dialogTitle, fontWeight = FontWeight.Bold) },
            text = { Column(modifier = Modifier.verticalScroll(rememberScrollState())) { Text(dialogText) } },
            confirmButton = {
                TextButton(onClick = {
                    showServiceNotifDialog = false
                    openServiceNotificationSettings()
                }) { Text("Buka Pengaturan") }
            },
            dismissButton = {
                TextButton(onClick = { showServiceNotifDialog = false }) { Text("Batal") }
            }
        )
    }

    SectionHeader("Notifikasi")
    SettingsGroup {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Spacer(modifier = Modifier.width(40.dp))
            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                Text("Tampilkan penanda aplikasi aktif", fontSize = 15.sp, color = AuroraColors.Ink, lineHeight = 20.sp)
                Text(
                    "Menyembunyikan notifikasi ini tidak mematikan aplikasi maupun notifikasi pesan masuk.",
                    fontSize = 12.sp,
                    color = AuroraColors.Muted,
                    lineHeight = 16.sp
                )
                if (!appNotificationsEnabled) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        "Izin notifikasi aplikasi sedang mati. Nyalakan dulu agar pengaturan ini bisa dipakai.",
                        fontSize = 11.sp,
                        color = AuroraColors.Muted,
                        lineHeight = 15.sp
                    )
                }
            }
            Switch(
                checked = serviceNotifEnabled,
                onCheckedChange = { showServiceNotifDialog = true }
            )
        }
        SettingsDivider()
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
private fun PrivacySettings(onRequestAppPermissions: () -> Unit = {}, onOpenBlocked: () -> Unit = {}, onOnlineVisibilityChanged: (Boolean) -> Unit = {}) {
    val context = LocalContext.current
    val prefs = context.getSharedPreferences("randooom_prefs", android.content.Context.MODE_PRIVATE)
    var biometricLockEnabled by remember { mutableStateOf(prefs.getBoolean("biometric_lock_enabled", false)) }
    var showOnlineStatus by remember { mutableStateOf(prefs.getBoolean("privacy_show_online", true)) }
    var showLastSeen by remember { mutableStateOf(prefs.getBoolean("privacy_show_last_seen", true)) }
    var sendReadReceipts by remember { mutableStateOf(prefs.getBoolean("privacy_read_receipts", true)) }
    var msg by remember { mutableStateOf("") }

    SectionHeader("Privasi")
    SettingsGroup {
        SettingsSwitchRow("Tampilkan status online", "Teman dapat melihat saat kamu online", showOnlineStatus) {
            showOnlineStatus = it
            prefs.edit().putBoolean("privacy_show_online", it).apply()
            onOnlineVisibilityChanged(it)
            msg = if (it) "Status online terlihat." else "Status online disembunyikan."
        }
        SettingsSwitchRow("Tampilkan terakhir dilihat", "Bagikan waktu terakhir aktif", showLastSeen) {
            showLastSeen = it
            prefs.edit().putBoolean("privacy_show_last_seen", it).apply()
        }
        SettingsSwitchRow("Tanda pesan dibaca", "Kirim status saat pesan sudah dibaca", sendReadReceipts) {
            sendReadReceipts = it
            prefs.edit().putBoolean("privacy_read_receipts", it).apply()
        }
        SettingsActionRow(Icons.Default.Block, "Teman diblokir", "Lihat dan buka blokir teman", onClick = onOpenBlocked)
        if (msg.isNotBlank()) InfoText(msg)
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

    SectionHeader("Tentang")
    SettingsGroup {
        Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
            Text(
                text = "Randooom adalah aplikasi chat peer-to-peer berbasis Nostr untuk ngobrol privat, grup, dan berbagi momen dengan teman.",
                fontSize = 13.sp,
                color = AuroraColors.Muted
            )
            Spacer(modifier = Modifier.height(14.dp))
            Text("Dev. Sixcy", fontSize = 14.sp, color = AuroraColors.Ink, fontWeight = FontWeight.Medium)
            Spacer(modifier = Modifier.height(12.dp))
            Text("Special Thanks :", fontSize = 12.sp, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
            Spacer(modifier = Modifier.height(4.dp))
            Text("- Allah SWT", fontSize = 13.sp, color = AuroraColors.Ink)
            Text("- Huq Sakamara (Cenly)", fontSize = 13.sp, color = AuroraColors.Ink)
            Text("- Tasya", fontSize = 13.sp, color = AuroraColors.Ink)
            Text("- Slamet", fontSize = 13.sp, color = AuroraColors.Ink)
            Text("- AlyBeyy", fontSize = 13.sp, color = AuroraColors.Ink)
            Text("- Dan Teman-Teman Yang Tidak Bisa Ku Sebut Semua", fontSize = 13.sp, color = AuroraColors.Ink)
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
private fun InfoRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = AuroraColors.Muted, fontSize = 14.sp, modifier = Modifier.width(120.dp))
        Text(value, color = AuroraColors.Ink, fontSize = 14.sp, fontWeight = FontWeight.Medium)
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
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
        Spacer(modifier = Modifier.width(18.dp))
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(title, fontSize = 15.sp, color = AuroraColors.Ink, lineHeight = 20.sp)
            Text(subtitle, fontSize = 12.sp, color = AuroraColors.Muted, lineHeight = 16.sp)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = AuroraColors.Muted)
    }
}

@Composable
private fun SettingsSwitchRow(title: String, subtitle: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Spacer(modifier = Modifier.width(40.dp))
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, fontSize = 15.sp, color = AuroraColors.Ink, lineHeight = 20.sp)
            Text(subtitle, fontSize = 12.sp, color = AuroraColors.Muted, lineHeight = 16.sp)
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
