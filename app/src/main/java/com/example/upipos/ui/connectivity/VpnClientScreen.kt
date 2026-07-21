package com.example.upipos.ui.connectivity

import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.upipos.connectivity.UpiPosVpnService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.Socket

/**
 * VPN Client screen for connecting to a UPIPOS hotspot host.
 * Auto-discovers gateway, tests proxy/SOCKS5 ports, and manages VPN connection.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VpnClientScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var gatewayIp by remember { mutableStateOf("192.168.49.1") }
    var localIp by remember { mutableStateOf("192.168.49.2") }
    var socksPort by remember { mutableIntStateOf(8181) }
    var isConnected by remember { mutableStateOf(UpiPosVpnService.isRunning) }
    var statusText by remember { mutableStateOf("Disconnected") }
    var proxyReachable by remember { mutableStateOf<Boolean?>(null) }
    var socksReachable by remember { mutableStateOf<Boolean?>(null) }
    var isTesting by remember { mutableStateOf(false) }

    // VPN permission launcher
    val vpnPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            startVpnService(context, gatewayIp, localIp, socksPort)
            isConnected = true
            statusText = "Connected to $gatewayIp"
        } else {
            statusText = "VPN permission denied"
        }
    }

    // Refresh connection status periodically
    LaunchedEffect(Unit) {
        while (true) {
            isConnected = UpiPosVpnService.isRunning
            if (isConnected) {
                statusText = "Connected to ${UpiPosVpnService.myGate}"
                gatewayIp = UpiPosVpnService.myGate
                localIp = UpiPosVpnService.myAddr
            } else {
                statusText = "Disconnected"
            }
            delay(2000)
        }
    }

    // Auto-discover gateway
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            try {
                val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
                val net = cm.activeNetwork
                val lp = cm.getLinkProperties(net)
                lp?.linkAddresses?.forEach { addr ->
                    val ip = addr.address.hostAddress ?: ""
                    if (ip.startsWith("192.168.49.")) {
                        localIp = ip
                        gatewayIp = "192.168.49.1"
                    }
                }
            } catch (_: Exception) {}
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("VPN Client") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Default.ArrowBack, "Back")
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
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Status Card
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(
                    containerColor = if (isConnected) Color(0xFF1B5E20).copy(alpha = 0.15f)
                    else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = if (isConnected) "🟢 VPN Active" else "🔴 VPN Inactive",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(statusText, style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            // Gateway Configuration
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(20.dp)) {
                    Text("Gateway Configuration", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Spacer(modifier = Modifier.height(12.dp))

                    OutlinedTextField(
                        value = gatewayIp,
                        onValueChange = { gatewayIp = it },
                        label = { Text("Gateway IP") },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !isConnected
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = localIp,
                        onValueChange = { localIp = it },
                        label = { Text("Local IP") },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !isConnected
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = socksPort.toString(),
                        onValueChange = { socksPort = it.toIntOrNull() ?: 8181 },
                        label = { Text("SOCKS5 Port") },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !isConnected
                    )
                }
            }

            // Port Test Results
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(20.dp)) {
                    Text("Service Check", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Spacer(modifier = Modifier.height(12.dp))

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("HTTP Proxy (8282):")
                        StatusIndicator(proxyReachable)
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("SOCKS5 Proxy ($socksPort):")
                        StatusIndicator(socksReachable)
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                    Button(
                        onClick = {
                            isTesting = true
                            scope.launch {
                                proxyReachable = testPort(gatewayIp, 8282)
                                socksReachable = testPort(gatewayIp, socksPort)
                                isTesting = false
                            }
                        },
                        enabled = !isTesting && !isConnected,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (isTesting) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(modifier = Modifier.width(8.dp))
                        }
                        Text("Test Connection")
                    }
                }
            }

            // Connect / Disconnect Button
            Button(
                onClick = {
                    if (isConnected) {
                        // Disconnect
                        val intent = Intent(context, UpiPosVpnService::class.java).apply { action = "STOP" }
                        context.startService(intent)
                        isConnected = false
                        statusText = "Disconnecting..."
                    } else {
                        // Connect — request VPN permission
                        val prepareIntent = VpnService.prepare(context)
                        if (prepareIntent != null) {
                            vpnPermissionLauncher.launch(prepareIntent)
                        } else {
                            startVpnService(context, gatewayIp, localIp, socksPort)
                            isConnected = true
                            statusText = "Connected to $gatewayIp"
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth().height(56.dp),
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (isConnected) MaterialTheme.colorScheme.error
                    else Color(0xFF00796B)
                )
            ) {
                Text(
                    text = if (isConnected) "Disconnect VPN" else "Connect VPN",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            }

            // Info Card
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF0D47A1).copy(alpha = 0.08f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                    Text("ℹ️ How it works", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        "The VPN creates a tunnel that routes ALL internet traffic from this device through the " +
                        "UPIPOS host phone's mobile data connection. No manual proxy configuration needed.\n\n" +
                        "1. Connect to the host's Wi-Fi Direct hotspot\n" +
                        "2. Tap 'Test Connection' to verify the host is reachable\n" +
                        "3. Tap 'Connect VPN' to start browsing",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun StatusIndicator(reachable: Boolean?) {
    when (reachable) {
        true -> Text("✅ Reachable", color = Color(0xFF4CAF50), fontWeight = FontWeight.Bold)
        false -> Text("❌ Unreachable", color = Color(0xFFF44336), fontWeight = FontWeight.Bold)
        null -> Text("—", color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Test if a TCP port is reachable. */
private suspend fun testPort(host: String, port: Int): Boolean = withContext(Dispatchers.IO) {
    try {
        val socket = Socket()
        socket.connect(InetSocketAddress(host, port), 3000)
        socket.close()
        true
    } catch (_: Exception) {
        false
    }
}

/** Start the VPN service with gateway/local address parameters. */
private fun startVpnService(context: Context, gateway: String, localAddr: String, socksPort: Int) {
    val intent = Intent(context, UpiPosVpnService::class.java).apply {
        putExtra(UpiPosVpnService.EXTRA_GATEWAY, gateway)
        putExtra(UpiPosVpnService.EXTRA_LOCAL_ADDR, localAddr)
        putExtra(UpiPosVpnService.EXTRA_SOCKS_PORT, socksPort)
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        context.startForegroundService(intent)
    } else {
        context.startService(intent)
    }
}
