package com.example.upipos

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.ui.NavDisplay
import com.example.upipos.ui.main.MainScreen
import com.example.upipos.ui.settings.SettingsScreen
import com.example.upipos.ui.connectivity.ConnectivityScreen
import com.example.upipos.ui.connectivity.HotspotSettingsScreen
import com.example.upipos.ui.connectivity.VpnClientScreen
import com.example.upipos.ui.connectivity.CustomerTerminalDisplayScreen
import com.example.upipos.ui.whatsapp.WhatsAppGatewayScreen

@Composable
fun MainNavigation() {
  val backStack = rememberNavBackStack(Main)

  NavDisplay(
    backStack = backStack,
    onBack = { backStack.removeLastOrNull() },
    entryProvider =
      entryProvider {
        entry<Main> {
          MainScreen(
            onNavigateToSettings = { backStack.add(Settings) },
            onNavigateToConnectivity = { backStack.add(Connectivity) },
            modifier = Modifier.safeDrawingPadding().padding(16.dp)
          )
        }
        entry<Settings> {
          SettingsScreen(
            onBack = { backStack.removeLastOrNull() },
            modifier = Modifier.safeDrawingPadding().padding(16.dp)
          )
        }
        entry<Connectivity> {
          ConnectivityScreen(
            onNavigateToHotspotSettings = { backStack.add(HotspotSettings) },
            onNavigateToVpnClient = { backStack.add(VpnClient) },
            onNavigateToCustomerTerminal = { backStack.add(CustomerTerminalDisplay) },
            onNavigateToWhatsAppGateway = { backStack.add(WhatsAppGateway) },
            onBack = { backStack.removeLastOrNull() },
            modifier = Modifier.safeDrawingPadding().padding(16.dp)
          )
        }
        entry<HotspotSettings> {
          HotspotSettingsScreen(
            onBack = { backStack.removeLastOrNull() },
            modifier = Modifier.safeDrawingPadding().padding(16.dp)
          )
        }
        entry<VpnClient> {
          VpnClientScreen(
            onBack = { backStack.removeLastOrNull() },
            modifier = Modifier.safeDrawingPadding().padding(16.dp)
          )
        }
        entry<CustomerTerminalDisplay> {
          CustomerTerminalDisplayScreen(
            onBack = { backStack.removeLastOrNull() },
            modifier = Modifier.safeDrawingPadding().padding(16.dp)
          )
        }
        entry<WhatsAppGateway> {
          WhatsAppGatewayScreen(
            onBack = { backStack.removeLastOrNull() },
            modifier = Modifier.safeDrawingPadding().padding(16.dp)
          )
        }
      },
  )
}
