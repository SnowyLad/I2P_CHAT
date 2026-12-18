package org.i2pchat

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import org.i2pchat.ui.MainActivity

object Notifier {
    const val CH_SERVICE = "service"
    const val CH_MSG = "messages"
    private const val SERVICE_ID = 1

    fun createChannels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_SERVICE, ctx.getString(R.string.channel_service), NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(CH_MSG, ctx.getString(R.string.channel_messages), NotificationManager.IMPORTANCE_HIGH))
    }

    private fun openApp(ctx: Context, conv: Long?): PendingIntent {
        val i = Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK)
        if (conv != null) i.putExtra("conv", conv)
        return PendingIntent.getActivity(ctx, (conv ?: -1L).toInt(), i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    fun service(ctx: Context, state: Engine.Net): Notification {
        val text = when (state) {
            Engine.Net.READY -> R.string.notif_running
            Engine.Net.CONNECTING -> R.string.notif_connecting
            Engine.Net.OFF -> R.string.notif_off
        }
        val stop = PendingIntent.getService(ctx, 0, Intent(ctx, ChatService::class.java).setAction(ChatService.ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(ctx, CH_SERVICE)
            .setSmallIcon(R.drawable.ic_stat).setContentTitle(ctx.getString(R.string.app_name)).setContentText(ctx.getString(text))
            .setOngoing(true).setOnlyAlertOnce(true).setContentIntent(openApp(ctx, null))
            .addAction(0, ctx.getString(R.string.stop_service), stop).build()
    }

    /** Hides message content on the lock screen: only a generic text is shown publicly. */
    fun message(ctx: Context, e: Engine, title: String, text: String, conv: Long) {
        if (e.foreground && e.activeConv == conv) return
        if (!NotificationManagerCompat.from(ctx).areNotificationsEnabled()) return
        val public = NotificationCompat.Builder(ctx, CH_MSG).setSmallIcon(R.drawable.ic_stat).setContentTitle(ctx.getString(R.string.app_name)).setContentText(ctx.getString(R.string.new_message)).build()
        val n = NotificationCompat.Builder(ctx, CH_MSG).setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(title).setContentText(text.take(120)).setAutoCancel(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setPublicVersion(public)
            .setContentIntent(openApp(ctx, conv)).build()
        try { NotificationManagerCompat.from(ctx).notify(1000 + conv.toInt(), n) } catch (_: SecurityException) {}
    }

    fun update(ctx: Context, state: Engine.Net) {
        try { NotificationManagerCompat.from(ctx).notify(SERVICE_ID, service(ctx, state)) } catch (_: SecurityException) {}
    }
    const val ID = SERVICE_ID
}

/** Foreground service: keeps the engine (and therefore the I2P session) alive in the background. */
class ChatService : Service() {
    companion object { const val ACTION_STOP = "org.i2pchat.STOP" }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onCreate() {
        super.onCreate()
        val e = Engine.get(this)
        val n = Notifier.service(this, e.net.value)
        ServiceCompat.startForeground(
            this, Notifier.ID, n,
            if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0,
        )
        e.start()
        e.net.onEach { Notifier.update(this, it) }.launchIn(scope)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            Engine.get(this).stop()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onDestroy() { scope.cancel(); super.onDestroy() }
    override fun onBind(intent: Intent?): IBinder? = null
}
