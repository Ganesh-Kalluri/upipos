package com.example.upipos.connectivity

import android.content.Context
import android.content.Intent
import android.util.Log

class NodeServerManager private constructor(private val context: Context) {

    companion object {
        private const val TAG = "NodeServerManager"

        @Volatile
        private var INSTANCE: NodeServerManager? = null

        fun getInstance(context: Context): NodeServerManager {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: NodeServerManager(context.applicationContext).also { INSTANCE = it }
            }
        }
    }

    private var isStarted = false
    var nodeLibLoaded = true // Loaded in separate process
    var nodeError: String? = null
        private set

    fun startEmbeddedNodeServer() {
        if (isStarted) return
        isStarted = true

        try {
            // Start Node.js in a SEPARATE process via NodeProcessService
            // If libnode.so crashes, only the :node process dies, not the main UI
            val intent = Intent(context, NodeProcessService::class.java)
            context.startService(intent)
            Log.i(TAG, "Started NodeProcessService in separate :node process")
        } catch (e: Exception) {
            nodeError = "Failed to start Node process: ${e.message}"
            Log.e(TAG, "Failed to start NodeProcessService: ${e.message}", e)
        }
    }
}
