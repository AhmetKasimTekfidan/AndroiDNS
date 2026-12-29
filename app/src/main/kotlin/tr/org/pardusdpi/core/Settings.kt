package tr.org.pardusdpi.core

import java.net.IDN
import java.net.InetAddress

/** Kullanıcının ayarları. Alan adları ve varsayılanlar Pardus sürümüyle aynıdır. */
data class Settings(
    val preset: String = CUSTOM,

    // Engelleme yanıtları
    val blockPassive: Boolean = false,
    val blockQuic: Boolean = false,

    // HTTP başlık oyunları
    val hostReplace: Boolean = false,
    val hostRemoveSpace: Boolean = false,
    val hostMixCase: Boolean = false,
    val additionalSpace: Boolean = false,
    val httpAllPorts: Boolean = false,

    // Parçalama (0 = kapalı)
    val httpFrag: Int = 0,
    val httpPersistentFrag: Int = 0,
    val httpPersistentNowait: Boolean = false,
    val httpsFrag: Int = 0,
    val fragBySni: Boolean = false,
    val splitName: Boolean = false,
    val tlsRecord: Boolean = false,
    val reverseFrag: Boolean = false,
    val maxPayload: Int = 0,

    // Sahte paketler
    val setTtl: Int = 0,
    val autoTtl: Boolean = false,
    val autoTtlMax: Int = 10,
    val minTtl: Int = 2,
    val fakeSni: List<String> = emptyList(),
    val fakeHex: List<String> = emptyList(),
    val fakeRandom: Boolean = false,

    // Yöntem değişince korunan ayarlar
    val extraPorts: List<Int> = emptyList(),
    val dnsAddr: String = "",
    val dnsPort: Int = 53,
    val dnsv6Addr: String = "",
    val dnsv6Port: Int = 53,
    val blacklist: Boolean = false,
    val allowNoSni: Boolean = false,
    val hosts: List<String> = emptyList(),
) {
    val sendsFakes get() = setTtl > 0 || autoTtl
    val redirectsDns get() = dnsAddr.isNotEmpty() || dnsv6Addr.isNotEmpty()

    private val hostSet = hosts.toHashSet()

    /** Alan adı (veya üst alanı) listede mi? Liste kapalıysa her site uygundur. */
    fun matches(host: String): Boolean {
        if (!blacklist) return true
        if (host.isEmpty()) return allowNoSni
        return generateSequence(host.lowercase().trimEnd('.')) { it.substringAfter('.', "").ifEmpty { null } }
            .any { it in hostSet }
    }

    companion object {
        const val CUSTOM = "ozel"
    }
}

class Preset(val id: String, val label: String, val settings: Settings)

private val legacy = Settings(blockPassive = true, hostReplace = true, hostRemoveSpace = true)
private val modern = Settings(blockPassive = true, httpFrag = 2, httpsFrag = 2, reverseFrag = true, maxPayload = 1200)
private val legacySlow = legacy.copy(httpFrag = 2, httpPersistentFrag = 2, httpPersistentNowait = true)

/**
 * Hazır yöntemler. Android, root olmadan yanlış sıra numaralı ve yanlış sağlamalı paket
 * göndertmez; Mod 6-9'da bunların yerini TLS kaydını bölme ve ad bölme alır.
 */
val PRESETS = listOf(
    Preset("turkiye", "Türkiye (önerilen)", modern.copy(setTtl = 5, blockQuic = true)),
    Preset("guclu", "Güçlü: site adını ortasından böl",
        modern.copy(splitName = true, tlsRecord = true, setTtl = 5, blockQuic = true)),
    Preset("mod9", "Mod 9: ad + TLS kaydı bölme, QUIC kapalı",
        modern.copy(splitName = true, tlsRecord = true, blockQuic = true)),
    Preset("mod8", "Mod 8: ad + TLS kaydı bölme", modern.copy(splitName = true, tlsRecord = true)),
    Preset("mod7", "Mod 7: TLS kaydı bölme", modern.copy(tlsRecord = true)),
    Preset("mod6", "Mod 6: site adını bölme", modern.copy(splitName = true)),
    Preset("mod5", "Mod 5: otomatik TTL", modern.copy(autoTtl = true, minTtl = 3)),
    Preset("mod4", "Mod 4: en hızlı, parçalama yok", legacy),
    Preset("mod3", "Mod 3: hızlı", legacy.copy(httpsFrag = 40)),
    Preset("mod2", "Mod 2: dengeli", legacySlow.copy(httpsFrag = 40)),
    Preset("mod1", "Mod 1: en uyumlu, yavaş", legacySlow.copy(httpsFrag = 2)),
)

class DnsChoice(val id: String, val label: String, val addr: String, val port: Int, val v6Addr: String, val v6Port: Int) {
    fun applyTo(settings: Settings) =
        settings.copy(dnsAddr = addr, dnsPort = port, dnsv6Addr = v6Addr, dnsv6Port = v6Port)
}

val DNS_CHOICES = listOf(
    DnsChoice("yandex", "Yandex DNS", "77.88.8.8", 1253, "2a02:6b8::feed:ff", 1253),
    DnsChoice("quad9", "Quad9 DNS", "9.9.9.9", 9953, "2620:fe::fe", 9953),
    DnsChoice("kapali", "Yönlendirme yok", "", 53, "", 53),
)

/** Ayarlara uyan hazır DNS seçeneği; özel ayarda null. */
fun Settings.dnsChoice() = DNS_CHOICES.firstOrNull { it.applyTo(this) == this }

fun Settings.withPreset(preset: Preset) = preset.settings.copy(
    preset = preset.id, extraPorts = extraPorts, dnsAddr = dnsAddr, dnsPort = dnsPort,
    dnsv6Addr = dnsv6Addr, dnsv6Port = dnsv6Port, blacklist = blacklist, allowNoSni = allowNoSni, hosts = hosts)

val DEFAULT_SETTINGS = DNS_CHOICES[0].applyTo(Settings().withPreset(PRESETS[0]))

// --- Tek tek ayarlar: Gelişmiş sayfası, doğrulama ve kayıt aynı listeyi kullanır ---

/** @property flag GoodbyeDPI'deki karşılığı */
sealed class Option(val key: String, val label: String, val flag: String, val independent: Boolean)

class Toggle(key: String, label: String, flag: String, independent: Boolean = false,
             val get: (Settings) -> Boolean, val set: Settings.(Boolean) -> Settings) : Option(key, label, flag, independent)

class Number(key: String, label: String, flag: String, val range: IntRange, independent: Boolean = false,
             val get: (Settings) -> Int, val set: Settings.(Int) -> Settings) : Option(key, label, flag, independent)

/** Metin veya virgülle ayrılmış liste. [set] geçersiz girişte IllegalArgumentException atar. */
class Text(key: String, label: String, flag: String, independent: Boolean = false,
           val get: (Settings) -> String, val set: Settings.(String) -> Settings) : Option(key, label, flag, independent)

private val size = 0..65535
private val port = 1..65535

val OPTION_GROUPS: List<Pair<String, List<Option>>> = listOf(
    "Engelleme yanıtları" to listOf(
        Toggle("block_passive", "Bağlantı kesilirse güçlü yöntemle yeniden dene", "-p", get = { it.blockPassive }) { copy(blockPassive = it) },
        Toggle("block_quic", "QUIC / HTTP3'ü engelle", "-q", get = { it.blockQuic }) { copy(blockQuic = it) }),
    "Parçalama" to listOf(
        Number("https_frag", "HTTPS parça boyutu (0: kapalı)", "-e", size, get = { it.httpsFrag }) { copy(httpsFrag = it) },
        Number("http_frag", "HTTP parça boyutu (0: kapalı)", "-f", size, get = { it.httpFrag }) { copy(httpFrag = it) },
        Number("http_persistent_frag", "Sonraki HTTP istekleri (0: kapalı)", "-k", size, get = { it.httpPersistentFrag }) { copy(httpPersistentFrag = it) },
        Toggle("http_persistent_nowait", "İkinci parçayı beklemeden gönder", "-n", get = { it.httpPersistentNowait }) { copy(httpPersistentNowait = it) },
        Toggle("frag_by_sni", "Site adının önünden böl", "--frag-by-sni", get = { it.fragBySni }) { copy(fragBySni = it) },
        Toggle("split_name", "Site adını ortasından böl", "yok, PardusDPI'ye özgü", get = { it.splitName }) { copy(splitName = it) },
        Toggle("tls_record", "TLS kaydını ikiye böl", "yok, telefona özgü", get = { it.tlsRecord }) { copy(tlsRecord = it) },
        Toggle("reverse_frag", "Parçaları ters sırada gönder", "--reverse-frag", get = { it.reverseFrag }) { copy(reverseFrag = it) },
        Number("max_payload", "Bundan büyük sonraki HTTP paketlerini atla (0: kapalı)", "--max-payload", size, get = { it.maxPayload }) { copy(maxPayload = it) }),
    "Sahte paketler" to listOf(
        Number("set_ttl", "Sabit TTL (0: kapalı)", "--set-ttl", 0..255, get = { it.setTtl }) { copy(setTtl = it) },
        Toggle("auto_ttl", "TTL değerini otomatik bul", "--auto-ttl", get = { it.autoTtl }) { copy(autoTtl = it) },
        Number("auto_ttl_max", "Otomatik TTL: en çok", "m", 2..255, get = { it.autoTtlMax }) { copy(autoTtlMax = it) },
        Number("min_ttl", "En az sunucu uzaklığı", "--min-ttl", 1..255, get = { it.minTtl }) { copy(minTtl = it) },
        Text("fake_sni", "Sahte site adları", "--fake-with-sni", get = { it.fakeSni.joinToString() }) { copy(fakeSni = items(it).map(::hostName)) },
        Text("fake_hex", "Sahte paket içerikleri (hex)", "--fake-from-hex", get = { it.fakeHex.joinToString() }) { text ->
            copy(fakeHex = items(text).map { it.lowercase().also(::hexBytes) })
        },
        Toggle("fake_random", "Rastgele sahte paket içeriği", "--fake-gen", get = { it.fakeRandom }) { copy(fakeRandom = it) }),
    "HTTP başlıkları" to listOf(
        Toggle("host_replace", "Host yerine hoSt yaz", "-r", get = { it.hostReplace }) { copy(hostReplace = it) },
        Toggle("host_remove_space", "Host boşluğunu kaldır", "-s", get = { it.hostRemoveSpace }) { copy(hostRemoveSpace = it) },
        Toggle("host_mix_case", "Alan adını karışık harfle yaz", "-m", get = { it.hostMixCase }) { copy(hostMixCase = it) },
        Toggle("additional_space", "Ek boşluk (bazı siteleri bozabilir)", "-a", get = { it.additionalSpace }) { copy(additionalSpace = it) },
        Toggle("http_all_ports", "HTTP'yi tüm portlarda ara", "-w", get = { it.httpAllPorts }) { copy(httpAllPorts = it) }),
    "Portlar ve DNS" to listOf(
        Text("extra_ports", "Ek TCP portları", "--port", true, get = { it.extraPorts.joinToString() }) { copy(extraPorts = ports(it)) },
        Text("dns_addr", "IPv4 DNS adresi", "--dns-addr", true, get = { it.dnsAddr }) { copy(dnsAddr = address(it, 4)) },
        Number("dns_port", "IPv4 DNS portu", "--dns-port", port, true, get = { it.dnsPort }) { copy(dnsPort = it) },
        Text("dnsv6_addr", "IPv6 DNS adresi", "--dnsv6-addr", true, get = { it.dnsv6Addr }) { copy(dnsv6Addr = address(it, 16)) },
        Number("dnsv6_port", "IPv6 DNS portu", "--dnsv6-port", port, true, get = { it.dnsv6Port }) { copy(dnsv6Port = it) }),
)

/** Site listesi sayfasındaki ayarlar. */
val SITE_OPTIONS = listOf(
    Toggle("blacklist", "Yalnızca aşağıdaki sitelere uygula", "--blacklist", true, get = { it.blacklist }) { copy(blacklist = it) },
    Toggle("allow_no_sni", "Adı okunamayan bağlantılara da uygula", "--allow-no-sni", true, get = { it.allowNoSni }) { copy(allowNoSni = it) },
)

val HOSTS_OPTION = Text("hosts", "Site listesi", "--blacklist", true, get = { it.hosts.joinToString("\n") }) { copy(hosts = hostLines(it)) }

private val ALL_OPTIONS = OPTION_GROUPS.flatMap { it.second } + SITE_OPTIONS + HOSTS_OPTION

// --- Doğrulama -------------------------------------------------------------

private fun items(text: String) = text.split(',', '\n').map { it.trim() }.filter { it.isNotEmpty() }

private fun ports(text: String) = items(text).map {
    requireNotNull(it.toIntOrNull()?.takeIf { number -> number in port }) { "port 1-65535 arasında olmalı: $it" }
}.distinct().sorted()

/** Yalnızca sayısal IP adresi kabul eder; ad çözümlemesi yapmaz. */
private fun address(text: String, bytes: Int): String {
    val name = text.trim()
    if (name.isEmpty()) return ""
    val numeric = if (bytes == 4) name.matches(Regex("[0-9]{1,3}(\\.[0-9]{1,3}){3}")) else ':' in name && name.all { it in "0123456789abcdefABCDEF:." }
    val parsed = if (numeric) runCatching { InetAddress.getByName(name) }.getOrNull() else null
    require(parsed?.address?.size == bytes) { "geçersiz IPv${if (bytes == 4) 4 else 6} adresi: $name" }
    return name.lowercase()
}

fun hostName(text: String): String {
    val name = runCatching { IDN.toASCII(text.trim().trim('.')).lowercase() }.getOrDefault("")
    require(name.length in 1..253 && name.all { it.isLetterOrDigit() || it in "-._" }) { "geçersiz alan adı: $text" }
    return name
}

/** Satır başına bir site; '#' sonrası açıklamadır. */
private fun hostLines(text: String) =
    text.lines().map { it.substringBefore('#').trim() }.filter { it.isNotEmpty() }.map(::siteName).distinct().sorted()

/** "https://site.com/yol" gibi girdilerden yalnızca alan adını alır. */
fun siteName(text: String) = hostName(text.trim().substringAfter("://").substringBefore('/').substringBefore(':'))

fun hexBytes(text: String): ByteArray {
    require(text.length in 2..2400 && text.length % 2 == 0 && text.all { it in "0123456789abcdef" }) { "geçersiz hex: $text" }
    return ByteArray(text.length / 2) { text.substring(2 * it, 2 * it + 2).toInt(16).toByte() }
}

// --- Kayıt -----------------------------------------------------------------

fun Settings.toMap(): Map<String, String> = ALL_OPTIONS.associate { option ->
    option.key to when (option) {
        is Toggle -> option.get(this).toString()
        is Number -> option.get(this).toString()
        is Text -> option.get(this)
    }
} + ("preset" to preset)

/** Eksik veya bozuk değerlerin yerine varsayılan değer kullanılır. */
fun settingsFrom(map: Map<String, String>): Settings {
    if ("preset" !in map) return DEFAULT_SETTINGS
    val known = map["preset"].takeIf { id -> PRESETS.any { it.id == id } } ?: Settings.CUSTOM
    return ALL_OPTIONS.fold(Settings(preset = known)) { settings, option ->
        val text = map[option.key] ?: return@fold settings
        when (option) {
            is Toggle -> option.set(settings, text == "true")
            is Number -> text.toIntOrNull()?.takeIf { it in option.range }?.let { option.set(settings, it) } ?: settings
            is Text -> runCatching { option.set(settings, text) }.getOrDefault(settings)
        }
    }
}
