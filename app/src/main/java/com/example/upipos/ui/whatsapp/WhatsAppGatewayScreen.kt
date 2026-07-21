package com.example.upipos.ui.whatsapp

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.upipos.connectivity.WhatsAppGatewayManager
import com.example.upipos.qr.QrCodeGenerator

@Composable
fun WhatsAppGatewayScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val manager = remember { WhatsAppGatewayManager.getInstance(context) }

    var recipientPhone by remember { mutableStateOf("") }
    var messageText by remember { mutableStateOf("") }
    var sendResult by remember { mutableStateOf<String?>(null) }
    var showLogs by remember { mutableStateOf(false) }

    val qrBitmap = remember(manager.qrCodeContent) {
        manager.qrCodeContent?.let { QrCodeGenerator.generateQrCode(it, 500) }
    }

    LaunchedEffect(Unit) {
        manager.startGateway()
    }

    Surface(
        modifier = modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .imePadding()
        ) {
            // =========================================================
            // 1. FIXED TOP BAR (Opaque background)
            // =========================================================
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shadowElevation = 3.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = onBack,
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Back",
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Column {
                            Text(
                                text = "Local WhatsApp Gateway",
                                fontWeight = FontWeight.Bold,
                                fontSize = 18.sp,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Baileys Local Node.js Engine",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                            )
                        }
                    }
                }
            }

            // =========================================================
            // 2. SCROLLABLE MIDDLE BODY
            // =========================================================
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Spacer(modifier = Modifier.height(2.dp))

                // ---------------------------------------------------------
                // 1. ENGINE STATUS CARD
                // ---------------------------------------------------------
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    ),
                    elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "GATEWAY STATUS",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 1.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            val isConnected = manager.isConnected
                            val statusBg = if (isConnected) Color(0xFFE8F5E9) else Color(0xFFFFF3E0)
                            val statusColor = if (isConnected) Color(0xFF2E7D32) else Color(0xFFE65100)
                            val dotColor = if (isConnected) Color(0xFF4CAF50) else Color(0xFFFF9800)

                            Surface(
                                color = statusBg,
                                shape = RoundedCornerShape(50)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .background(dotColor, CircleShape)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = if (isConnected) "ONLINE & READY" else "SCAN QR CODE",
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = statusColor
                                    )
                                }
                            }
                        }

                        val displayStatusText = when {
                            manager.isConnected -> "Connected & Ready"
                            manager.statusText == "Node.js Log Output Available" -> "Node.js Engine Initializing..."
                            else -> manager.statusText
                        }

                        Text(
                            text = displayStatusText,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )

                        val linkedPhone = manager.formattedUserPhone ?: manager.userJid?.takeIf { it.isNotBlank() }
                        if (manager.isConnected && !linkedPhone.isNullOrBlank()) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Surface(
                                color = Color(0xFFE8F5E9),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        Icons.Default.Phone,
                                        contentDescription = "Linked Device",
                                        tint = Color(0xFF2E7D32),
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Column {
                                        Text(
                                            text = "Linked WhatsApp Number",
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = Color(0xFF2E7D32).copy(alpha = 0.85f)
                                        )
                                        Text(
                                            text = linkedPhone,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = Color(0xFF1B5E20)
                                        )
                                    }
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(12.dp))

                        OutlinedButton(
                            onClick = { manager.logoutAndResetSession() },
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = Color(0xFFD32F2F)
                            ),
                            border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFEF9A9A)),
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Icon(
                                Icons.Default.Refresh,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Log Out & Generate New QR", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }

                // ---------------------------------------------------------
                // 2. PAIR WHATSAPP WEB CARD
                // ---------------------------------------------------------
                if (!manager.isConnected) {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                "Pair WhatsApp Web",
                                fontSize = 17.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(modifier = Modifier.height(12.dp))

                            // Steps Container
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Row(verticalAlignment = Alignment.Top) {
                                        Surface(
                                            color = Color(0xFF25D366),
                                            shape = CircleShape,
                                            modifier = Modifier.size(20.dp)
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Text("1", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color.White)
                                            }
                                        }
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            "Open WhatsApp on your mobile phone",
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    }

                                    Row(verticalAlignment = Alignment.Top) {
                                        Surface(
                                            color = Color(0xFF25D366),
                                            shape = CircleShape,
                                            modifier = Modifier.size(20.dp)
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Text("2", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color.White)
                                            }
                                        }
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            "Go to Settings > Linked Devices",
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    }

                                    Row(verticalAlignment = Alignment.Top) {
                                        Surface(
                                            color = Color(0xFF25D366),
                                            shape = CircleShape,
                                            modifier = Modifier.size(20.dp)
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Text("3", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color.White)
                                            }
                                        }
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            "Tap 'Link a Device' & point camera here",
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.height(14.dp))

                            // QR Code Container
                            if (qrBitmap != null) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(Color.White)
                                        .border(2.dp, Color(0xFF25D366).copy(alpha = 0.4f), RoundedCornerShape(14.dp))
                                        .padding(14.dp)
                                ) {
                                    Image(
                                        bitmap = qrBitmap.asImageBitmap(),
                                        contentDescription = "WhatsApp Pair QR Code",
                                        modifier = Modifier.size(220.dp)
                                    )
                                }
                            } else {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    modifier = Modifier.padding(20.dp)
                                ) {
                                    CircularProgressIndicator(
                                        color = Color(0xFF25D366),
                                        strokeWidth = 3.dp,
                                        modifier = Modifier.size(32.dp)
                                    )
                                    Spacer(modifier = Modifier.height(12.dp))
                                    Text(
                                        "Generating WhatsApp QR Code...",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                } else {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = Color(0xFFE8F5E9)),
                        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Default.CheckCircle,
                                contentDescription = null,
                                tint = Color(0xFF2E7D32),
                                modifier = Modifier.size(32.dp)
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column {
                                val connectedNumber = manager.formattedUserPhone ?: manager.userJid?.takeIf { it.isNotBlank() }
                                Text(
                                    text = if (!connectedNumber.isNullOrBlank()) "WhatsApp Connected ($connectedNumber)" else "WhatsApp Gateway Connected!",
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF1B5E20)
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = if (!connectedNumber.isNullOrBlank()) "Automated receipt delivery & alerts active for $connectedNumber" else "Automated receipt delivery & alerts active.",
                                    fontSize = 11.sp,
                                    color = Color(0xFF2E7D32)
                                )
                            }
                        }
                    }
                }

                // ---------------------------------------------------------
                // 3. SEND TEST MESSAGE CARD (Indian +91 Phone Format)
                // ---------------------------------------------------------
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            "Send WhatsApp Message",
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold
                        )

                        val sharedPrefs = remember { context.getSharedPreferences("UpiPosPrefs", android.content.Context.MODE_PRIVATE) }
                        val storeName = sharedPrefs.getString("business_name", "")?.takeIf { it.isNotBlank() } ?: "Golden Seat Works"
                        val instaLink = sharedPrefs.getString("insta_url", "")?.takeIf { it.isNotBlank() } ?: "https://www.instagram.com/golden_seat_works"
                        val ytLink = sharedPrefs.getString("yt_url", "")?.takeIf { it.isNotBlank() } ?: "https://youtube.com/@goldenseatworks?sub_confirmation=1"
                        val fbLink = sharedPrefs.getString("fb_url", "")?.takeIf { it.isNotBlank() } ?: "https://www.facebook.com/goldenseatworks"
                        val reviewLink = sharedPrefs.getString("google_review_url", "")?.takeIf { it.isNotBlank() } ?: "https://g.page/r/CdxXAMFZ6YrFEBM/review"

                        // Quick Template Chips
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                        ) {
                            FilterChip(
                                selected = messageText.contains(instaLink) && messageText.contains(reviewLink),
                                onClick = {
                                    messageText = "🌟 *Thank you for visiting $storeName!*\n\n" +
                                            "Stay connected with us for exclusive offers & updates:\n\n" +
                                            "📸 *Instagram*: $instaLink\n" +
                                            "▶️ *YouTube*: $ytLink\n" +
                                            "👍 *Facebook*: $fbLink\n\n" +
                                            "⭐ *Love our service?* Please leave us a 5-Star Google Review:\n" +
                                            "$reviewLink\n\n" +
                                            "Thank you for your support! 🙏"
                                },
                                label = { Text("🌟 Socials & Review", fontSize = 11.sp, fontWeight = FontWeight.Bold) },
                                modifier = Modifier.height(30.dp)
                            )
                            FilterChip(
                                selected = messageText.contains("Google Review"),
                                onClick = {
                                    messageText = "⭐ *Love our service at $storeName?*\n\n" +
                                            "Please take a quick minute to give us a 5-Star Google Review:\n" +
                                            "$reviewLink\n\n" +
                                            "Your support means the world to us! Thank you! 🙏"
                                },
                                label = { Text("⭐ Google Review", fontSize = 11.sp) },
                                modifier = Modifier.height(30.dp)
                            )
                            FilterChip(
                                selected = messageText.contains("Instagram"),
                                onClick = {
                                    messageText = "📸 *Follow $storeName on Instagram!*\n\n" +
                                            "Check out our latest collections, deals & updates:\n" +
                                            "$instaLink"
                                },
                                label = { Text("📸 Instagram", fontSize = 11.sp) },
                                modifier = Modifier.height(30.dp)
                            )
                            FilterChip(
                                selected = messageText.contains("Receipt"),
                                onClick = {
                                    messageText = "🧾 *$storeName Receipt*\nAmount: ₹1,250.00 | Status: SUCCESS"
                                },
                                label = { Text("🧾 Receipt", fontSize = 11.sp) },
                                modifier = Modifier.height(30.dp)
                            )
                            FilterChip(
                                selected = messageText.contains("Alert"),
                                onClick = {
                                    messageText = "🔔 *$storeName Payment Alert*\n₹500.00 credited via POS terminal."
                                },
                                label = { Text("🔔 Alert", fontSize = 11.sp) },
                                modifier = Modifier.height(30.dp)
                            )
                        }

                        // Indian Phone Number Field (+91 Fixed Prefix)
                        OutlinedTextField(
                            value = recipientPhone,
                            onValueChange = { input ->
                                val digitsOnly = input.filter { it.isDigit() }
                                if (digitsOnly.length <= 10) {
                                    recipientPhone = digitsOnly
                                }
                            },
                            label = { Text("Indian Mobile Number (10 Digits)", fontSize = 11.sp) },
                            placeholder = { Text("9876543210", fontSize = 11.sp) },
                            prefix = {
                                Text(
                                    text = "+91 ",
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF25D366),
                                    fontSize = 14.sp
                                )
                            },
                            leadingIcon = { Icon(Icons.Default.Phone, contentDescription = null, modifier = Modifier.size(16.dp)) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            shape = RoundedCornerShape(10.dp)
                        )

                        // Message Text Field
                        OutlinedTextField(
                            value = messageText,
                            onValueChange = { messageText = it },
                            label = { Text("Message Text", fontSize = 11.sp) },
                            placeholder = { Text("Type test message...", fontSize = 11.sp) },
                            modifier = Modifier.fillMaxWidth(),
                            minLines = 2,
                            maxLines = 3,
                            shape = RoundedCornerShape(10.dp)
                        )

                        // Send Button
                        Button(
                            onClick = {
                                val cleanDigits = recipientPhone.filter { it.isDigit() }
                                if (cleanDigits.length < 10) {
                                    sendResult = "Please enter a valid 10-digit Indian mobile number."
                                } else if (messageText.isBlank()) {
                                    sendResult = "Please enter message text."
                                } else {
                                    val fullIndianPhone = "+91$cleanDigits"
                                    val success = manager.sendTestMessage(fullIndianPhone, messageText)
                                    sendResult = if (success) "Message queued for delivery to $fullIndianPhone!" else "Failed to queue message."
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(44.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFF25D366),
                                contentColor = Color.White
                            ),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Send Message (+91)", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        }

                        // Result Feedback
                        sendResult?.let { resultMsg ->
                            Surface(
                                color = if (resultMsg.contains("queued")) Color(0xFFE8F5E9) else Color(0xFFFFEBEE),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = resultMsg,
                                    color = if (resultMsg.contains("queued")) Color(0xFF2E7D32) else Color(0xFFC62828),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.padding(8.dp)
                                )
                            }
                        }
                    }
                }

                // ---------------------------------------------------------
                // 4. SHOW LOGS BUTTON & TOGGLEABLE CONTAINER
                // ---------------------------------------------------------
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        OutlinedButton(
                            onClick = { showLogs = !showLogs },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Icon(
                                Icons.Default.Info,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (showLogs) "Hide Node.js Console Logs" else "Show Node.js Console Logs",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        if (showLogs) {
                            Spacer(modifier = Modifier.height(10.dp))
                            Surface(
                                color = Color(0xFF1E1E1E),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = manager.diagnosticInfo ?: "No log output recorded yet.",
                                    fontSize = 11.sp,
                                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                    color = Color(0xFF81C784),
                                    modifier = Modifier.padding(12.dp)
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(24.dp))
            }
        }
    }
}
