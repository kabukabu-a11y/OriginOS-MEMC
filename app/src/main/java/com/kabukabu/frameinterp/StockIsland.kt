package com.kabukabu.frameinterp

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.graphics.drawable.Icon
import android.os.Bundle

/**
 * Stock OriginOS island ("Super Island") via notification.superx.* extras.
 * Protocol reverse-engineered by CunnyPlayground (originos-experimental),
 * as documented/ported by cameleonnbss/originos-toolkit (docs/ORIGINISLAND.md).
 */
object StockIsland {
    private const val CHANNEL = "originisland"
    private const val ID = 3001

    fun show(context: Context, title: String, content: String) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "島表示", NotificationManager.IMPORTANCE_DEFAULT).apply {
                setSound(null, null)
                enableVibration(false)
            }
        )
        registerScene(context)
        val bmp = android.graphics.Bitmap.createBitmap(96, 96, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bmp)
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.rgb(0, 150, 136)
        }
        canvas.drawCircle(48f, 48f, 44f, paint)
        paint.color = android.graphics.Color.WHITE
        paint.textSize = 44f
        paint.textAlign = android.graphics.Paint.Align.CENTER
        paint.typeface = android.graphics.Typeface.DEFAULT_BOLD
        canvas.drawText("M", 48f, 64f, paint)
        val icon = Icon.createWithBitmap(bmp)
        val n = Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(content)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setCategory(Notification.CATEGORY_STATUS)
            .addExtras(extras(title, content, icon))
            .build()
        try { nm.notify(ID, n) } catch (_: Exception) {}
    }

    fun hide(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        try {
            val end = Bundle().apply { putInt("notification.superx.operation", 2) }
            val n = Notification.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_notification)
                .addExtras(end)
                .build()
            nm.notify(ID, n)
        } catch (_: Exception) {}
        nm.cancel(ID)
    }

    private fun extras(title: String, content: String, icon: Icon): Bundle {
        val out = Bundle()
        out.putInt("notification.superx.operation", 0)
        out.putBoolean("notification.superx.showNotify", true)
        out.putInt("notification.superx.template", 1)
        out.putString("notification.superx.scene", "TRAIN")
        out.putInt("notification.superx.changedRecord", 0)

        out.putBundle("notification.superx.baseInfos", Bundle().apply {
            putCharSequence("notification.superx.baseInfos.title", title)
            putCharSequence("notification.superx.baseInfos.content", content)
            putParcelable("notification.superx.baseInfos.icon", icon)
        })
        out.putBundle("notification.superx.capsule", Bundle().apply {
            putInt("notification.superx.capsule.state", 1)
            putCharSequence("notification.superx.capsule.content", title)
            putParcelable("notification.superx.capsule.icon", icon)
        })
        out.putBundle("notification.superx.infos", Bundle().apply {
            putString("notification.superx.infos.describe", title)
            putString("notification.superx.infos.coreInfo", content)
            putParcelable("notification.superx.infos.image", icon)
        })
        out.putBundle("notification.superx.shortInfos", Bundle().apply {
            putString("notification.superx.shortInfos.describeShort", title)
            putString("notification.superx.shortInfos.coreInfoShort", content)
            putParcelable("notification.superx.shortInfos.image", icon)
        })
        out.putBundle("notification.superx.island", Bundle().apply {
            putInt("island.superx.leftTemplate", 1)
            putInt("island.superx.rightTemplate", 6)
            putBundle("island.superx.leftInfo", Bundle().apply {
                putString("island.superx.leftInfo.content", title)
                putParcelable("island.superx.leftInfo.icon", icon)
            })
            putBundle("island.superx.rightInfo", Bundle().apply {
                putString("island.superx.rightInfo.capsuleContent", content)
                putInt("island.superx.rightInfo.capsuleBgColor", 0xFF80CBC4.toInt())
            })
        })
        return out
    }

    private fun registerScene(context: Context) {
        try {
            val method = NotificationManager::class.java.getMethod(
                "setSuperXInfosSceneList",
                MutableList::class.java, MutableList::class.java,
                MutableList::class.java, MutableList::class.java
            )
            method.invoke(
                context.getSystemService(Context.NOTIFICATION_SERVICE),
                arrayListOf("TRAIN"), arrayListOf("true"),
                arrayListOf(context.packageName), arrayListOf("true")
            )
        } catch (_: Exception) {}
    }
}
