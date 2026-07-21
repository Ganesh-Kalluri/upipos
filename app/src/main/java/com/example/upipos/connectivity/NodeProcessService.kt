package com.example.upipos.connectivity

import android.app.*
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import java.io.File
import java.io.FileOutputStream

/**
 * Runs Node.js in a separate OS process (android:process=":node").
 * Configured as a persistent Foreground Service with stopWithTask="false" and onTaskRemoved
 * auto-restart logic so it continues running even if the app is cleared from Recents.
 */
class NodeProcessService : Service() {

    companion object {
        private const val TAG = "NodeProcessService"
        private const val NOTIFICATION_ID = 999
        private const val CHANNEL_ID = "node_process_channel"
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        startForeground(NOTIFICATION_ID, buildNotification())
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Thread {
            startNodeServer()
        }.start()
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        Log.i(TAG, "App task cleared from Recents — auto-restarting NodeProcessService...")
        try {
            val restartIntent = Intent(applicationContext, NodeProcessService::class.java).apply {
                setPackage(packageName)
            }
            val pendingIntent = PendingIntent.getService(
                this, 1, restartIntent,
                PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_IMMUTABLE
            )
            val alarmManager = getSystemService(Context.ALARM_SERVICE) as AlarmManager
            alarmManager.set(
                AlarmManager.RTC_WAKEUP,
                System.currentTimeMillis() + 1000,
                pendingIntent
            )
        } catch (e: Exception) {
            Log.e(TAG, "Failed to schedule restart onTaskRemoved: ${e.message}")
        }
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

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "WhatsApp Gateway Engine",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Keeps embedded Node.js WhatsApp engine active in background"
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager?.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("WhatsApp Gateway Active")
            .setContentText("Embedded Node.js engine running in background")
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .build()
    }
}
