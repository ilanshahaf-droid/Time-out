package com.ilan.timeout

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.media.AudioAttributes
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.telephony.TelephonyManager
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

fun hhmm(t: Long): String = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(t))

fun digits(s: String) = s.filter { it.isDigit() }.takeLast(9)

fun appLabel(c: Context, pkg: String): String = try {
    val pm = c.packageManager; pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
} catch (_: Throwable) { pkg }

// ======================= notifications we post =======================
object Notif {
    private const val STATUS_ID = 10
    private const val SUMMARY_ID = 11

    private fun nm(c: Context) = c.getSystemService(NotificationManager::class.java)

    private fun ensure(c: Context, id: String, name: String, imp: Int) {
        val nm = nm(c)
        if (nm.getNotificationChannel(id) == null) nm.createNotificationChannel(NotificationChannel(id, name, imp).apply {
            if (imp <= NotificationManager.IMPORTANCE_LOW) setShowBadge(false)
        })
    }

    /** Channel for alerts that pass through the quiet time. It must be allowed to bypass "do not disturb",
     *  which Android only honours if the app already has DND access when the channel is created. */
    fun passChannel(c: Context): String {
        val nm = nm(c)
        val p = Store.prefs(c)
        try { nm.notificationChannels.filter { it.id.startsWith("pass_") }.forEach { nm.deleteNotificationChannel(it.id) } } catch (_: Throwable) {}
        var n = p.getInt("passCh", 1)
        var id = "passq_$n"
        val ch = nm.getNotificationChannel(id)
        if (ch != null && !ch.canBypassDnd() && nm.isNotificationPolicyAccessGranted) {
            nm.deleteNotificationChannel(id); n++; id = "passq_$n"; p.edit().putInt("passCh", n).apply()
        }
        if (nm.getNotificationChannel(id) == null) {
            // Silent channel: the sound and vibration are played by the app, as chosen for each mode.
            nm.createNotificationChannel(NotificationChannel(id, "התראות שעוברות את פסק הזמן", NotificationManager.IMPORTANCE_HIGH).apply {
                setBypassDnd(true); setSound(null, null); enableVibration(false)
            })
        }
        return id
    }

    fun bypassOk(c: Context): Boolean = nm(c).getNotificationChannel(passChannel(c))?.canBypassDnd() == true

    private fun openApp(c: Context, screen: String? = null): PendingIntent {
        val i = Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        if (screen != null) i.putExtra("screen", screen)
        return PendingIntent.getActivity(c, if (screen == null) 0 else 1, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    private fun action(c: Context, act: String, code: Int) = PendingIntent.getBroadcast(c, code,
        Intent(c, ActionReceiver::class.java).setAction(act), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    fun status(c: Context, a: Active, noAccess: Boolean = false) {
        ensure(c, "status", "פסק זמן פעיל", NotificationManager.IMPORTANCE_LOW)
        val b = Notification.Builder(c, "status")
            .setSmallIcon(R.drawable.ic_stat)
            .setOngoing(true).setOnlyAlertOnce(true).setShowWhen(false)
            .setContentIntent(openApp(c))
        if (noAccess) {
            b.setContentTitle("${a.mode.emoji} ${a.mode.name} – לא הופעל")
                .setContentText("צריך לאשר לאפליקציה גישה ל'נא לא להפריע'")
        } else {
            b.setContentTitle("${a.mode.emoji} ${a.mode.name} · " + if (a.open) "עד שתכבה" else "עד ${hhmm(a.end)}")
                .setContentText(a.source)
                .addAction(Notification.Action.Builder(null as Icon?, "סיים עכשיו", action(c, ActionReceiver.END, 1)).build())
            if (!a.open) b.addAction(Notification.Action.Builder(null as Icon?, "עוד 15 דק'", action(c, ActionReceiver.PLUS, 2)).build())
        }
        try { nm(c).notify(STATUS_ID, b.build()) } catch (_: Throwable) {}
    }

    fun cancelStatus(c: Context) = nm(c).cancel(STATUS_ID)

    fun summary(c: Context, m: Mode?) {
        val held = Store.held(c)
        if (held.isEmpty()) return
        ensure(c, "summary", "סיכום אחרי פסק זמן", NotificationManager.IMPORTANCE_DEFAULT)
        val byApp = held.groupBy { it.pkg }.entries.sortedByDescending { it.value.size }
            .joinToString(" · ") { appLabel(c, it.key) + " " + it.value.size }
        val b = Notification.Builder(c, "summary")
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("${m?.emoji ?: "⏸"} ${m?.name ?: "פסק זמן"} הסתיים · ${held.size} התראות חיכו לך")
            .setContentText(byApp)
            .setStyle(Notification.BigTextStyle().bigText(byApp))
            .setAutoCancel(true)
            .setContentIntent(openApp(c, "missed"))
        try { nm(c).notify(SUMMARY_ID, b.build()) } catch (_: Throwable) {}
    }

    fun pass(c: Context, m: Mode, sbn: StatusBarNotification, title: String, text: String, why: String) {
        val label = appLabel(c, sbn.packageName)
        val b = Notification.Builder(c, passChannel(c))
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(title.ifBlank { label })
            .setContentText(text)
            .setSubText("$label · עבר: $why")
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setCategory(Notification.CATEGORY_MESSAGE)
            .setAutoCancel(true)
            .setContentIntent(sbn.notification.contentIntent ?: openApp(c))
        try { nm(c).notify(1000 + (sbn.key.hashCode() and 0xFFFFF), b.build()) } catch (_: Throwable) {}
        Ring.beep(c, m.passSound, m.passVibrate)
    }
}

// ======================= ringing for allowed callers =======================
object Ring {
    private var tone: Ringtone? = null
    private val h = Handler(Looper.getMainLooper())

    private fun vib(c: Context): Vibrator? = c.getSystemService(Vibrator::class.java)

    private val alarmAttrs = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ALARM)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()

    fun play(c: Context, sound: Boolean = true, vibrate: Boolean = true) {
        stop()
        if (sound) try {
            val uri = RingtoneManager.getActualDefaultRingtoneUri(c, RingtoneManager.TYPE_RINGTONE)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            val r = RingtoneManager.getRingtone(c, uri) ?: return
            r.audioAttributes = alarmAttrs
            r.isLooping = true
            r.play(); tone = r
        } catch (_: Throwable) {}
        if (vibrate) try { vib(c)?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 900, 700), 0)) } catch (_: Throwable) {}
        h.postDelayed({ stop(c) }, 60_000)
    }

    fun stop(c: Context? = null) {
        h.removeCallbacksAndMessages(null)
        try { tone?.stop() } catch (_: Throwable) {}
        tone = null
        if (c != null) try { vib(c)?.cancel() } catch (_: Throwable) {}
    }

    fun beep(c: Context, sound: Boolean = true, vibrate: Boolean = true) {
        if (sound) try {
            val r = RingtoneManager.getRingtone(c, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)) ?: return
            r.audioAttributes = alarmAttrs
            r.play()
        } catch (_: Throwable) {}
        if (vibrate) try { vib(c)?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 300, 150, 300), -1)) } catch (_: Throwable) {}
    }
}

/** Who may get through during the current quiet time. */
object Allow {
    fun people(c: Context, m: Mode) = Store.always(c) + m.people

    fun personByNumber(c: Context, m: Mode, number: String): Person? {
        val d = digits(number); if (d.length < 7) return null
        return people(c, m).firstOrNull { digits(it.number) == d }
    }

    fun isContact(c: Context, number: String): Boolean = try {
        val uri = android.net.Uri.withAppendedPath(android.provider.ContactsContract.PhoneLookup.CONTENT_FILTER_URI, android.net.Uri.encode(number))
        c.contentResolver.query(uri, arrayOf(android.provider.ContactsContract.PhoneLookup._ID), null, null, null)?.use { it.count > 0 } ?: false
    } catch (_: Throwable) { false }

    /** Decides whether an incoming call should ring. prevCall = when this number last called (0 = never). */
    fun callRings(c: Context, m: Mode, number: String, now: Long, prevCall: Long): Boolean {
        fun again(min: Int) = prevCall > 0 && now - prevCall <= min * MIN
        return if (personByNumber(c, m, number) != null) when (m.vipCalls) {
            Calls.ALWAYS -> true
            Calls.SECOND -> again(m.vipCallMin)
            else -> false
        } else when (m.otherCalls) {
            Calls.CONTACTS -> isContact(c, number)
            Calls.SECOND -> again(m.otherCallMin)
            else -> false // EVERYONE is handled by the system itself
        }
    }

    fun urgentWord(m: Mode, title: String, text: String): String? {
        val hay = "$title\n$text"
        return m.passWords.map { it.trim() }.firstOrNull { it.isNotEmpty() && hay.contains(it, ignoreCase = true) }
    }
}

class CallReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        when (i.getStringExtra(TelephonyManager.EXTRA_STATE)) {
            TelephonyManager.EXTRA_STATE_RINGING -> {
                @Suppress("DEPRECATION")
                val num = i.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER) ?: return
                val d = digits(num); if (d.isEmpty()) return
                val p = Store.prefs(c)
                val now = System.currentTimeMillis()
                val prev = p.getLong("call_$d", 0)
                if (now - prev < 30_000) return // same call reported twice
                p.edit().putLong("call_$d", now).apply()
                val m = Store.mode(c, p.getString("sessMode", null)) ?: return
                when (Quiet.of(m)) {
                    Quiet.NORMAL -> return // the phone rings normally anyway
                    Quiet.VIBRATE -> {
                        // every call vibrates already; allowed callers also ring, if chosen
                        if (m.passSound && Allow.callRings(c, m, num, now, prev)) Ring.play(c.applicationContext, true, false)
                    }
                    Quiet.SILENT -> {
                        val nm = c.getSystemService(NotificationManager::class.java)
                        if (nm.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_ALL) return
                        if (m.otherCalls == Calls.EVERYONE) return // the system already lets every call ring
                        if (Allow.callRings(c, m, num, now, prev)) Ring.play(c.applicationContext, m.passSound, m.passVibrate)
                    }
                }
            }
            else -> Ring.stop(c.applicationContext)
        }
    }
}

// ======================= notification listener =======================
class Listener : NotificationListenerService() {
    private val recent = LinkedHashSet<Int>()

    override fun onListenerConnected() { Engine.refresh(this) }

    override fun onInterruptionFilterChanged(interruptionFilter: Int) {
        try { Engine.onFilterChanged(this, interruptionFilter) } catch (_: Throwable) {}
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        try { handle(sbn) } catch (_: Throwable) {}
    }

    private fun handle(sbn: StatusBarNotification) {
        val c: Context = this
        val m = Store.mode(c, Store.prefs(c).getString("sessMode", null)) ?: return
        if (sbn.packageName == packageName) return
        val n = sbn.notification
        if (n.flags and Notification.FLAG_ONGOING_EVENT != 0) return
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        if (n.category == Notification.CATEGORY_CALL || n.category == Notification.CATEGORY_TRANSPORT ||
            n.category == Notification.CATEGORY_PROGRESS || n.category == Notification.CATEGORY_SERVICE) return

        val dnd = getSystemService(NotificationManager::class.java).currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL
        // Already let through by "do not disturb"? Then leave it alone.
        if (dnd) {
            val r = NotificationListenerService.Ranking()
            if (currentRanking.getRanking(sbn.key, r) && r.matchesInterruptionFilter()) return
        }

        val ex = n.extras
        val title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: ""
        val text = (ex.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: ex.getCharSequence(Notification.EXTRA_TEXT))?.toString() ?: ""
        if (title.isBlank() && text.isBlank()) return

        val why = reason(c, m, sbn, title, text)
        if (!dnd) {
            // Vibrate-only mode: the phone already shows and vibrates everything.
            // What is allowed through also gets a sound, if chosen.
            if (why != null && m.passSound && !m.baseSound) {
                val h = (sbn.key + "|" + text).hashCode()
                if (recent.add(h)) { if (recent.size > 80) recent.remove(recent.first()); Ring.beep(c, true, false) }
            } else if (why == null) Store.addHeld(c, Held(sbn.key, sbn.packageName, title, text, sbn.postTime))
            return
        }
        if (why != null) {
            val h = (sbn.key + "|" + text).hashCode()
            if (!recent.add(h)) return
            if (recent.size > 80) recent.remove(recent.first())
            Notif.pass(c, m, sbn, title, text, why)
        } else {
            Store.addHeld(c, Held(sbn.key, sbn.packageName, title, text, sbn.postTime))
        }
    }

    private fun reason(c: Context, m: Mode, sbn: StatusBarNotification, title: String, text: String): String? {
        val people = Allow.people(c, m)
        val tels = ArrayList<String>()
        try {
            @Suppress("DEPRECATION")
            val list = sbn.notification.extras.getParcelableArrayList<android.app.Person>(Notification.EXTRA_PEOPLE_LIST)
            list?.forEach { p -> p.uri?.let { if (it.startsWith("tel:")) tels.add(digits(it)) } }
        } catch (_: Throwable) {}
        val titleDigits = digits(title)
        val word = Allow.urgentWord(m, title, text)
        val person = people.firstOrNull { p ->
            (p.name.trim().length >= 2 && title.contains(p.name.trim(), ignoreCase = true)) ||
                digits(p.number).let { d -> d.length >= 7 && (d in tels || d == titleDigits) }
        }
        if (person != null) return when (m.vipMsgs) {
            Msgs.ALWAYS -> person.name
            Msgs.WORDS -> word?.let { person.name + " · \"" + it + "\"" }
            else -> null
        }
        if (sbn.packageName in m.apps) return appLabel(c, sbn.packageName)
        if (m.otherMsgs != Msgs.NO && word != null) return "\"$word\""
        return null
    }
}

// ======================= receivers =======================
class TickReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) = Engine.refresh(c)
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) = Engine.refresh(c)
}

class ActionReceiver : BroadcastReceiver() {
    companion object {
        const val END = "com.ilan.timeout.END"; const val PLUS = "com.ilan.timeout.PLUS"; const val TOGGLE = "com.ilan.timeout.TOGGLE"
    }
    override fun onReceive(c: Context, i: Intent) {
        when (i.action) {
            END -> Engine.endNow(c)
            PLUS -> Engine.extend(c, 15)
            TOGGLE -> Store.mode(c, i.getStringExtra("mode"))?.let { Engine.toggle(c, it) }
        }
    }
}

// ======================= quick settings tile =======================
class QuickTile : TileService() {
    override fun onStartListening() = render()

    override fun onClick() {
        if (Store.prefs(this).getString("sessMode", null) != null) Engine.endNow(this)
        else {
            val m = Store.mode(this, Store.quickMode(this)) ?: Store.modes(this).firstOrNull() ?: return
            Engine.toggle(this, m)
        }
        render()
    }

    private fun render() {
        val t = qsTile ?: return
        val p = Store.prefs(this)
        val m = Store.mode(this, p.getString("sessMode", null))
        if (m != null) {
            t.state = Tile.STATE_ACTIVE
            t.label = "${m.emoji} ${m.name}"
            if (Build.VERSION.SDK_INT >= 29) t.subtitle = if (p.getBoolean("manualOpen", false) && p.getString("manualId", null) == m.id) "עד שתכבה" else "עד " + hhmm(p.getLong("sessEnd", 0))
        } else {
            val q = Store.mode(this, Store.quickMode(this))
            t.state = Tile.STATE_INACTIVE
            t.label = "פסק זמן"
            if (Build.VERSION.SDK_INT >= 29) t.subtitle = q?.let { if (it.quickMinutes == 0) it.name else "${it.name} · ${it.quickMinutes} דק'" } ?: ""
        }
        t.updateTile()
    }

    companion object {
        fun update(c: Context) {
            try { requestListeningState(c, ComponentName(c, QuickTile::class.java)) } catch (_: Throwable) {}
        }
    }
}
