package tr.org.androidns.core

private val METHODS = setOf("GET", "HEAD", "POST", "PUT", "DELETE", "CONNECT", "OPTIONS", "PATCH")
private val REQUEST_LINE = Regex("([A-Z]+) (\\S+) HTTP/1\\.[01]\r\n")
private val HOST = Regex("\r\n(host):( ?)([^\r\n]+)", RegexOption.IGNORE_CASE)
private val USER_AGENT = Regex("\r\nuser-agent:[^\r\n]*", RegexOption.IGNORE_CASE)

/** Şifresiz bir HTTP isteğinin başlığı. Latin-1 metinde her karakter bir bayttır. */
class HttpRequest private constructor(private val text: String, private val line: MatchResult, hostMatch: MatchResult) {
    private val hostField = hostMatch.groups[1]!!.range
    private val hostSpace = hostMatch.groups[2]!!.range
    private val hostValue = hostMatch.groups[3]!!.range

    val method = line.groupValues[1]
    val host: String = hostMatch.groupValues[3].trim().let { if (it.endsWith("]")) it else it.substringBeforeLast(':') }

    /** Aynı istek ikinci kez gönderilirse sunucuda yan etki oluşmaz. */
    val isRepeatable get() = method == "GET" || method == "HEAD"

    /** Başlık değişikliklerini uygular; boy değişmez. */
    fun disguised(settings: Settings): ByteArray {
        val out = StringBuilder(text)
        if (settings.hostReplace) out.replace(hostField.first, hostField.last + 1, "hoSt")
        if (settings.hostMixCase) {
            for ((index, at) in hostValue.withIndex()) {
                out.setCharAt(at, if (index % 2 == 1) text[at].uppercaseAscii() else text[at].lowercaseAscii())
            }
        }
        if (!hostSpace.isEmpty() && (settings.hostRemoveSpace || settings.additionalSpace)) {
            // Silinen boşluk, boyu korumak için zararsız bir yere eklenir.
            val target = if (settings.additionalSpace) line.groups[2]!!.range.first
                else USER_AGENT.find(text)?.let { it.range.last + 1 }
            if (target != null) {
                out.deleteCharAt(hostSpace.first)
                out.insert(if (target > hostSpace.first) target - 1 else target, ' ')
            }
        }
        return out.toString().toByteArray(Charsets.ISO_8859_1)
    }

    companion object {
        fun parse(data: ByteArray): HttpRequest? {
            val text = String(data, Charsets.ISO_8859_1)
            val line = REQUEST_LINE.matchAt(text, 0) ?: return null
            if (line.groupValues[1] !in METHODS) return null
            val host = HOST.find(text, line.range.last - 1) ?: return null
            return HttpRequest(text, line, host)
        }

        /** Veri, devamı beklenmeye değer bir HTTP isteğinin başı olabilir mi? */
        fun mayStart(data: ByteArray): Boolean {
            val word = String(data, 0, minOf(data.size, 8), Charsets.ISO_8859_1).substringBefore(' ')
            return METHODS.any { it == word || (data.size < 8 && it.startsWith(word)) }
        }

        fun isComplete(data: ByteArray) = String(data, Charsets.ISO_8859_1).contains("\r\n\r\n")

        /** Host başlığındaki alan adının orta konumu; başlık yoksa 0. */
        fun nameMiddle(data: ByteArray) = HOST.find(String(data, Charsets.ISO_8859_1))?.groups?.get(3)
            ?.range?.let { (it.first + it.last + 1) / 2 } ?: 0

        /** Host başlığını sona taşır: önünde sahte isteğin sığacağı kadar yer açılır. */
        fun withHostLast(data: ByteArray): ByteArray {
            val text = String(data, Charsets.ISO_8859_1)
            val end = text.indexOf("\r\n\r\n")
            val host = HOST.find(text)?.takeIf { it.range.last < end } ?: return data
            return (text.substring(0, host.range.first) + text.substring(host.range.last + 1, end) +
                host.value + text.substring(end)).toByteArray(Charsets.ISO_8859_1)
        }

        /** Tam [size] bayt tutan zararsız bir istek; sığmıyorsa null. */
        fun decoy(host: String, size: Int): ByteArray? {
            val padding = size - "GET / HTTP/1.1\r\nHost: $host\r\n\r\n".length
            if (padding < 0) return null
            return "GET /${"a".repeat(padding)} HTTP/1.1\r\nHost: $host\r\n\r\n".toByteArray(Charsets.ISO_8859_1)
        }

        /** Araya sokulan 'engellendi' yönlendirmesi mi? */
        fun isBlockRedirect(data: ByteArray): Boolean {
            val text = String(data, Charsets.ISO_8859_1)
            return (text.startsWith("HTTP/1.1 302 ") || text.startsWith("HTTP/1.0 302 ")) &&
                "\r\nLocation: http://" in text && "\r\nConnection: close" in text
        }

        // Türkçe dil ayarında 'i' → 'İ' olmaması için yalnızca ASCII harfler çevrilir.
        private fun Char.uppercaseAscii() = if (this in 'a'..'z') this - 32 else this
        private fun Char.lowercaseAscii() = if (this in 'A'..'Z') this + 32 else this
    }
}
