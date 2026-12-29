package tr.org.androidns.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private fun preset(id: String) = Settings().withPreset(PRESETS.first { it.id == id })
private fun hello(host: String, size: Int = 517) = Tls.decoy(host, size)!!
private fun Plan.stream() = pieces.reduce(ByteArray::plus)
private fun ByteArray.text() = String(this, Charsets.ISO_8859_1)
private const val GET = "GET /yol HTTP/1.1\r\nHost: engelli.test\r\nUser-Agent: Deneme/1.0\r\nAccept: */*\r\n\r\n"

class EngineTest {
    @Test fun `sahte ClientHello istenen boydadır ve adı okunur`() {
        for (size in 90..600) {
            val data = hello("www.w3.org", size)
            assertEquals(size, data.size)
            val sni = Tls.findSni(data)!!
            assertEquals("www.w3.org", data.copyOfRange(sni.start, sni.end).text())
            assertTrue(Tls.isComplete(data))
        }
        assertNull(Tls.decoy("www.w3.org", 40))
    }

    @Test fun `bozuk ClientHello hata vermez`() {
        val data = hello("engelli.test")
        for (size in 0 until data.size) Tls.findSni(data.copyOf(size))
        for (at in 5 until 200) Tls.findSni(data.copyOf().also { it[at] = -1 })
    }

    @Test fun `TLS kaydı bölününce içerik değişmez`() {
        val data = hello("engelli.test")
        val sni = Tls.findSni(data)!!
        val split = Tls.splitRecord(data, sni.middle)
        assertEquals(data.size + 5, split.size)
        val first = split.u16(3)
        val second = split.u16(5 + first + 3)
        assertArrayEquals(data.copyOfRange(5, data.size),
            split.copyOfRange(5, 5 + first) + split.copyOfRange(10 + first, 10 + first + second))
        assertFalse("engelli.test" in split.text())
    }

    @Test fun `her yöntemde site adı hiçbir parçada bütün görünmez`() {
        val data = hello("engelli.test")
        for (id in listOf("turkiye", "guclu", "mod9", "mod8", "mod6")) {
            for (decoys in listOf(true, false)) {
                val plan = Engine(preset(id)).first(data, 0, decoys)!!
                assertEquals("engelli.test", plan.host)
                assertEquals(id, 2, plan.pieces.size)
                if (id != "turkiye" || decoys) plan.pieces.forEach { assertFalse(id, "engelli.test" in it.text()) }
                // Yeniden birleşen veri, TLS kaydı bölünmediyse özgün veriyle aynıdır.
                if (!Engine(preset(id)).settings.tlsRecord) assertArrayEquals(data, plan.stream())
            }
        }
    }

    @Test fun `sahte paket ilk parçayla aynı boydadır ve yasak adı taşımaz`() {
        for (id in listOf("turkiye", "guclu")) for (data in listOf(hello("engelli.test"), GET.toByteArray())) {
            val plan = Engine(preset(id)).first(data, 0, true)!!
            val decoy = assertNotNull(plan.decoy).let { plan.decoy!! }
            assertEquals(plan.pieces[0].size, decoy.size)
            assertTrue(DECOY_HOST in decoy.text())
            assertFalse("engelli" in decoy.text())
        }
        assertNull(Engine(preset("turkiye")).first(hello("engelli.test"), 0, false)!!.decoy)
    }

    @Test fun `HTTP başlık oyunları boyu korur`() {
        val request = HttpRequest.parse(GET.toByteArray())!!
        val changed = request.disguised(preset("mod4")).text()
        assertEquals(GET.length, changed.length)
        assertTrue("\r\nhoSt:engelli.test\r\nUser-Agent: Deneme/1.0 \r\n" in changed)
        val mixed = request.disguised(Settings(hostMixCase = true, additionalSpace = true)).text()
        assertTrue(mixed.startsWith("GET  /yol HTTP/1.1\r\nHost:eNgElLi.tEsT\r\n"))
    }

    @Test fun `sahte HTTP isteğinde başlıklar kaybolmaz`() {
        val plan = Engine(preset("turkiye")).first(GET.toByteArray(), 0, true)!!
        val text = plan.stream().text()
        assertEquals(GET.length, text.length)
        assertEquals(GET.trim().lines().sorted(), text.trim().lines().sorted())
        assertTrue(text.endsWith("Host: engelli.test\r\n\r\n"))
    }

    @Test fun `istek tamamlanana kadar beklenir`() {
        val engine = Engine(preset("turkiye"))
        val data = hello("engelli.test")
        assertEquals(Engine.First.WAIT, engine.classify(data.copyOf(3), 443))
        assertEquals(Engine.First.WAIT, engine.classify(data.copyOf(300), 443))
        assertEquals(Engine.First.READY, engine.classify(data, 443))
        assertEquals(Engine.First.WAIT, engine.classify("GET / HT".toByteArray(), 80))
        assertEquals(Engine.First.READY, engine.classify(GET.toByteArray(), 80))
        assertEquals(Engine.First.OTHER, engine.classify("SSH-2.0-x".toByteArray(), 80))
        assertFalse(engine.inspects(22))
    }

    @Test fun `liste dışındaki siteye dokunulmaz`() {
        val settings = preset("guclu").copy(blacklist = true, hosts = listOf("engelli.test"))
        val engine = Engine(settings)
        val other = hello("baska.test")
        for (level in 0..3) {
            val plan = engine.first(other, level, true)!!
            assertFalse(plan.touched)
            assertArrayEquals(other, plan.stream())
        }
        assertTrue(engine.first(hello("www.engelli.test"), 0, true)!!.touched)
        assertFalse(settings.matches("sahteengelli.test"))
        assertFalse(settings.matches(""))
        assertTrue(settings.copy(allowNoSni = true).matches(""))
    }

    @Test fun `kesilen bağlantıda sıradaki yönteme geçilir ve çalışan hatırlanır`() {
        val engine = Engine(preset("turkiye"))
        assertEquals(1, engine.nextLevel(0))
        assertNull(engine.nextLevel(3))
        engine.report("engelli.test", 2, usedDecoy = false, success = true)
        assertEquals(2, engine.levelFor("engelli.test"))
        assertEquals(0, engine.levelFor("baska.test"))
        assertNull(Engine(preset("turkiye").copy(blockPassive = false)).nextLevel(0))
        val plain = engine.first(hello("engelli.test"), 3, false)!!
        assertEquals(1, plain.pieces.size)
    }

    @Test fun `sahte paketler sürekli sorun çıkarırsa bırakılır`() {
        val engine = Engine(preset("turkiye"))
        assertTrue(engine.usesDecoys(0))
        repeat(3) { engine.report("a", 0, usedDecoy = true, success = false) }
        assertFalse(engine.usesDecoys(0))
    }

    @Test fun `sonraki HTTP istekleri ayara göre bölünür`() {
        val slow = Engine(preset("mod2")).next(GET.toByteArray())!!
        assertEquals(2, slow.pieces[0].size)
        assertFalse(slow.pause)
        assertNull(Engine(preset("turkiye")).next(GET.toByteArray()))
        assertNull(Engine(preset("mod2")).next(ByteArray(2000)))
    }

    @Test fun `engel sayfası yönlendirmesi tanınır`() {
        assertTrue(HttpRequest.isBlockRedirect("HTTP/1.1 302 Found\r\nLocation: http://uyari\r\nConnection: close\r\n\r\n".toByteArray()))
        assertFalse(HttpRequest.isBlockRedirect("HTTP/1.1 302 Found\r\nLocation: https://site\r\nConnection: close\r\n\r\n".toByteArray()))
    }

    @Test fun `TTL adayları en büyükten küçüğe dener`() {
        assertEquals(listOf(5, 3, 2), Distance.candidates(preset("turkiye")))
        assertEquals(listOf(10, 7, 4), Distance.candidates(preset("mod5")))
        assertEquals(listOf(1), Distance.candidates(Settings(setTtl = 1)))
    }
}
