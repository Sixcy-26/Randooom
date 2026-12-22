package com.sixcy.randooom.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.RocketLaunch
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sixcy.randooom.BuildConfig
import com.sixcy.randooom.R
import com.sixcy.randooom.nostr.NostrBackupFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class AuthPage { WELCOME, REGISTER, RESTORE, QUICK_SETUP }

@Composable
fun AuthScreen(
    onValidateUsername: (String) -> Boolean,
    onGetNostrKeys: () -> Pair<String, String> = { "" to "" },
    onCreateEncryptedBackup: suspend (password: String) -> String = { "" },
    onGetBackupFileName: () -> String = { "cadangan-akun-randooom.json" },
    onParseBackupPreview: (String) -> Pair<String, String>? = { null },
    onRestoreFromBackup: (payload: String, password: String, fullName: String, username: String, onResult: (Boolean, String?) -> Unit) -> Unit = { _, _, _, _, cb -> cb(false, "Tidak tersedia") },
    onRestoreFromPasswordManager: (onResult: (id: String?, payload: String?, err: String?) -> Unit) -> Unit = { cb -> cb(null, null, null) },
    onSaveToPasswordManager: (npub: String, nsec: String, onResult: (Boolean, String?) -> Unit) -> Unit = { _, _, cb -> cb(false, null) },
    onContinue: (fullName: String, username: String, onResult: (Boolean, String?) -> Unit) -> Unit,
    isCreatingBackup: Boolean = false,
    isRestoringBackup: Boolean = false,
    onDone: () -> Unit = {}
) {
    var page by rememberSaveable { mutableStateOf(AuthPage.WELCOME) }
    var fullNameInput by rememberSaveable { mutableStateOf("") }
    var backupPassword by remember { mutableStateOf("") }
    var backupPassword2 by remember { mutableStateOf("") }
    var showPass by remember { mutableStateOf(false) }
    var errorMessage by rememberSaveable { mutableStateOf("") }
    var isLoading by remember { mutableStateOf(false) }

    var restorePayload by remember { mutableStateOf("") }
    var restoreFileName by rememberSaveable { mutableStateOf<String?>(null) }
    var restoreManualInput by remember { mutableStateOf("") }
    var restorePreviewName by rememberSaveable { mutableStateOf<String?>(null) }
    var restorePreviewId by rememberSaveable { mutableStateOf<String?>(null) }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isLightBg = AuroraColors.Bg0.luminance() > 0.5f
    val busy = isLoading || isCreatingBackup || isRestoringBackup

    val openDocLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) { errorMessage = "Pemilihan file dibatalkan."; return@rememberLauncherForActivityResult }
        isLoading = true; errorMessage = ""
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val fileName = queryDisplayName(context, uri)
                    val text = readTextBounded(context, uri, NostrBackupFile.MAX_FILE_BYTES)
                    if (text.isBlank()) error("File kosong.")
                    val preview = onParseBackupPreview(text) ?: error("File yang dipilih bukan cadangan akun yang valid.")
                    Triple(fileName, text, preview)
                }
            }
            isLoading = false
            result.onSuccess { (name, text, preview) ->
                restorePayload = text; restoreManualInput = ""; restoreFileName = name
                restorePreviewName = preview.first.ifBlank { "Akun Randooom" }; restorePreviewId = preview.second; errorMessage = ""
            }.onFailure { e -> errorMessage = e.message ?: "File belum bisa dibuka. Pastikan file cadangan benar." }
        }
    }

    fun generateUniqueUsername(name: String): String {
        val cleanName = name.lowercase().filter { it in 'a'..'z' || it in '0'..'9' }.take(12)
        val base = if (cleanName.length >= 3) cleanName else "user"
        for (i in 0..10) {
            val candidate = "${base}_${(100..999).random()}"
            if (onValidateUsername(candidate)) return candidate
        }
        return "${base}_${System.currentTimeMillis().toString().takeLast(4)}"
    }

    fun applyManualPayload(raw: String) {
        val clean = raw.trim(); restoreManualInput = clean
        if (clean.isEmpty()) { restorePayload = ""; restorePreviewName = null; restorePreviewId = null; restoreFileName = null; errorMessage = ""; return }
        if (clean.startsWith("npub1", ignoreCase = true)) { restorePayload = ""; restorePreviewName = null; restorePreviewId = null; errorMessage = "Kode ini ID publik. Gunakan File Cadangan atau Kode Cadangan Akun."; return }
        val preview = onParseBackupPreview(clean)
        if (preview != null) { restorePayload = clean; restoreFileName = null; restorePreviewName = preview.first.ifBlank { "Akun Randooom" }; restorePreviewId = preview.second; errorMessage = "" }
        else { restorePayload = ""; restorePreviewName = null; restorePreviewId = null; errorMessage = "Format kode cadangan tidak dikenali." }
    }

    AuroraBackground {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(modifier = Modifier.height(10.dp))

            // Header Logo & Title
            Box(
                modifier = Modifier
                    .size(80.dp)
                    .shadow(16.dp, CircleShape, spotColor = AuroraColors.Violet, ambientColor = AuroraColors.Cyan)
                    .clip(CircleShape)
                    .background(AuroraGradients.Main)
                    .padding(3.dp),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(CircleShape)
                        .background(Brush.verticalGradient(listOf(Color(0xFF0B1957), Color(0xFF070B1C)))),
                    contentAlignment = Alignment.Center
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.app_logo),
                        contentDescription = "Randooom Logo",
                        modifier = Modifier.size(44.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            Image(
                painter = painterResource(id = R.drawable.app_header),
                contentDescription = "Randooom",
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .height(36.dp)
                    .fillMaxWidth(0.75f)
            )

            Spacer(modifier = Modifier.height(20.dp))

            AuroraCard(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(24.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    AnimatedContent(targetState = page, label = "auth-page") { p ->
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            when (p) {
                                AuthPage.WELCOME -> {
                                    Text(
                                        text = "Selamat Datang di Randooom!",
                                        fontSize = 20.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = AuroraColors.Ink,
                                        textAlign = TextAlign.Center
                                    )
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Text(
                                        text = "Chat bebas terenkripsi tanpa butuh nomor HP atau email.",
                                        fontSize = 13.sp,
                                        color = AuroraColors.Muted,
                                        textAlign = TextAlign.Center
                                    )

                                    Spacer(modifier = Modifier.height(20.dp))

                                    // Option 1: Quick Start (1-Tap Entry for beginners)
                                    Surface(
                                        shape = RoundedCornerShape(16.dp),
                                        color = Color(0xFF1E295A),
                                        border = BorderStroke(1.dp, AuroraColors.Cyan),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable(enabled = !busy) {
                                                isLoading = true
                                                val guestName = "Pengguna Baru"
                                                val autoUser = generateUniqueUsername("pengguna")
                                                onContinue(guestName, autoUser) { success, err ->
                                                    isLoading = false
                                                    if (success) onDone() else errorMessage = err ?: "Gagal masuk."
                                                }
                                            }
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(16.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.RocketLaunch,
                                                contentDescription = null,
                                                tint = AuroraColors.Cyan,
                                                modifier = Modifier.size(28.dp)
                                            )
                                            Spacer(modifier = Modifier.width(14.dp))
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = "⚡ Mulai Chat Langsung",
                                                    fontWeight = FontWeight.Bold,
                                                    fontSize = 15.sp,
                                                    color = Color.White
                                                )
                                                Text(
                                                    text = "1-Ketuk masuk tanpa daftar, nama bisa diubah kapan saja.",
                                                    fontSize = 11.sp,
                                                    color = Color.White.copy(alpha = 0.8f)
                                                )
                                            }
                                        }
                                    }

                                    Spacer(modifier = Modifier.height(12.dp))

                                    // Option 2: Register with Name
                                    OutlinedButton(
                                        onClick = {
                                            fullNameInput = ""
                                            backupPassword = ""
                                            backupPassword2 = ""
                                            errorMessage = ""
                                            page = AuthPage.REGISTER
                                        },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 50.dp),
                                        shape = RoundedCornerShape(14.dp)
                                    ) {
                                        Icon(Icons.Default.Person, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text("Buat Akun Dengan Nama")
                                    }

                                    Spacer(modifier = Modifier.height(10.dp))

                                    // Option 3: Restore existing account
                                    TextButton(
                                        onClick = {
                                            backupPassword = ""
                                            errorMessage = ""
                                            page = AuthPage.RESTORE
                                        }
                                    ) {
                                        Icon(Icons.Default.Restore, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Sudah Punya Akun? Masuk Kembali", fontSize = 13.sp)
                                    }

                                    if (errorMessage.isNotBlank()) ErrorText(errorMessage)
                                }

                                AuthPage.REGISTER -> {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        IconButton(
                                            onClick = { page = AuthPage.WELCOME },
                                            modifier = Modifier.size(32.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                                contentDescription = "Kembali",
                                                tint = AuroraColors.Ink
                                            )
                                        }
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = "Buat Akun Baru",
                                            fontSize = 18.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = AuroraColors.Ink
                                        )
                                    }

                                    Spacer(modifier = Modifier.height(12.dp))

                                    OutlinedTextField(
                                        value = fullNameInput,
                                        onValueChange = {
                                            fullNameInput = it.take(24)
                                            if (errorMessage.isNotEmpty()) errorMessage = ""
                                        },
                                        label = { Text("Nama Kamu") },
                                        placeholder = { Text("contoh: Budi Utomo") },
                                        leadingIcon = { Icon(Icons.Default.Person, null, tint = AuroraColors.Cyan) },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(14.dp),
                                        colors = fieldColors()
                                    )

                                    Spacer(modifier = Modifier.height(12.dp))

                                    OutlinedTextField(
                                        value = backupPassword,
                                        onValueChange = {
                                            backupPassword = it
                                            if (errorMessage.isNotEmpty()) errorMessage = ""
                                        },
                                        label = { Text("Password Akun") },
                                        placeholder = { Text("Minimal 8 karakter") },
                                        leadingIcon = { Icon(Icons.Default.Lock, null, tint = AuroraColors.Violet2) },
                                        trailingIcon = {
                                            IconButton(onClick = { showPass = !showPass }) {
                                                Icon(
                                                    imageVector = if (showPass) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                                    contentDescription = null
                                                )
                                            }
                                        },
                                        visualTransformation = if (showPass) VisualTransformation.None else PasswordVisualTransformation(),
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(14.dp),
                                        colors = fieldColors(AuroraColors.Violet)
                                    )

                                    Spacer(modifier = Modifier.height(8.dp))

                                    InfoBox(
                                        text = "💡 Password ini digunakan untuk mengunci akun kamu agar aman saat berpindah ke HP lain.",
                                        isLightBg = isLightBg
                                    )

                                    if (errorMessage.isNotBlank()) ErrorText(errorMessage)

                                    Spacer(modifier = Modifier.height(18.dp))

                                    PrimaryButton(
                                        text = if (busy) "Membuat Akun..." else "Buat Akun & Mulai Chat",
                                        enabled = !busy,
                                        showSpinner = busy
                                    ) {
                                        val name = fullNameInput.trim()
                                        when {
                                            name.isEmpty() -> errorMessage = "Masukkan nama tampilan kamu."
                                            backupPassword.length < 8 -> errorMessage = "Password akun minimal 8 karakter."
                                            else -> {
                                                isLoading = true
                                                errorMessage = ""
                                                val autoUser = generateUniqueUsername(name)
                                                onContinue(name, autoUser) { success, err ->
                                                    if (success) {
                                                        scope.launch {
                                                            runCatching {
                                                                onCreateEncryptedBackup(backupPassword)
                                                            }
                                                            isLoading = false
                                                            onDone()
                                                        }
                                                    } else {
                                                        isLoading = false
                                                        errorMessage = err ?: "Gagal membuat akun."
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                                AuthPage.RESTORE -> {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        IconButton(
                                            onClick = { page = AuthPage.WELCOME },
                                            modifier = Modifier.size(32.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                                contentDescription = "Kembali",
                                                tint = AuroraColors.Ink
                                            )
                                        }
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = "Masuk Akun Lama",
                                            fontSize = 18.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = AuroraColors.Ink
                                        )
                                    }

                                    Spacer(modifier = Modifier.height(12.dp))

                                    Text(
                                        text = "Buka file cadangan dari Google Drive atau tempel kode cadangan.",
                                        fontSize = 12.sp,
                                        color = AuroraColors.Muted,
                                        textAlign = TextAlign.Center
                                    )

                                    Spacer(modifier = Modifier.height(14.dp))

                                    PrimaryButton(
                                        text = "📁 Buka File Cadangan (Google Drive)",
                                        enabled = !busy
                                    ) {
                                        openDocLauncher.launch(arrayOf("*/*"))
                                    }

                                    Spacer(modifier = Modifier.height(10.dp))

                                    OutlinedTextField(
                                        value = restoreManualInput,
                                        onValueChange = { applyManualPayload(it) },
                                        label = { Text("atau Tempel Kode Cadangan") },
                                        singleLine = false,
                                        maxLines = 2,
                                        trailingIcon = {
                                            IconButton(onClick = {
                                                val clip = readClipboard(context)
                                                if (clip.isNotBlank()) applyManualPayload(clip)
                                            }) {
                                                Icon(Icons.Default.ContentPaste, contentDescription = "Tempel")
                                            }
                                        },
                                        textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace, fontSize = 12.sp),
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(14.dp),
                                        colors = fieldColors()
                                    )

                                    AnimatedVisibility(visible = restorePreviewId != null) {
                                        Column {
                                            Spacer(modifier = Modifier.height(10.dp))
                                            Surface(
                                                shape = RoundedCornerShape(14.dp),
                                                color = Color(0xFF1E295A),
                                                border = BorderStroke(1.dp, AuroraColors.Green),
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                Row(
                                                    modifier = Modifier.padding(12.dp),
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Column(modifier = Modifier.weight(1f)) {
                                                        Text("✓ Cadangan Akun Ditemukan", fontSize = 12.sp, color = AuroraColors.Green, fontWeight = FontWeight.Bold)
                                                        Text(restorePreviewName ?: "Akun Randooom", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Color.White)
                                                        Text("ID: ${restorePreviewId.orEmpty()}", fontSize = 11.sp, color = Color.White.copy(alpha = 0.7f))
                                                    }
                                                }
                                            }
                                        }
                                    }

                                    Spacer(modifier = Modifier.height(12.dp))

                                    OutlinedTextField(
                                        value = backupPassword,
                                        onValueChange = {
                                            backupPassword = it
                                            if (errorMessage.isNotEmpty()) errorMessage = ""
                                        },
                                        label = { Text("Password Akun Kamu") },
                                        leadingIcon = { Icon(Icons.Default.Lock, null, tint = AuroraColors.Violet2) },
                                        trailingIcon = {
                                            IconButton(onClick = { showPass = !showPass }) {
                                                Icon(
                                                    imageVector = if (showPass) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                                    contentDescription = null
                                                )
                                            }
                                        },
                                        visualTransformation = if (showPass) VisualTransformation.None else PasswordVisualTransformation(),
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(14.dp),
                                        colors = fieldColors(AuroraColors.Violet)
                                    )

                                    if (errorMessage.isNotBlank()) ErrorText(errorMessage)

                                    Spacer(modifier = Modifier.height(16.dp))

                                    PrimaryButton(
                                        text = if (busy) "Memproses..." else "Masuk Sekarang",
                                        enabled = !busy,
                                        showSpinner = busy
                                    ) {
                                        when {
                                            restorePayload.isBlank() -> errorMessage = "Buka file cadangan atau tempel kode dulu."
                                            backupPassword.isEmpty() -> errorMessage = "Masukkan password akun kamu."
                                            else -> {
                                                isLoading = true
                                                errorMessage = ""
                                                onRestoreFromBackup(restorePayload, backupPassword, "", "") { success, err ->
                                                    isLoading = false
                                                    if (success) {
                                                        backupPassword = ""
                                                        restorePayload = ""
                                                        restoreManualInput = ""
                                                        onDone()
                                                    } else {
                                                        errorMessage = err ?: "Password salah. Silakan periksa kembali."
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                                else -> {}
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(20.dp))
            Text("Versi ${BuildConfig.VERSION_NAME} • Randooom", fontSize = 11.sp, color = AuroraColors.Faint)
            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@Composable
private fun PrimaryButton(text: String, enabled: Boolean = true, showSpinner: Boolean = false, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 50.dp),
        shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = AuroraColors.Violet,
            contentColor = Color.White,
            disabledContainerColor = AuroraColors.Violet.copy(alpha = 0.4f),
            disabledContentColor = Color.White.copy(alpha = 0.85f)
        )
    ) {
        if (showSpinner) {
            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White)
            Spacer(Modifier.width(8.dp))
        }
        Text(text, fontWeight = FontWeight.Bold, fontSize = 15.sp)
    }
}

@Composable
private fun fieldColors(color: Color = AuroraColors.Cyan) = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = color,
    unfocusedBorderColor = AuroraColors.Line,
    focusedLabelColor = color
)

@Composable
private fun ErrorText(msg: String) {
    Spacer(Modifier.height(8.dp))
    Text(msg, color = MaterialTheme.colorScheme.error, fontSize = 12.sp, textAlign = TextAlign.Center)
}

@Composable
private fun InfoBox(text: String, isLightBg: Boolean) {
    val bg = if (isLightBg) Color(0xFFE8F1FF) else Color(0x223B82F6)
    Surface(shape = RoundedCornerShape(12.dp), color = bg, modifier = Modifier.fillMaxWidth()) {
        Text(text, modifier = Modifier.padding(12.dp), fontSize = 12.sp, color = AuroraColors.Ink)
    }
}

private fun readClipboard(context: Context): String {
    return try {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = clipboard.primaryClip
        if (clip != null && clip.itemCount > 0) clip.getItemAt(0).text?.toString().orEmpty() else ""
    } catch (_: Exception) { "" }
}

private fun queryDisplayName(context: Context, uri: Uri): String? {
    return runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull()
}

private fun readTextBounded(context: Context, uri: Uri, maxBytes: Int): String {
    val stream = context.contentResolver.openInputStream(uri) ?: return ""
    return stream.use {
        val bytes = it.readBytes()
        if (bytes.size > maxBytes) error("Ukuran file terlalu besar.")
        String(bytes, Charsets.UTF_8)
    }
}
