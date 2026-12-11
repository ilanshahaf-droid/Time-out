package com.ilan.timeout

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews

/** Home-screen widget: one tap turns a mode on, another tap turns it off. Manual modes come first. */
class ModesWidget : AppWidgetProvider() {
    override fun onUpdate(c: Context, mgr: AppWidgetManager, ids: IntArray) {
        try { mgr.updateAppWidget(ids, build(c)) } catch (_: Throwable) {}
    }

    companion object {
        private val SLOTS = intArrayOf(R.id.slot0, R.id.slot1, R.id.slot2, R.id.slot3)
        private val NAMES = intArrayOf(R.id.name0, R.id.name1, R.id.name2, R.id.name3)
        private val STATES = intArrayOf(R.id.state0, R.id.state1, R.id.state2, R.id.state3)

        fun refresh(c: Context) {
            try {
                val mgr = AppWidgetManager.getInstance(c)
                val ids = mgr.getAppWidgetIds(ComponentName(c, ModesWidget::class.java))
                if (ids.isNotEmpty()) mgr.updateAppWidget(ids, build(c))
            } catch (_: Throwable) {}
        }

        private fun build(c: Context): RemoteViews {
            val v = RemoteViews(c.packageName, R.layout.widget_modes)
            val p = Store.prefs(c)
            val sess = p.getString("sessMode", null)
            val cur = Store.mode(c, sess)
            val open = p.getBoolean("manualOpen", false) && p.getString("manualId", null) == sess
            v.setTextViewText(R.id.status, if (cur != null)
                "⏸ ${cur.emoji} ${cur.name} פעיל · " + (if (open) "עד שתכבה" else "עד " + hhmm(p.getLong("sessEnd", 0)))
            else "פסק זמן · הכל רגיל")
            val openApp = PendingIntent.getActivity(c, 0,
                Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            v.setOnClickPendingIntent(R.id.status, openApp)

            val modes = Store.modes(c).sortedBy { it.auto }.take(4)
            for (i in 0 until 4) {
                val m = modes.getOrNull(i)
                if (m == null) { v.setViewVisibility(SLOTS[i], View.GONE); continue }
                val on = m.id == sess
                v.setViewVisibility(SLOTS[i], View.VISIBLE)
                v.setTextViewText(NAMES[i], m.emoji + " " + m.name)
                v.setTextViewText(STATES[i], if (on) "פעיל · לכיבוי" else "להפעלה")
                v.setInt(SLOTS[i], "setBackgroundResource", if (on) R.drawable.slot_on else R.drawable.slot_off)
                v.setTextColor(NAMES[i], if (on) 0xFFFFFFFF.toInt() else 0xFF221D38.toInt())
                v.setTextColor(STATES[i], if (on) 0xDDFFFFFF.toInt() else 0xFF6E6886.toInt())
                v.setOnClickPendingIntent(SLOTS[i], PendingIntent.getBroadcast(c, 200 + i,
                    Intent(c, ActionReceiver::class.java).setAction(ActionReceiver.TOGGLE).putExtra("mode", m.id),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            }
            return v
        }
    }
}
