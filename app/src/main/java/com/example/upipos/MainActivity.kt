package com.example.upipos

import android.content.Context
import android.content.SharedPreferences
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import com.example.upipos.connectivity.WhatsAppGatewayManager
import com.example.upipos.theme.UPIPOSTheme

class MainActivity : ComponentActivity(), SharedPreferences.OnSharedPreferenceChangeListener {
  
  private lateinit var sharedPrefs: SharedPreferences

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)

    sharedPrefs = getSharedPreferences("UpiPosHotspotPrefs", Context.MODE_PRIVATE)
    sharedPrefs.registerOnSharedPreferenceChangeListener(this)
    updateKeepScreenOnFlag()

    // Pre-start Node.js WhatsApp Gateway engine in background on app launch
    WhatsAppGatewayManager.getInstance(applicationContext).startGateway()

    enableEdgeToEdge()
    setContent {
      UPIPOSTheme { Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { MainNavigation() } }
    }
  }

  override fun onDestroy() {
    super.onDestroy()
    sharedPrefs.unregisterOnSharedPreferenceChangeListener(this)
  }

  override fun onSharedPreferenceChanged(prefs: SharedPreferences?, key: String?) {
    if (key == "keep_screen_on") {
      updateKeepScreenOnFlag()
    }
  }

  private fun updateKeepScreenOnFlag() {
    val keepOn = sharedPrefs.getBoolean("keep_screen_on", false)
    if (keepOn) {
      window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    } else {
      window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
  }
}
