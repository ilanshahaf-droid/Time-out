@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class, androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.ilan.timeout

import android.app.TimePickerDialog
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

val Brand = Color(0xFF4B3F8F)
val BrandSoft = Color(0xFFE6E1F7)
val Bg = Color(0xFFF3F1F8)
val Ink = Color(0xFF221D38)
val Muted = Color(0xFF6E6886)
val Good = Color(0xFF2E9E6A)
val Warn = Color(0xFFE08A1E)

val DAY = listOf("א", "ב", "ג", "ד", "ה", "ו", "ש")

fun fmtMin(m: Int) = "%02d:%02d".format((m / 60) % 24, m % 60)

/** Time range kept left-to-right inside Hebrew text, so 23:00–07:00 does not flip. */
fun range(a: Int, b: Int) = "\u2066" + fmtMin(a) + "–" + fmtMin(b) + "\u2069"

fun dayLabel(t: Long): String {
    val now = System.currentTimeMillis()
    return when (t) {
        in Engine.dayStart(now, 0) until Engine.dayStart(now, 1) -> "היום"
        in Engine.dayStart(now, 1) until Engine.dayStart(now, 2) -> "מחר"
        else -> "יום " + DAY[Engine.dow(t) - 1] + "׳"
    }
}

fun daysText(d: Set<Int>): String = when {
    d.size == 7 -> "כל יום"
    d == setOf(1, 2, 3, 4, 5) -> "א׳–ה׳"
    d.isEmpty() -> "בלי ימים"
    else -> d.sorted().joinToString(",") { DAY[it - 1] + "׳" }
}

fun callRule(v: Int, min: Int, vip: Boolean) = when (v) {
    Calls.ALWAYS -> if (vip) "תמיד" else "אנשי קשר"
    Calls.EVERYONE -> "כולם"
    Calls.SECOND -> "שיחה שנייה תוך $min דק'"
    else -> "לא"
}

fun msgRule(v: Int, vip: Boolean) = when (v) {
    Msgs.ALWAYS -> "תמיד"
    Msgs.WORDS -> "רק עם מילה דחופה"
    else -> if (vip) "לא" else "לא"
}

fun modeLines(m: Mode): List<String> {
    val l = ArrayList<String>()
    if (!m.auto) {
        l.add("👆 ידני – לחיצה מפעילה, לחיצה מכבה" + if (m.quickMinutes > 0) " (${durText(m.quickMinutes)})" else "")
    } else {
        m.windows.sortedBy { w -> w.days.minOrNull() ?: 8 }.forEach { l.add("⏰ " + daysText(it.days) + " " + range(it.start, it.end)) }
        if (m.useCalendar && m.keywords.isNotEmpty()) l.add("📅 אירועים עם: " + m.keywords.joinToString(", "))
        if (m.windows.isEmpty() && !(m.useCalendar && m.keywords.isNotEmpty())) l.add("⚠️ אין שעות – לא יופעל לבד")
    }
    l.add("👨‍👧 שיחה: " + callRule(m.vipCalls, m.vipCallMin, true) + " · הודעה: " + msgRule(m.vipMsgs, true))
    l.add(when (Quiet.of(m)) { Quiet.SILENT -> "🤫 שקט מלא"; Quiet.VIBRATE -> "📳 רטט בלבד"; Quiet.NORMAL -> "🔔 צלצול רגיל" } +
        " · מה שעובר: " + listOfNotNull(if (m.passSound) "צלצול" else null, if (m.passVibrate) "רטט" else null).ifEmpty { listOf("בשקט") }.joinToString(" + "))
    l.add("👥 שיחה: " + callRule(m.otherCalls, m.otherCallMin, false) + " · הודעה: " +
        (if (m.otherMsgs == Msgs.NO) "לא" else "רק עם מילה דחופה") + if (m.hideVisual) " · 🙈" else "")
    return l
}

@Composable
fun ChipRow(options: List<Pair<Int, String>>, selected: Int, onPick: (Int) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        options.forEach { (v, t) -> FilterChip(selected = selected == v, onClick = { onPick(v) }, label = { Text(t) }) }
    }
}

@Composable
fun MinutesRow(value: Int, onPick: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("תוך ", fontSize = 13.sp, color = Muted)
        listOf(2, 3, 5, 10, 15).forEach { o ->
            Surface(shape = CircleShape, color = if (o == value) Brand else BrandSoft,
                modifier = Modifier.padding(end = 6.dp).size(34.dp).clickable { onPick(o) }) {
                Box(contentAlignment = Alignment.Center) { Text("$o", color = if (o == value) Color.White else Ink, fontSize = 13.sp) }
            }
        }
        Text("דקות", fontSize = 13.sp, color = Muted)
    }
}

@Composable
fun App(a: MainActivity) {
    MaterialTheme(colorScheme = lightColorScheme(primary = Brand, secondaryContainer = BrandSoft, background = Bg, surface = Color.White)) {
        Surface(Modifier.fillMaxSize(), color = Bg) {
            val s = a.screen
            when {
                s == "settings" -> SettingsScreen(a)
                s == "missed" -> MissedScreen(a)
                s.startsWith("edit:") -> EditScreen(a, s.removePrefix("edit:"))
                else -> HomeScreen(a)
            }
            BackHandler(s != "home") { a.screen = "home" }
        }
    }
}

@Composable
fun Section(title: String, sub: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Card(shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = Color.White), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, fontWeight = FontWeight.Bold, fontSize = 17.sp, color = Ink)
            if (sub != null) Text(sub, fontSize = 13.sp, color = Muted)
            content()
        }
    }
}

@Composable
fun SwitchRow(text: String, checked: Boolean, sub: String? = null, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(text, fontSize = 15.sp, color = Ink)
            if (sub != null) Text(sub, fontSize = 12.sp, color = Muted)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
fun TopBar(title: String, onBack: (() -> Unit)?, actions: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) IconButton(onClick = onBack) { Icon(Icons.Filled.ArrowForward, "חזרה", tint = Ink) }
        Text(title, fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Ink, modifier = Modifier.weight(1f))
        actions()
    }
}

// ============================== HOME ==============================
@Composable
fun HomeScreen(a: MainActivity) {
    val ver = Store.ver
    val modes = remember(ver) { Store.modes(a) }
    val active = remember(ver) { Engine.current(a) }
    val on = remember(ver) { Store.prefs(a).getString("sessMode", null) != null }
    val next = remember(ver) { if (active == null) Engine.upcoming(a) else null }
    val missing = remember(ver) { a.perms().count { it.required && !it.ok } }
    val heldCount = remember(ver) { Store.held(a).size }
    val nm = a.getSystemService(android.app.NotificationManager::class.java)
    val foreignDnd = remember(ver) { !on && nm.currentInterruptionFilter != android.app.NotificationManager.INTERRUPTION_FILTER_ALL }
    var quickFor by remember { mutableStateOf<Mode?>(null) }

    LazyColumn(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding(),
        contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            TopBar("פסק זמן", null) {
                IconButton(onClick = { a.screen = "settings" }) { Icon(Icons.Filled.Settings, "הגדרות", tint = Ink) }
            }
        }
        if (missing > 0) item {
            Card(Modifier.fillMaxWidth().clickable { a.screen = "settings" }, shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = Color(0xFFFFF1DC))) {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Warning, null, tint = Warn)
                    Spacer(Modifier.width(10.dp))
                    Text("חסרות $missing הרשאות – בלעדיהן האפליקציה לא יכולה להשתיק. הקש כדי לאשר", color = Ink, fontSize = 14.sp)
                }
            }
        }
        item { StatusCard(a, active, on, next, heldCount) }
        if (foreignDnd) item {
            Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = Color(0xFFFFF1DC))) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("⛔ 'נא לא להפריע' פועל עכשיו – אבל לא דרך פסק זמן", fontWeight = FontWeight.Bold, color = Ink, fontSize = 14.sp)
                    Text("כנראה תזמון או מצב שהוגדר בהגדרות של סמסונג. כדי שלא יתנגשו, כבה את התזמונים שם ותן לפסק זמן לנהל את השקט.",
                        color = Ink, fontSize = 13.sp)
                    TextButton(onClick = {
                        try { nm.setInterruptionFilter(android.app.NotificationManager.INTERRUPTION_FILTER_ALL) } catch (_: Throwable) {}
                        Store.bump()
                    }, contentPadding = PaddingValues(0.dp)) { Text("כבה אותו עכשיו") }
                }
            }
        }
        item {
            Column {
                Text("בלחיצה אחת", fontWeight = FontWeight.Bold, fontSize = 17.sp, color = Ink)
                Text("לחיצה מפעילה, לחיצה נוספת מכבה. לחיצה ארוכה – לבחור לכמה זמן", fontSize = 12.sp, color = Muted)
            }
        }
        item {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                modes.sortedBy { it.auto }.forEach { m ->
                    val isOn = on && active?.mode?.id == m.id
                    Surface(shape = RoundedCornerShape(50), color = if (isOn) Brand else Color.White, shadowElevation = 1.dp,
                        modifier = Modifier.clip(RoundedCornerShape(50)).combinedClickable(
                            onClick = { Engine.toggle(a, m); if (!isOn) warnNoAccess(a) },
                            onLongClick = { quickFor = m })) {
                        Text((if (isOn) "⏹ " else "${m.emoji} ") + m.name, Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
                            color = if (isOn) Color.White else Ink, fontSize = 16.sp, fontWeight = if (isOn) FontWeight.Bold else FontWeight.Normal)
                    }
                }
            }
        }
        item { Text("המצבים שלי", fontWeight = FontWeight.Bold, fontSize = 17.sp, color = Ink, modifier = Modifier.padding(top = 6.dp)) }
        items(modes, key = { it.id }) { m -> ModeCard(a, m, active?.mode?.id == m.id) }
        item {
            OutlinedButton(onClick = {
                val m = Mode(Store.newId(), "מצב חדש", "⏸", enabled = false)
                Store.upsert(a, m); a.screen = "edit:" + m.id
            }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Filled.Add, null); Spacer(Modifier.width(6.dp)); Text("מצב חדש")
            }
        }
    }
    quickFor?.let { m ->
        DurationDialog(m, onDismiss = { quickFor = null }) { mins ->
            Engine.startManual(a, m.id, mins); quickFor = null
            warnNoAccess(a)
        }
    }
}

fun warnNoAccess(a: MainActivity) {
    if (!Store.prefs(a).contains("sessMode") && Engine.current(a) != null) a.toast("צריך קודם לאשר גישה ל'נא לא להפריע' בהגדרות")
}

@Composable
fun StatusCard(a: MainActivity, active: Active?, on: Boolean, next: Next?, held: Int) {
    val isOn = active != null && on
    Card(shape = RoundedCornerShape(24.dp), modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = if (isOn) Brand else Color.White)) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val fg = if (isOn) Color.White else Ink
            if (active != null) {
                Text(active.mode.emoji, fontSize = 40.sp)
                Text(if (isOn) "${active.mode.name} פעיל" else "${active.mode.name} – ממתין להרשאה", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = fg)
                Text((if (active.open) "עד שתכבה" else "עד ${hhmm(active.end)}") + " · ${active.source}", color = fg.copy(alpha = 0.85f), fontSize = 14.sp,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onClick = { Engine.endNow(a) },
                        colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Brand)) { Text("סיים עכשיו") }
                    if (!active.open) OutlinedButton(onClick = { Engine.extend(a, 15) },
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = fg)) { Text("עוד 15 דק'") }
                }
            } else {
                Text("😌", fontSize = 40.sp)
                Text("אין פסק זמן כרגע", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Ink)
                Text(next?.let { "הבא: ${it.mode.emoji} ${it.mode.name} · ${dayLabel(it.time)} ב־${hhmm(it.time)}" }
                    ?: "אין הפעלה מתוכננת", color = Muted, fontSize = 14.sp)
                if (next != null) Text(next.why, color = Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (held > 0) TextButton(onClick = { a.screen = "missed" }, contentPadding = PaddingValues(0.dp)) {
                Text("📥 $held התראות חיכו בשקט – לצפייה", color = if (isOn) Color.White else Brand, fontWeight = FontWeight.Medium)
            }
        }
    }
}

@Composable
fun ModeCard(a: MainActivity, m: Mode, isActive: Boolean) {
    Card(Modifier.fillMaxWidth().clickable { a.screen = "edit:" + m.id }, shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White)) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(48.dp).clip(CircleShape).background(BrandSoft), contentAlignment = Alignment.Center) {
                Text(m.emoji, fontSize = 24.sp)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(m.name, fontWeight = FontWeight.Bold, fontSize = 17.sp, color = Ink)
                    if (isActive) {
                        Spacer(Modifier.width(8.dp))
                        Text("פעיל", color = Color.White, fontSize = 11.sp,
                            modifier = Modifier.clip(RoundedCornerShape(50)).background(Good).padding(horizontal = 8.dp, vertical = 2.dp))
                    }
                }
                modeLines(m).forEach { Text(it, fontSize = 12.5.sp, color = Muted, maxLines = 2, overflow = TextOverflow.Ellipsis) }
            }
            if (m.auto) Switch(checked = m.enabled, onCheckedChange = { Store.upsert(a, m.copy(enabled = it)); Engine.refresh(a) })
            else Button(onClick = { Engine.toggle(a, m); if (!isActive) warnNoAccess(a) },
                colors = ButtonDefaults.buttonColors(containerColor = if (isActive) Color(0xFFC0392B) else Brand)) {
                Text(if (isActive) "כבה" else "הפעל")
            }
        }
    }
}

@Composable
fun DurationDialog(m: Mode, onDismiss: () -> Unit, onPick: (Int) -> Unit) {
    val opts = (listOf(0, 15, 30, 50, 60, 90, 120, 180, 240, 480) + m.quickMinutes).distinct().sorted()
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text("${m.emoji} ${m.name} – לכמה זמן?") },
        text = {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                opts.forEach { o ->
                    val def = o == m.quickMinutes
                    Surface(shape = RoundedCornerShape(50), color = if (def) Brand else BrandSoft, modifier = Modifier.clickable { onPick(o) }) {
                        Text(durText(o), Modifier.padding(horizontal = 14.dp, vertical = 9.dp), color = if (def) Color.White else Ink)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("ביטול") } })
}

fun durText(m: Int) = when {
    m == 0 -> "עד שאכבה"
    m < 60 -> "$m דק'"
    m % 60 == 0 -> if (m == 60) "שעה" else if (m == 120) "שעתיים" else "${m / 60} שעות"
    else -> "%d:%02d ש'".format(m / 60, m % 60)
}

// ============================== EDIT ==============================
@Composable
fun EditScreen(a: MainActivity, id: String) {
    val orig = remember(id) { Store.mode(a, id) }
    if (orig == null) { LaunchedEffect(Unit) { a.screen = "home" }; return }
    var m by remember(id) { mutableStateOf(orig) }
    var kwText by remember(id) { mutableStateOf(orig.keywords.joinToString(", ")) }
    var pwText by remember(id) { mutableStateOf(orig.passWords.joinToString(", ")) }
    var appsOpen by remember { mutableStateOf(false) }
    var askDelete by remember { mutableStateOf(false) }
    val ver = Store.ver
    val calendars = remember(ver, m.useCalendar) { if (m.useCalendar) Cal.calendars(a) else emptyList() }
    val always = remember(ver) { Store.always(a) }

    fun split(s: String) = s.split(",", "،").map { it.trim() }.filter { it.isNotEmpty() }
    fun save() {
        Store.upsert(a, m.copy(keywords = split(kwText), passWords = split(pwText), name = m.name.ifBlank { "מצב" }))
        Engine.refresh(a); a.screen = "home"
    }

    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        TopBar("עריכת מצב", { a.screen = "home" }) { Button(onClick = { save() }) { Text("שמור") } }

        Section("שם") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(m.emoji, { m = m.copy(emoji = it.take(4)) }, Modifier.width(76.dp), singleLine = true, label = { Text("סמל") })
                OutlinedTextField(m.name, { m = m.copy(name = it) }, Modifier.weight(1f), singleLine = true, label = { Text("שם המצב") })
            }
        }

        Section("איך המצב נדלק") {
            ChipRow(listOf(0 to "👆 ידני – בלחיצה", 1 to "⏰ אוטומטי – לפי שעות"), if (m.auto) 1 else 0) { m = m.copy(auto = it == 1) }
            if (!m.auto) {
                Text("לחיצה על המצב במסך הבית או בכפתור המהיר מפעילה אותו, ולחיצה נוספת מכבה.", fontSize = 13.sp, color = Muted)
                Text("כמה זמן אחרי לחיצה:", fontSize = 13.sp, color = Muted)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(0, 30, 45, 50, 60, 90, 120).forEach { o ->
                        FilterChip(selected = m.quickMinutes == o, onClick = { m = m.copy(quickMinutes = o) }, label = { Text(durText(o)) })
                    }
                }
                if (m.quickMinutes == 0) Text("ליתר ביטחון ייכבה לבד אחרי " + (if (m.maxMinutes > 0) durText(m.maxMinutes) else "12 שעות") + " (ניתן לשנות ב'מתי להפסיק')",
                    fontSize = 12.sp, color = Muted)
            } else {
                SwitchRow("הפעלה אוטומטית פועלת", m.enabled) { m = m.copy(enabled = it) }
            }
        }

        if (m.auto) Section("שעות קבועות", "ימים ושעות שבהם המצב נדלק לבד") {
            m.windows.forEachIndexed { i, w ->
                WindowEditor(a, w, onChange = { nw -> m = m.copy(windows = m.windows.toMutableList().also { it[i] = nw }) },
                    onDelete = { m = m.copy(windows = m.windows.filterIndexed { j, _ -> j != i }) })
                HorizontalDivider(color = Bg)
            }
            TextButton(onClick = { m = m.copy(windows = m.windows + Window(setOf(1, 2, 3, 4, 5), 9 * 60, 17 * 60)) }) {
                Icon(Icons.Filled.Add, null); Spacer(Modifier.width(4.dp)); Text("הוסף שעות")
            }
        }

        if (m.auto) Section("לפי היומן", "נדלק רק באירועים שהשם שלהם כולל מילה שתכתוב") {
            SwitchRow("להפעיל בזמן אירועים ביומן", m.useCalendar) { m = m.copy(useCalendar = it) }
            if (m.useCalendar) {
                if (!Cal.hasPerm(a)) {
                    Button(onClick = { a.fix("cal") }) { Text("אשר גישה ליומן") }
                } else {
                    Text("מאילו יומנים:", fontSize = 13.sp, color = Muted)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = m.calendarIds.isEmpty(), onClick = { m = m.copy(calendarIds = emptySet()) }, label = { Text("כל היומנים") })
                        calendars.forEach { (cid, name) ->
                            FilterChip(selected = cid in m.calendarIds, label = { Text(name) }, onClick = {
                                m = m.copy(calendarIds = if (cid in m.calendarIds) m.calendarIds - cid else m.calendarIds + cid)
                            })
                        }
                    }
                }
                OutlinedTextField(kwText, { kwText = it }, Modifier.fillMaxWidth(), label = { Text("רק אירועים שהשם שלהם כולל") },
                    supportingText = { Text("מופרד בפסיקים, למשל: הדרכה, ועדה") })
                if (kwText.isBlank()) Text("⚠️ בלי מילים היומן לא משמש להפעלה", color = Warn, fontSize = 13.sp)
                SwitchRow("רק אירועים שמסומנים 'עסוק'", m.busyOnly) { m = m.copy(busyOnly = it) }
            }
        }

        Section("מתי להפסיק", "כדי שהשקט לא יימשך יותר מדי") {
            Text("לכל היותר:", fontSize = 13.sp, color = Muted)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(0, 30, 50, 60, 90, 120, 180, 240, 600).forEach { o ->
                    FilterChip(selected = m.maxMinutes == o, onClick = { m = m.copy(maxMinutes = o) },
                        label = { Text(if (o == 0) "בלי הגבלה" else durText(o)) })
                }
            }
            if (m.auto) SwitchRow("להפסיק כשהשעון המעורר מצלצל", m.endOnAlarm, "מתאים לשינה – גם אם השעה המתוכננת עוד לא הגיעה") { m = m.copy(endOnAlarm = it) }
        }

        Section("🤫 השקט עצמו", "מה קורה עם כל השאר – כל מה שלא מוגדר לעבור") {
            SwitchRow("צלצול", m.baseSound, if (m.baseSound) "הטלפון מצלצל כרגיל" else "בלי צלצול") { m = m.copy(baseSound = it) }
            SwitchRow("רטט", m.baseVibrate || m.baseSound, if (m.baseVibrate || m.baseSound) "הטלפון רוטט" else "בלי רטט") { m = m.copy(baseVibrate = it) }
            Text(when (Quiet.of(m)) {
                Quiet.SILENT -> "🤫 שקט מלא – 'נא לא להפריע' (גם בשעון). רק מה שתגדיר למטה עובר"
                Quiet.VIBRATE -> "📳 רטט בלבד – כל שיחה והודעה רוטטת בלי צלצול. מי שמוגדר למטה יקבל גם צלצול"
                Quiet.NORMAL -> "🔔 צלצול רגיל – המצב לא משתיק כלום"
            }, fontSize = 13.sp, color = Brand)
        }

        Section("👨‍👧 הילדים והאנשים שלי", "מי שב'תמיד עוברים' בהגדרות" + (if (always.isEmpty()) " (עוד לא הוגדרו)" else ": " + always.joinToString(", ") { it.name }) + ", ועוד מי שתוסיף כאן") {
            Text("כשמתקשרים:", fontSize = 14.sp, color = Ink)
            ChipRow(listOf(Calls.ALWAYS to "מצלצל תמיד", Calls.SECOND to "רק בשיחה שנייה", Calls.NO to "לא מצלצל"), m.vipCalls) { m = m.copy(vipCalls = it) }
            if (m.vipCalls == Calls.SECOND) MinutesRow(m.vipCallMin) { m = m.copy(vipCallMin = it) }
            Text("כששולחים הודעה:", fontSize = 14.sp, color = Ink)
            ChipRow(listOf(Msgs.ALWAYS to "תמיד עם צליל", Msgs.WORDS to "רק עם מילה דחופה", Msgs.NO to "בשקט"), m.vipMsgs) { m = m.copy(vipMsgs = it) }
            Text("עוד אנשים במצב הזה:", fontSize = 14.sp, color = Ink)
            m.people.forEachIndexed { i, p ->
                PersonRow(p) { m = m.copy(people = m.people.filterIndexed { j, _ -> j != i }) }
            }
            TextButton(onClick = { a.chooseContact { p -> m = m.copy(people = m.people + p) } }) {
                Icon(Icons.Filled.Add, null); Spacer(Modifier.width(4.dp)); Text("הוסף איש קשר")
            }
        }

        Section("👥 כל השאר") {
            Text("כשמתקשרים:", fontSize = 14.sp, color = Ink)
            ChipRow(listOf(Calls.NO to "לא מצלצל", Calls.SECOND to "רק בשיחה שנייה", Calls.CONTACTS to "אנשי קשר", Calls.EVERYONE to "כולם"), m.otherCalls) { m = m.copy(otherCalls = it) }
            if (m.otherCalls == Calls.SECOND) MinutesRow(m.otherCallMin) { m = m.copy(otherCallMin = it) }
            Text("כששולחים הודעה:", fontSize = 14.sp, color = Ink)
            ChipRow(listOf(Msgs.WORDS to "רק עם מילה דחופה", Msgs.NO to "בשקט"), if (m.otherMsgs == Msgs.NO) Msgs.NO else Msgs.WORDS) { m = m.copy(otherMsgs = it) }
            Text("אפליקציות שתמיד עוברות:", fontSize = 14.sp, color = Ink)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                m.apps.forEach { pkg ->
                    InputChip(selected = false, onClick = { m = m.copy(apps = m.apps - pkg) }, label = { Text(appLabel(a, pkg)) },
                        trailingIcon = { Icon(Icons.Filled.Close, null, Modifier.size(16.dp)) })
                }
                AssistChip(onClick = { appsOpen = true }, label = { Text("בחר אפליקציות") }, leadingIcon = { Icon(Icons.Filled.Add, null) })
            }
        }

        Section("🔔 צלצול ורטט למה שעובר", "לשיחות והודעות שעוברות את השקט, לפי הכללים למעלה") {
            SwitchRow("עם צלצול", m.passSound, if (m.passSound) "שיחה מצלצלת והודעה משמיעה צליל" else "בלי צליל בכלל") { m = m.copy(passSound = it) }
            SwitchRow("עם רטט", m.passVibrate, if (m.passVibrate) "הטלפון רוטט" else "בלי רטט") { m = m.copy(passVibrate = it) }
            if (!m.passSound && !m.passVibrate) Text("⚠️ בלי צלצול ובלי רטט – מה שעובר רק יופיע על המסך", color = Warn, fontSize = 13.sp)
        }

        Section("🚨 מילים דחופות", "הודעה שמכילה אחת מהן עוברת, לפי מה שבחרת למעלה") {
            OutlinedTextField(pwText, { pwText = it }, Modifier.fillMaxWidth(), label = { Text("מילים") },
                supportingText = { Text("מופרד בפסיקים, למשל: דחוף, חירום, תתקשר") })
        }

        Section("איך להשתיק") {
            if (Quiet.of(m) == Quiet.SILENT)
                SwitchRow("להסתיר התראות מהמסך", m.hideVisual, "כבוי = ההתראות מופיעות, רק בלי צליל ורטט") { m = m.copy(hideVisual = it) }
            else Text("הסתרת התראות אפשרית רק בשקט מלא", fontSize = 12.sp, color = Muted)
            SwitchRow("לאפשר צלילי מדיה", m.allowMedia, "סרטונים ומוזיקה ימשיכו להשמיע צליל") { m = m.copy(allowMedia = it) }
            SwitchRow("סיכום בסוף", m.summary, "כמה התראות חיכו לך ומאיפה") { m = m.copy(summary = it) }
        }

        Section("עדיפות והפעלה מהירה") {
            Text("עדיפות: ${m.priority} – כששני מצבים חופפים, הגבוה יותר קובע", fontSize = 13.sp, color = Muted)
            Slider(value = m.priority.toFloat(), onValueChange = { m = m.copy(priority = it.toInt()) }, valueRange = 1f..5f, steps = 3)
            Text("משך ברירת מחדל בהפעלה מהירה:", fontSize = 13.sp, color = Muted)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(0, 15, 30, 50, 60, 90, 120, 240, 480).forEach { o ->
                    FilterChip(selected = m.quickMinutes == o, onClick = { m = m.copy(quickMinutes = o) }, label = { Text(durText(o)) })
                }
            }
        }

        Button(onClick = { save() }, modifier = Modifier.fillMaxWidth().height(52.dp)) { Text("שמור", fontSize = 17.sp) }
        TextButton(onClick = { askDelete = true }, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Filled.Delete, null, tint = Color(0xFFC0392B)); Spacer(Modifier.width(4.dp)); Text("מחק את המצב", color = Color(0xFFC0392B))
        }
        Spacer(Modifier.height(24.dp))
    }

    if (appsOpen) AppsDialog(a, m.apps, onDone = { m = m.copy(apps = it); appsOpen = false })
    if (askDelete) AlertDialog(onDismissRequest = { askDelete = false },
        title = { Text("למחוק את '${m.name}'?") },
        confirmButton = { TextButton(onClick = { Store.delete(a, id); Engine.refresh(a); askDelete = false; a.screen = "home" }) { Text("מחק") } },
        dismissButton = { TextButton(onClick = { askDelete = false }) { Text("ביטול") } })
}

@Composable
fun WindowEditor(a: MainActivity, w: Window, onChange: (Window) -> Unit, onDelete: () -> Unit) {
    fun pick(cur: Int, cb: (Int) -> Unit) =
        TimePickerDialog(a, { _, h, mi -> cb(h * 60 + mi) }, cur / 60, cur % 60, true).show()
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            (1..7).forEach { d ->
                val sel = d in w.days
                Box(Modifier.size(36.dp).clip(CircleShape).background(if (sel) Brand else BrandSoft)
                    .clickable { onChange(w.copy(days = if (sel) w.days - d else w.days + d)) }, contentAlignment = Alignment.Center) {
                    Text(DAY[d - 1], color = if (sel) Color.White else Ink, fontWeight = FontWeight.Medium)
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = { pick(w.start) { onChange(w.copy(start = it)) } }) { Text("מ־" + fmtMin(w.start)) }
            Spacer(Modifier.width(8.dp))
            OutlinedButton(onClick = { pick(w.end) { onChange(w.copy(end = it)) } }) { Text("עד " + fmtMin(w.end)) }
            if (w.end <= w.start) Text("  (למחרת)", fontSize = 12.sp, color = Muted)
            Spacer(Modifier.weight(1f))
            IconButton(onClick = onDelete) { Icon(Icons.Filled.Delete, "מחק", tint = Muted) }
        }
    }
}

@Composable
fun PersonRow(p: Person, onRemove: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Bg).padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text("👤", fontSize = 18.sp); Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(p.name, color = Ink, fontWeight = FontWeight.Medium)
            Text(p.number, color = Muted, fontSize = 12.sp)
        }
        IconButton(onClick = onRemove) { Icon(Icons.Filled.Close, "הסר", tint = Muted) }
    }
}

@Composable
fun AppsDialog(a: MainActivity, chosen: Set<String>, onDone: (Set<String>) -> Unit) {
    val all = remember { installedApps(a) }
    var sel by remember { mutableStateOf(chosen) }
    var q by remember { mutableStateOf("") }
    AlertDialog(onDismissRequest = { onDone(sel) },
        title = { Text("אפליקציות שעוברות") },
        text = {
            Column {
                OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("חיפוש") })
                LazyColumn(Modifier.heightIn(max = 380.dp)) {
                    items(all.filter { q.isBlank() || it.second.contains(q, true) }, key = { it.first }) { (pkg, label) ->
                        Row(Modifier.fillMaxWidth().clickable { sel = if (pkg in sel) sel - pkg else sel + pkg },
                            verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = pkg in sel, onCheckedChange = { sel = if (it) sel + pkg else sel - pkg })
                            Text(label, color = Ink)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onDone(sel) }) { Text("סיום") } })
}

// ============================== SETTINGS ==============================
@Composable
fun SettingsScreen(a: MainActivity) {
    val ver = Store.ver
    val always = remember(ver) { Store.always(a) }
    val perms = remember(ver) { a.perms() }
    val modes = remember(ver) { Store.modes(a) }
    val quick = remember(ver) { Store.quickMode(a) }

    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        TopBar("הגדרות", { a.screen = "home" })

        Section("תמיד עוברים – בכל מצב", "כשהם מתקשרים הטלפון יצלצל, והודעות מהם יגיעו עם צליל – גם לשעון") {
            if (always.isEmpty()) Text("הוסף כאן את הילדים", color = Warn, fontSize = 14.sp)
            always.forEachIndexed { i, p ->
                PersonRow(p) { Store.saveAlways(a, always.filterIndexed { j, _ -> j != i }) }
            }
            Button(onClick = { a.chooseContact { p -> Store.saveAlways(a, Store.always(a) + p) } }) {
                Icon(Icons.Filled.Add, null); Spacer(Modifier.width(4.dp)); Text("הוסף איש קשר")
            }
        }

        Section("הרשאות") {
            perms.forEach { p ->
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (p.ok) Icons.Filled.Check else Icons.Filled.Warning, null, tint = if (p.ok) Good else Warn)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(p.title + if (!p.required) " (מומלץ)" else "", color = Ink, fontSize = 15.sp)
                        Text(p.why, color = Muted, fontSize = 12.sp)
                    }
                    if (!p.ok) TextButton(onClick = { a.fix(p.key) }) { Text("אשר") }
                }
            }
            Text("אם 'גישה להתראות' חסומה ומופיע 'הגדרה מוגבלת': פתח את פרטי האפליקציה ← ⋮ למעלה ← 'אפשר הגדרות מוגבלות', ואז נסה שוב.",
                fontSize = 12.sp, color = Muted)
            TextButton(onClick = { a.openAppInfo() }) { Text("פרטי האפליקציה") }
        }

        Section("כפתור בהגדרות המהירות", "כפתור 'פסק זמן' בלוח שנפתח מלמעלה. הקשה מפעילה את המצב שתבחר כאן, הקשה נוספת מסיימת") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                modes.forEach { m ->
                    FilterChip(selected = quick == m.id, onClick = { Store.setQuickMode(a, m.id); QuickTile.update(a) },
                        label = { Text("${m.emoji} ${m.name} · ${durText(m.quickMinutes)}") })
                }
            }
            Text("להוספה: פתח את ההגדרות המהירות ← עיפרון/עריכה ← גרור את 'פסק זמן'.", fontSize = 12.sp, color = Muted)
        }

        Section("ווידג'ט למסך הבית", "כפתורים להפעלה ולכיבוי של המצבים בלחיצה אחת") {
            Text("להוספה: לחיצה ארוכה על מקום ריק במסך הבית ← ווידג'טים ← 'פסק זמן'. המצבים הידניים מופיעים ראשונים.",
                fontSize = 13.sp, color = Ink)
        }

        Section("השעון") {
            Text("פסק זמן מפעיל את 'נא לא להפריע' של הטלפון, וה־Galaxy Watch משתתק יחד איתו. ודא שבאפליקציית Galaxy Wearable מופעל סנכרון של 'נא לא להפריע' עם הטלפון.",
                fontSize = 14.sp, color = Ink)
            Text("כיבוי 'נא לא להפריע' מהשעון או מהטלפון מסיים גם את פסק הזמן.", fontSize = 13.sp, color = Muted)
        }
    }
}

// ============================== MISSED ==============================
@Composable
fun MissedScreen(a: MainActivity) {
    val ver = Store.ver
    val held = remember(ver) { Store.held(a) }
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(16.dp)) {
        TopBar("מה חיכה לך", { a.screen = "home" }) {
            if (held.isNotEmpty()) TextButton(onClick = { Store.saveHeld(a, emptyList()) }) { Text("נקה") }
        }
        if (held.isEmpty()) Text("אין התראות שחיכו 🙂", color = Muted, modifier = Modifier.padding(top = 24.dp))
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(held, key = { it.key + it.time }) { h ->
                Card(Modifier.fillMaxWidth().clickable { a.launchApp(h.pkg) }, shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = Color.White)) {
                    Column(Modifier.padding(12.dp)) {
                        Row {
                            Text(appLabel(a, h.pkg), fontSize = 12.sp, color = Brand, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                            Text(hhmm(h.time), fontSize = 12.sp, color = Muted)
                        }
                        if (h.title.isNotBlank()) Text(h.title, fontWeight = FontWeight.Bold, color = Ink)
                        if (h.text.isNotBlank()) Text(h.text, color = Ink, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}
