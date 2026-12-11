package com.ilan.timeout

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject

/** A weekly time window. days: 1=Sunday..7=Saturday (day the window starts). Minutes from midnight.
 *  If end <= start the window runs past midnight into the next day. */
data class Window(val days: Set<Int>, val start: Int, val end: Int)

data class Person(val name: String, val number: String)

/** Rules for calls. For "my people" (the kids + this mode's list): NO / ALWAYS / SECOND.
 *  For everyone else: NO / CONTACTS / EVERYONE / SECOND. */
object Calls {
    const val NO = 0
    const val ALWAYS = 1
    const val CONTACTS = 1
    const val EVERYONE = 2
    const val SECOND = 3      // only when the same number calls again within N minutes
}

/** Rules for messages: NO / ALWAYS / WORDS (only if the message contains one of the urgent words). */
object Msgs {
    const val NO = 0
    const val ALWAYS = 1
    const val WORDS = 2
}

data class Mode(
    val id: String,
    val name: String,
    val emoji: String,
    val enabled: Boolean = true,
    val priority: Int = 2,                 // higher wins when two modes overlap
    val auto: Boolean = true,              // false = manual only: one tap on, one tap off
    val windows: List<Window> = emptyList(),
    val useCalendar: Boolean = false,
    val calendarIds: Set<Long> = emptySet(), // empty = all calendars
    val keywords: List<String> = emptyList(), // empty = every event
    val busyOnly: Boolean = true,
    val maxMinutes: Int = 0,               // 0 = no cap
    val endOnAlarm: Boolean = false,
    val vipCalls: Int = Calls.ALWAYS,
    val vipCallMin: Int = 5,
    val vipMsgs: Int = Msgs.ALWAYS,
    val otherCalls: Int = Calls.NO,
    val otherCallMin: Int = 5,
    val otherMsgs: Int = Msgs.WORDS,
    val people: List<Person> = emptyList(),
    val apps: Set<String> = emptySet(),
    val passWords: List<String> = listOf("דחוף", "חירום"),
    val hideVisual: Boolean = false,
    val summary: Boolean = true,
    val quickMinutes: Int = 60,            // 0 = until I turn it off
    val allowMedia: Boolean = true,
    val baseSound: Boolean = false,        // the quiet itself: does everything else ring?
    val baseVibrate: Boolean = false,      // ...and does everything else vibrate? (no sound + vibrate = vibrate mode)
    val passSound: Boolean = true,         // what gets through rings / makes a sound
    val passVibrate: Boolean = true,       // what gets through vibrates
)

data class Held(val key: String, val pkg: String, val title: String, val text: String, val time: Long)

object Store {
    /** Bumped on every change so Compose screens re-read. */
    var ver by mutableIntStateOf(0)
    fun bump() { ver++ }

    private fun p(c: Context): SharedPreferences = c.getSharedPreferences("timeout", Context.MODE_PRIVATE)
    fun prefs(c: Context) = p(c)

    // ---------- modes ----------
    fun modes(c: Context): List<Mode> {
        val s = p(c).getString("modes", null) ?: return defaults().also { saveModes(c, it) }
        val list = try {
            val a = JSONArray(s); (0 until a.length()).map { modeFrom(a.getJSONObject(it)) }
        } catch (_: Throwable) { defaults() }
        if (!p(c).getBoolean("mig3", false)) {
            p(c).edit().putBoolean("mig3", true).apply()
            val fixed = list.map {
                if (it.id == "meet" || it.id == "therapy")
                    it.copy(auto = false, quickMinutes = 0, maxMinutes = if (it.maxMinutes == 0) (if (it.id == "meet") 180 else 120) else it.maxMinutes)
                else it
            }
            saveModes(c, fixed); return fixed
        }
        if (!p(c).getBoolean("mig4", false)) {
            // meetings: no ringing, but vibration stays on
            p(c).edit().putBoolean("mig4", true).apply()
            val fixed = list.map { if (it.id == "meet") it.copy(baseVibrate = true) else it }
            saveModes(c, fixed); return fixed
        }
        return list
    }

    fun mode(c: Context, id: String?): Mode? = if (id == null) null else modes(c).firstOrNull { it.id == id }

    fun saveModes(c: Context, list: List<Mode>) {
        val a = JSONArray(); list.forEach { a.put(modeTo(it)) }
        p(c).edit().putString("modes", a.toString()).apply(); bump()
    }

    fun upsert(c: Context, m: Mode) {
        val l = modes(c).toMutableList()
        val i = l.indexOfFirst { it.id == m.id }
        if (i >= 0) l[i] = m else l.add(m)
        saveModes(c, l)
    }

    fun delete(c: Context, id: String) = saveModes(c, modes(c).filter { it.id != id })

    private fun defaults(): List<Mode> {
        val all = (1..7).toSet()
        return listOf(
            Mode("sleep", "שינה", "🌙", priority = 3,
                windows = listOf(Window(all, 23 * 60, 7 * 60)),
                endOnAlarm = true, vipCalls = Calls.SECOND, vipMsgs = Msgs.WORDS, otherCalls = Calls.SECOND, otherMsgs = Msgs.NO,
                hideVisual = true, quickMinutes = 480, allowMedia = false),
            Mode("work", "עבודה", "💼", priority = 1,
                windows = listOf(
                    Window(setOf(2), 16 * 60, 19 * 60),
                    Window(setOf(4), 9 * 60, 18 * 60),
                    Window(setOf(5), 9 * 60, 14 * 60)),
                vipCalls = Calls.ALWAYS, vipMsgs = Msgs.ALWAYS, otherCalls = Calls.CONTACTS, otherMsgs = Msgs.WORDS,
                hideVisual = false, quickMinutes = 240),
            Mode("meet", "פגישה", "👥", priority = 2, auto = false, maxMinutes = 180, baseVibrate = true,
                vipCalls = Calls.ALWAYS, vipMsgs = Msgs.ALWAYS, otherCalls = Calls.SECOND, otherMsgs = Msgs.WORDS,
                hideVisual = false, quickMinutes = 0),
            Mode("therapy", "טיפול", "🧠", priority = 4, auto = false, maxMinutes = 120,
                vipCalls = Calls.SECOND, vipMsgs = Msgs.WORDS, otherCalls = Calls.NO, otherMsgs = Msgs.NO,
                hideVisual = true, quickMinutes = 0),
        )
    }

    private fun modeTo(m: Mode) = JSONObject().apply {
        put("id", m.id); put("name", m.name); put("emoji", m.emoji); put("enabled", m.enabled)
        put("priority", m.priority); put("auto", m.auto)
        put("windows", JSONArray().apply {
            m.windows.forEach { w -> put(JSONObject().put("d", JSONArray(w.days.sorted())).put("s", w.start).put("e", w.end)) }
        })
        put("useCal", m.useCalendar); put("cals", JSONArray(m.calendarIds.toList()))
        put("kw", JSONArray(m.keywords)); put("busy", m.busyOnly)
        put("max", m.maxMinutes); put("alarm", m.endOnAlarm)
        put("vc", m.vipCalls); put("vcm", m.vipCallMin); put("vm", m.vipMsgs)
        put("oc", m.otherCalls); put("ocm", m.otherCallMin); put("om", m.otherMsgs)
        put("people", peopleTo(m.people)); put("apps", JSONArray(m.apps.toList()))
        put("pw", JSONArray(m.passWords)); put("hide", m.hideVisual); put("sum", m.summary)
        put("quick", m.quickMinutes); put("media", m.allowMedia)
        put("psnd", m.passSound); put("pvib", m.passVibrate); put("bsnd", m.baseSound); put("bvib", m.baseVibrate)
    }

    private fun modeFrom(o: JSONObject): Mode {
        val wa = o.optJSONArray("windows") ?: JSONArray()
        val windows = (0 until wa.length()).map { i ->
            val w = wa.getJSONObject(i); val d = w.getJSONArray("d")
            Window((0 until d.length()).map { d.getInt(it) }.toSet(), w.getInt("s"), w.getInt("e"))
        }
        return Mode(
            id = o.getString("id"), name = o.optString("name"), emoji = o.optString("emoji", "⏸"),
            enabled = o.optBoolean("enabled", true), priority = o.optInt("priority", 2),
            auto = o.optBoolean("auto", true),
            windows = windows, useCalendar = o.optBoolean("useCal"),
            calendarIds = longs(o.optJSONArray("cals")).toSet(), keywords = strs(o.optJSONArray("kw")),
            busyOnly = o.optBoolean("busy", true), maxMinutes = o.optInt("max"),
            endOnAlarm = o.optBoolean("alarm"),
            // first version stored "calls" + "repeat": translate them once
            vipCalls = o.optInt("vc", Calls.ALWAYS), vipCallMin = o.optInt("vcm", 5),
            vipMsgs = o.optInt("vm", Msgs.ALWAYS),
            otherCalls = if (o.has("oc")) o.getInt("oc") else when (o.optInt("calls")) {
                1 -> Calls.CONTACTS; 2 -> Calls.EVERYONE
                else -> if (o.optBoolean("repeat", true)) Calls.SECOND else Calls.NO },
            otherCallMin = o.optInt("ocm", 5),
            otherMsgs = if (o.has("om")) o.getInt("om") else Msgs.WORDS,
            people = peopleFrom(o.optJSONArray("people")),
            apps = strs(o.optJSONArray("apps")).toSet(), passWords = strs(o.optJSONArray("pw")).ifEmpty { if (o.has("vc")) emptyList() else listOf("דחוף", "חירום") },
            hideVisual = o.optBoolean("hide"), summary = o.optBoolean("sum", true),
            quickMinutes = o.optInt("quick", 60), allowMedia = o.optBoolean("media", true),
            passSound = o.optBoolean("psnd", true), passVibrate = o.optBoolean("pvib", true),
            baseSound = o.optBoolean("bsnd", false), baseVibrate = o.optBoolean("bvib", false),
        )
    }

    private fun strs(a: JSONArray?) = if (a == null) emptyList() else (0 until a.length()).map { a.getString(it) }
    private fun longs(a: JSONArray?) = if (a == null) emptyList() else (0 until a.length()).map { a.getLong(it) }
    private fun peopleTo(l: List<Person>) = JSONArray().apply { l.forEach { put(JSONObject().put("n", it.name).put("p", it.number)) } }
    private fun peopleFrom(a: JSONArray?) = if (a == null) emptyList() else (0 until a.length()).map {
        val o = a.getJSONObject(it); Person(o.optString("n"), o.optString("p"))
    }

    // ---------- people who always pass ----------
    fun always(c: Context): List<Person> = try {
        peopleFrom(JSONArray(p(c).getString("always", "[]")))
    } catch (_: Throwable) { emptyList() }

    fun saveAlways(c: Context, l: List<Person>) { p(c).edit().putString("always", peopleTo(l).toString()).apply(); bump() }

    fun quickMode(c: Context): String = p(c).getString("quickMode", "therapy") ?: "therapy"
    fun setQuickMode(c: Context, id: String) { p(c).edit().putString("quickMode", id).apply(); bump() }

    // ---------- held notifications ----------
    fun held(c: Context): List<Held> = try {
        val a = JSONArray(p(c).getString("held", "[]"))
        (0 until a.length()).map {
            val o = a.getJSONObject(it)
            Held(o.optString("k"), o.optString("p"), o.optString("t"), o.optString("x"), o.optLong("w"))
        }
    } catch (_: Throwable) { emptyList() }

    fun addHeld(c: Context, h: Held) {
        val l = held(c).filter { it.key != h.key }.toMutableList()
        l.add(0, h)
        saveHeld(c, l.take(200))
    }

    fun saveHeld(c: Context, l: List<Held>) {
        val a = JSONArray()
        l.forEach { a.put(JSONObject().put("k", it.key).put("p", it.pkg).put("t", it.title).put("x", it.text).put("w", it.time)) }
        p(c).edit().putString("held", a.toString()).apply(); bump()
    }

    fun newId() = "m" + System.currentTimeMillis().toString(36)
}
