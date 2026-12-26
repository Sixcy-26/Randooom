package com.sixcy.randooom.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sixcy.randooom.auth.IdentityGateState

@Composable
fun IdentityGateHost(
    state: IdentityGateState,
    onSubmitNewPin: (pin: CharArray, confirm: CharArray) -> Unit,
    onSubmitUnlockPin: (pin: CharArray) -> Unit,
    onRetry: () -> Unit,
    onLogout: () -> Unit,
) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 460.dp)
                .verticalScroll(rememberScrollState())
                .imePadding()
                .navigationBarsPadding()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("Randooom 2.0", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = AuroraColors.Ink)
            Spacer(Modifier.height(18.dp))
            when (state) {
                IdentityGateState.Idle, IdentityGateState.Checking -> {
                    AuroraCard(modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator(color = AuroraColors.Violet)
                            Spacer(Modifier.height(16.dp))
                            Text("Menyiapkan akunmu...", color = AuroraColors.Ink, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(6.dp))
                            Text("Mohon tunggu sebentar.", color = AuroraColors.Muted, fontSize = 13.sp, textAlign = TextAlign.Center)
                        }
                    }
                }
                IdentityGateState.NeedsNewPin -> NewPinCard(onSubmit = onSubmitNewPin, onLogout = onLogout)
                is IdentityGateState.NeedsUnlockPin -> UnlockPinCard(state = state, onSubmit = onSubmitUnlockPin, onLogout = onLogout)
                is IdentityGateState.RetryableError -> ErrorCard(message = state.message, onRetry = onRetry, onLogout = onLogout)
                is IdentityGateState.Ready -> {
                    AuroraCard(modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator(color = AuroraColors.Violet)
                            Spacer(Modifier.height(16.dp))
                            Text("Membuka akun...", color = AuroraColors.Ink, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NewPinCard(onSubmit: (CharArray, CharArray) -> Unit, onLogout: () -> Unit) {
    var pin by rememberSaveable { mutableStateOf("") }
    var confirm by rememberSaveable { mutableStateOf("") }
    var localError by rememberSaveable { mutableStateOf("") }
    var submitting by remember { mutableStateOf(false) }

    AuroraCard(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("Buat PIN Cadangan", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = AuroraColors.Ink)
            Text(
                "PIN ini dipakai untuk melindungi cadangan akunmu. Jika PIN lupa, akses akun lama tidak bisa dipulihkan.",
                fontSize = 13.sp,
                color = AuroraColors.Muted
            )
            OutlinedTextField(
                value = pin,
                onValueChange = { if (it.length <= 32) { pin = it.filter { c -> c.isDigit() }; localError = "" } },
                label = { Text("PIN (minimal 6 angka)") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp)
            )
            OutlinedTextField(
                value = confirm,
                onValueChange = { if (it.length <= 32) { confirm = it.filter { c -> c.isDigit() }; localError = "" } },
                label = { Text("Konfirmasi PIN") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp)
            )
            if (localError.isNotBlank()) {
                Text(localError, color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
            }
            Button(
                onClick = {
                    val p = pin.trim()
                    val c = confirm.trim()
                    when {
                        p.length < 6 -> localError = "PIN minimal 6 angka."
                        p != c -> localError = "PIN dan konfirmasi tidak sama."
                        else -> {
                            submitting = true
                            localError = ""
                            val pArr = p.toCharArray()
                            val cArr = c.toCharArray()
                            pin = ""
                            confirm = ""
                            onSubmit(pArr, cArr)
                            submitting = false
                        }
                    }
                },
                enabled = !submitting,
                modifier = Modifier.fillMaxWidth().height(50.dp),
                shape = RoundedCornerShape(14.dp)
            ) {
                if (submitting) CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                else Text("Simpan PIN & Lanjutkan", fontWeight = FontWeight.SemiBold)
            }
            TextButton(onClick = onLogout, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                Text("Keluar", color = AuroraColors.Muted)
            }
        }
    }
}

@Composable
private fun UnlockPinCard(state: IdentityGateState.NeedsUnlockPin, onSubmit: (CharArray) -> Unit, onLogout: () -> Unit) {
    var pin by rememberSaveable(state.uid) { mutableStateOf("") }
    var localError by rememberSaveable(state.uid, state.errorMessage, state.failedAttempts) { mutableStateOf(state.errorMessage.orEmpty()) }
    var submitting by remember { mutableStateOf(false) }
    val now = remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(state.lockedUntilMs) {
        while (state.lockedUntilMs > System.currentTimeMillis()) {
            now.longValue = System.currentTimeMillis()
            kotlinx.coroutines.delay(1000)
        }
        now.longValue = System.currentTimeMillis()
    }
    val remainingSec = ((state.lockedUntilMs - now.longValue).coerceAtLeast(0L) / 1000L).toInt()
    val locked = remainingSec > 0

    AuroraCard(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("Masukkan PIN Cadangan", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = AuroraColors.Ink)
            Text(
                "Masukkan PIN untuk membuka cadangan akunmu di perangkat ini.",
                fontSize = 13.sp,
                color = AuroraColors.Muted
            )
            OutlinedTextField(
                value = pin,
                onValueChange = { if (it.length <= 32) { pin = it.filter { c -> c.isDigit() }; localError = "" } },
                label = { Text("PIN") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                enabled = !locked
            )
            if (locked) {
                Text("Terlalu banyak percobaan. Coba lagi dalam ${remainingSec} detik.", color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
            } else if (localError.isNotBlank()) {
                Text(localError, color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
            }
            Button(
                onClick = {
                    val p = pin.trim()
                    if (p.length < 6) { localError = "PIN minimal 6 angka."; return@Button }
                    submitting = true
                    localError = ""
                    val arr = p.toCharArray()
                    pin = ""
                    onSubmit(arr)
                    submitting = false
                },
                enabled = !submitting && !locked,
                modifier = Modifier.fillMaxWidth().height(50.dp),
                shape = RoundedCornerShape(14.dp)
            ) {
                if (submitting) CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                else Text("Buka Akun", fontWeight = FontWeight.SemiBold)
            }
            TextButton(onClick = onLogout, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                Text("Keluar", color = AuroraColors.Muted)
            }
        }
    }
}

@Composable
private fun ErrorCard(message: String, onRetry: () -> Unit, onLogout: () -> Unit) {
    AuroraCard(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Gagal Memuat Akun", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = AuroraColors.Ink)
            Text(message, fontSize = 13.sp, color = AuroraColors.Muted, textAlign = TextAlign.Center)
            Button(onClick = onRetry, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(14.dp)) {
                Text("Coba Lagi", fontWeight = FontWeight.SemiBold)
            }
            OutlinedButton(onClick = onLogout, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(14.dp)) {
                Text("Keluar")
            }
        }
    }
}

