package app.retilo.collector.device

import app.retilo.collector.BuildConfig
import app.retilo.collector.core.Pairs
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLEncoder
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/** Opis po polsku, do pokazania pracownikowi. [status] 0 = nie było odpowiedzi serwera. */
class HttpFailure(val status: Int, message: String) : IOException(message)

/** API kolektorów: formularze w jedną stronę, wiersze „klucz=wartość” w drugą. */
class Http(private val settings: Settings) {
    fun get(path: String): Map<String, String> = Pairs.parse(text(path))

    fun text(path: String): String = open(path, null) { it.inputStream.readBytes().toString(Charsets.UTF_8) }

    fun post(path: String, form: Map<String, String> = emptyMap()): Map<String, String> =
        open(path, form) { Pairs.parse(it.inputStream.readBytes().toString(Charsets.UTF_8)) }

    fun <T> open(path: String, form: Map<String, String>?, read: (HttpURLConnection) -> T): T {
        val connection = try {
            URL(settings.server + path).openConnection() as HttpURLConnection
        } catch (error: Exception) {
            throw HttpFailure(0, "Zły adres serwera: ${settings.server}")
        }
        try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 60_000
            connection.useCaches = false
            connection.setRequestProperty("X-Collector-Version", VERSION)
            if (settings.paired) connection.setRequestProperty("Authorization", "Bearer " + settings.key)
            if (form != null) {
                val body = form.entries.joinToString("&") { (name, value) ->
                    name + "=" + URLEncoder.encode(value, "UTF-8")
                }.toByteArray()
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
                connection.setFixedLengthStreamingMode(body.size)
                connection.outputStream.use { it.write(body) }
            }
            val status = connection.responseCode
            if (status !in 200..299) throw HttpFailure(status, describe(connection, status))
            // Strona logowania sieci Wi-Fi odpowiada 200 zamiast serwera.
            if (connection.contentType.orEmpty().startsWith("text/html")) {
                throw HttpFailure(0, "Ta sieć Wi-Fi nie przepuszcza do retilo")
            }
            return read(connection)
        } catch (error: HttpFailure) {
            throw error
        } catch (error: UnknownHostException) {
            throw HttpFailure(0, "Brak sieci")
        } catch (error: ConnectException) {
            throw HttpFailure(0, "Brak połączenia z serwerem")
        } catch (error: SocketTimeoutException) {
            throw HttpFailure(0, "Serwer nie odpowiada")
        } catch (error: SSLException) {
            throw HttpFailure(0, "Nie udało się bezpiecznie połączyć z serwerem")
        } catch (error: IOException) {
            throw HttpFailure(0, "Połączenie zostało przerwane")
        } finally {
            connection.disconnect()
        }
    }

    private fun describe(connection: HttpURLConnection, status: Int): String {
        val body = connection.errorStream?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
        val detail = try {
            JSONObject(body).optString("detail")
        } catch (_: JSONException) {
            ""
        }
        return detail.ifEmpty { "Błąd serwera $status" }
    }

    companion object {
        /** Po „android/” serwer rozpoznaje, że to nie kolektor z Windows CE, i daje wersję programu dla Androida. */
        const val VERSION = "android/" + BuildConfig.VERSION_NAME
    }
}
