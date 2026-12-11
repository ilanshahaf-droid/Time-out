package com.ilan.timeout

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationManager
import android.app.NotificationManager.Policy
import android.app.PendingIntent
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.provider.CalendarContract
import org.json.JSONObject
import java.util.Calendar
import kotlin.math.max
import kotlin.math.min

const val MIN = 60_000L

data class Active(val mode: Mode, val start: Long, val end: Long, val source: String, val open: Boolean = false) {
    val manual get() = source == Engine.MANUAL
}

/** What "quiet" means in a mode, for everything that does not get through. */
enum class Quiet {
    SILENT, VIBRATE, NORMAL;
    companion object {
        fun of(m: Mode) = when {
            m.baseSound -> NORMAL
            m.baseVibrate -> VIBRATE
            else -> SILENT
        }
    }
}

data class Next(val mode: Mode, val time: Long, val why: String)

data class Ev(val title: String, val begin: Long, val end: Long, val calId: Long, val busy: Boolean)

object Cal {
    fun hasPerm(c: Context) = c.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    /** Timed (not all-day) event instances from 12h ago to 7 days ahead. */
    fun events(c: Context, now: Long, aheadMs: Long = 36 * 60 * MIN): List<Ev> {
        if (!hasPerm(c)) return emptyList()
        val out = ArrayList<Ev>()
        try {
            val b = CalendarContract.Instances.CONTENT_URI.buildUpon()
            ContentUris.appendId(b, now - 12 * 60 * MIN)
            ContentUris.appendId(b, now + aheadMs)
            val proj = arrayOf(
                CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN, CalendarContract.Instances.END,
                CalendarContract.Instances.CALENDAR_ID, CalendarContract.Instances.AVAILABILITY,
                CalendarContract.Instances.ALL_DAY, CalendarContract.Instances.STATUS,
                CalendarContract.Instances.SELF_ATTENDEE_STATUS)
            c.contentResolver.query(b.build(), proj, null, null, null)?.use { cur ->
                while (cur.moveToNext()) {
                    if (cur.getInt(5) == 1) continue
                    if (cur.getInt(6) == CalendarContract.Instances.STATUS_CANCELED) continue
                    if (cur.getInt(7) == CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED) continue
                    out.add(Ev(cur.getString(0) ?: "", cur.getLong(1), cur.getLong(2), cur.getLong(3),
                        cur.getInt(4) != CalendarContract.Instances.AVAILABILITY_FREE))
                }
            }
        } catch (_: Throwable) {}
        return out
    }

    fun calendars(c: Context): List<Pair<Long, String>> {
        if (!hasPerm(c)) return emptyList()
        val out = ArrayList<Pair<Long, String>>()
        try {
            c.contentResolver.query(CalendarContract.Calendars.CONTENT_URI,
                arrayOf(CalendarContract.Calendars._ID, CalendarContract.Calendars.CALENDAR_DISPLAY_NAME),
                null, null, null)?.use { cur ->
                while (cur.moveToNext()) out.add(cur.getLong(0) to (cur.getString(1) ?: "יומן"))
            }
        } catch (_: Throwable) {}
        return out
    }

    fun matches(m: Mode, e: Ev): Boolean {
        if (m.calendarIds.isNotEmpty() && e.calId !in m.calendarIds) return false
        if (m.busyOnly && !e.busy) return false
        // Without words the calendar is not used at all – "every event" turned out too broad.
        val kws = m.keywords.map { it.trim() }.filter { it.isNotEmpty() }
        return kws.isNotEmpty() && kws.any { e.title.contains(it, ignoreCase = true) }
    }
}

object Engine {
    const val MANUAL = "הופעל ידנית"
    const val BY_HOURS = "לפי שעות קבועות"

    private fun pr(c: Context) = Store.prefs(c)

    // ---------------- user actions ----------------
    /** minutes = 0: on until turned off (with the mode's "at most" as a safety limit, or 12 hours). */
    fun startManual(c: Context, modeId: String, minutes: Int) {
        val now = System.currentTimeMillis()
        val m = Store.mode(c, modeId)
        val open = minutes <= 0
        val len = if (!open) minutes else if ((m?.maxMinutes ?: 0) > 0) m!!.maxMinutes else 12 * 60
        pr(c).edit().putString("manualId", modeId).putLong("manualStart", now)
            .putLong("manualUntil", now + len * MIN).putBoolean("manualOpen", open).apply()
        refresh(c)
    }

    /** One tap: starts the mode, or ends it if it is the one running now. */
    fun toggle(c: Context, m: Mode) {
        val a = current(c)
        if (a != null && a.mode.id == m.id && Store.prefs(c).getString("sessMode", null) != null) endNow(c)
        else startManual(c, m.id, m.quickMinutes)
    }

    fun extend(c: Context, minutes: Int) {
        val now = System.currentTimeMillis()
        val a = current(c, now) ?: return
        pr(c).edit().putString("manualId", a.mode.id).putLong("manualStart", a.start)
            .putLong("manualUntil", max(a.end, now) + minutes * MIN).putBoolean("manualOpen", false).apply()
        refresh(c)
    }

    /** Ends the quiet time now. Automatic modes stay off until their current slot is over. */
    fun endNow(c: Context) {
        val now = System.currentTimeMillis()
        val sk = skips(c)
        candidates(c, now, withSkips = false).filter { !it.manual }.forEach { sk.put(it.mode.id, it.end) }
        pr(c).edit().remove("manualId").remove("manualUntil").putString("skips", sk.toString()).apply()
        refresh(c)
    }

    private fun skips(c: Context): JSONObject = try { JSONObject(pr(c).getString("skips", "{}")!!) } catch (_: Throwable) { JSONObject() }

    // ---------------- evaluation ----------------
    fun windowOcc(w: Window, now: Long): Pair<Long, Long>? {
        for (back in 0..1) {
            val s = dayStart(now, -back) + w.start * MIN
            if (dow(s) !in w.days) continue
            val e = s + winLen(w) * MIN
            if (now in s until e) return s to e
        }
        return null
    }

    fun winLen(w: Window) = if (w.end > w.start) w.end - w.start else w.end + 1440 - w.start

    fun dayStart(now: Long, addDays: Int): Long = Calendar.getInstance().apply {
        timeInMillis = now; add(Calendar.DAY_OF_YEAR, addDays)
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    fun dow(t: Long) = Calendar.getInstance().apply { timeInMillis = t }.get(Calendar.DAY_OF_WEEK)

    /** Time of the next wake-up alarm from a clock app, if any. */
    private fun nextClockAlarm(c: Context): Long? = try {
        val a = c.getSystemService(AlarmManager::class.java).nextAlarmClock
        val pkg = (a?.showIntent?.creatorPackage ?: "").lowercase()
        if (a != null && (pkg.contains("clock") || pkg.contains("alarm"))) a.triggerTime else null
    } catch (_: Throwable) { null }

    /** For "ends with the alarm": the alarm time inside this slot, remembered once it rang. */
    private fun alarmCut(c: Context, m: Mode, s: Long, e: Long, now: Long): Long? {
        val key = "cut_" + m.id
        val stored = pr(c).getString(key, null)?.split(":")?.mapNotNull { it.toLongOrNull() }
        val storedCut = if (stored != null && stored.size == 2 && stored[0] == s) stored[1] else null
        if (storedCut != null && storedCut <= now) return storedCut
        val next = nextClockAlarm(c)
        if (next != null && next > s && next < e) {
            pr(c).edit().putString(key, "$s:$next").apply(); return next
        }
        return storedCut
    }

    fun candidates(c: Context, now: Long, withSkips: Boolean = true): List<Active> {
        val res = ArrayList<Active>()
        val modes = Store.modes(c)
        val p = pr(c)
        val mid = p.getString("manualId", null)
        val mu = p.getLong("manualUntil", 0)
        if (mid != null && mu > now) modes.firstOrNull { it.id == mid }?.let {
            res.add(Active(it, p.getLong("manualStart", now), mu, MANUAL, p.getBoolean("manualOpen", false)))
        }
        val sk = skips(c)
        val events = if (modes.any { it.enabled && it.useCalendar }) Cal.events(c, now) else emptyList()
        for (m in modes) {
            if (!m.enabled || !m.auto) continue
            if (withSkips && sk.optLong(m.id, 0) > now) continue
            for (w in m.windows) {
                val occ = windowOcc(w, now) ?: continue
                var end = occ.second
                if (m.maxMinutes > 0) end = min(end, occ.first + m.maxMinutes * MIN)
                if (m.endOnAlarm) alarmCut(c, m, occ.first, occ.second, now)?.let { end = min(end, it) }
                if (end > now) { res.add(Active(m, occ.first, end, BY_HOURS)); break }
            }
            if (m.useCalendar) {
                events.filter { it.begin <= now && it.end > now && Cal.matches(m, it) }.maxByOrNull { it.end }?.let { ev ->
                    var end = ev.end
                    if (m.maxMinutes > 0) end = min(end, ev.begin + m.maxMinutes * MIN)
                    if (end > now) res.add(Active(m, ev.begin, end, "לפי היומן: " + ev.title))
                }
            }
        }
        return res
    }

    fun current(c: Context, now: Long = System.currentTimeMillis()): Active? =
        candidates(c, now).sortedWith(
            compareByDescending<Active> { it.manual }.thenByDescending { it.mode.priority }.thenByDescending { it.end }
        ).firstOrNull()

    /** The next automatic start, for the home screen. */
    fun upcoming(c: Context, now: Long = System.currentTimeMillis()): Next? {
        var best: Next? = null
        val sk = skips(c)
        val modes = Store.modes(c).filter { it.enabled && it.auto }
        val events = if (modes.any { it.useCalendar }) Cal.events(c, now, 7 * 24 * 60 * MIN) else emptyList()
        for (m in modes) {
            val skipUntil = sk.optLong(m.id, 0)
            val starts = ArrayList<Next>()
            for (w in m.windows) for (d in 0..7) {
                val s = dayStart(now, d) + w.start * MIN
                if (dow(s) in w.days) starts.add(Next(m, s, BY_HOURS))
            }
            if (m.useCalendar) for (e in events) if (Cal.matches(m, e)) starts.add(Next(m, e.begin, "לפי היומן: " + e.title))
            val first = starts.filter { it.time > now && it.time >= skipUntil }.minByOrNull { it.time } ?: continue
            val b = best
            if (b == null || first.time < b.time) best = first
        }
        return best
    }

    // ---------------- applying ----------------
    @Synchronized
    fun refresh(ctx: Context) {
        val c = ctx.applicationContext
        val now = System.currentTimeMillis()
        try { applyState(c, current(c, now), now) } catch (_: Throwable) {}
        try { scheduleNext(c, now) } catch (_: Throwable) {}
        Store.bump()
        QuickTile.update(c)
        ModesWidget.refresh(c)
    }

    private fun markSelf(c: Context) = pr(c).edit().putLong("selfAt", System.currentTimeMillis()).apply()

    private fun applyState(c: Context, a: Active?, now: Long) {
        val p = pr(c)
        val nm = c.getSystemService(NotificationManager::class.java)
        val sess = p.getString("sessMode", null)
        val access = nm.isNotificationPolicyAccessGranted
        if (a != null) {
            if (!access) { Notif.status(c, a, noAccess = true); return }
            if (sess == null) {
                val old = nm.notificationPolicy
                p.edit().putString("sessMode", a.mode.id).putLong("sessStart", now)
                    .putInt("prevFilter", nm.currentInterruptionFilter)
                    .putInt("pp_cats", old.priorityCategories).putInt("pp_call", old.priorityCallSenders)
                    .putInt("pp_msg", old.priorityMessageSenders).putInt("pp_vis", old.suppressedVisualEffects)
                    .putInt("prevRinger", audio(c).ringerMode)
                    .apply()
                Store.saveHeld(c, emptyList())
            } else if (sess != a.mode.id) p.edit().putString("sessMode", a.mode.id).apply()
            p.edit().putLong("sessEnd", a.end).putString("sessSource", a.source).apply()
            when (Quiet.of(a.mode)) {
                Quiet.SILENT -> {
                    // full quiet: the system's "do not disturb" (the watch follows it)
                    setPolicy(c, nm, a.mode)
                    if (nm.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_PRIORITY) {
                        markSelf(c); nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY)
                    }
                }
                else -> {
                    // vibrate only / normal ringing: no "do not disturb", just the phone's sound mode
                    if (nm.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL) {
                        markSelf(c); nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL)
                    }
                    val want = if (Quiet.of(a.mode) == Quiet.VIBRATE) AudioManager.RINGER_MODE_VIBRATE else AudioManager.RINGER_MODE_NORMAL
                    try { if (audio(c).ringerMode != want) audio(c).ringerMode = want } catch (_: Throwable) {}
                }
            }
            Notif.status(c, a)
        } else {
            Notif.cancelStatus(c)
            if (sess == null) return
            val m = Store.mode(c, sess)
            p.edit().remove("sessMode").remove("sessEnd").apply()
            val hadRinger = p.contains("prevRinger")
            if (access) {
                markSelf(c)
                try {
                    nm.notificationPolicy = Policy(p.getInt("pp_cats", Policy.PRIORITY_CATEGORY_ALARMS),
                        p.getInt("pp_call", Policy.PRIORITY_SENDERS_STARRED), p.getInt("pp_msg", Policy.PRIORITY_SENDERS_STARRED),
                        p.getInt("pp_vis", 0))
                } catch (_: Throwable) {}
                val prev = p.getInt("prevFilter", NotificationManager.INTERRUPTION_FILTER_ALL)
                nm.setInterruptionFilter(if (prev == NotificationManager.INTERRUPTION_FILTER_UNKNOWN) NotificationManager.INTERRUPTION_FILTER_ALL else prev)
                if (hadRinger) try {
                    val r = p.getInt("prevRinger", AudioManager.RINGER_MODE_NORMAL)
                    if (audio(c).ringerMode != r) audio(c).ringerMode = r
                } catch (_: Throwable) {}
                p.edit().remove("prevRinger").apply()
            }
            Ring.stop()
            if (m == null || m.summary) Notif.summary(c, m)
        }
    }

    fun audio(c: Context): AudioManager = c.getSystemService(AudioManager::class.java)

    private fun setPolicy(c: Context, nm: NotificationManager, m: Mode) {
        var cats = Policy.PRIORITY_CATEGORY_ALARMS
        if (m.allowMedia) cats = cats or Policy.PRIORITY_CATEGORY_MEDIA
        // Calls are let through by the app itself (rules per person, "second call within N minutes").
        // Only "everyone" is left to the system.
        var senders = Policy.PRIORITY_SENDERS_STARRED
        if (m.otherCalls == Calls.EVERYONE) { cats = cats or Policy.PRIORITY_CATEGORY_CALLS; senders = Policy.PRIORITY_SENDERS_ANY }
        val vis = if (m.hideVisual) (Policy.SUPPRESSED_EFFECT_LIGHTS or
                Policy.SUPPRESSED_EFFECT_PEEK or Policy.SUPPRESSED_EFFECT_AMBIENT or Policy.SUPPRESSED_EFFECT_BADGE or
                Policy.SUPPRESSED_EFFECT_STATUS_BAR) else 0
        val cur = nm.notificationPolicy
        if (cur.priorityCategories == cats && cur.priorityCallSenders == senders && cur.suppressedVisualEffects == vis) return
        markSelf(c)
        nm.notificationPolicy = Policy(cats, senders, Policy.PRIORITY_SENDERS_ANY, vis)
    }

    /** Called when "do not disturb" changes from outside (e.g. the user turned it off in quick settings or on the watch). */
    fun onFilterChanged(c: Context, filter: Int) {
        val p = pr(c)
        if (p.getString("sessMode", null) == null) return
        if (System.currentTimeMillis() - p.getLong("selfAt", 0) < 5000) return
        if (filter == NotificationManager.INTERRUPTION_FILTER_ALL) endNow(c)
    }

    // ---------------- scheduling ----------------
    private fun scheduleNext(c: Context, now: Long) {
        val times = ArrayList<Long>()
        val p = pr(c)
        p.getLong("manualUntil", 0).let { if (it > now) times.add(it) }
        val sk = skips(c)
        sk.keys().forEach { k -> sk.optLong(k, 0).let { if (it > now) times.add(it) } }
        val modes = Store.modes(c).filter { it.enabled && it.auto }
        for (m in modes) {
            for (w in m.windows) for (d in -1..2) {
                val s = dayStart(now, d) + w.start * MIN
                if (dow(s) !in w.days) continue
                times.add(s); times.add(s + winLen(w) * MIN)
                if (m.maxMinutes > 0) times.add(s + m.maxMinutes * MIN)
            }
        }
        if (modes.any { it.useCalendar }) Cal.events(c, now).forEach { e ->
            times.add(e.begin); times.add(e.end)
            modes.firstOrNull { it.useCalendar && it.maxMinutes > 0 }?.let { times.add(e.begin + it.maxMinutes * MIN) }
        }
        nextClockAlarm(c)?.let { times.add(it) }
        val next = times.filter { it > now + 1000 }.minOrNull()?.let { min(it, now + 15 * MIN) } ?: (now + 15 * MIN)

        val am = c.getSystemService(AlarmManager::class.java)
        val pi = PendingIntent.getBroadcast(c, 1, Intent(c, TickReceiver::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val at = next + 1000
        try {
            if (android.os.Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms())
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        } catch (_: Throwable) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        }
    }
}
