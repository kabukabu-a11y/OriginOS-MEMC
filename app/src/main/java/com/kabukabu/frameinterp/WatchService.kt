package com.kabukabu.frameinterp
import android.app.*
import android.content.Intent
import android.os.IBinder
class WatchService : Service() {
    override fun onBind(i: Intent?): IBinder? = null
    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("fi", "OriginOS-MEMC", NotificationManager.IMPORTANCE_LOW))
        val n = Notification.Builder(this, "fi")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("OriginOS-MEMC 稼働中").build()
        startForeground(2, n)
        return START_STICKY
    }
}
