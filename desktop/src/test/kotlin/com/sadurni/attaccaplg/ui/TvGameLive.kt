package com.sadurni.attaccaplg.ui

import com.sadurni.attacca.chain.Mood
import com.sadurni.attacca.diorama.Diorama
import com.sadurni.attacca.diorama.Looks
import com.sadurni.attacca.diorama.SongFacts
import com.sadurni.attacca.diorama.SongWave
import com.sadurni.attacca.tv.TvProtocol

/**
 * Development: the link as Attacca Desktop runs it for Attacca'em'up, with made-up songs instead of
 * the player (80 s each, one after the other: a lively one in the street, a tense one in the crypt),
 * for the game on a Wii on the network (or emulated on this computer). "restart" starts the song
 * again; by bases, "go n" moves on to the song n ahead and "hold ms" goes back to that moment. Args: seconds.
 */
fun main(args: Array<String>) {
    val seconds = args.getOrNull(0)?.toLong() ?: 120
    // A festive day to try ("kings": Christmas with the star; "show": a new year's night; or a festivity's name).
    val festive = args.getOrNull(1) ?: ""
    if (festive == "show") {
        com.sadurni.attacca.festive.FestiveNow.previewFrom = java.time.LocalDateTime.now()
        com.sadurni.attacca.festive.FestiveNow.previewUntil = System.currentTimeMillis() + 3_600_000L
    }
    val lengthMs = 80_000L
    val bins = FloatArray(400) { i ->
        val s = i * 0.2f
        when {
            s < 6 -> 0.1f
            s < 25 -> 0.5f
            s in 45f..53f -> 1.0f
            s < 60 -> 0.88f
            else -> 0.45f
        }
    }
    val wave = SongWave(bins, lengthMs, 0, lengthMs)
    val songs = listOf(
        Triple("Live street", Looks.of(SongFacts(mood = Mood.ENERGETIC, energy = 0.75f, positivity = 0.6f, voice = 0.8f, seed = 3)), "a"),
        Triple("Live crypt", Looks.of(SongFacts(mood = Mood.TENSE, energy = 0.8f, positivity = 0.2f, seed = 8)), "b"),
        Triple("Live garden", Looks.of(SongFacts(mood = Mood.CALM, energy = 0.25f, positivity = 0.7f, seed = 5)), "c"),
        Triple("Live storm", Looks.of(SongFacts(mood = Mood.ENERGETIC, energy = 0.95f, positivity = 0.4f, seed = 11)), "d"),
    )
    var songStart = System.currentTimeMillis()
    var index = 0
    fun now(): Pair<Int, Long> {
        var pos = System.currentTimeMillis() - songStart
        if (pos >= lengthMs) { index = (index + 1) % songs.size; songStart += lengthMs; pos -= lengthMs }
        return index to pos
    }
    TvLink.start(
        state = { val (i, pos) = now(); TvProtocol.State(songs[i].first, "Attacca", "Live", pos, lengthMs, true, songs[i].second.energy, 0.5f, songs[i].second.bpm) },
        extra = { null },
        command = { what ->
            println("command: $what")
            val n = TvProtocol.number(what)
            synchronized(songs) {
                when (what.substringBefore(' ')) {
                    "restart" -> songStart = System.currentTimeMillis()
                    "go" -> if (n != null) { index = ((index + n) % songs.size).toInt(); songStart = System.currentTimeMillis() }
                    "hold" -> if (n != null) songStart = System.currentTimeMillis() - n
                }
            }
        },
        world = {
            val feed: (com.sadurni.attacca.tv.TvWorld) -> Unit = { world ->
                val (i, pos) = now()
                val input = world.input
                synchronized(input) {
                    if (input.songId != songs[i].third) {
                        input.songId = songs[i].third
                        if (festive == "kings") { input.festive = com.sadurni.attacca.festive.Festivity.CHRISTMAS; input.kings = true }
                        else com.sadurni.attacca.festive.Festivity.entries.firstOrNull { it.name == festive }?.let { input.festive = it }
                        input.look = songs[i].second
                        input.wave = wave
                        input.peakMs = Diorama.Song(songs[i].third, songs[i].second, wave).peakMs
                    }
                }
                input.title = songs[i].first
                input.lengthMs = lengthMs
                // (The game in the World: how it goes, now and then.)
                if (world.hunting && System.currentTimeMillis() / 1000 % 10 == 0L && pos % 1000 < 60) {
                    val p = world.hunt.players
                    println("hunt ${songs[i].first} ${pos / 1000}s: 1P ${p[0].hp}/${p[0].score} 2P ${if (p[1].present) "${p[1].hp}/${p[1].score}" else "-"} creatures ${world.hunt.creatures().size}")
                }
                input.positionFor = songs[i].third
                input.positionMs = pos
                input.positionAtNs = System.nanoTime()
                input.playing = true
            }
            feed
        },
        game = { plans, input ->
            val (i, _) = now()
            plans.step(input, songs[i].first, lengthMs, 0, 42) { (1..3).map { songs[(i + it) % songs.size].let { s -> s.first to s.second.energy } } }
        },
    )
    println("Attacca'em'up live for $seconds s")
    Thread.sleep(seconds * 1000)
    TvLink.stop()
}
