package br.com.saimo.tv.celular

import org.junit.Assert.assertTrue
import org.junit.Test

class DlnaTest {
    @Test
    fun didlEscapaETipo() {
        val d = Dlna.didl("A & <B>", "http://x/live/a.ts?b=1&c=2")
        assertTrue(d.contains("A &amp; &lt;B&gt;"))
        assertTrue(d.contains("video/mp2t"))
        assertTrue(d.contains("b=1&amp;c=2"))
        assertTrue(Dlna.didl("x", "http://x/a.m3u8").contains("application/vnd.apple.mpegurl"))
    }

    /** Na rede de verdade: SAIMO_DLNA_REDE=1 ./gradlew testCelularDebugUnitTest */
    @Test
    fun procurarNaRede() {
        if (System.getenv("SAIMO_DLNA_REDE") == null) return
        val tvs = Dlna.procurar()
        println("DLNA achou: $tvs")
        assertTrue(tvs.isNotEmpty())
    }
}
