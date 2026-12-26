package com.sixcy.randooom.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.sixcy.randooom.R
import com.sixcy.randooom.peer.AppUpdateChecker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

@Composable
fun UpdateGateScreen(
    onUpToDate: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var checking by remember { mutableStateOf(true) }
    var updateInfo by remember { mutableStateOf<AppUpdateChecker.UpdateInfo?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var downloading by remember { mutableStateOf(false) }
    var progress by remember { mutableIntStateOf(0) }
    var downloadedFile by remember { mutableStateOf<File?>(null) }
    var statusText by remember { mutableStateOf("Memeriksa pembaruan...") }

    fun runCheck() {
        checking = true
        error = null
        statusText = "Memeriksa pembaruan..."
        scope.launch {
            val current = AppUpdateChecker.getCurrentVersionName(context)
            val info = AppUpdateChecker.checkForGitHubUpdate(current)
            AppUpdateChecker.markChecked(context)
            updateInfo = info
            checking = false
            if (!info.hasUpdate) {
                onUpToDate()
            }
        }
    }

    LaunchedEffect(Unit) { runCheck() }

    fun installApk(file: File) {
        val canInstall = context.packageManager.canRequestPackageInstalls()
        if (!canInstall) {
            val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            statusText = "Izinkan instal dari sumber ini, lalu tekan Install lagi."
            return
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    fun downloadAndInstall(url: String) {
        if (downloading) return
        downloading = true
        progress = 0
        error = null
        statusText = "Mengunduh pembaruan..."
        scope.launch {
            try {
                val file = withContext(Dispatchers.IO) { downloadApk(context, url) { p -> progress = p } }
                downloadedFile = file
                statusText = "Unduhan selesai. Memasang update..."
                installApk(file)
            } catch (e: Exception) {
                error = e.message ?: "Gagal mengunduh update."
                statusText = "Gagal mengunduh update."
            } finally {
                downloading = false
            }
        }
    }

    Surface(modifier = Modifier.fillMaxSize(), color = AuroraColors.Bg0) {
        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Image(
                painter = painterResource(id = R.drawable.app_logo),
                contentDescription = "Logo Randooom 2.0",
                modifier = Modifier.size(120.dp)
            )
            Spacer(modifier = Modifier.height(16.dp))
            Text("Randooom 2.0", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = AuroraColors.Ink)
            Spacer(modifier = Modifier.height(8.dp))

            if (checking) {
                CircularProgressIndicator()
                Spacer(modifier = Modifier.height(12.dp))
                Text(statusText, color = AuroraColors.Muted, textAlign = TextAlign.Center)
            } else {
                val info = updateInfo
                if (info != null && info.hasUpdate) {
                    Text("Update tersedia", fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = AuroraColors.Ink)
                    Spacer(modifier = Modifier.height(8.dp))
                    Text("Versi terbaru: v${info.latestVersion}", color = AuroraColors.Ink)
                    Text("Versi saat ini: v${AppUpdateChecker.getCurrentVersionName(context)}", color = AuroraColors.Muted, fontSize = 13.sp)
                    Spacer(modifier = Modifier.height(12.dp))
                    if (info.releaseNotes.isNotBlank()) {
                        AuroraCard(modifier = Modifier.fillMaxWidth()) {
                            Text(info.releaseNotes, modifier = Modifier.padding(12.dp), color = AuroraColors.Ink, fontSize = 13.sp)
                        }
                        Spacer(modifier = Modifier.height(12.dp))
                    }
                    if (downloading) {
                        LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
                        Spacer(modifier = Modifier.height(8.dp))
                        Text("$statusText ($progress%)", color = AuroraColors.Muted, fontSize = 13.sp)
                    } else {
                        Text(statusText, color = AuroraColors.Muted, fontSize = 13.sp, textAlign = TextAlign.Center)
                    }
                    if (error != null) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(error ?: "", color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                    val isApkUrl = info.downloadUrl.contains(".apk", ignoreCase = true)
                    Button(
                        onClick = {
                            val file = downloadedFile
                            when {
                                file != null && file.exists() -> installApk(file)
                                isApkUrl -> downloadAndInstall(info.downloadUrl)
                                else -> {
                                    runCatching {
                                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(info.downloadUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                    }
                                }
                            }
                        },
                        enabled = !downloading && info.downloadUrl.isNotBlank(),
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(
                            when {
                                downloadedFile?.exists() == true -> "Install Update"
                                isApkUrl -> "Download & Install Update"
                                else -> "Buka Halaman Update"
                            }
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(onClick = { runCheck() }, enabled = !downloading, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) {
                        Text("Cek Ulang")
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text("Update wajib sebelum melanjutkan.", color = AuroraColors.Muted, fontSize = 12.sp, textAlign = TextAlign.Center)
                } else if (error != null) {
                    Text("Gagal cek update", fontWeight = FontWeight.SemiBold, color = AuroraColors.Ink)
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(error ?: "", color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
                    Spacer(modifier = Modifier.height(16.dp))
                    Button(onClick = { runCheck() }) { Text("Coba Lagi") }
                }
            }
        }
    }
}

internal fun downloadApk(context: Context, url: String, onProgress: (Int) -> Unit): File {
    val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
    val outFile = File(updatesDir, "randooom-update.apk")
    val conn = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15000
        readTimeout = 30000
        instanceFollowRedirects = true
    }
    try {
        conn.connect()
        val total = conn.contentLength
        conn.inputStream.use { input ->
            outFile.outputStream().use { output ->
                val buf = ByteArray(8192)
                var read: Int
                var downloaded = 0
                while (input.read(buf).also { read = it } != -1) {
                    output.write(buf, 0, read)
                    downloaded += read
                    if (total > 0) onProgress(((downloaded * 100L) / total).toInt().coerceIn(0, 100))
                }
                output.flush()
            }
        }
    } finally {
        conn.disconnect()
    }
    return outFile
}

internal fun installDownloadedApk(context: Context, file: File): String? {
    val canInstall = context.packageManager.canRequestPackageInstalls()
    if (!canInstall) {
        val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        return "Izinkan instal dari sumber ini, lalu tekan Install lagi."
    }
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    val intent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, "application/vnd.android.package-archive")
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    context.startActivity(intent)
    return null
}

