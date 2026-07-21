package com.example.upipos.ui.settings

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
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
    
    var upiId by remember { mutableStateOf("") }
    var businessName by remember { mutableStateOf("") }
    var instaUrl by remember { mutableStateOf("") }
    var ytUrl by remember { mutableStateOf("") }
    var fbUrl by remember { mutableStateOf("") }
    var googleReviewUrl by remember { mutableStateOf("") }
    var isSaved by remember { mutableStateOf(false) }

    // Load saved encrypted UPI ID and Social Settings (Golden Seat Works Defaults)
    LaunchedEffect(Unit) {
        val encryptedUpi = sharedPrefs.getString("upi_id_enc", "") ?: ""
        if (encryptedUpi.isNotEmpty()) {
            upiId = SecurityHelper.decrypt(encryptedUpi)
        }
        businessName = sharedPrefs.getString("business_name", "")?.takeIf { it.isNotBlank() } ?: "Golden Seat Works"
        instaUrl = sharedPrefs.getString("insta_url", "")?.takeIf { it.isNotBlank() } ?: "https://www.instagram.com/golden_seat_works"
        ytUrl = sharedPrefs.getString("yt_url", "")?.takeIf { it.isNotBlank() } ?: "https://youtube.com/@goldenseatworks?sub_confirmation=1"
        fbUrl = sharedPrefs.getString("fb_url", "")?.takeIf { it.isNotBlank() } ?: "https://www.facebook.com/goldenseatworks"
        googleReviewUrl = sharedPrefs.getString("google_review_url", "")?.takeIf { it.isNotBlank() } ?: "https://g.page/r/CdxXAMFZ6YrFEBM/review"
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Store & Social Settings") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(imageVector = Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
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
            verticalArrangement = Arrangement.Top,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "Golden Seat Works Configuration",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(bottom = 8.dp)
            )
            
            Text(
                text = "Configure your Merchant UPI ID and Golden Seat Works Social Media links for WhatsApp receipts & review requests.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 20.dp)
            )

            // Business / Store Name
            OutlinedTextField(
                value = businessName,
                onValueChange = { businessName = it; isSaved = false },
                label = { Text("Business / Store Name") },
                placeholder = { Text("Golden Seat Works") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(12.dp))

            // Merchant UPI ID
            OutlinedTextField(
                value = upiId,
                onValueChange = { upiId = it.trim(); isSaved = false },
                label = { Text("Merchant UPI ID") },
                placeholder = { Text("goldenseatworks@okaxis") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(16.dp))

            HorizontalDivider()

            Spacer(modifier = Modifier.height(16.dp))

            Text(
                text = "Social Media & Review Links",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.align(Alignment.Start)
            )

            Spacer(modifier = Modifier.height(12.dp))

            // Instagram URL / Handle
            OutlinedTextField(
                value = instaUrl,
                onValueChange = { instaUrl = it.trim(); isSaved = false },
                label = { Text("Instagram Page / Handle") },
                placeholder = { Text("https://www.instagram.com/golden_seat_works") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(12.dp))

            // YouTube Channel URL
            OutlinedTextField(
                value = ytUrl,
                onValueChange = { ytUrl = it.trim(); isSaved = false },
                label = { Text("YouTube Channel") },
                placeholder = { Text("https://youtube.com/@goldenseatworks?sub_confirmation=1") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(12.dp))

            // Facebook Page URL
            OutlinedTextField(
                value = fbUrl,
                onValueChange = { fbUrl = it.trim(); isSaved = false },
                label = { Text("Facebook Page") },
                placeholder = { Text("https://www.facebook.com/goldenseatworks") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(12.dp))

            // Google Review Link
            OutlinedTextField(
                value = googleReviewUrl,
                onValueChange = { googleReviewUrl = it.trim(); isSaved = false },
                label = { Text("Google Review Link") },
                placeholder = { Text("https://g.page/r/CdxXAMFZ6YrFEBM/review") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(24.dp))

            Button(
                onClick = {
                    if (upiId.isNotEmpty()) {
                        val encryptedUpi = SecurityHelper.encrypt(upiId)
                        sharedPrefs.edit().putString("upi_id_enc", encryptedUpi).apply()
                    }
                    sharedPrefs.edit()
                        .putString("business_name", businessName.trim())
                        .putString("insta_url", instaUrl.trim())
                        .putString("yt_url", ytUrl.trim())
                        .putString("fb_url", fbUrl.trim())
                        .putString("google_review_url", googleReviewUrl.trim())
                        .apply()
                    isSaved = true
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Save Store Settings")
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
                        text = "Golden Seat Works Settings saved successfully!",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
        }
    }
}
