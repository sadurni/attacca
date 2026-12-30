package com.sadurni.attacca.road

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File

/**
 * A way made that is not in My routes yet, on disk: written as it is made and when the drive ends,
 * and removed once kept. Closing the app (or its being closed) ends the process long before the way
 * can be compared with hundreds of routes; the next start goes on with it.
 */
internal class PendingWay(
    val startMs: Long,
    val travel: Travel,
    /** Whether the way joins My routes; else only the known route made counts once more. */
    val keep: Boolean,
    /** The known route made, most of it. */
    val counted: String?,
    /** The route kept of this trip's first part. */
    val goesOn: String?,
    /** The list playing (its path). */
    val list: String?,
    /** Ended by the listener: the trip does not go on. */
    val byHand: Boolean,
    val way: List<RoadFix>,
) {
    fun file(dir: File) = File(dir, "$startMs.way")

    fun write(dir: File) {
        dir.mkdirs()
        val fresh = File(dir, "$startMs.new")
        DataOutputStream(fresh.outputStream().buffered(1 shl 16)).use { o ->
            o.writeInt(VERSION)
            o.writeLong(startMs)
            o.writeUTF(travel.name)
            o.writeBoolean(keep)
            for (s in listOf(counted, goesOn, list)) o.writeUTF(s.orEmpty())
            o.writeBoolean(byHand)
            o.writeInt(way.size)
            for (f in way) {
                o.writeLong(f.timeMs)
                o.writeDouble(f.lat)
                o.writeDouble(f.lon)
                o.writeFloat(f.speedMps)
                o.writeDouble(f.altitudeM)
                o.writeFloat(f.pressureHpa)
            }
        }
        if (!fresh.renameTo(file(dir))) fresh.copyTo(file(dir), overwrite = true).also { fresh.delete() }
    }

    companion object {
        private const val VERSION = 1

        fun all(dir: File): List<File> = dir.listFiles { f -> f.name.endsWith(".way") }?.sortedBy { it.name }.orEmpty()

        /** Null when it cannot be read. */
        fun read(file: File): PendingWay? = runCatching {
            DataInputStream(file.inputStream().buffered(1 shl 16)).use { i ->
                if (i.readInt() != VERSION) return null
                fun text() = i.readUTF().ifEmpty { null }
                PendingWay(
                    i.readLong(), Travel.valueOf(i.readUTF()), i.readBoolean(), text(), text(), text(), i.readBoolean(),
                    List(i.readInt()) { RoadFix(i.readLong(), i.readDouble(), i.readDouble(), i.readFloat(), i.readDouble(), i.readFloat()) },
                )
            }
        }.getOrNull()
    }
}
