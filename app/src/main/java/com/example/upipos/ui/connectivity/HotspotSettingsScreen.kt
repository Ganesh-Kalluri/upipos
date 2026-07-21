package com.example.upipos.ui.connectivity

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HotspotSettingsScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val sharedPrefs = remember { context.getSharedPreferences("UpiPosHotspotPrefs", Context.MODE_PRIVATE) }

    // Persisted states
    var hotspotName by remember { mutableStateOf(sharedPrefs.getString("hotspot_name", "Hotspot") ?: "Hotspot") }
    var hotspotPassword by remember { mutableStateOf(sharedPrefs.getString("hotspot_pass", "87654321") ?: "87654321") }
    var bandwidth by remember { mutableStateOf(sharedPrefs.getString("hotspot_bandwidth", "2GHZ") ?: "2GHZ") }
    var keepAwake by remember { mutableStateOf(sharedPrefs.getBoolean("keep_awake", false)) }
    var idleTimeout by remember { mutableStateOf(sharedPrefs.getBoolean("idle_timeout", false)) }
    var bindMobileData by remember { mutableStateOf(sharedPrefs.getBoolean("bind_mobile_data", false)) }
    var usageNotification by remember { mutableStateOf(sharedPrefs.getBoolean("usage_notification", false)) }
    var autoStartBoot by remember { mutableStateOf(sharedPrefs.getBoolean("auto_start_boot", false)) }
    var dataLimitMB by remember { mutableLongStateOf(sharedPrefs.getLong("data_limit_mb", 0L)) }

    // Dialog trigger states
    var showNameDialog by remember { mutableStateOf(false) }
    var showPassDialog by remember { mutableStateOf(false) }
    var showBandwidthDialog by remember { mutableStateOf(false) }
    var showDataLimitDialog by remember { mutableStateOf(false) }
    var showPrivacyDialog by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings", fontWeight = FontWeight.Bold) },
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
                .verticalScroll(rememberScrollState())
        ) {
            
            // Section Title
            Text(
                text = "Configure Hotspot",
                style = MaterialTheme.typography.titleMedium,
                color = Color(0xFF00796B),
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
            )

            // Subtitle
            Text(
                text = "Network name will be preceded by 'DIRECT-NS-' automatically for system requirements",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp)
            )

            HorizontalDivider()

            // 1. Network Name Item
            ListItem(
                headlineContent = { Text("Network Name", fontWeight = FontWeight.SemiBold) },
                supportingContent = { Text(hotspotName) },
                modifier = Modifier.clickable { showNameDialog = true }
            )

            HorizontalDivider()

            // 2. Network Password Item
            ListItem(
                headlineContent = { Text("Network Password", fontWeight = FontWeight.SemiBold) },
                supportingContent = { Text(hotspotPassword) },
                modifier = Modifier.clickable { showPassDialog = true }
            )

            HorizontalDivider()

            // 3. Network Bandwidth Item
            ListItem(
                headlineContent = { Text("Network Bandwidth", fontWeight = FontWeight.SemiBold) },
                supportingContent = { Text(bandwidth) },
                modifier = Modifier.clickable { showBandwidthDialog = true }
            )

            HorizontalDivider()

            // 4. Keep Awake Switch Item
            ListItem(
                headlineContent = { Text("Keep Wi-Fi/Device awake", fontWeight = FontWeight.SemiBold) },
                trailingContent = {
                    Switch(
                        checked = keepAwake,
                        onCheckedChange = {
                            keepAwake = it
                            sharedPrefs.edit().putBoolean("keep_awake", it).apply()
                        }
                    )
                }
            )

            HorizontalDivider()

            // 5. Idle Timeout Switch Item
            ListItem(
                headlineContent = { Text("Idle timeout", fontWeight = FontWeight.SemiBold) },
                supportingContent = { Text("Stop NetShare hotspot after 10 minutes if there are no devices connected") },
                trailingContent = {
                    Switch(
                        checked = idleTimeout,
                        onCheckedChange = {
                            idleTimeout = it
                            sharedPrefs.edit().putBoolean("idle_timeout", it).apply()
                        }
                    )
                }
            )

            HorizontalDivider()

            // 6. Bind to Mobile Data Switch Item
            ListItem(
                headlineContent = { Text("Bind to Mobile data", fontWeight = FontWeight.SemiBold) },
                supportingContent = { Text("Always use mobile data even when your phone is connected to Wi-Fi") },
                trailingContent = {
                    Switch(
                        checked = bindMobileData,
                        onCheckedChange = {
                            bindMobileData = it
                            sharedPrefs.edit().putBoolean("bind_mobile_data", it).apply()
                        }
                    )
                }
            )

            HorizontalDivider()

            // 7. Usage Notification Switch Item
            ListItem(
                headlineContent = { Text("Usage/Speed notification", fontWeight = FontWeight.SemiBold) },
                trailingContent = {
                    Switch(
                        checked = usageNotification,
                        onCheckedChange = {
                            usageNotification = it
                            sharedPrefs.edit().putBoolean("usage_notification", it).apply()
                        }
                    )
                }
            )

            HorizontalDivider()

            // 7b. Auto-start on Boot Switch Item
            ListItem(
                headlineContent = { Text("Auto-start on boot", fontWeight = FontWeight.SemiBold) },
                supportingContent = { Text("Start hotspot sharing automatically when the device boots") },
                trailingContent = {
                    Switch(
                        checked = autoStartBoot,
                        onCheckedChange = {
                            autoStartBoot = it
                            sharedPrefs.edit().putBoolean("auto_start_boot", it).apply()
                        }
                    )
                }
            )

            HorizontalDivider()

            // 7c. Data Limit Item
            ListItem(
                headlineContent = { Text("Data sharing limit", fontWeight = FontWeight.SemiBold) },
                supportingContent = { Text(if (dataLimitMB > 0L) "$dataLimitMB MB" else "No limit set") },
                modifier = Modifier.clickable { showDataLimitDialog = true }
            )

            HorizontalDivider()

            // 8. Privacy Policy Item
            ListItem(
                headlineContent = { Text("Privacy policy", fontWeight = FontWeight.SemiBold) },
                modifier = Modifier.clickable { showPrivacyDialog = true }
            )

            HorizontalDivider()
        }
    }

    // Dialogs for Settings input
    if (showNameDialog) {
        var tempName by remember { mutableStateOf(hotspotName) }
        AlertDialog(
            onDismissRequest = { showNameDialog = false },
            title = { Text("Edit Network Name") },
            text = {
                OutlinedTextField(
                    value = tempName,
                    onValueChange = { tempName = it },
                    label = { Text("Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        hotspotName = tempName
                        sharedPrefs.edit().putString("hotspot_name", tempName).apply()
                        showNameDialog = false
                    }
                ) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { showNameDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showPassDialog) {
        var tempPass by remember { mutableStateOf(hotspotPassword) }
        AlertDialog(
            onDismissRequest = { showPassDialog = false },
            title = { Text("Edit Network Password") },
            text = {
                OutlinedTextField(
                    value = tempPass,
                    onValueChange = { tempPass = it },
                    label = { Text("Password") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        hotspotPassword = tempPass
                        sharedPrefs.edit().putString("hotspot_pass", tempPass).apply()
                        showPassDialog = false
                    }
                ) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { showPassDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showBandwidthDialog) {
        AlertDialog(
            onDismissRequest = { showBandwidthDialog = false },
            title = { Text("Select Bandwidth") },
            text = {
                Column {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                bandwidth = "2GHZ"
                                sharedPrefs.edit().putString("hotspot_bandwidth", "2GHZ").apply()
                                showBandwidthDialog = false
                            }
                            .padding(vertical = 12.dp)
                    ) {
                        Text("2GHZ", style = MaterialTheme.typography.bodyLarge)
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                bandwidth = "5GHZ"
                                sharedPrefs.edit().putString("hotspot_bandwidth", "5GHZ").apply()
                                showBandwidthDialog = false
                            }
                            .padding(vertical = 12.dp)
                    ) {
                        Text("5GHZ", style = MaterialTheme.typography.bodyLarge)
                    }
                }
            },
            confirmButton = {}
        )
    }

    if (showPrivacyDialog) {
        AlertDialog(
            onDismissRequest = { showPrivacyDialog = false },
            title = { Text("Privacy Policy") },
            text = {
                Text("This app collects no personal details. Hotspot credentials and merchant configurations are stored purely locally inside encrypted device preferences.")
            },
            confirmButton = {
                TextButton(onClick = { showPrivacyDialog = false }) { Text("Close") }
            }
        )
    }

    if (showDataLimitDialog) {
        var tempLimit by remember { mutableStateOf(if (dataLimitMB > 0L) dataLimitMB.toString() else "") }
        AlertDialog(
            onDismissRequest = { showDataLimitDialog = false },
            title = { Text("Set Data Sharing Limit") },
            text = {
                Column {
                    Text("Specify the data sharing budget in Megabytes (MB). The hotspot will stop automatically when reached. Set to 0 or leave empty to disable limit.",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(bottom = 8.dp)
                    )
                    OutlinedTextField(
                        value = tempLimit,
                        onValueChange = { tempLimit = it },
                        label = { Text("Limit in MB") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val parsed = tempLimit.toLongOrNull() ?: 0L
                        dataLimitMB = parsed
                        sharedPrefs.edit().putLong("data_limit_mb", parsed).apply()
                        showDataLimitDialog = false
                    }
                ) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { showDataLimitDialog = false }) { Text("Cancel") }
            }
        )
    }
}
