package fr.husi.bg

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.TrafficStats
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.os.SystemClock
import android.util.Log
import java.io.File

object VpnTrafficProbe {
    private const val TAG = "VpnTrafficProbe"
    private const val INTERVAL_MS = 500L
    private const val MAX_SAMPLES = 240

    private val samples = ArrayDeque<String>()
    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private var receiver: BroadcastReceiver? = null
    private var appContext: Context? = null
    private var screenOffElapsed: Long = -1L

    @Synchronized
    fun start(context: Context) {
        if (thread != null) return
        appContext = context.applicationContext
        val ht = HandlerThread("VpnTrafficProbe").apply { start() }
        thread = ht
        handler = Handler(ht.looper)
        val br = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                when (intent.action) {
                    Intent.ACTION_SCREEN_OFF -> {
                        screenOffElapsed = SystemClock.elapsedRealtime()
                        add("screen_off")
                    }
                    Intent.ACTION_SCREEN_ON -> {
                        add("screen_on")
                        dump("screen_on")
                    }
                }
            }
        }
        receiver = br
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        if (Build.VERSION.SDK_INT >= 33) {
            context.registerReceiver(br, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            context.registerReceiver(br, filter)
        }
        add("start")
        schedule()
    }

    @Synchronized
    fun stop() {
        dump("stop")
        handler?.removeCallbacksAndMessages(null)
        receiver?.let { runCatching { appContext?.unregisterReceiver(it) } }
        receiver = null
        thread?.quitSafely()
        thread = null
        handler = null
        appContext = null
    }

    private fun schedule() {
        handler?.postDelayed({
            add("sample")
            schedule()
        }, INTERVAL_MS)
    }

    @Synchronized
    private fun add(label: String) {
        val uid = Process.myUid()
        val line = "$label t=${SystemClock.elapsedRealtime()} uid=$uid " +
            "rx=${TrafficStats.getUidRxBytes(uid)} tx=${TrafficStats.getUidTxBytes(uid)} " +
            "rxPackets=${TrafficStats.getUidRxPackets(uid)} txPackets=${TrafficStats.getUidTxPackets(uid)} " +
            "screenOffT=$screenOffElapsed"
        samples.addLast(line)
        while (samples.size > MAX_SAMPLES) samples.removeFirst()
    }

    @Synchronized
    private fun dump(reason: String) {
        val lines = samples.toList()
        Log.i(TAG, "dump reason=$reason count=${lines.size}")
        lines.forEach { Log.i(TAG, it) }
        runCatching {
            val dir = appContext?.getExternalFilesDir(null) ?: return
            val file = File(dir, "traffic-probe-${System.currentTimeMillis()}.log")
            file.writeText(lines.joinToString("\n"))
            Log.i(TAG, "dump file=${file.absolutePath}")
        }
    }
}
