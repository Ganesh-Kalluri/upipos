package com.example.upipos.connectivity

import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.util.Log
import java.io.File
import java.io.FileOutputStream

/**
 * Runs Node.js in a separate OS process (android:process=":node").
 * If Node.js crashes, only this process dies — the main UI stays alive.
 */
class NodeProcessService : Service() {

    companion object {
        private const val TAG = "NodeProcessService"
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Thread {
            startNodeServer()
        }.start()
        return START_STICKY
    }

    private fun startNodeServer() {
        try {
            val waDir = File(filesDir, "whatsapp")
            if (!waDir.exists()) waDir.mkdirs()

            // 1) Extract server.cjs
            val serverFile = File(waDir, "server.cjs")
            assets.open("whatsapp/server.cjs").use { input ->
                FileOutputStream(serverFile).use { output ->
                    input.copyTo(output)
                }
            }
            Log.i(TAG, "Extracted server.cjs (${serverFile.length()} bytes)")

            // 2) Extract runner.cjs
            val runnerFile = File(waDir, "runner.cjs")
            assets.open("whatsapp/runner.cjs").use { input ->
                FileOutputStream(runnerFile).use { output ->
                    input.copyTo(output)
                }
            }
            Log.i(TAG, "Extracted runner.cjs (${runnerFile.length()} bytes)")

            // 3) Load native libraries
            try {
                System.loadLibrary("node")
                Log.i(TAG, "libnode.so loaded OK")
            } catch (e: UnsatisfiedLinkError) {
                Log.e(TAG, "libnode.so FAILED: ${e.message}")
                return
            }

            try {
                System.loadLibrary("node-bridge")
                Log.i(TAG, "libnode-bridge.so loaded OK")
            } catch (e: UnsatisfiedLinkError) {
                Log.e(TAG, "libnode-bridge.so FAILED: ${e.message}")
                return
            }

            // 4) Start Node.js engine with runner.cjs
            Log.i(TAG, "Starting Node.js engine with runner.cjs...")
            val args = arrayOf("node", runnerFile.absolutePath)
            val result = NodeRunner.startNodeWithArguments(args)
            Log.i(TAG, "Node.js exited with code: $result")

        } catch (e: Exception) {
            Log.e(TAG, "NodeProcessService error: ${e.message}", e)
        }
    }
}
