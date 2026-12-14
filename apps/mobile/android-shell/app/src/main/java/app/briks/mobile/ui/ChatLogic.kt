package app.briks.mobile.ui

import java.text.Normalizer
import java.util.Locale

/** Lógica pura (sem Android) do painel de emoji, dos anexos e da voz: fica aqui para ser testada no computador (app/src/test). */

/** Busca e recentes do seletor de emoji, com as mesmas regras do desktop (msgui.c): sem acento, sem maiúsculas, nome OU categoria. */
object EmojiLogic {
    const val MAX_RECENT = 24
    fun fold(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "").lowercase(Locale.ROOT).trim()

    /** Emoji cujo nome (ou palavras da categoria) contém todas as palavras digitadas; na ordem do catálogo, sem repetir. */
    fun search(query: String): List<String> {
        val words = fold(query).split(' ').filter { it.isNotEmpty() }
        if (words.isEmpty()) return emptyList()
        val out = LinkedHashSet<String>()
        for (c in EmojiData.emojis.indices) {
            val cat = fold(EmojiData.keywords[c] + " " + EmojiData.titles[c])
            for (i in EmojiData.emojis[c].indices) {
                val hay = fold(EmojiData.names[c].getOrElse(i) { "" }) + " " + cat
                if (words.all { hay.contains(it) }) out.add(EmojiData.emojis[c][i])
            }
        }
        return out.toList()
    }

    /** O escolhido vai para o início; sem repetidos; no máximo [MAX_RECENT]. */
    fun pushRecent(list: List<String>, e: String): List<String> = (listOf(e) + list.filter { it != e }).take(MAX_RECENT)

    /** Lista guardada nas preferências (separada por espaço: nenhum emoji do catálogo tem espaço). */
    fun parse(s: String): List<String> = s.split(' ').filter { it.isNotEmpty() }.take(MAX_RECENT)
    fun join(l: List<String>) = l.joinToString(" ")

    /** Mensagem só de emoji (até 12 pontos de código, nenhuma letra/número/ASCII): o chat a mostra grande, como o desktop. */
    fun isEmojiOnly(text: String): Boolean {
        val t = text.trim(); if (t.isEmpty()) return false
        val cps = t.codePoints().toArray(); if (cps.size > 12) return false
        return cps.all { it >= 0x2190 || it == 0x20 || it == 0x200D || it == 0xFE0F }
    }

    /** Insere [e] no texto na posição do cursor (ou substitui a seleção); devolve o novo texto e a nova posição do cursor. */
    fun insertAt(text: String, selStart: Int, selEnd: Int, e: String): Pair<String, Int> {
        val a = minOf(selStart, selEnd).coerceIn(0, text.length); val b = maxOf(selStart, selEnd).coerceIn(a, text.length)
        return Pair(text.substring(0, a) + e + text.substring(b), a + e.length)
    }
}

/** Regras dos anexos (espelham attachq.rs/filetransfer.rs do core: o core confere de novo, aqui só se evita copiar o que será recusado). */
object AttachLogic {
    const val DM_MAX_BYTES = 2L * 1024 * 1024 * 1024
    const val ROOM_MAX_BYTES = 20L * 1024 * 1024 * 1024
    const val MAX_QUEUE = 20

    enum class Kind { IMAGE, VIDEO, AUDIO, FILE }

    fun kindOf(name: String, mime: String): Kind {
        val m = mime.lowercase(Locale.ROOT); val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return when {
            m.startsWith("image/") && m != "image/svg+xml" || ext in setOf("png", "jpg", "jpeg", "gif", "webp", "bmp", "heic") -> Kind.IMAGE
            m.startsWith("video/") || ext in setOf("mp4", "mkv", "webm", "mov", "avi", "3gp") -> Kind.VIDEO
            m.startsWith("audio/") || ext in setOf("mp3", "ogg", "wav", "m4a", "opus", "flac", "aac") -> Kind.AUDIO
            else -> Kind.FILE
        }
    }

    /** "1,5 MB" como o desktop mostra (vírgula decimal, base 1024). */
    fun size(b: Long): String {
        val u = arrayOf("B", "KB", "MB", "GB", "TB"); var v = b.toDouble(); var i = 0
        while (v >= 1024 && i < u.size - 1) { v /= 1024; i++ }
        return if (i == 0) "$b B" else String.format(Locale("pt", "BR"), "%.1f %s", v, u[i])
    }

    fun percent(done: Long, size: Long): Int = if (size <= 0) 0 else ((done.coerceIn(0, size) * 100) / size).toInt()

    /** Texto de recusa (null = pode enviar), com as mesmas mensagens do core. */
    fun reject(size: Long, max: Long = DM_MAX_BYTES): String? = when {
        size <= 0 -> "O arquivo está vazio."
        size > max -> String.format(Locale("pt", "BR"), "O arquivo tem %.1f GB; o limite pela conversa direta é %d GB.", size / 1073741824.0, max / 1073741824)
        else -> null
    }

    /** Nome seguro para gravar na pasta de envio: sem pasta, sem caracteres proibidos, sem ficar vazio. */
    fun safeName(n: String): String {
        val base = n.substringAfterLast('/').substringAfterLast('\\').replace(Regex("[\\u0000-\\u001f<>:\"|?*]"), "_").trim().trim('.')
        return base.take(120).ifEmpty { "arquivo" }
    }
}

/** Voz: conversões entre o que o usuário vê (porcentagem) e o que o core recebe (ganho; 1.0 = normal, 0–2). */
object VoiceLogic {
    fun gain(pct: Int): Double = (pct.coerceIn(0, 200) / 100.0)
    fun pct(gain: Double): Int = Math.round(gain.coerceIn(0.0, 2.0) * 100).toInt()
    /** Supressão de ruído no audio.cfg: 0 filtro leve, 1 desligada, 2 alta qualidade (RNNoise) — a mesma numeração do desktop. */
    val noiseNames = listOf("Filtro leve", "Desligada", "Alta qualidade")
    fun noiseValid(n: Int) = n in 0..2
    /** Chave do participante para o core: a impressão digital (estável entre reconexões) ou, sem ela, o id da conexão. */
    fun peerKey(fp: String, id: String) = fp.ifEmpty { id }
}
