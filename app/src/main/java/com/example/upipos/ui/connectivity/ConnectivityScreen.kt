package com.example.upipos.ui.connectivity

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.view.WindowManager
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.QrCode
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import android.content.ComponentName
import android.content.ServiceConnection
import android.os.IBinder
import android.content.Intent
import android.os.Build
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import android.Manifest
import com.example.upipos.connectivity.ProxyService
import com.example.upipos.qr.QrCodeGenerator
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConnectivityScreen(
    onNavigateToHotspotSettings: () -> Unit,
    onNavigateToVpnClient: () -> Unit = {},
    onNavigateToCustomerTerminal: () -> Unit = {},
    onNavigateToWhatsAppGateway: () -> Unit = {},
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val sharedPrefs = remember { context.getSharedPreferences("UpiPosHotspotPrefs", Context.MODE_PRIVATE) }

    // Service Binding Connection
    var boundService by remember { mutableStateOf<ProxyService?>(null) }
    val serviceConnection = remember {
        object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                val binder = service as? ProxyService.LocalBinder
                boundService = binder?.getService()
            }
            override fun onServiceDisconnected(name: ComponentName?) {
                boundService = null
            }
        }
    }

    DisposableEffect(Unit) {
        val intent = Intent(context, ProxyService::class.java)
        context.bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)
        onDispose {
            context.unbindService(serviceConnection)
        }
    }

    // Persisted States
    var isHotspotActive by remember { mutableStateOf(sharedPrefs.getBoolean("hotspot_active", false)) }
    var rawName by remember { mutableStateOf(sharedPrefs.getString("hotspot_name", "Hotspot") ?: "Hotspot") }
    var hotspotPassword by remember { mutableStateOf(sharedPrefs.getString("hotspot_pass", "87654321") ?: "87654321") }
    var keepScreenOn by remember { mutableStateOf(sharedPrefs.getBoolean("keep_screen_on", false)) }
    var wpsEnabled by remember { mutableStateOf(sharedPrefs.getBoolean("wps_enabled", false)) }
    
    var showQrDialog by remember { mutableStateOf(false) }
    var showOverflowMenu by remember { mutableStateOf(false) }
    var showWifiPromptDialog by remember { mutableStateOf(false) }

    // Real-time speed display
    var uploadSpeed by remember { mutableStateOf("0 KB/s") }
    var downloadSpeed by remember { mutableStateOf("0 KB/s") }
    var connectedDeviceCount by remember { mutableIntStateOf(0) }

    // Refresh states on launch
    LaunchedEffect(Unit) {
        rawName = sharedPrefs.getString("hotspot_name", "Hotspot") ?: "Hotspot"
        hotspotPassword = sharedPrefs.getString("hotspot_pass", "87654321") ?: "87654321"
        keepScreenOn = sharedPrefs.getBoolean("keep_screen_on", false)
        wpsEnabled = sharedPrefs.getBoolean("wps_enabled", false)
        isHotspotActive = sharedPrefs.getBoolean("hotspot_active", false)
    }

    // Periodically request connected device updates + speed
    LaunchedEffect(isHotspotActive, boundService) {
        if (isHotspotActive && boundService != null) {
            while (true) {
                boundService?.requestGroupUpdate()
                connectedDeviceCount = boundService?.getDeviceCount() ?: 0
                val (tx, rx) = boundService?.getCurrentSpeedKBps() ?: Pair(0L, 0L)
                uploadSpeed = formatSpeed(tx)
                downloadSpeed = formatSpeed(rx)
                delay(2000)
            }
        }
    }

    // Keep screen on logic
    LaunchedEffect(keepScreenOn, isHotspotActive) {
        if (keepScreenOn && isHotspotActive) {
            activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    // Permissions
    val requiredPermissions = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            arrayOf(Manifest.permission.NEARBY_WIFI_DEVICES, Manifest.permission.POST_NOTIFICATIONS)
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }
    }

    var permissionGranted by remember {
        mutableStateOf(requiredPermissions.all {
            ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
        })
    }

    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        permissionGranted = results.values.all { it }
        if (permissionGranted) {
            isHotspotActive = true
            sharedPrefs.edit().putBoolean("hotspot_active", true).apply()
            val intent = Intent(context, ProxyService::class.java).apply { action = "START" }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }
    }

    val hotspotName = "DIRECT-NS-$rawName"
    val displaySsid = if (isHotspotActive) {
        sharedPrefs.getString("actual_ssid", hotspotName) ?: hotspotName
    } else { hotspotName }
    val displayPassword = if (isHotspotActive) {
        sharedPrefs.getString("actual_pass", hotspotPassword) ?: hotspotPassword
    } else { hotspotPassword }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("") },
                navigationIcon = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(start = 8.dp)
                    ) {
                        IconButton(onClick = onBack) {
                            Icon(imageVector = Icons.Default.ArrowBack, contentDescription = "Back")
                        }
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(text = "📶", style = MaterialTheme.typography.titleLarge)
                    }
                },
                actions = {
                    IconButton(onClick = onNavigateToCustomerTerminal) {
                        Icon(
                            imageVector = Icons.Filled.Tv,
                            contentDescription = "Customer POS Terminal Screen"
                        )
                    }
                    IconButton(onClick = { showQrDialog = true }) {
                        Icon(
                            imageVector = Icons.Default.QrCode,
                            contentDescription = "Show Hotspot QR Code"
                        )
                    }
                    Box {
                        IconButton(onClick = { showOverflowMenu = true }) {
                            Text("⋮", style = MaterialTheme.typography.titleLarge)
                        }
                        DropdownMenu(
                            expanded = showOverflowMenu,
                            onDismissRequest = { showOverflowMenu = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("Stop Sharing") },
                                onClick = {
                                    showOverflowMenu = false
                                    isHotspotActive = false
                                    sharedPrefs.edit().putBoolean("hotspot_active", false).apply()
                                    val intent = Intent(context, ProxyService::class.java).apply { action = "STOP" }
                                    context.startService(intent)
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("VPN Client Mode") },
                                onClick = {
                                    showOverflowMenu = false
                                    onNavigateToVpnClient()
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("WhatsApp Gateway") },
                                onClick = {
                                    showOverflowMenu = false
                                    onNavigateToWhatsAppGateway()
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Hotspot Settings") },
                                onClick = {
                                    showOverflowMenu = false
                                    onNavigateToHotspotSettings()
                                }
                            )
                        }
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
                .padding(horizontal = 16.dp)
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Top
        ) {
            
            // 1. Hotspot Toggle Row Card
            Card(
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)),
                modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (isHotspotActive) "Stop Wi-fi Hotspot" else "Start Wi-fi Hotspot",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    val wifiManager = remember { context.applicationContext.getSystemService(Context.WIFI_SERVICE) as android.net.wifi.WifiManager }
                    Switch(
                        checked = isHotspotActive,
                        onCheckedChange = { active ->
                            if (active) {
                                if (!wifiManager.isWifiEnabled) {
                                    showWifiPromptDialog = true
                                } else if (permissionGranted) {
                                    isHotspotActive = true
                                    sharedPrefs.edit().putBoolean("hotspot_active", true).apply()
                                    val intent = Intent(context, ProxyService::class.java).apply { action = "START" }
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                        context.startForegroundService(intent)
                                    } else {
                                        context.startService(intent)
                                    }
                                } else {
                                    launcher.launch(requiredPermissions)
                                }
                            } else {
                                isHotspotActive = false
                                sharedPrefs.edit().putBoolean("hotspot_active", false).apply()
                                val intent = Intent(context, ProxyService::class.java).apply { action = "STOP" }
                                context.startService(intent)
                            }
                        }
                    )
                }
            }

            // 2. Hotspot Name & Password Card
            Card(
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)),
                modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(20.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Top
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = buildAnnotatedString {
                                append("Name : ")
                                withStyle(style = SpanStyle(fontWeight = FontWeight.Bold)) {
                                    append(displaySsid)
                                }
                            },
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = buildAnnotatedString {
                                append("Password : ")
                                withStyle(style = SpanStyle(fontWeight = FontWeight.Bold)) {
                                    append(displayPassword)
                                }
                            },
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    IconButton(onClick = onNavigateToHotspotSettings) {
                        Icon(
                            imageVector = Icons.Default.Settings,
                            contentDescription = "Configure Hotspot Settings",
                            tint = Color(0xFF00796B),
                            modifier = Modifier.size(28.dp)
                        )
                    }
                }
            }

            // 2b. Real-time Speed Display (only when active)
            if (isHotspotActive) {
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF1B5E20).copy(alpha = 0.1f)),
                    modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("▲ Upload", style = MaterialTheme.typography.labelSmall, color = Color(0xFF4CAF50))
                            Text(uploadSpeed, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold, color = Color(0xFF4CAF50))
                        }
                        Divider(modifier = Modifier.height(32.dp).width(1.dp), color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("▼ Download", style = MaterialTheme.typography.labelSmall, color = Color(0xFF2196F3))
                            Text(downloadSpeed, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold, color = Color(0xFF2196F3))
                        }
                        Divider(modifier = Modifier.height(32.dp).width(1.dp), color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("Devices", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            Text("$connectedDeviceCount", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }

            // 3. WPS & Keep Screen On Options
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = wpsEnabled, onCheckedChange = {
                        wpsEnabled = it
                        sharedPrefs.edit().putBoolean("wps_enabled", it).apply()
                    })
                    Text("WPS", style = MaterialTheme.typography.bodyMedium)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = keepScreenOn, onCheckedChange = {
                        keepScreenOn = it
                        sharedPrefs.edit().putBoolean("keep_screen_on", it).apply()
                    })
                    Text("Keep Screen On", style = MaterialTheme.typography.bodyMedium)
                }
            }

            // 4. Connected Devices Card
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f)),
                modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp)
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                    Text(
                        text = "Connected Devices",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    
                    val connectedDevices = boundService?.getConnectedDevices() ?: emptyList()
                    if (isHotspotActive && connectedDevices.isNotEmpty()) {
                        connectedDevices.forEach { device ->
                            Text(
                                text = "• $device",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    } else if (isHotspotActive) {
                        Text(
                            text = "Waiting for devices...",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                        )
                    } else {
                        Text(
                            text = "No devices connected",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                        )
                    }
                }
            }

            // 5. Connection Instructions Card (updated for UPIPOS)
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.2f)),
                modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp)
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(20.dp)) {
                    Text(
                        text = "Connection Instructions",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(16.dp))

                    // Android (VPN mode — transparent)
                    Text("Android Devices", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold)
                    Text("1. Install UPIPOS on the client device.")
                    Text("2. Connect to the hotspot (scan QR or enter password).")
                    Text("3. Open UPIPOS → Connectivity → VPN Client → Connect.")
                    Text("Internet will work automatically — no proxy config needed.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Spacer(modifier = Modifier.height(12.dp))

                    // Windows (SSTP VPN)
                    Text("Windows (SSTP VPN)", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold)
                    Text("1. Connect to the UPIPOS hotspot.")
                    Text("2. Open browser → http://192.168.49.1:7777/wbt")
                    Text("3. Run the downloaded batch script as Administrator.")
                    Text("The VPN will connect automatically.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Spacer(modifier = Modifier.height(12.dp))

                    // Manual proxy
                    Text("Other Devices (Manual Proxy)", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold)
                    Text("1. Connect to the hotspot.")
                    Text("2. Set proxy in Wi-Fi settings:")
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text("HTTP Proxy: 192.168.49.1:${ProxyService.HTTP_PROXY_PORT}", fontWeight = FontWeight.Bold)
                        Text("SOCKS5 Proxy: 192.168.49.1:${ProxyService.SOCKS5_PORT}", fontWeight = FontWeight.Bold)
                    }
                    Spacer(modifier = Modifier.height(12.dp))

                    // Merchant Terminal
                    Text("Customer POS Payment Terminal", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold)
                    Text("Connected customers can view the active payment terminal directly at:")
                    val uriHandler = androidx.compose.ui.platform.LocalUriHandler.current
                    Text(
                        text = "http://192.168.49.1:5555",
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier
                            .clickable {
                                onNavigateToCustomerTerminal()
                            }
                            .padding(vertical = 4.dp)
                    )
                    Spacer(modifier = Modifier.height(12.dp))

                    // Web Dashboard
                    Text("Web Dashboard", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold)
                    Text("Open http://192.168.49.1:4444 from any connected device for setup instructions and status.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF00796B)
                    )
                    Spacer(modifier = Modifier.height(12.dp))

                    // WhatsApp Gateway
                    Text("WhatsApp Gateway", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold)
                    Text(
                        text = "Open WhatsApp Transport Gateway Settings & QR pairing",
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier
                            .clickable {
                                onNavigateToWhatsAppGateway()
                            }
                            .padding(vertical = 4.dp)
                    )
                }
            }
        }
    }

    // QR Code Dialog
    if (showQrDialog) {
        val wifiQrPayload = "WIFI:S:$displaySsid;T:WPA;P:$displayPassword;;"
        val qrCodeBitmap = remember(wifiQrPayload) {
            QrCodeGenerator.generateQrCode(wifiQrPayload, 512)
        }

        Dialog(onDismissRequest = { showQrDialog = false }) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.padding(16.dp)
            ) {
                Column(
                    modifier = Modifier.padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = "Scan to Connect",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(bottom = 16.dp)
                    )
                    
                    if (qrCodeBitmap != null) {
                        Box(
                            modifier = Modifier
                                .size(240.dp)
                                .background(Color.White)
                                .padding(8.dp)
                        ) {
                            Image(
                                bitmap = qrCodeBitmap.asImageBitmap(),
                                contentDescription = "WIFI QR Code",
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    } else {
                        Text("Failed to generate QR")
                    }

                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        text = "Scan this QR code from other devices to automatically connect to $displaySsid.",
                        style = MaterialTheme.typography.bodySmall,
                        textAlign = TextAlign.Center,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    TextButton(onClick = { showQrDialog = false }) {
                        Text("Close")
                    }
                }
            }
        }
    }

    if (showWifiPromptDialog) {
        val wifiManager = remember { context.applicationContext.getSystemService(Context.WIFI_SERVICE) as android.net.wifi.WifiManager }
        AlertDialog(
            onDismissRequest = { showWifiPromptDialog = false },
            title = { Text("Wi-Fi is Off") },
            text = { Text("Please turn on Wi-Fi to start the hotspot connection, just like in NetShare.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showWifiPromptDialog = false
                        if (Build.VERSION.SDK_INT >= 29) {
                            try {
                                val panelIntent = Intent(android.provider.Settings.Panel.ACTION_WIFI)
                                context.startActivity(panelIntent)
                            } catch (_: Exception) {
                                try {
                                    val wifiSettingsIntent = Intent(android.provider.Settings.ACTION_WIFI_SETTINGS)
                                    context.startActivity(wifiSettingsIntent)
                                } catch (_: Exception) {}
                            }
                        } else {
                            try {
                                @Suppress("DEPRECATION")
                                wifiManager.isWifiEnabled = true
                            } catch (_: Exception) {}
                        }
                    }
                ) { Text("Turn On") }
            },
            dismissButton = {
                TextButton(onClick = { showWifiPromptDialog = false }) { Text("Cancel") }
            }
        )
    }
}

/** Format KB/s to human-readable speed string. */
private fun formatSpeed(kbps: Long): String {
    return when {
        kbps < 1024 -> "$kbps KB/s"
        else -> "${"%.1f".format(kbps / 1024.0)} MB/s"
    }
}
