package com.sixcy.randooom.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.AlternateEmail
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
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
    onValidateUsername: (String) -> Boolean,
    onLogin: (email: String, password: String, onResult: (Boolean, String?) -> Unit) -> Unit,
    onResetPassword: (email: String, onResult: (Boolean, String) -> Unit) -> Unit,
    onGoogleSignIn: (onResult: (Boolean, String?) -> Unit) -> Unit,
    onRegisterSuccess: (
        fullName: String,
        username: String,
        email: String,
        password: String,
        onResult: (Boolean, String?) -> Unit
    ) -> Unit
) {
    var selectedTab by remember { mutableIntStateOf(0) } // 0 = Login, 1 = Register
    var googleLoading by remember { mutableStateOf(false) }
    var googleError by remember { mutableStateOf("") }

    AuroraBackground {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(modifier = Modifier.height(16.dp))

            // Brand Header with Glowing Halo
            Box(
                modifier = Modifier
                    .size(96.dp)
                    .shadow(
                        elevation = 20.dp,
                        shape = CircleShape,
                        spotColor = AuroraColors.Violet,
                        ambientColor = AuroraColors.Cyan
                    )
                    .clip(CircleShape)
                    .background(AuroraGradients.Main)
                    .padding(3.dp),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(CircleShape)
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(Color(0xFF1E173B), Color(0xFF0D122B))
                            )
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.app_logo),
                        contentDescription = "Randooom Logo",
                        modifier = Modifier.size(52.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            Image(
                painter = painterResource(id = R.drawable.app_header),
                contentDescription = "Randooom",
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .height(40.dp)
                    .fillMaxWidth(0.8f)
            )

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = "Temukan Teman Randooom Kamu",
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = AuroraColors.Cyan,
                textAlign = TextAlign.Center
            )

            Text(
                text = "Komunikasi P2P Bebas, Enkripsi & Tanpa Server Chat",
                fontSize = 11.sp,
                color = AuroraColors.Muted,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 2.dp)
            )

            Spacer(modifier = Modifier.height(24.dp))

            // Segmented Glass Tab Bar (Masuk / Daftar)
            Surface(
                shape = CircleShape,
                color = Color(0x3B0B102B),
                border = BorderStroke(
                    1.dp,
                    Brush.horizontalGradient(
                        colors = listOf(
                            AuroraColors.Violet.copy(alpha = 0.4f),
                            AuroraColors.Cyan.copy(alpha = 0.4f)
                        )
                    )
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(4.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(CircleShape)
                            .background(
                                if (selectedTab == 0) AuroraGradients.Main else Brush.horizontalGradient(
                                    listOf(Color.Transparent, Color.Transparent)
                                )
                            )
                            .clickable { selectedTab = 0 },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Masuk (Login)",
                            fontSize = 13.sp,
                            fontWeight = if (selectedTab == 0) FontWeight.Bold else FontWeight.Medium,
                            color = if (selectedTab == 0) Color.White else AuroraColors.Muted
                        )
                    }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(CircleShape)
                            .background(
                                if (selectedTab == 1) AuroraGradients.Main else Brush.horizontalGradient(
                                    listOf(Color.Transparent, Color.Transparent)
                                )
                            )
                            .clickable { selectedTab = 1 },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Daftar Baru",
                            fontSize = 13.sp,
                            fontWeight = if (selectedTab == 1) FontWeight.Bold else FontWeight.Medium,
                            color = if (selectedTab == 1) Color.White else AuroraColors.Muted
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            // Main Form Card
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
                    AnimatedVisibility(
                        visible = selectedTab == 0,
                        enter = fadeIn(),
                        exit = fadeOut()
                    ) {
                        LoginContent(
                            onLogin = onLogin,
                            onResetPassword = onResetPassword,
                            onSwitchToRegister = { selectedTab = 1 }
                        )
                    }

                    AnimatedVisibility(
                        visible = selectedTab == 1,
                        enter = fadeIn(),
                        exit = fadeOut()
                    ) {
                        RegisterScreenContent(
                            onValidateUsername = onValidateUsername,
                            onRegisterSuccess = onRegisterSuccess
                        )
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        HorizontalDivider(
                            modifier = Modifier.weight(1f),
                            color = AuroraColors.Line
                        )
                        Text(
                            text = "  atau  ",
                            fontSize = 12.sp,
                            color = AuroraColors.Muted
                        )
                        HorizontalDivider(
                            modifier = Modifier.weight(1f),
                            color = AuroraColors.Line
                        )
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    // Google Sign-In Button
                    Surface(
                        onClick = {
                            googleLoading = true
                            googleError = ""
                            onGoogleSignIn { success, err ->
                                googleLoading = false
                                if (!success && !err.isNullOrBlank()) {
                                    googleError = err
                                }
                            }
                        },
                        enabled = !googleLoading,
                        shape = RoundedCornerShape(50),
                        color = AuroraColors.Glass2,
                        border = BorderStroke(1.dp, AuroraColors.Line),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxSize(),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (googleLoading) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    color = AuroraColors.Cyan,
                                    strokeWidth = 2.dp
                                )
                            } else {
                                Text(
                                    text = "Lanjutkan dengan Google",
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = AuroraColors.Ink
                                )
                            }
                        }
                    }

                    if (googleError.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = googleError,
                            color = MaterialTheme.colorScheme.error,
                            fontSize = 12.sp,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(28.dp))

            // Footer Page Indicator Dots & Version
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(16.dp, 5.dp)
                        .clip(CircleShape)
                        .background(AuroraGradients.Main)
                )
                Box(
                    modifier = Modifier
                        .size(5.dp)
                        .clip(CircleShape)
                        .background(AuroraColors.Faint)
                )
                Box(
                    modifier = Modifier
                        .size(5.dp)
                        .clip(CircleShape)
                        .background(AuroraColors.Faint)
                )
                Box(
                    modifier = Modifier
                        .size(5.dp)
                        .clip(CircleShape)
                        .background(AuroraColors.Faint)
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = "Versi 2.1.0 â€¢ Randooom P2P",
                fontSize = 11.sp,
                color = AuroraColors.Faint
            )

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun LoginContent(
    onLogin: (email: String, password: String, onResult: (Boolean, String?) -> Unit) -> Unit,
    onResetPassword: (email: String, onResult: (Boolean, String) -> Unit) -> Unit,
    onSwitchToRegister: () -> Unit
) {
    var emailInput by remember { mutableStateOf("") }
    var passwordInput by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf("") }
    var infoMessage by remember { mutableStateOf("") }
    var isLoading by remember { mutableStateOf(false) }
    val keyboardController = LocalSoftwareKeyboardController.current

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = "Masuk ke Akun",
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
            color = AuroraColors.Ink
        )
        Text(
            text = "Gunakan Email & Password untuk masuk lintas perangkat.",
            fontSize = 12.sp,
            textAlign = TextAlign.Center,
            color = AuroraColors.Muted,
            modifier = Modifier.padding(top = 2.dp)
        )

        Spacer(modifier = Modifier.height(20.dp))

        OutlinedTextField(
            value = emailInput,
            onValueChange = {
                emailInput = it
                if (errorMessage.isNotEmpty()) errorMessage = ""
                if (infoMessage.isNotEmpty()) infoMessage = ""
            },
            label = { Text("Email") },
            placeholder = { Text("contoh@email.com") },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Default.Email,
                    contentDescription = null,
                    tint = AuroraColors.Cyan
                )
            },
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Email,
                imeAction = ImeAction.Next
            ),
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = AuroraColors.Cyan,
                unfocusedBorderColor = AuroraColors.Line,
                focusedLabelColor = AuroraColors.Cyan
            )
        )

        Spacer(modifier = Modifier.height(12.dp))

        OutlinedTextField(
            value = passwordInput,
            onValueChange = {
                passwordInput = it
                if (errorMessage.isNotEmpty()) errorMessage = ""
            },
            label = { Text("Password") },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Default.Lock,
                    contentDescription = null,
                    tint = AuroraColors.Violet2
                )
            },
            trailingIcon = {
                IconButton(onClick = { passwordVisible = !passwordVisible }) {
                    Icon(
                        imageVector = if (passwordVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                        contentDescription = if (passwordVisible) "Sembunyikan password" else "Tampilkan password",
                        tint = AuroraColors.Muted
                    )
                }
            },
            visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Password,
                imeAction = ImeAction.Done
            ),
            keyboardActions = KeyboardActions(
                onDone = { keyboardController?.hide() }
            ),
            singleLine = true,
            isError = errorMessage.isNotEmpty(),
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = AuroraColors.Violet,
                unfocusedBorderColor = AuroraColors.Line,
                focusedLabelColor = AuroraColors.Violet
            )
        )

        Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.CenterEnd
        ) {
            TextButton(
                onClick = {
                    val clean = emailInput.trim()
                    if (clean.isEmpty()) {
                        errorMessage = "Masukkan email untuk mereset password."
                        return@TextButton
                    }
                    isLoading = true
                    errorMessage = ""
                    infoMessage = ""
                    onResetPassword(clean) { success, msg ->
                        isLoading = false
                        if (success) {
                            infoMessage = msg
                        } else {
                            errorMessage = msg
                        }
                    }
                },
                enabled = !isLoading
            ) {
                Text(
                    text = "Lupa password?",
                    fontSize = 12.sp,
                    color = AuroraColors.Cyan
                )
            }
        }

        if (errorMessage.isNotEmpty()) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = errorMessage,
                color = MaterialTheme.colorScheme.error,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.fillMaxWidth()
            )
        }

        if (infoMessage.isNotEmpty()) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = infoMessage,
                color = AuroraColors.Green,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.fillMaxWidth()
            )
        }

        Spacer(modifier = Modifier.height(18.dp))

        // Futuristic Glowing Action Button (Mulai Flow Kamu ->)
        AuroraGradientPillButton(
            text = "Masuk ke Akun",
            isLoading = isLoading,
            onClick = {
                val cleanEmail = emailInput.trim()
                if (cleanEmail.isEmpty() || passwordInput.isEmpty()) {
                    errorMessage = "Email dan password wajib diisi."
                } else {
                    isLoading = true
                    errorMessage = ""
                    infoMessage = ""
                    onLogin(cleanEmail, passwordInput) { success, err ->
                        isLoading = false
                        if (!success) {
                            errorMessage = err ?: "Gagal masuk ke akun."
                        }
                    }
                }
            }
        )

        Spacer(modifier = Modifier.height(10.dp))

        TextButton(onClick = onSwitchToRegister) {
            Text(
                text = "Belum punya akun? Daftar di sini",
                fontSize = 12.sp,
                color = AuroraColors.Muted
            )
        }
    }
}

@Composable
private fun RegisterScreenContent(
    onValidateUsername: (String) -> Boolean,
    onRegisterSuccess: (
        fullName: String,
        username: String,
        email: String,
        password: String,
        onResult: (Boolean, String?) -> Unit
    ) -> Unit
) {
    var fullNameInput by remember { mutableStateOf("") }
    var usernameInput by remember { mutableStateOf("") }
    var emailInput by remember { mutableStateOf("") }
    var passwordInput by remember { mutableStateOf("") }
    var confirmPasswordInput by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf("") }
    var isLoading by remember { mutableStateOf(false) }
    val keyboardController = LocalSoftwareKeyboardController.current

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = "Pendaftaran Akun",
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
            color = AuroraColors.Ink
        )
        Text(
            text = "Buat akun Randooom baru dengan ID Username unik.",
            fontSize = 12.sp,
            textAlign = TextAlign.Center,
            color = AuroraColors.Muted,
            modifier = Modifier.padding(top = 2.dp)
        )

        Spacer(modifier = Modifier.height(18.dp))

        OutlinedTextField(
            value = fullNameInput,
            onValueChange = {
                fullNameInput = it
                if (errorMessage.isNotEmpty()) errorMessage = ""
            },
            label = { Text("Nama Lengkap") },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Default.Person,
                    contentDescription = null,
                    tint = AuroraColors.Cyan
                )
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = AuroraColors.Cyan,
                unfocusedBorderColor = AuroraColors.Line,
                focusedLabelColor = AuroraColors.Cyan
            )
        )

        Spacer(modifier = Modifier.height(10.dp))

        OutlinedTextField(
            value = usernameInput,
            onValueChange = { input ->
                var clean = ""
                for (ch in input.lowercase()) {
                    if (ch in 'a'..'z' || ch in '0'..'9' || ch == '_') {
                        clean += ch
                    }
                }
                usernameInput = clean
                if (errorMessage.isNotEmpty()) errorMessage = ""
            },
            label = { Text("Username (ID Unik)") },
            placeholder = { Text("contoh: alex_12") },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Default.AlternateEmail,
                    contentDescription = null,
                    tint = AuroraColors.Coral
                )
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = AuroraColors.Coral,
                unfocusedBorderColor = AuroraColors.Line,
                focusedLabelColor = AuroraColors.Coral
            )
        )

        Spacer(modifier = Modifier.height(10.dp))

        OutlinedTextField(
            value = emailInput,
            onValueChange = {
                emailInput = it
                if (errorMessage.isNotEmpty()) errorMessage = ""
            },
            label = { Text("Email") },
            placeholder = { Text("contoh@email.com") },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Default.Email,
                    contentDescription = null,
                    tint = AuroraColors.Cyan
                )
            },
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Email,
                imeAction = ImeAction.Next
            ),
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = AuroraColors.Cyan,
                unfocusedBorderColor = AuroraColors.Line,
                focusedLabelColor = AuroraColors.Cyan
            )
        )

        Spacer(modifier = Modifier.height(10.dp))

        OutlinedTextField(
            value = passwordInput,
            onValueChange = {
                passwordInput = it
                if (errorMessage.isNotEmpty()) errorMessage = ""
            },
            label = { Text("Password (min. 6 karakter)") },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Default.Lock,
                    contentDescription = null,
                    tint = AuroraColors.Violet2
                )
            },
            trailingIcon = {
                IconButton(onClick = { passwordVisible = !passwordVisible }) {
                    Icon(
                        imageVector = if (passwordVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                        contentDescription = if (passwordVisible) "Sembunyikan password" else "Tampilkan password",
                        tint = AuroraColors.Muted
                    )
                }
            },
            visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Password,
                imeAction = ImeAction.Next
            ),
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = AuroraColors.Violet,
                unfocusedBorderColor = AuroraColors.Line,
                focusedLabelColor = AuroraColors.Violet
            )
        )

        Spacer(modifier = Modifier.height(10.dp))

        OutlinedTextField(
            value = confirmPasswordInput,
            onValueChange = {
                confirmPasswordInput = it
                if (errorMessage.isNotEmpty()) errorMessage = ""
            },
            label = { Text("Konfirmasi Password") },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Default.Lock,
                    contentDescription = null,
                    tint = AuroraColors.Violet2
                )
            },
            visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Password,
                imeAction = ImeAction.Done
            ),
            keyboardActions = KeyboardActions(
                onDone = { keyboardController?.hide() }
            ),
            singleLine = true,
            isError = errorMessage.isNotEmpty(),
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = AuroraColors.Violet,
                unfocusedBorderColor = AuroraColors.Line,
                focusedLabelColor = AuroraColors.Violet
            )
        )

        if (errorMessage.isNotEmpty()) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = errorMessage,
                color = MaterialTheme.colorScheme.error,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.fillMaxWidth()
            )
        }

        Spacer(modifier = Modifier.height(18.dp))

        // Futuristic Glowing Action Button (Mulai Flow Kamu ->)
        AuroraGradientPillButton(
            text = "Daftar & Masuk",
            isLoading = isLoading,
            onClick = {
                val cleanFullName = fullNameInput.trim()
                val cleanUsername = usernameInput.trim().lowercase()
                val cleanEmail = emailInput.trim()

                when {
                    cleanFullName.isEmpty() -> errorMessage = "Nama lengkap wajib diisi"
                    cleanUsername.isEmpty() -> errorMessage = "Username wajib diisi"
                    cleanUsername.length < 3 -> errorMessage = "Username minimal 3 karakter"
                    !onValidateUsername(cleanUsername) -> errorMessage = "Username '@$cleanUsername' sudah digunakan."
                    cleanEmail.isEmpty() -> errorMessage = "Email wajib diisi"
                    passwordInput.length < 6 -> errorMessage = "Password minimal 6 karakter"
                    passwordInput != confirmPasswordInput -> errorMessage = "Konfirmasi password tidak cocok"
                    else -> {
                        isLoading = true
                        errorMessage = ""
                        onRegisterSuccess(cleanFullName, cleanUsername, cleanEmail, passwordInput) { success, err ->
                            isLoading = false
                            if (!success) {
                                errorMessage = err ?: "Gagal mendaftarkan akun."
                            }
                        }
                    }
                }
            }
        )
    }
}

@Composable
private fun AuroraGradientPillButton(
    text: String,
    isLoading: Boolean,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(52.dp)
            .shadow(
                elevation = 12.dp,
                shape = CircleShape,
                spotColor = AuroraColors.Violet,
                ambientColor = AuroraColors.Cyan
            )
            .clip(CircleShape)
            .background(AuroraGradients.Main)
            .clickable(enabled = !isLoading, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        if (isLoading) {
            CircularProgressIndicator(
                modifier = Modifier.size(22.dp),
                color = Color.White,
                strokeWidth = 2.dp
            )
        } else {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Text(
                    text = text,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
                Spacer(modifier = Modifier.width(8.dp))
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

