package com.sixcy.randooom.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AlternateEmail
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sixcy.randooom.R

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RegisterScreen(
    onValidateUsername: (String) -> Boolean,
    onRegisterSuccess: (fullName: String, username: String) -> Unit
) {
    var fullNameInput by remember { mutableStateOf("") }
    var usernameInput by remember { mutableStateOf("") }
    var errorMessage by remember { mutableStateOf("") }

    Scaffold(
        topBar = {
            CenterAlignedTopAppBar(
                title = {
                    Image(
                        painter = painterResource(id = R.drawable.app_header),
                        contentDescription = "Randooom - Random Group Chat",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.height(42.dp)
                    )
                },
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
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
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = Icons.Default.Group,
                contentDescription = null,
                modifier = Modifier.size(72.dp),
                tint = MaterialTheme.colorScheme.primary
            )

            Spacer(modifier = Modifier.height(16.dp))

            Text(
                text = "Pendaftaran Pengguna",
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = "Username adalah ID unik permanen Anda. Setelah mendaftar, Anda langsung masuk ke Randooom.",
                fontSize = 13.sp,
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(28.dp))

            // Nama Lengkap Input
            OutlinedTextField(
                value = fullNameInput,
                onValueChange = {
                    fullNameInput = it
                    if (errorMessage.isNotEmpty()) errorMessage = ""
                },
                label = { Text("Nama Lengkap") },
                leadingIcon = {
                    Icon(imageVector = Icons.Default.Person, contentDescription = null)
                },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp)
            )

            Spacer(modifier = Modifier.height(14.dp))

            // Username (User ID) Input
            OutlinedTextField(
                value = usernameInput,
                onValueChange = {
                    usernameInput = it.lowercase().replace(Regex("[^a-z0-9_]"), "")
                    if (errorMessage.isNotEmpty()) errorMessage = ""
                },
                label = { Text("Username (ID Unik)") },
                placeholder = { Text("contoh: alex_12") },
                leadingIcon = {
                    Icon(imageVector = Icons.Default.AlternateEmail, contentDescription = null)
                },
                supportingText = {
                    Text("ID permanen, tidak dapat diubah & tidak boleh sama")
                },
                singleLine = true,
                isError = errorMessage.isNotEmpty(),
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp)
            )

            if (errorMessage.isNotEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = errorMessage,
                    color = MaterialTheme.colorScheme.error,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            Spacer(modifier = Modifier.height(24.dp))

            Button(
                onClick = {
                    val cleanFullName = fullNameInput.trim()
                    val cleanUsername = usernameInput.trim().lowercase()

                    if (cleanFullName.isEmpty()) {
                        errorMessage = "Nama lengkap wajib diisi"
                    } else if (cleanUsername.isEmpty()) {
                        errorMessage = "Username (ID Unik) wajib diisi"
                    } else if (cleanUsername.length < 3) {
                        errorMessage = "Username minimal 3 karakter"
                    } else if (onValidateUsername(cleanUsername) == false) {
                        errorMessage = "Username '@$cleanUsername' sudah digunakan. Silakan gunakan username lain."
                    } else {
                        onRegisterSuccess(cleanFullName, cleanUsername)
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text(
                    text = "Daftar & Masuk Randooom",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}
