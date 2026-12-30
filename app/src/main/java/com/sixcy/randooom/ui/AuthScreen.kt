package com.sixcy.randooom.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sixcy.randooom.R

@Composable
fun AuthScreen(
    isLoading: Boolean,
    errorMessage: String,
    infoMessage: String = "",
    onClearError: () -> Unit,
    onLoginEmail: (email: String, password: String) -> Unit,
    onGoogleSignIn: () -> Unit,
    onForgotPassword: (email: String) -> Unit,
    onOpenRegister: () -> Unit,
) {
    var email by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    var showPassword by rememberSaveable { mutableStateOf(false) }
    var localError by rememberSaveable { mutableStateOf("") }

    val shownError = errorMessage.ifBlank { localError }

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
            Image(
                painter = painterResource(id = R.drawable.app_logo),
                contentDescription = "Logo Randooom 2.0",
                modifier = Modifier.size(96.dp)
            )
            Spacer(Modifier.height(16.dp))
            Text("Randooom 2.0", fontSize = 30.sp, fontWeight = FontWeight.Bold, color = AuroraColors.Ink)
            Spacer(Modifier.height(6.dp))
            Text(
                "Masuk untuk lanjut ngobrol dengan aman.",
                fontSize = 14.sp,
                color = AuroraColors.Muted,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(28.dp))

            AuroraCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    OutlinedTextField(
                        value = email,
                        onValueChange = { email = it; localError = ""; onClearError() },
                        label = { Text("Email") },
                        singleLine = true,
                        leadingIcon = { Icon(Icons.Default.Email, contentDescription = null) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp)
                    )
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it; localError = ""; onClearError() },
                        label = { Text("Kata sandi") },
                        singleLine = true,
                        leadingIcon = { Icon(Icons.Default.Lock, contentDescription = null) },
                        trailingIcon = {
                            IconButton(onClick = { showPassword = !showPassword }) {
                                Icon(
                                    imageVector = if (showPassword) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = if (showPassword) "Sembunyikan kata sandi" else "Lihat kata sandi"
                                )
                            }
                        },
                        visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = {
                            val e = email.trim(); val p = password
                            when {
                                e.isBlank() -> localError = "Masukkan email kamu."
                                p.isBlank() -> localError = "Masukkan kata sandi kamu."
                                else -> onLoginEmail(e, p)
                            }
                        }),
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp)
                    )

                    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                        TextButton(onClick = {
                            val e = email.trim()
                            if (e.isBlank()) localError = "Isi email dulu untuk reset kata sandi." else onForgotPassword(e)
                        }, enabled = !isLoading) {
                            Text("Lupa kata sandi?")
                        }
                    }

                    if (shownError.isNotBlank()) {
                        Text(shownError, color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
                    }
                    if (infoMessage.isNotBlank()) {
                        Text(infoMessage, color = AuroraColors.Green, fontSize = 13.sp)
                    }

                    Button(
                        onClick = {
                            val e = email.trim(); val p = password
                            when {
                                e.isBlank() -> localError = "Masukkan email kamu."
                                !android.util.Patterns.EMAIL_ADDRESS.matcher(e).matches() -> localError = "Format email tidak valid."
                                p.isBlank() -> localError = "Masukkan kata sandi kamu."
                                else -> { localError = ""; onLoginEmail(e, p) }
                            }
                        },
                        enabled = !isLoading,
                        modifier = Modifier.fillMaxWidth().height(52.dp),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        if (isLoading) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                            Spacer(Modifier.width(10.dp))
                            Text("Memproses...")
                        } else {
                            Text("Masuk", fontWeight = FontWeight.SemiBold)
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        HorizontalDivider(modifier = Modifier.weight(1f))
                        Text("  atau  ", color = AuroraColors.Muted, fontSize = 12.sp)
                        HorizontalDivider(modifier = Modifier.weight(1f))
                    }

                    OutlinedButton(
                        onClick = { localError = ""; onGoogleSignIn() },
                        enabled = !isLoading,
                        modifier = Modifier.fillMaxWidth().height(52.dp),
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, AuroraColors.Line)
                    ) {
                        Text("Lanjutkan dengan Google", fontWeight = FontWeight.Medium, color = AuroraColors.Ink)
                    }
                }
            }

            Spacer(Modifier.height(18.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Belum punya akun? ", color = AuroraColors.Muted, fontSize = 14.sp)
                TextButton(onClick = { localError = ""; onClearError(); onOpenRegister() }, enabled = !isLoading) {
                    Text("Daftar", fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}
