package com.ilan.timeout

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.ContactsContract
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.app.NotificationManagerCompat

data class Perm(val key: String, val title: String, val why: String, val ok: Boolean, val required: Boolean)

class MainActivity : ComponentActivity() {
    var screen by mutableStateOf("home")

    private var onContact: ((Person) -> Unit)? = null

    private val pickContact = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val uri = res.data?.data ?: return@registerForActivityResult
        try {
            contentResolver.query(uri, arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER), null, null, null)?.use { c ->
                if (c.moveToFirst()) onContact?.invoke(Person(c.getString(0) ?: "", c.getString(1) ?: ""))
            }
        } catch (_: Throwable) { toast("לא הצלחתי לקרוא את איש הקשר") }
    }

    fun chooseContact(cb: (Person) -> Unit) {
        onContact = cb
        try { pickContact.launch(Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI)) } catch (_: Throwable) {}
    }

    private val askRuntime = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        Engine.refresh(this)
    }

    fun has(p: String) = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    fun perms(): List<Perm> {
        val nm = getSystemService(NotificationManager::class.java)
        val pm = getSystemService(PowerManager::class.java)
        val l = ArrayList<Perm>()
        l.add(Perm("dnd", "גישה ל'נא לא להפריע'", "כדי להפעיל ולכבות את ההשתקה בטלפון ובשעון", nm.isNotificationPolicyAccessGranted, true))
        l.add(Perm("listener", "גישה להתראות", "כדי להעביר התראות מהילדים ולשמור את מה שפספסת",
            NotificationManagerCompat.getEnabledListenerPackages(this).contains(packageName), true))
        if (Build.VERSION.SDK_INT >= 33)
            l.add(Perm("post", "הצגת התראות", "להתראת 'פעיל עד…' ולסיכום בסוף", has(Manifest.permission.POST_NOTIFICATIONS), true))
        l.add(Perm("cal", "קריאת היומן", "כדי להפעיל מצבים לפי פגישות וטיפולים ביומן", has(Manifest.permission.READ_CALENDAR), false))
        l.add(Perm("phone", "זיהוי שיחות נכנסות", "כדי לצלצל רק למי שמותר לו לעבור",
            has(Manifest.permission.READ_PHONE_STATE) && has(Manifest.permission.READ_CALL_LOG) && has(Manifest.permission.READ_CONTACTS), false))
        l.add(Perm("battery", "פעולה ללא הגבלת סוללה", "כדי שסמסונג לא תעצור את האפליקציה ברקע",
            pm.isIgnoringBatteryOptimizations(packageName), false))
        return l
    }

    fun fix(key: String) {
        try {
            when (key) {
                "dnd" -> startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
                "listener" -> {
                    startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                    toast("אם מופיע 'הגדרה מוגבלת': פרטי האפליקציה ← ⋮ ← אפשר הגדרות מוגבלות")
                }
                "post" -> askRuntime.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
                "cal" -> askRuntime.launch(arrayOf(Manifest.permission.READ_CALENDAR))
                "phone" -> askRuntime.launch(arrayOf(Manifest.permission.READ_PHONE_STATE, Manifest.permission.READ_CALL_LOG, Manifest.permission.READ_CONTACTS))
                "battery" -> startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
            }
        } catch (_: Throwable) {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }
    }

    fun openAppInfo() = try {
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
    } catch (_: Throwable) {}

    fun launchApp(pkg: String) {
        packageManager.getLaunchIntentForPackage(pkg)?.let { try { startActivity(it) } catch (_: Throwable) {} }
    }

    fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        intent?.getStringExtra("screen")?.let { screen = it }
        setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) { App(this) }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.getStringExtra("screen")?.let { screen = it }
    }

    override fun onResume() {
        super.onResume()
        Engine.refresh(this)
    }
}

fun installedApps(c: Context): List<Pair<String, String>> {
    val pm = c.packageManager
    val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    return pm.queryIntentActivities(i, 0)
        .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
        .distinctBy { it.first }
        .filter { it.first != c.packageName }
        .sortedBy { it.second }
}
