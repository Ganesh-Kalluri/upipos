package com.example.upipos

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

@Serializable data object Main : NavKey
@Serializable data object Settings : NavKey
@Serializable data object Connectivity : NavKey
@Serializable data object HotspotSettings : NavKey
@Serializable data object VpnClient : NavKey
@Serializable data object CustomerTerminalDisplay : NavKey
@Serializable data object WhatsAppGateway : NavKey
