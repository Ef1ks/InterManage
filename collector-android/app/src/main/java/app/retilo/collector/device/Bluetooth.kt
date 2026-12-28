package app.retilo.collector.device

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import app.retilo.collector.core.Journal
import java.io.Closeable
import java.io.IOException
import java.util.Timer
import java.util.UUID
import kotlin.concurrent.schedule

/** Drukarka nie jest gotowa albo nie da się z nią połączyć; opis do pokazania pracownikowi. */
class PrinterProblem(message: String) : Exception(message)

fun showMac(mac: String): String = mac.chunked(2).joinToString(":")

/** Uprawnienie do łączenia z drukarkami; przed Androidem 12 jest od instalacji. */
fun bluetoothAllowed(context: Context): Boolean = Build.VERSION.SDK_INT < 31 ||
    context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

/** Połączenie szeregowe Bluetooth z drukarką Zebra. Każda operacja ma limit czasu: samo gniazdo go nie ma. */
@SuppressLint("MissingPermission")
class BluetoothLink private constructor(private val socket: BluetoothSocket) : Closeable {
    fun send(text: String) = send(text.toByteArray(Charsets.UTF_8))

    /** Czcionka ceny (kilkaset KB) idzie do drukarki długo, stąd limit zależny od wielkości. */
    fun send(data: ByteArray) = limited(SEND_LIMIT + data.size / 4L) {
        val output = socket.outputStream
        for (start in data.indices step CHUNK) output.write(data, start, minOf(CHUNK, data.size - start))
        output.flush()
    }

    /** Ustawienie drukarki; pusty tekst, gdy go nie zna albo nie odpowiada. */
    fun variable(name: String): String = variables(listOf(name))?.first().orEmpty()

    /** Kilka ustawień jednym pytaniem; null, gdy drukarka nie odpowiada. */
    fun variables(names: List<String>): List<String>? {
        skip()
        send(names.joinToString("") { "! U1 getvar \"$it\"\r\n" })
        val answer = receive(ANSWER_LIMIT) { text -> text.count { it == '"' } >= names.size * 2 }
        val parts = answer.split('"')
        if (parts.size < names.size * 2 + 1) return null
        return names.indices.map { i -> parts[i * 2 + 1].trim().let { if (it == "?") "" else it } }
    }

    /** Wysyła polecenie i czyta odpowiedź do [ending]. */
    fun query(command: String, ending: String, limit: Long = ANSWER_LIMIT): String {
        skip()
        send(command)
        return receive(limit) { it.contains(ending, ignoreCase = true) }
    }

    private fun receive(limit: Long, complete: (String) -> Boolean): String {
        val input = socket.inputStream
        val until = SystemClock.elapsedRealtime() + limit
        val text = StringBuilder()
        val buffer = ByteArray(1024)
        while (SystemClock.elapsedRealtime() < until) {
            if (input.available() > 0) {
                val count = input.read(buffer)
                if (count < 0) throw IOException("koniec połączenia")
                text.append(String(buffer, 0, count, Charsets.ISO_8859_1))
                if (complete(text.toString())) break
            } else {
                Thread.sleep(20)
            }
        }
        return text.toString()
    }

    private fun skip() {
        val input = socket.inputStream
        while (input.available() > 0) input.read(ByteArray(input.available()))
    }

    private fun limited(limit: Long, action: () -> Unit) {
        val guard = TIMER.schedule(limit) { close() }
        try {
            action()
        } finally {
            guard.cancel()
        }
    }

    override fun close() {
        try {
            socket.close()
        } catch (_: IOException) {
            // Już rozłączona.
        }
    }

    companion object {
        private val SERIAL_PORT: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
        private const val CHUNK = 4096
        private const val ANSWER_LIMIT = 3_000L
        private const val SEND_LIMIT = 15_000L
        private const val CONNECT_LIMIT = 15_000L
        private val TIMER = Timer("drukarka-limit", true)

        fun connect(context: Context, mac: String, pin: String): BluetoothLink {
            val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
                ?: throw PrinterProblem("To urządzenie nie ma Bluetootha.")
            if (!bluetoothAllowed(context)) {
                throw PrinterProblem("Kolektor nie ma zgody na Bluetooth. Włącz ją w ustawieniach aplikacji.")
            }
            if (!adapter.isEnabled) throw PrinterProblem("Bluetooth jest wyłączony. Włącz go w ustawieniach kolektora.")
            val device = try {
                adapter.getRemoteDevice(showMac(mac))
            } catch (_: IllegalArgumentException) {
                throw PrinterProblem("Zły adres drukarki: $mac.")
            }
            // Drukarka bez PIN-u łączy się bez parowania; z PIN-em (albo gdy tego wymaga) przez parowanie.
            val ways = if (pin.isEmpty()) listOf(false, true) else listOf(true, false)
            var last: IOException? = null
            for (secure in ways) {
                try {
                    return BluetoothLink(open(context, device, pin, secure))
                } catch (error: IOException) {
                    Journal.write("Drukarka ${showMac(mac)}, ${if (secure) "z parowaniem" else "bez parowania"}: ${error.message}")
                    last = error
                }
            }
            val bonded = device.bondState == BluetoothDevice.BOND_BONDED
            throw PrinterProblem(
                "Drukarka nie odpowiada. Sprawdź, czy jest włączona i blisko, i czy nie drukuje z niej teraz inny kolektor." +
                    if (last != null && !bonded && pin.isNotEmpty()) " Może też mieć inny PIN niż w retilo." else "",
            )
        }

        private fun open(context: Context, device: BluetoothDevice, pin: String, secure: Boolean): BluetoothSocket {
            val socket = if (secure) device.createRfcommSocketToServiceRecord(SERIAL_PORT)
            else device.createInsecureRfcommSocketToServiceRecord(SERIAL_PORT)
            val receiver = if (secure && pin.isNotEmpty()) PinReceiver(device, pin) else null
            receiver?.let {
                val filter = IntentFilter(BluetoothDevice.ACTION_PAIRING_REQUEST)
                filter.priority = IntentFilter.SYSTEM_HIGH_PRIORITY - 1
                if (Build.VERSION.SDK_INT >= 33) context.registerReceiver(it, filter, Context.RECEIVER_EXPORTED)
                else context.registerReceiver(it, filter)
            }
            val guard = TIMER.schedule(CONNECT_LIMIT) { socket.close() }
            try {
                socket.connect()
                return socket
            } catch (error: IOException) {
                socket.close()
                throw error
            } finally {
                guard.cancel()
                receiver?.let(context::unregisterReceiver)
            }
        }
    }

    /** Podaje PIN drukarki z retilo zamiast pytać pracownika. */
    private class PinReceiver(private val device: BluetoothDevice, private val pin: String) : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            @Suppress("DEPRECATION")
            val asking: BluetoothDevice? = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
            val variant = intent.getIntExtra(BluetoothDevice.EXTRA_PAIRING_VARIANT, BluetoothAdapter.ERROR)
            if (asking?.address != device.address || variant != BluetoothDevice.PAIRING_VARIANT_PIN) return
            try {
                if (device.setPin(pin.toByteArray(Charsets.UTF_8)) && isOrderedBroadcast) abortBroadcast()
            } catch (error: SecurityException) {
                Journal.write("PIN drukarki", error)
            }
        }
    }
}
