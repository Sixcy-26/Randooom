package com.sixcy.randooom.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AlternateEmail
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties

@Composable
fun GoogleUsernameDialog(
    initialUsername: String,
    isSaving: Boolean = false,
    error: String? = null,
    onClearError: () -> Unit,
    onValidateUsername: (String) -> Boolean,
    onConfirm: (String) -> Unit,
    onCancel: () -> Unit
) {
    var usernameInput by remember { mutableStateOf(initialUsername) }
    var localError by remember { mutableStateOf("") }
    val shownError = if (!error.isNullOrEmpty()) error else localError

    AlertDialog(
        onDismissRequest = {},
        containerColor = Color(0xFF13183B),
        titleContentColor = AuroraColors.Ink,
        textContentColor = AuroraColors.Muted,
        shape = RoundedCornerShape(24.dp),
        properties = DialogProperties(
            dismissOnBackPress = false,
            dismissOnClickOutside = false
        ),
        title = {
            Text(text = "Buat ID Username Unik", fontWeight = FontWeight.Bold, color = AuroraColors.Ink)
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "Akun Google Anda berhasil masuk! Silakan tentukan Username (ID Unik) Anda. Username adalah ID permanen yang dipakai teman untuk menambahkan Anda, jadi pilih yang mudah diingat.",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(16.dp))
                OutlinedTextField(
                    value = usernameInput,
                    onValueChange = { inputStr: String ->
                        usernameInput = inputStr.lowercase().replace(Regex("[^a-z0-9_]"), "")
                        if (localError.isNotEmpty()) localError = ""
                        onClearError()
                    },
                    enabled = !isSaving,
                    label = { Text("Username (ID Unik)") },
                    placeholder = { Text("contoh: jagoan_p2p") },
                    leadingIcon = {
                        Icon(imageVector = Icons.Default.AlternateEmail, contentDescription = null)
                    },
                    supportingText = {
                        Text("Min. 3 karakter, huruf kecil & angka")
                    },
                    singleLine = true,
                    isError = shownError.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                )

                if (shownError.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = shownError,
                        color = MaterialTheme.colorScheme.error,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val clean = usernameInput.trim().lowercase()
                    when {
                        clean.length < 3 -> localError = "Username minimal 3 karakter."
                        !onValidateUsername(clean) ->
                            localError = "Username '@$clean' sudah digunakan. Pilih yang lain."
                        else -> onConfirm(clean)
                    }
                },
                enabled = !isSaving,
                shape = RoundedCornerShape(10.dp)
            ) {
                if (isSaving) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        color = MaterialTheme.colorScheme.onPrimary,
                        strokeWidth = 2.dp
                    )
                } else {
                    Text("Simpan & Masuk")
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel, enabled = !isSaving) {
                Text("Batal")
            }
        }
    )
}
