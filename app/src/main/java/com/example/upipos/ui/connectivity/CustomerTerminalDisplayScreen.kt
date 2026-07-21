package com.example.upipos.ui.connectivity

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.util.Log
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CustomerTerminalDisplayScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val activity = remember { context.findActivity() }
    var keepScreenOn by remember { mutableStateOf(true) } // Default to keeping screen on
    var isLocked by remember { mutableStateOf(false) }     // Toggle touch lock overlay
    var showLockFeedback by remember { mutableStateOf(false) } // Transient tap lock feedback indicator

    // Intercept Android hardware Back button/gestures when locked
    BackHandler(enabled = isLocked) {
        showLockFeedback = true
        Log.d("CustomerTerminalDisplay", "Back button gesture ignored - Screen is locked")
    }

    // Auto-dismiss the lock feedback after 1.5 seconds
    LaunchedEffect(showLockFeedback) {
        if (showLockFeedback) {
            delay(1500)
            showLockFeedback = false
        }
    }

    // Android Screen Pinning (startLockTask) to lock Home, Recents, and Status Bar/Notifications
    LaunchedEffect(isLocked) {
        if (isLocked) {
            try {
                activity?.startLockTask()
                Log.i("CustomerTerminalDisplay", "Screen pinning started (LockTask)")
            } catch (e: Exception) {
                Log.e("CustomerTerminalDisplay", "Failed to start lock task: ${e.message}")
            }
        } else {
            try {
                activity?.stopLockTask()
                Log.i("CustomerTerminalDisplay", "Screen pinning stopped")
            } catch (e: Exception) {
                Log.e("CustomerTerminalDisplay", "Failed to stop lock task: ${e.message}")
            }
        }
    }

    // Make sure we stop lock task when this screen is exited
    DisposableEffect(Unit) {
        onDispose {
            try {
                activity?.stopLockTask()
            } catch (_: Exception) {}
        }
    }

    // Active Keep Screen On window flags
    if (keepScreenOn) {
        DisposableEffect(Unit) {
            val act = context.findActivity()
            act?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            onDispose {
                act?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
    }

    // Animate color transitions smoothly
    val appBarColor by animateColorAsState(
        targetValue = if (isLocked) MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.4f)
                      else MaterialTheme.colorScheme.surface,
        label = "AppBarColorTransition"
    )

    Scaffold(
        topBar = {
            TopAppBar(
                title = { 
                    Text("Payment Display", fontWeight = FontWeight.Bold)
                },
                navigationIcon = {
                    IconButton(onClick = onBack, enabled = !isLocked) {
                        Icon(imageVector = Icons.Default.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    // Lock button toggles touch lock
                    IconButton(onClick = { isLocked = !isLocked }) {
                        Icon(
                            imageVector = if (isLocked) Icons.Default.Lock else Icons.Default.LockOpen,
                            contentDescription = if (isLocked) "Unlock touches" else "Lock touches",
                            tint = if (isLocked) MaterialTheme.colorScheme.error else LocalContentColor.current
                        )
                    }
                    // Keep Screen On button
                    IconButton(onClick = { keepScreenOn = !keepScreenOn }, enabled = !isLocked) {
                        Icon(
                            imageVector = if (keepScreenOn) Icons.Filled.Lightbulb else Icons.Outlined.Lightbulb,
                            contentDescription = "Toggle Keep Screen On",
                            tint = if (keepScreenOn) MaterialTheme.colorScheme.primary else LocalContentColor.current
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = appBarColor
                )
            )
        },
        modifier = modifier
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            // Elegant animated full-width warning banner when locked
            AnimatedVisibility(
                visible = isLocked,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Lock,
                            contentDescription = "Locked",
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Touches Locked — Tap lock icon in top-right to unlock",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                // WebView payment screen
                AndroidView(
                    factory = { ctx ->
                        WebView(ctx).apply {
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )
                            webViewClient = WebViewClient()
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            loadUrl("http://192.168.49.1:5555")
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )

                // Transparent overlay to consume touches when locked (QR code remains 100% scannable)
                if (isLocked) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Transparent)
                            .pointerInput(Unit) {
                                detectTapGestures(
                                    onTap = {
                                        showLockFeedback = true
                                    }
                                )
                            }
                    )
                }

                // Frosted glass capsule floating in the center of the screen upon tapping screen
                // Use fully-qualified class name to resolve Kotlin compiler ColumnScope resolution conflict inside BoxScope
                androidx.compose.animation.AnimatedVisibility(
                    visible = isLocked && showLockFeedback,
                    enter = fadeIn(),
                    exit = fadeOut()
                ) {
                    Surface(
                        color = Color.Black.copy(alpha = 0.75f),
                        shape = RoundedCornerShape(24.dp),
                        tonalElevation = 8.dp
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Lock,
                                contentDescription = "Locked icon",
                                tint = Color.White,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Screen is locked",
                                color = Color.White,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }
    }
}

// Extension function to find activity in Composable context
fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
