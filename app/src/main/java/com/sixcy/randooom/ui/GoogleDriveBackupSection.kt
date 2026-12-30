package com.sixcy.randooom.ui

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sixcy.randooom.backup.BackupEncryptionV2
import com.sixcy.randooom.backup.BackupRestoreManager
import com.sixcy.randooom.backup.BackupSnapshotBuilder
import com.sixcy.randooom.backup.DriveBackupStatus
import com.sixcy.randooom.backup.DriveBackupWorker
import com.sixcy.randooom.backup.GoogleDriveClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
@Deprecated("Google Drive backup dinonaktifkan.")
fun GoogleDriveBackupSection() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences(BackupSnapshotBuilder.PREFS_BACKUP, android.content.Context.MODE_PRIVATE) }

    fun activePubkey(): String = BackupSnapshotBuilder.activePubkey(context)

    var autoBackupEnabled by remember { mutableStateOf(prefs.getBoolean(BackupSnapshotBuilder.KEY_AUTO_ENABLED, false)) }
    var wifiOnly by remember { mutableStateOf(prefs.getBoolean(BackupSnapshotBuilder.KEY_WIFI_ONLY, true)) }
    var includeMedia by remember { mutableStateOf(prefs.getBoolean(BackupSnapshotBuilder.KEY_INCLUDE_MEDIA, false)) }
    var freqHours by remember { mutableLongStateOf(prefs.getLong(BackupSnapshotBuilder.KEY_FREQ_HOURS, BackupSnapshotBuilder.DEFAULT_FREQ_HOURS)) }
    var connected by remember { mutableStateOf(prefs.getBoolean(BackupSnapshotBuilder.KEY_CONNECTED, false)) }
    var accountEmail by remember { mutableStateOf(prefs.getString(BackupSnapshotBuilder.KEY_ACCOUNT_EMAIL, "") ?: "") }
    var backupStatus by remember { mutableStateOf(BackupSnapshotBuilder.readStatus(context)) }
    var lastTime by remember { mutableLongStateOf(prefs.getLong(BackupSnapshotBuilder.KEY_LAST_TIME, 0L)) }
    var lastSize by remember { mutableLongStateOf(prefs.getLong(BackupSnapshotBuilder.KEY_LAST_SIZE, 0L)) }
    var statusMessage by remember { mutableStateOf("") }

    var showPasswordDialog by remember { mutableStateOf(false) }
    var passwordInput by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }
    var passwordMode by remember { mutableStateOf("enable") } // enable | backupNow | restore
    var pendingRestoreAfterAuth by remember { mutableStateOf(false) }

    fun refreshState() {
        autoBackupEnabled = prefs.getBoolean(BackupSnapshotBuilder.KEY_AUTO_ENABLED, false)
        wifiOnly = prefs.getBoolean(BackupSnapshotBuilder.KEY_WIFI_ONLY, true)
        includeMedia = prefs.getBoolean(BackupSnapshotBuilder.KEY_INCLUDE_MEDIA, false)
        freqHours = prefs.getLong(BackupSnapshotBuilder.KEY_FREQ_HOURS, BackupSnapshotBuilder.DEFAULT_FREQ_HOURS)
        connected = prefs.getBoolean(BackupSnapshotBuilder.KEY_CONNECTED, false)
        accountEmail = prefs.getString(BackupSnapshotBuilder.KEY_ACCOUNT_EMAIL, "") ?: ""
        backupStatus = BackupSnapshotBuilder.readStatus(context)
        lastTime = prefs.getLong(BackupSnapshotBuilder.KEY_LAST_TIME, 0L)
        lastSize = prefs.getLong(BackupSnapshotBuilder.KEY_LAST_SIZE, 0L)
    }

    // If account switched, old passphrase was removed by logout flow; also reset local toggles if no passphrase.
    LaunchedEffect(activePubkey()) {
        val pk = activePubkey()
        val hasPass = pk.isNotBlank() && !BackupEncryptionV2.loadSecureLocal(context, pk, "autobackup_pass").isNullOrBlank()
        if (!hasPass && autoBackupEnabled) {
            autoBackupEnabled = false
            prefs.edit().putBoolean(BackupSnapshotBuilder.KEY_AUTO_ENABLED, false).apply()
        }
        refreshState()
    }

    val authLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val auth = GoogleDriveClient.fromIntent(context, result.data)
            if (auth.status == GoogleDriveClient.AuthStatus.AUTHORIZED) {
                connected = true
                accountEmail = auth.email.orEmpty()
                prefs.edit().putBoolean(BackupSnapshotBuilder.KEY_CONNECTED, true).putString(BackupSnapshotBuilder.KEY_ACCOUNT_EMAIL, accountEmail).apply()
                statusMessage = "Google Drive terhubung."
                val pk = activePubkey()
                if (autoBackupEnabled && pk.isNotBlank()) {
                    DriveBackupWorker.schedule(context, pk, freqHours, wifiOnly)
                }
                if (pendingRestoreAfterAuth) {
                    pendingRestoreAfterAuth = false
                    passwordMode = "restore"; passwordInput = ""; passwordVisible = false; showPasswordDialog = true
                }
            } else {
                statusMessage = "Izin Google Drive belum diberikan."
                BackupSnapshotBuilder.markStatus(context, DriveBackupStatus.NEEDS_REAUTH, "Otentikasi Google Drive diperlukan.")
                refreshState()
            }
        } else {
            statusMessage = "Koneksi Google Drive dibatalkan."
        }
    }

    fun launchAuthInteractive(afterRestore: Boolean = false) {
        scope.launch {
            val auth = GoogleDriveClient.authorizeInteractive(context)
            when {
                auth.status == GoogleDriveClient.AuthStatus.AUTHORIZED -> {
                    connected = true
                    accountEmail = auth.email.orEmpty()
                    prefs.edit().putBoolean(BackupSnapshotBuilder.KEY_CONNECTED, true).putString(BackupSnapshotBuilder.KEY_ACCOUNT_EMAIL, accountEmail).apply()
                    statusMessage = "Google Drive terhubung."
                    val pk = activePubkey()
                    if (autoBackupEnabled && pk.isNotBlank()) DriveBackupWorker.schedule(context, pk, freqHours, wifiOnly)
                    if (afterRestore) { passwordMode = "restore"; passwordInput = ""; passwordVisible = false; showPasswordDialog = true }
                }
                auth.pendingIntent != null -> {
                    pendingRestoreAfterAuth = afterRestore
                    runCatching {
                        authLauncher.launch(IntentSenderRequest.Builder(auth.pendingIntent.intentSender).build())
                    }.onFailure { statusMessage = "Gagal membuka izin Google Drive." }
                }
                else -> {
                    statusMessage = "Gagal menghubungkan Google Drive."
                    BackupSnapshotBuilder.markStatus(context, DriveBackupStatus.NEEDS_REAUTH)
                    refreshState()
                }
            }
        }
    }

    fun disconnectDrive() {
        scope.launch {
            val pk = activePubkey()
            if (pk.isNotBlank()) DriveBackupWorker.cancel(context, pk)
            val token = runCatching { GoogleDriveClient.authorizeSilent(context).accessToken }.getOrNull()
            GoogleDriveClient.clearAuthState(context, token)
            prefs.edit().putBoolean(BackupSnapshotBuilder.KEY_CONNECTED, false).remove(BackupSnapshotBuilder.KEY_ACCOUNT_EMAIL).apply()
            connected = false; accountEmail = ""
            statusMessage = "Google Drive diputuskan."
            refreshState()
        }
    }

    fun ensurePassphraseThen(action: String) {
        val pk = activePubkey()
        if (pk.isBlank()) { statusMessage = "Akun aktif tidak ditemukan."; return }
        val saved = BackupEncryptionV2.loadSecureLocal(context, pk, "autobackup_pass")
        if (saved.isNullOrBlank()) {
            passwordMode = action; passwordInput = ""; passwordVisible = false; showPasswordDialog = true
        } else {
            when (action) {
                "backupNow" -> {
                    statusMessage = "Backup sedang dijalankan..."
                    DriveBackupWorker.runNow(context, pk)
                }
                "enable" -> {
                    autoBackupEnabled = true
                    prefs.edit().putBoolean(BackupSnapshotBuilder.KEY_AUTO_ENABLED, true).apply()
                    DriveBackupWorker.schedule(context, pk, freqHours, wifiOnly)
                    statusMessage = "Auto-backup aktif."
                }
            }
        }
    }

    fun doRestore(pass: String) {
        val pk = activePubkey()
        if (pk.isBlank()) { statusMessage = "Akun aktif tidak ditemukan."; return }
        scope.launch {
            statusMessage = "Mencari backup di Google Drive..."
            val auth = GoogleDriveClient.authorizeSilent(context)
            val token = auth.accessToken
            if (auth.status != GoogleDriveClient.AuthStatus.AUTHORIZED || token.isNullOrBlank()) {
                statusMessage = "Perlu izin Google Drive untuk memulihkan."
                launchAuthInteractive(afterRestore = true)
                return@launch
            }
            val hash = BackupSnapshotBuilder.shortPubkeyHash(pk)
            val backups = runCatching { GoogleDriveClient.listBackups(token, hash) }.getOrDefault(emptyList())
            val latest = backups.firstOrNull()
            if (latest == null) { statusMessage = "Backup untuk akun ini tidak ditemukan di Google Drive."; return@launch }
            statusMessage = "Mengunduh backup..."
            val content = runCatching { GoogleDriveClient.downloadBackup(token, latest.id) }.getOrNull()
            if (content.isNullOrBlank()) { statusMessage = "Gagal mengunduh backup."; return@launch }
            val result = withContext(Dispatchers.Default) {
                BackupRestoreManager.restoreFromPayload(context, content, pass.toCharArray(), pk)
            }
            statusMessage = result.message
            if (result.success) refreshState()
        }
    }

    val freqLabel = if (freqHours >= 168) "Mingguan" else "Harian"
    val lastTimeText = if (lastTime > 0L) SimpleDateFormat("dd MMM yyyy, HH:mm", Locale.getDefault()).format(Date(lastTime)) else "Belum pernah"
    val lastSizeText = if (lastSize > 0L) String.format(Locale.getDefault(), "%.2f MB", lastSize / (1024.0 * 1024.0)) else "-"

    Surface(color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
        Column {
            Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Cloud, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(18.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text("Google Drive Auto-Backup", fontSize = 15.sp, color = AuroraColors.Ink)
                    Text(if (connected) "Terhubung" else "Belum terhubung", fontSize = 12.sp, color = AuroraColors.Muted)
                    Text("Status: ", fontSize = 12.sp, color = AuroraColors.Muted)
                }
                TextButton(onClick = { if (connected) disconnectDrive() else launchAuthInteractive() }) {
                    Text(if (connected) "Putuskan" else "Hubungkan")
                }
            }

            HorizontalDivider(modifier = Modifier.padding(start = 56.dp), color = AuroraColors.Line)

            Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Spacer(modifier = Modifier.width(40.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text("Auto-backup terenkripsi", fontSize = 15.sp, color = AuroraColors.Ink)
                    Text("Default nonaktif. Butuh password enkripsi.", fontSize = 12.sp, color = AuroraColors.Muted)
                }
                Switch(checked = autoBackupEnabled, onCheckedChange = { enabled ->
                    val pk = activePubkey()
                    if (pk.isBlank()) { statusMessage = "Akun aktif tidak ditemukan."; return@Switch }
                    if (enabled) {
                        val savedPass = BackupEncryptionV2.loadSecureLocal(context, pk, "autobackup_pass")
                        if (savedPass.isNullOrBlank()) {
                            passwordMode = "enable"; passwordInput = ""; passwordVisible = false; showPasswordDialog = true
                        } else {
                            autoBackupEnabled = true
                            prefs.edit().putBoolean(BackupSnapshotBuilder.KEY_AUTO_ENABLED, true).apply()
                            if (connected) DriveBackupWorker.schedule(context, pk, freqHours, wifiOnly) else launchAuthInteractive()
                        }
                    } else {
                        autoBackupEnabled = false
                        prefs.edit().putBoolean(BackupSnapshotBuilder.KEY_AUTO_ENABLED, false).apply()
                        DriveBackupWorker.cancel(context, pk)
                        statusMessage = "Auto-backup dinonaktifkan."
                    }
                })
            }

            Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Spacer(modifier = Modifier.width(40.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text("Hanya saat Wi-Fi", fontSize = 14.sp, color = AuroraColors.Ink)
                    Text("Default aktif untuk hemat kuota.", fontSize = 12.sp, color = AuroraColors.Muted)
                }
                Switch(checked = wifiOnly, onCheckedChange = {
                    wifiOnly = it
                    prefs.edit().putBoolean(BackupSnapshotBuilder.KEY_WIFI_ONLY, it).apply()
                    val pk = activePubkey(); if (autoBackupEnabled && connected && pk.isNotBlank()) DriveBackupWorker.schedule(context, pk, freqHours, wifiOnly)
                })
            }

            Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Spacer(modifier = Modifier.width(40.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text("Sertakan media lokal", fontSize = 14.sp, color = AuroraColors.Ink)
                    Text("Default nonaktif (ukuran backup bisa besar).", fontSize = 12.sp, color = AuroraColors.Muted)
                }
                Switch(checked = includeMedia, onCheckedChange = {
                    includeMedia = it
                    prefs.edit().putBoolean(BackupSnapshotBuilder.KEY_INCLUDE_MEDIA, it).apply()
                })
            }

            Row(modifier = Modifier.fillMaxWidth().clickable {
                val next = if (freqHours >= 168) 24L else 168L
                freqHours = next
                prefs.edit().putLong(BackupSnapshotBuilder.KEY_FREQ_HOURS, next).apply()
                val pk = activePubkey(); if (autoBackupEnabled && connected && pk.isNotBlank()) DriveBackupWorker.schedule(context, pk, freqHours, wifiOnly)
            }.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Spacer(modifier = Modifier.width(40.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text("Frekuensi", fontSize = 14.sp, color = AuroraColors.Ink)
                    Text(freqLabel, fontSize = 12.sp, color = AuroraColors.Muted)
                }
            }

            HorizontalDivider(modifier = Modifier.padding(start = 56.dp), color = AuroraColors.Line)

            Row(modifier = Modifier.fillMaxWidth().clickable {
                val pk = activePubkey()
                if (pk.isBlank()) { statusMessage = "Akun aktif tidak ditemukan."; return@clickable }
                if (!connected) { launchAuthInteractive(); return@clickable }
                ensurePassphraseThen("backupNow")
            }.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Backup, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
                Spacer(modifier = Modifier.width(18.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text("Backup Sekarang", fontSize = 15.sp, color = AuroraColors.Ink)
                    Text("Kirim backup terenkripsi v2 ke Google Drive", fontSize = 12.sp, color = AuroraColors.Muted)
                }
            }

            Row(modifier = Modifier.fillMaxWidth().clickable {
                val pk = activePubkey()
                if (pk.isBlank()) { statusMessage = "Akun aktif tidak ditemukan."; return@clickable }
                if (!connected) { launchAuthInteractive(afterRestore = true); return@clickable }
                passwordMode = "restore"; passwordInput = ""; passwordVisible = false; showPasswordDialog = true
            }.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.CloudOff, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
                Spacer(modifier = Modifier.width(18.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text("Pulihkan dari Google Drive", fontSize = 15.sp, color = AuroraColors.Ink)
                    Text("Butuh password backup. Mendukung v2, dan fallback baca v1/SAF lama.", fontSize = 12.sp, color = AuroraColors.Muted)
                }
            }

            HorizontalDivider(modifier = Modifier.padding(start = 56.dp), color = AuroraColors.Line)
            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                Text("Backup terakhir: ", fontSize = 12.sp, color = AuroraColors.Muted)
                Text("Ukuran terakhir: ", fontSize = 12.sp, color = AuroraColors.Muted)
                if (statusMessage.isNotBlank()) Text(statusMessage, fontSize = 12.sp, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 4.dp))
            }
        }
    }

    if (showPasswordDialog) {
        val isRestore = passwordMode == "restore"
        AlertDialog(
            onDismissRequest = { showPasswordDialog = false; passwordInput = "" },
            containerColor = Color(0xFF13183B),
            titleContentColor = Color.White,
            textContentColor = Color.White,
            shape = RoundedCornerShape(20.dp),
            title = { Text(if (isRestore) "Password Backup" else "Password Enkripsi Auto-Backup", fontWeight = FontWeight.Bold) },
            text = {
                Column {
                    Text(
                        if (isRestore) "Masukkan password backup untuk mendekripsi file. Jika password salah atau file rusak, pemulihan akan ditolak."
                        else "Masukkan password (min 8 karakter, huruf+angka). Jika password hilang, backup terenkripsi tidak bisa dipulihkan.",
                        fontSize = 13.sp, color = Color.White.copy(alpha = 0.8f)
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedTextField(
                        value = passwordInput,
                        onValueChange = { passwordInput = it },
                        label = { Text("Password") },
                        singleLine = true,
                        visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { passwordVisible = !passwordVisible }) {
                                Icon(if (passwordVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility, contentDescription = null)
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    val pk = activePubkey()
                    if (pk.isBlank()) { statusMessage = "Akun aktif tidak ditemukan."; showPasswordDialog = false; return@Button }
                    if (passwordInput.length < 8 || !passwordInput.any { it.isLetter() } || !passwordInput.any { it.isDigit() }) { statusMessage = "Password minimal 8 karakter dan harus kombinasi huruf+angka."; return@Button }
                    if (isRestore) {
                        val pass = passwordInput
                        showPasswordDialog = false
                        passwordInput = ""
                        doRestore(pass)
                    } else {
                        BackupEncryptionV2.saveSecureLocal(context, pk, "autobackup_pass", passwordInput)
                        autoBackupEnabled = true
                        prefs.edit().putBoolean(BackupSnapshotBuilder.KEY_AUTO_ENABLED, true).apply()
                        showPasswordDialog = false
                        passwordInput = ""
                        statusMessage = "Password disimpan aman di perangkat."
                        if (connected) {
                            DriveBackupWorker.schedule(context, pk, freqHours, wifiOnly)
                        } else {
                            launchAuthInteractive()
                        }
                    }
                }) { Text(if (isRestore) "Pulihkan" else "Simpan & Hubungkan") }
            },
            dismissButton = {
                TextButton(onClick = { showPasswordDialog = false; passwordInput = "" }) { Text("Batal", color = Color.White) }
            }
        )
    }
}

