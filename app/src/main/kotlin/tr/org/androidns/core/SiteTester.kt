package tr.org.androidns.core

import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLConnection
import java.net.UnknownHostException
import java.security.cert.CertificateException
import javax.net.ssl.SSLPeerUnverifiedException

class TestResult(val success: Boolean, val message: String)

private const val TEST_TIMEOUT = 8_000

/**
 * Siteye sertifikası doğrulanan gerçek bir HTTPS isteği yapar. Arka planda çağrılmalıdır.
 * @param open isteğin hangi ağdan gideceğini belirler
 */
fun testSite(site: String, open: (URL) -> URLConnection = URL::openConnection): TestResult {
    val started = System.nanoTime()
    val connection = open(URL("https://$site/")) as HttpURLConnection
    return try {
        connection.connectTimeout = TEST_TIMEOUT
        connection.readTimeout = TEST_TIMEOUT
        connection.instanceFollowRedirects = false
        connection.useCaches = false
        connection.setRequestProperty("User-Agent", "Mozilla/5.0")
        connection.setRequestProperty("Connection", "close")
        val code = connection.responseCode
        TestResult(true, "açılıyor (HTTP $code, ${(System.nanoTime() - started) / 1_000_000} ms)")
    } catch (error: IOException) {
        TestResult(false, describe(error))
    } finally {
        connection.disconnect()
    }
}

private fun describe(error: IOException): String {
    val causes = generateSequence<Throwable>(error) { it.cause }.take(8)
    return when {
        error is UnknownHostException -> "adres çözülemedi (DNS engeli veya yanlış ad)"
        error is SSLPeerUnverifiedException || causes.any { it is CertificateException } ->
            "sahte sertifika geldi (engel sayfasına yönlendiriliyor olabilir)"
        error is SocketTimeoutException -> "zaman aşımı (engelleniyor olabilir)"
        causes.any { it is SocketException } || "reset" in error.message.orEmpty() || "closed" in error.message.orEmpty() ->
            "bağlantı kesildi (engelleniyor olabilir)"
        else -> "bağlanılamadı (${error.message ?: error.javaClass.simpleName})"
    }
}
