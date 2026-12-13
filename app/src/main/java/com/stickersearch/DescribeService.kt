package com.stickersearch

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder

/**
 * Keeps the app alive while [DescribeJob] runs, so Android doesn't freeze it when the user
 * switches apps. Shows the progress in a notification with a Stop button.
 */
class DescribeService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            DescribeJob.stop.set(true)
            return START_NOT_STICKY
        }
        startForeground(ID_PROGRESS, progress(this, DescribeJob.work), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        if (DescribeJob.work == null) stopSelf() // already finished
        return START_NOT_STICKY
    }

    companion object {
        private const val CHANNEL = "describe"
        private const val ID_PROGRESS = 1
        private const val ID_DONE = 2
        private const val ACTION_STOP = "com.stickersearch.STOP_DESCRIBE"

        private fun channel(ctx: Context): NotificationManager {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL) == null) {
                nm.createNotificationChannel(NotificationChannel(CHANNEL, "Describing stickers", NotificationManager.IMPORTANCE_LOW))
            }
            return nm
        }

        private fun openApp(ctx: Context): PendingIntent = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        private fun progress(ctx: Context, w: Work?): Notification {
            channel(ctx)
            val stop = PendingIntent.getService(
                ctx, 1, Intent(ctx, DescribeService::class.java).setAction(ACTION_STOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            return Notification.Builder(ctx, CHANNEL)
                .setSmallIcon(R.drawable.ic_search)
                .setContentTitle(w?.title ?: "Describing stickers")
                .setContentText(if (w == null) "" else "${w.done} of ${w.total}")
                .setProgress(w?.total ?: 0, w?.done ?: 0, w == null)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(openApp(ctx))
                .addAction(Notification.Action.Builder(null, "Stop", stop).build())
                .build()
        }

        /** Updates the notification; when the job has ended, removes it and shows the result. */
        fun show(ctx: Context, w: Work?, msg: String?) {
            val nm = channel(ctx)
            if (w != null) {
                nm.notify(ID_PROGRESS, progress(ctx, w))
                return
            }
            ctx.stopService(Intent(ctx, DescribeService::class.java))
            nm.cancel(ID_PROGRESS)
            if (msg != null) nm.notify(
                ID_DONE,
                Notification.Builder(ctx, CHANNEL)
                    .setSmallIcon(R.drawable.ic_search)
                    .setContentTitle("Sticker Search")
                    .setContentText(msg)
                    .setStyle(Notification.BigTextStyle().bigText(msg))
                    .setAutoCancel(true)
                    .setContentIntent(openApp(ctx))
                    .build(),
            )
        }
    }
}
