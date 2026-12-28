package app.retilo.collector.device

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import app.retilo.collector.core.Journal

/**
 * Skaner Zebry przez DataWedge: aplikacja zakłada w nim swój profil, więc na urządzeniu nie trzeba nic ustawiać.
 * Zeskanowany kod przychodzi komunikatem, a nie jako wpisywany tekst, więc nie trafia do przypadkowego pola.
 */
class Scanner(private val context: Context, private val onScan: (String) -> Unit) {
    /** Urządzenie ma skaner Zebry; inaczej zostaje aparat. */
    val present: Boolean = try {
        context.packageManager.getPackageInfo(DATAWEDGE, 0)
        true
    } catch (_: android.content.pm.PackageManager.NameNotFoundException) {
        false
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(from: Context, intent: Intent) {
            when (intent.action) {
                SCAN -> intent.getStringExtra("com.symbol.datawedge.data_string")?.trim()?.takeIf(String::isNotEmpty)
                    ?.let(onScan)
                RESULT -> if (intent.getStringExtra("RESULT") == "FAILURE") {
                    Journal.write("DataWedge: ${intent.getStringExtra("COMMAND")} nie przyjęte")
                }
            }
        }
    }

    fun start(activity: Activity) {
        if (!present) return
        val filter = IntentFilter().apply {
            addAction(SCAN)
            addAction(RESULT)
            addCategory(Intent.CATEGORY_DEFAULT)
        }
        // Nadaje DataWedge, czyli inna aplikacja, więc odbiornik musi być widoczny z zewnątrz.
        if (Build.VERSION.SDK_INT >= 33) activity.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
        else activity.registerReceiver(receiver, filter)
        configure()
    }

    fun stop(activity: Activity) {
        if (present) activity.unregisterReceiver(receiver)
    }

    /** Skan z przycisku na ekranie, bez spustu z boku. */
    fun trigger() = send("com.symbol.datawedge.api.SOFT_SCAN_TRIGGER", "START_SCANNING")

    private fun configure() {
        send("com.symbol.datawedge.api.CREATE_PROFILE", PROFILE)
        val app = Bundle().apply {
            putString("PACKAGE_NAME", context.packageName)
            putStringArray("ACTIVITY_LIST", arrayOf("*"))
        }
        val barcode = plugin("BARCODE") {
            putString("scanner_selection", "auto")
            putString("scanner_input_enabled", "true")
            // Sygnał daje aplikacja, bo wie, czy kod jest dobry.
            putString("decode_audio_feedback_uri", "")
            putString("decode_haptic_feedback", "false")
            for (code in listOf("ean13", "ean8", "upca", "upce0", "code128", "code39", "qrcode", "datamatrix", "i2of5")) {
                putString("decoder_$code", "true")
            }
        }
        val intent = plugin("INTENT") {
            putString("intent_output_enabled", "true")
            putString("intent_action", SCAN)
            putString("intent_category", Intent.CATEGORY_DEFAULT)
            putString("intent_delivery", "2")
        }
        val keys = plugin("KEYSTROKE") { putString("keystroke_output_enabled", "false") }
        context.sendBroadcast(
            command().putExtra(
                "com.symbol.datawedge.api.SET_CONFIG",
                Bundle().apply {
                    putString("PROFILE_NAME", PROFILE)
                    putString("PROFILE_ENABLED", "true")
                    putString("CONFIG_MODE", "CREATE_IF_NOT_EXIST")
                    putParcelableArray("APP_LIST", arrayOf(app))
                    putParcelableArrayList("PLUGIN_CONFIG", arrayListOf(barcode, intent, keys))
                },
            ),
        )
    }

    private fun plugin(name: String, params: Bundle.() -> Unit) = Bundle().apply {
        putString("PLUGIN_NAME", name)
        putString("RESET_CONFIG", "true")
        putBundle("PARAM_LIST", Bundle().apply(params))
    }

    private fun command() = Intent("com.symbol.datawedge.api.ACTION").setPackage(DATAWEDGE)
        .putExtra("SEND_RESULT", "true").putExtra("COMMAND_IDENTIFIER", "retilo")

    private fun send(name: String, value: String) = context.sendBroadcast(command().putExtra(name, value))

    private companion object {
        const val DATAWEDGE = "com.symbol.datawedge"
        const val PROFILE = "retilo kolektor"
        const val SCAN = "app.retilo.collector.SCAN"
        const val RESULT = "com.symbol.datawedge.api.RESULT_ACTION"
    }
}
