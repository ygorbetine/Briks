package app.briks.mobile.ui

import org.junit.Assert.*
import org.junit.Test

class ChatLogicTest {
    @Test fun catalogoTemAsMesmasCategoriasDoDesktop() {
        assertEquals(8, EmojiData.emojis.size)
        assertEquals(listOf(48, 40, 40, 32, 32, 32, 40, 24), EmojiData.emojis.map { it.size })
        for (i in EmojiData.emojis.indices) assertEquals("nomes e emoji da categoria $i", EmojiData.emojis[i].size, EmojiData.names[i].size)
        assertTrue(EmojiData.emojis.flatten().none { it.contains(' ') })   // as recentes são separadas por espaço
    }
    @Test fun buscaSemAcentoNomeOuCategoria() {
        assertTrue("🔥" in EmojiLogic.search("fogo"))
        assertTrue("❤️" in EmojiLogic.search("CORAÇÃO vermelho"))
        assertEquals(EmojiLogic.search("coracao"), EmojiLogic.search("Coração"))
        assertTrue("🐶" in EmojiLogic.search("animais"))          // palavra da categoria
        assertTrue(EmojiLogic.search("zzzz").isEmpty()); assertTrue(EmojiLogic.search("   ").isEmpty())
        assertEquals(EmojiLogic.search("gato").distinct(), EmojiLogic.search("gato"))
    }
    @Test fun recentesSemRepetirELimitados() {
        var l = emptyList<String>()
        for (e in EmojiData.emojis[0]) l = EmojiLogic.pushRecent(l, e)
        assertEquals(EmojiLogic.MAX_RECENT, l.size); assertEquals(EmojiData.emojis[0].last(), l.first())
        val l2 = EmojiLogic.pushRecent(l, EmojiData.emojis[0][30]); assertEquals(l.size, l2.size); assertEquals(EmojiData.emojis[0][30], l2.first())
        assertEquals(l2, EmojiLogic.parse(EmojiLogic.join(l2)))
    }
    @Test fun inserirEmojiNoCursorOuSobreASelecao() {
        assertEquals("oi 😀!" to 5, EmojiLogic.insertAt("oi !", 3, 3, "😀"))
        assertEquals("😀" to 2, EmojiLogic.insertAt("abc", 0, 3, "😀"))
        assertEquals("😀a" to 2, EmojiLogic.insertAt("a", -1, -1, "😀"))   // cursor negativo (sem foco): começo
        assertEquals("ab😀" to 4, EmojiLogic.insertAt("ab", 5, 5, "😀"))   // cursor fora: vai ao fim
    }
    @Test fun mensagemSoDeEmoji() {
        assertTrue(EmojiLogic.isEmojiOnly("😀")); assertTrue(EmojiLogic.isEmojiOnly("👍🏽 ❤️"))
        assertFalse(EmojiLogic.isEmojiOnly("oi 😀")); assertFalse(EmojiLogic.isEmojiOnly("")); assertFalse(EmojiLogic.isEmojiOnly("😀".repeat(13)))
    }
    @Test fun tamanhosEClassificacaoDeAnexos() {
        assertEquals("0 B", AttachLogic.size(0)); assertEquals("1,0 KB", AttachLogic.size(1024)); assertEquals("1,5 MB", AttachLogic.size(1572864)); assertEquals("2,0 GB", AttachLogic.size(2L shl 30))
        assertEquals(AttachLogic.Kind.IMAGE, AttachLogic.kindOf("a.JPG", "")); assertEquals(AttachLogic.Kind.IMAGE, AttachLogic.kindOf("x", "image/png"))
        assertEquals(AttachLogic.Kind.FILE, AttachLogic.kindOf("d.svg", "image/svg+xml")); assertEquals(AttachLogic.Kind.VIDEO, AttachLogic.kindOf("v.mp4", ""))
        assertEquals(AttachLogic.Kind.AUDIO, AttachLogic.kindOf("m.ogg", "")); assertEquals(AttachLogic.Kind.FILE, AttachLogic.kindOf("a.zip", "application/zip"))
        assertEquals(0, AttachLogic.percent(5, 0)); assertEquals(50, AttachLogic.percent(5, 10)); assertEquals(100, AttachLogic.percent(50, 10))
    }
    @Test fun limitesComoOCore() {
        assertNotNull(AttachLogic.reject(0)); assertNull(AttachLogic.reject(1)); assertNull(AttachLogic.reject(AttachLogic.DM_MAX_BYTES))
        assertTrue(AttachLogic.reject(AttachLogic.DM_MAX_BYTES + 1)!!.contains("limite"))
        assertEquals("arquivo", AttachLogic.safeName("../..")); assertEquals("a_b.txt", AttachLogic.safeName("C:\\x\\a?b.txt")); assertEquals("foto.jpg", AttachLogic.safeName("/sdcard/DCIM/foto.jpg"))
        assertTrue(AttachLogic.safeName("a".repeat(300)).length <= 120)
    }
    @Test fun vozPorcentagemEChave() {
        assertEquals(0.0, VoiceLogic.gain(-5), 0.0); assertEquals(2.0, VoiceLogic.gain(500), 0.0); assertEquals(1.0, VoiceLogic.gain(100), 0.0)
        assertEquals(150, VoiceLogic.pct(1.5)); assertEquals(200, VoiceLogic.pct(9.0))
        assertTrue(VoiceLogic.noiseValid(2)); assertFalse(VoiceLogic.noiseValid(3)); assertEquals(3, VoiceLogic.noiseNames.size)
        assertEquals("fp1", VoiceLogic.peerKey("fp1", "id")); assertEquals("id", VoiceLogic.peerKey("", "id"))
    }
}
