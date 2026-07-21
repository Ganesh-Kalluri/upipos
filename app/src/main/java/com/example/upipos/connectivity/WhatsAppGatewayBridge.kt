package com.example.upipos.connectivity

import android.webkit.JavascriptInterface

class WhatsAppGatewayBridge {

    @JavascriptInterface
    fun onQrReceived(qr: String) {}

    @JavascriptInterface
    fun onConnected(userJid: String) {}

    @JavascriptInterface
    fun onDisconnected(reason: String) {}

    @JavascriptInterface
    fun onMessageReceived(msgJson: String) {}
}
