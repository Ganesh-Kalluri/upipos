package com.example.upipos.connectivity

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient

class WhatsAppWebNativeEngine(
    private val context: Context,
    private val onQrCodeReady: (String) -> Unit,
    private val onConnected: (String) -> Unit
) {
    companion object {
        private const val TAG = "WhatsAppWebNativeEngine"
    }

    private var webView: WebView? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    @SuppressLint("SetJavaScriptEnabled")
    fun start() {
        mainHandler.post {
            if (webView != null) return@post

            val view = WebView(context).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.databaseEnabled = true
                settings.useWideViewPort = true
                settings.loadWithOverviewMode = true
                settings.userAgentString = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.0.0 Safari/537.36"

                addJavascriptInterface(object {
                    @JavascriptInterface
                    fun passQrCode(qr: String) {
                        Log.i(TAG, "Native QR payload extracted: ${qr.take(20)}...")
                        onQrCodeReady(qr)
                    }

                    @JavascriptInterface
                    fun passConnected(userJid: String) {
                        Log.i(TAG, "Native Session Connected: $userJid")
                        onConnected(userJid)
                    }
                }, "AndroidBridge")

                webViewClient = object : WebViewClient() {
                    override fun onPageFinished(v: WebView?, url: String?) {
                        super.onPageFinished(v, url)
                        Log.i(TAG, "WhatsApp Web loaded: $url")
                        
                        // Inject QR payload & Connection state extractor
                        v?.evaluateJavascript("""
                            (function() {
                                if (window.qrMonitorActive) return;
                                window.qrMonitorActive = true;
                                
                                setInterval(function() {
                                    try {
                                        var qrContainer = document.querySelector('div[data-ref]');
                                        if (qrContainer) {
                                            var ref = qrContainer.getAttribute('data-ref');
                                            if (ref) AndroidBridge.passQrCode(ref);
                                        } else {
                                            var canvas = document.querySelector('canvas');
                                            if (canvas && canvas.parentElement) {
                                                var parentRef = canvas.parentElement.getAttribute('data-ref');
                                                if (parentRef) AndroidBridge.passQrCode(parentRef);
                                            }
                                        }
                                        
                                        var mainEl = document.querySelector('#app') || document.querySelector('body');
                                        if (mainEl && (document.querySelector('header') || document.querySelector('div[data-icon="chat"]'))) {
                                            AndroidBridge.passConnected("WhatsApp Web Active");
                                        }
                                    } catch(e) {}
                                }, 1000);
                            })();
                        """.trimIndent(), null)
                    }
                }
            }

            webView = view
            view.loadUrl("https://web.whatsapp.net")
        }
    }

    fun stop() {
        mainHandler.post {
            webView?.stopLoading()
            webView?.destroy()
            webView = null
        }
    }
}
