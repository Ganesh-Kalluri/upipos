package com.example.upipos.ui.main

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.upipos.qr.QrCodeGenerator
import com.example.upipos.security.SecurityHelper

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    onNavigateToSettings: () -> Unit,
    onNavigateToConnectivity: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val sharedPrefs = remember { context.getSharedPreferences("UpiPosPrefs", Context.MODE_PRIVATE) }
    val hotspotPrefs = remember { context.getSharedPreferences("UpiPosHotspotPrefs", Context.MODE_PRIVATE) }
    
    var upiId by remember { mutableStateOf("") }
    var isDynamicMode by remember { mutableStateOf(false) }
    var amount by remember { mutableStateOf("") }
    var qrBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var currentQrContent by remember { mutableStateOf("") }

    // Save active state to hotspot prefs for web terminal
    LaunchedEffect(isDynamicMode, amount) {
        hotspotPrefs.edit()
            .putBoolean("current_mode_dynamic", isDynamicMode)
            .putString("current_amount", amount)
            .apply()
    }

    // Load UPI ID from SharedPreferences
    LaunchedEffect(Unit) {
        val encryptedUpi = sharedPrefs.getString("upi_id_enc", "") ?: ""
        if (encryptedUpi.isNotEmpty()) {
            upiId = SecurityHelper.decrypt(encryptedUpi)
        }
    }

    // Automatically regenerate QR code when mode, upiId, or amount changes
    LaunchedEffect(upiId, isDynamicMode, amount) {
        if (upiId.isEmpty()) {
            qrBitmap = null
            return@LaunchedEffect
        }
        
        val content = if (isDynamicMode) {
            val amtVal = amount.trim()
            if (amtVal.isNotEmpty()) {
                "upi://pay?pa=$upiId&am=$amtVal&cu=INR"
            } else {
                ""
            }
        } else {
            "upi://pay?pa=$upiId&cu=INR"
        }
        
        currentQrContent = content
        if (content.isNotEmpty()) {
            qrBitmap = QrCodeGenerator.generateQrCode(content, 600)
        } else {
            qrBitmap = null
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("UPI POS Terminal") },
                actions = {
                    IconButton(onClick = onNavigateToConnectivity) {
                        Icon(imageVector = Icons.Default.Build, contentDescription = "Connectivity Configuration")
                    }
                    IconButton(onClick = onNavigateToSettings) {
                        Icon(imageVector = Icons.Default.Settings, contentDescription = "Settings")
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
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Top
        ) {
            if (upiId.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 100.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(16.dp)
                    ) {
                        Text(
                            text = "Merchant UPI ID Not Configured",
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.error,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(bottom = 8.dp)
                        )
                        Text(
                            text = "Please configure your UPI ID in Settings to start receiving payments.",
                            style = MaterialTheme.typography.bodyMedium,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(bottom = 24.dp)
                        )
                        Button(onClick = onNavigateToSettings) {
                            Text("Configure Settings")
                        }
                    }
                }
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 16.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    FilterChip(
                        selected = !isDynamicMode,
                        onClick = { isDynamicMode = false },
                        label = { Text("Static UPI QR") }
                    )
                    FilterChip(
                        selected = isDynamicMode,
                        onClick = { isDynamicMode = true },
                        label = { Text("Dynamic UPI QR") }
                    )
                }

                if (isDynamicMode) {
                    OutlinedTextField(
                        value = amount,
                        onValueChange = { input ->
                            if (input.isEmpty() || input.matches(Regex("^\\d*\\.?\\d{0,2}$"))) {
                                amount = input
                            }
                        },
                        label = { Text("Enter Payable Amount (INR)") },
                        placeholder = { Text("0.00") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 16.dp)
                    )
                }

                Card(
                    elevation = CardDefaults.cardElevation(defaultElevation = 8.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 16.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .padding(24.dp)
                            .fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        if (qrBitmap != null) {
                            Box(
                                modifier = Modifier
                                    .size(260.dp)
                                    .background(Color.White)
                                    .padding(8.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Image(
                                    bitmap = qrBitmap!!.asImageBitmap(),
                                    contentDescription = "UPI Payment QR Code",
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                        } else {
                            Box(
                                modifier = Modifier
                                    .size(260.dp)
                                    .background(MaterialTheme.colorScheme.surfaceVariant),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = if (isDynamicMode && amount.isEmpty()) 
                                        "Enter amount to generate QR" 
                                    else 
                                        "Generating...",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.padding(16.dp)
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(24.dp))

                        Text(
                            text = if (isDynamicMode && amount.isNotEmpty()) 
                                "₹ $amount" 
                            else if (isDynamicMode)
                                "₹ 0.00"
                            else 
                                "PAY ANY AMOUNT",
                            style = MaterialTheme.typography.displayMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                            textAlign = TextAlign.Center
                        )

                        Spacer(modifier = Modifier.height(8.dp))

                        Text(
                            text = "Merchant ID: $upiId",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        }
    }
}
