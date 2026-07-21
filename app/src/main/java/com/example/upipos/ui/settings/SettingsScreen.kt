package com.example.upipos.ui.settings

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.upipos.security.SecurityHelper

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val sharedPrefs = remember { context.getSharedPreferences("UpiPosPrefs", Context.MODE_PRIVATE) }
    
    var upiId by remember {
        mutableStateOf("")
    }
    
    var isSaved by remember {
        mutableStateOf(false)
    }

    // Load saved encrypted UPI ID
    LaunchedEffect(Unit) {
        val encryptedUpi = sharedPrefs.getString("upi_id_enc", "") ?: ""
        if (encryptedUpi.isNotEmpty()) {
            upiId = SecurityHelper.decrypt(encryptedUpi)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(imageVector = Icons.Default.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        },
        modifier = modifier
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(16.dp),
            verticalArrangement = Arrangement.Top,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "Store Configuration",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(bottom = 8.dp)
            )
            
            Text(
                text = "Configure your Merchant UPI ID below. This will be securely saved locally on this device.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 24.dp)
            )

            OutlinedTextField(
                value = upiId,
                onValueChange = { 
                    upiId = it.trim()
                    isSaved = false
                },
                label = { Text("UPI ID") },
                placeholder = { Text("example@okaxis") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(24.dp))

            Button(
                onClick = {
                    if (upiId.isNotEmpty()) {
                        val encryptedUpi = SecurityHelper.encrypt(upiId)
                        sharedPrefs.edit().putString("upi_id_enc", encryptedUpi).apply()
                        isSaved = true
                    }
                },
                enabled = upiId.isNotEmpty(),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Save UPI Configuration")
            }

            if (isSaved) {
                Spacer(modifier = Modifier.height(16.dp))
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "UPI ID successfully encrypted and saved!",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
        }
    }
}
