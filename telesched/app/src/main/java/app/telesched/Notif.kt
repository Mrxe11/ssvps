package app.telesched

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat

object Notif {
    const val CH_DONE = "done"
    const val CH_SVC = "svc"

    fun ensure(c: Context) {
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = c.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(CH_DONE, "انتهاء الجدولة", NotificationManager.IMPORTANCE_HIGH))
            nm.createNotificationChannel(NotificationChannel(CH_SVC, "الفقاعة العائمة", NotificationManager.IMPORTANCE_LOW))
        }
    }

    fun done(c: Context, j: SchedJob) {
        ensure(c)
        if (Build.VERSION.SDK_INT >= 33 &&
            c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val snippet = j.text.take(60)
        val n = NotificationCompat.Builder(c, CH_DONE)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle("انتهت الجدولة ✅")
            .setContentText("«$snippet» — ${j.chats.size} محادثة × ${j.count} مرة")
            .setStyle(NotificationCompat.BigTextStyle().bigText("«$snippet»\n${j.chats.joinToString("، ") { it.title }}"))
            .setAutoCancel(true)
            .build()
        c.getSystemService(NotificationManager::class.java).notify(j.id.hashCode(), n)
    }
}
