package com.sadurni.attacca.text

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TextReaderTest {
    private val poem = """
        Estoy tan triste y solo esta noche
        la lluvia gris me hace llorar
        pero mañana saldrá el sol
        y bailaremos de alegría en la fiesta
    """.trimIndent()

    @Test
    fun versesAreParts() {
        assertEquals(4, TextReader.partsOf(poem).size)
        val prose = "I woke up late. The sky was grey and I felt tired! Then a friend called, and we laughed for an hour… What a day."
        assertEquals(4, TextReader.partsOf(prose).size)
    }

    @Test
    fun spanishMoodsFollowTheWords() {
        val r = TextReader.read(poem, 4, TextReader.Mode.PARTS, "en")!!
        assertEquals("es", r.language)
        assertEquals(4, r.tones.size)
        // Sad and calm first, cheerful and lively at the end.
        assertTrue(r.tones[3].positivity > r.tones[0].positivity + 0.2f)
        assertTrue(r.tones[3].energy > r.tones[0].energy)
    }

    @Test
    fun aWordTurnedRound() {
        val lex = MoodWords.all.first { it.code == "en" }
        val happy = TextReader.moodOf("I am happy today", lex)
        val notHappy = TextReader.moodOf("I am not happy today", lex)
        assertTrue(happy.positivity > notHappy.positivity)
    }

    @Test
    fun signsAndEmoji() {
        val calm = TextReader.moodOf("we walked along the shore", null)
        val loud = TextReader.moodOf("WE DID IT!!! 🎉🎉", null)
        assertTrue(loud.energy > calm.energy + 0.1f)
        assertTrue(loud.positivity > calm.positivity)
        val sad = TextReader.moodOf("so it ends… 💔", null)
        assertTrue(sad.positivity < calm.positivity)
    }

    @Test
    fun morePartsThanTracksAreJoinedFewerShareOut() {
        val many = (1..12).joinToString("\n") { "line number $it of the song" }
        val joined = TextReader.read(many, 4, TextReader.Mode.PARTS)!!
        assertEquals(4, joined.parts.size)
        assertEquals(4, joined.tones.size)
        val few = TextReader.read(poem, 10, TextReader.Mode.PARTS)!!
        assertEquals(4, few.parts.size)
        assertEquals(10, few.tones.size)
        assertEquals(listOf(0, 0, 0, 1, 1, 1, 2, 2, 3, 3), few.partOf)
        assertEquals(3, few.passes[0])
    }

    @Test
    fun theWholeTextGoesItsWay() {
        val r = TextReader.read(poem, 12, TextReader.Mode.WHOLE)!!
        assertEquals(12, r.tones.size)
        assertTrue(r.tones.last().positivity > r.tones.first().positivity)
    }

    @Test
    fun chineseWithoutSpaces() {
        val r = TextReader.read("今天我很快乐，我们一起跳舞。\n昨天我很悲伤，一个人很孤独。\n明天会更好。", 3, TextReader.Mode.PARTS)!!
        assertEquals("zh-CN", r.language)
        assertTrue(r.tones[0].positivity > r.tones[1].positivity)
    }

    @Test
    fun names() {
        assertEquals("Estoy tan triste y solo esta noche la…", TextReader.nameOf(poem))
        assertEquals("Hola", TextReader.nameOf("Hola"))
    }

    @Test
    fun nothingToRead() {
        assertEquals(null, TextReader.read("   \n ", 4, TextReader.Mode.PARTS))
    }

    @Test
    fun manyLanguages() {
        // A cheerful line and a sombre one in each: the cheerful one reads brighter.
        val pairs = mapOf(
            "en" to ("We laughed and danced all night, so happy" to "I feel so sad and lonely, crying in the rain"),
            "fr" to ("Nous avons dansé avec joie, si heureux" to "Je suis triste et seul, je pleure"),
            "de" to ("Wir tanzen voller Freude und lachen" to "Ich bin traurig und einsam, ich weine"),
            "it" to ("Che gioia, balliamo felici" to "Sono triste e solo, piango"),
            "ru" to ("Мы радостно танцуем и смеёмся" to "Мне грустно и одиноко, я плачу"),
            "ja" to ("今日はとても楽しい、みんなで笑った" to "とても悲しい、一人で泣いた"),
            "ar" to ("نحن سعداء ونرقص بفرح" to "أنا حزين ووحيد وأبكي"),
            "tr" to ("Çok mutluyuz, dans ediyoruz" to "Çok üzgünüm, yalnızım ve ağlıyorum"),
        )
        for ((code, p) in pairs) {
            val lex = MoodWords.all.first { it.code == code }
            val up = TextReader.moodOf(p.first, lex)
            val down = TextReader.moodOf(p.second, lex)
            assertTrue("$code ${TextReader.describe(up)} vs ${TextReader.describe(down)}", up.positivity > down.positivity + 0.15f)
            assertEquals(code, TextReader.languageOf(p.first + " " + p.second, null)?.code)
        }
    }
}
