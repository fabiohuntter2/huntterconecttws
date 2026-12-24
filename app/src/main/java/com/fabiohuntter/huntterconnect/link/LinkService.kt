package com.fabiohuntter.huntterconnect.link

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.media.projection.MediaProjectionManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import com.fabiohuntter.huntterconnect.HuntterApp
import com.fabiohuntter.huntterconnect.MainActivity
import com.fabiohuntter.huntterconnect.R

/** Mantem o som e o Modo Link funcionando com a tela apagada. */
class LinkService : Service() {
    private val hub get() = (application as HuntterApp).hub
    private var cpu: PowerManager.WakeLock? = null
    private var wifi: WifiManager.WifiLock? = null

    override fun onCreate() { super.onCreate(); running = true }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { hub.controller.stop(); hub.node.stop(); sync(this); return START_NOT_STICKY }
        val capture = intent?.action == ACTION_CAPTURE
        // O Android exige chamar startForeground sempre que o servico e iniciado, mesmo que va parar em seguida.
        try { showNotification(capture || hub.controller.play.value.source == SourceKind.CAPTURE) } catch (e: Exception) {
            hub.message("O Android não permitiu manter o som em segundo plano: ${e.message}")
            stopSelf(); return START_NOT_STICKY
        }
        if (capture && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) startCapture(intent)
        if (!needed()) { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(); return START_NOT_STICKY }
        acquireLocks()
        return START_NOT_STICKY
    }

    private fun needed() = hub.node.state.value.on || hub.controller.play.value.source != null

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.Q)
    @Suppress("DEPRECATION")
    private fun startCapture(intent: Intent) {
        val data = intent.getParcelableExtra<Intent>(EXTRA_DATA) ?: return
        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val projection = runCatching { manager.getMediaProjection(android.app.Activity.RESULT_OK, data) }.getOrNull()
        if (projection == null) hub.message("O Android não autorizou a captura.") else hub.controller.playCapture(projection)
    }

    private fun showNotification(capture: Boolean) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Som e Modo Link", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, LinkService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        val text = listOfNotNull(
            "Transmitindo som".takeIf { hub.controller.play.value.source != null || capture },
            "Modo Link ligado".takeIf { hub.node.state.value.on },
        ).joinToString(" • ").ifEmpty { "Encerrando…" }
        val notification = Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_link).setContentTitle("HUNTTER CONNECT").setContentText(text)
            .setContentIntent(open).setOngoing(true)
            .addAction(Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_stop), "Parar", stop).build())
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val type = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK or if (capture) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION else 0
            startForeground(1, notification, type)
        } else startForeground(1, notification)
    }

    @Suppress("DEPRECATION")
    private fun acquireLocks() {
        if (cpu != null) return
        cpu = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "huntter:som").apply { setReferenceCounted(false); acquire() }
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else WifiManager.WIFI_MODE_FULL_HIGH_PERF
        wifi = (applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager)?.createWifiLock(mode, "huntter:som")?.apply { setReferenceCounted(false); acquire() }
    }

    override fun onDestroy() {
        running = false
        cpu?.release(); wifi?.release()
        super.onDestroy()
    }

    companion object {
        @Volatile private var running = false
        private const val CHANNEL = "som"
        private const val ACTION_STOP = "parar"
        private const val ACTION_CAPTURE = "capturar"
        private const val EXTRA_DATA = "data"

        /** Liga, atualiza ou desliga o servico conforme o que esta ativo. */
        fun sync(context: Context) {
            val hub = (context.applicationContext as HuntterApp).hub
            val intent = Intent(context, LinkService::class.java)
            if (hub.node.state.value.on || hub.controller.play.value.source != null) {
                try { context.startForegroundService(intent) } catch (_: IllegalStateException) { /* em segundo plano o Android nao deixa iniciar; o servico ja ativo continua */ }
            } else if (running) context.startService(intent) // onStartCommand ve que nao ha mais nada ativo e encerra
        }

        fun capture(context: Context, data: Intent) {
            context.startForegroundService(Intent(context, LinkService::class.java).setAction(ACTION_CAPTURE).putExtra(EXTRA_DATA, data))
        }
    }
}
