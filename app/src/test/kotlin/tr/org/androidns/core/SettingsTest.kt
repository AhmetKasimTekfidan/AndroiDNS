package tr.org.androidns.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

private fun option(key: String) = (OPTION_GROUPS.flatMap { it.second } + SITE_OPTIONS + HOSTS_OPTION).first { it.key == key }
private fun set(key: String, text: String) = (option(key) as Text).run { set(Settings(), text) }

class SettingsTest {
    @Test fun `kaydedilen ayarlar aynen geri okunur`() {
        val settings = DEFAULT_SETTINGS.copy(hosts = listOf("a.test", "b.test"), extraPorts = listOf(8080, 8443), blacklist = true,
            fakeSni = listOf("www.w3.org"), fakeHex = listOf("160301"), autoTtl = true, dnsv6Port = 5353)
        assertEquals(settings, settingsFrom(settings.toMap()))
        PRESETS.forEach { assertEquals(settings.withPreset(it), settingsFrom(settings.withPreset(it).toMap())) }
    }

    @Test fun `kayıt yoksa veya bozuksa varsayılan kullanılır`() {
        assertEquals(DEFAULT_SETTINGS, settingsFrom(emptyMap()))
        val broken = DEFAULT_SETTINGS.toMap() + mapOf("set_ttl" to "9999", "dns_addr" to "bozuk", "extra_ports" to "x")
        assertEquals(0, settingsFrom(broken).setTtl)
        assertEquals("", settingsFrom(broken).dnsAddr)
        assertEquals(emptyList<Int>(), settingsFrom(broken).extraPorts)
    }

    @Test fun `yöntem değişince bağımsız ayarlar korunur`() {
        val settings = DEFAULT_SETTINGS.copy(hosts = listOf("a.test"), blacklist = true, extraPorts = listOf(8080))
        val changed = settings.withPreset(PRESETS.first { it.id == "mod4" })
        assertEquals(settings.hosts, changed.hosts)
        assertEquals("yandex", changed.dnsChoice()?.id)
        assertEquals(0, changed.setTtl)
    }

    @Test fun `geçersiz girişler reddedilir`() {
        for ((key, text) in listOf("extra_ports" to "70000", "extra_ports" to "abc", "dns_addr" to "1.2.3", "dns_addr" to "dns.google",
            "dns_addr" to "::1", "dnsv6_addr" to "1.1.1.1", "fake_hex" to "abc", "fake_hex" to "zz", "hosts" to "kötü site")) {
            assertThrows("$key=$text", IllegalArgumentException::class.java) { set(key, text) }
        }
    }

    @Test fun `girişler temizlenir`() {
        assertEquals(listOf(80, 8080), set("extra_ports", " 8080, 80,80 ").extraPorts)
        assertEquals("9.9.9.9", set("dns_addr", " 9.9.9.9 ").dnsAddr)
        assertEquals(listOf("site.com", "xn--trk-hoa.com"), set("hosts", "https://Site.com/yol # not\n\ntürk.com\nsite.com").hosts)
        assertEquals("ornek.com", siteName(" https://ornek.com:443/a?b "))
        assertThrows(IllegalArgumentException::class.java) { siteName(" ") }
    }

    @Test fun `ayar anahtarları benzersizdir ve kapsam doğrudur`() {
        val keys = OPTION_GROUPS.flatMap { it.second }.map { it.key }
        assertEquals(keys.size, keys.toSet().size)
        assertTrue(PRESETS.all { it.settings.blockPassive })
    }
}
