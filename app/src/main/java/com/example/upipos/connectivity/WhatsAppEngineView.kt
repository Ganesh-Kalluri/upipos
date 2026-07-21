package com.example.upipos.connectivity

import android.content.Context
import android.util.AttributeSet
import android.webkit.WebView

class WhatsAppEngineView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : WebView(context, attrs, defStyleAttr) {

    fun reloadEngine() {}
    fun sendMessage(to: String, text: String) {}
}
