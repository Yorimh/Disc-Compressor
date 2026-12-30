package com.disccompressor

import java.io.File
import java.io.RandomAccessFile
import java.util.zip.Deflater
import java.util.zip.Inflater

/** PBP de PS1 para emuladores (não inclui o executável exigido por um PSP real). */
object Pbp {
    private const val BLOCK = 16 * 2352
    private fun le(f: RandomAccessFile, at: Long, v: Int) { f.seek(at); f.writeInt(Integer.reverseBytes(v)) }
    private fun int(f: RandomAccessFile, at: Long): Long { f.seek(at); return Integer.reverseBytes(f.readInt()).toLong() and 0xFFFFFFFFL }
    private fun bcd(v: Int) = ((v / 10) * 16 + v % 10).toByte()
    private fun msf(lba: Int) = byteArrayOf(bcd(lba / 4500), bcd(lba / 75 % 60), bcd(lba % 75))

    /** Cada disco é um CUE com um único BIN. Vários discos viram um só PBP. */
    fun create(cues: List<File>, dest: File, progress: (Int) -> Unit) {
        require(cues.size in 1..5) { "o PBP aceita de 1 a 5 discos" }
        RandomAccessFile(dest, "rw").use { out ->
            out.setLength(0)
            val psar = 0x100L
            out.write(byteArrayOf(0, 80, 66, 80)); le(out, 4, 0x10000)
            le(out, 8, 0x28); for (i in 1..6) le(out, 8L + i * 4, 0x3C); le(out, 0x24, psar.toInt())
            out.seek(0x28); out.write(byteArrayOf(0, 80, 83, 70)); le(out, 0x2C, 0x101); le(out, 0x30, 20); le(out, 0x34, 20); le(out, 0x38, 0)
            val multi = cues.size > 1
            if (multi) { out.seek(psar); out.writeBytes("PSTITLEIMG000000") }
            var base = if (multi) psar + 0x8000 else psar
            cues.forEachIndexed { disc, cue ->
                val text = cue.readText()
                val names = Regex("FILE\\s+\"([^\"]+)\"").findAll(text).map { it.groupValues[1] }.toList()
                require(names.size == 1) { "${cue.name}: o PBP precisa de um único BIN por disco" }
                val bin = File(cue.parentFile, names[0])
                require(bin.length() > 0 && bin.length() % 2352 == 0L) { "${bin.name}: não é um BIN de 2352 bytes" }
                if (multi) le(out, psar + 0x200 + disc * 4, (base - psar).toInt())
                out.seek(base); out.writeBytes("PSISOIMG0000")
                val tracks = Regex("TRACK\\s+(\\d+)\\s+(\\S+)[\\s\\S]*?INDEX\\s+01\\s+(\\d+):(\\d+):(\\d+)").findAll(text).map {
                    val g = it.groupValues
                    Triple(g[1].toInt(), g[2] == "AUDIO", g[3].toInt() * 4500 + g[4].toInt() * 75 + g[5].toInt())
                }.toList()
                require(tracks.isNotEmpty()) { "${cue.name}: sem faixas" }
                val sectors = (bin.length() / 2352).toInt()
                out.seek(base + 0x800)
                fun entry(control: Int, point: Byte, a: ByteArray, b: ByteArray) {
                    out.write(control); out.write(0); out.write(point.toInt()); out.write(a); out.write(0); out.write(b)
                }
                entry(0x41, 0xA0.toByte(), ByteArray(3), byteArrayOf(1, 0x20, 0))
                entry(0x41, 0xA1.toByte(), ByteArray(3), byteArrayOf(bcd(tracks.size), 0, 0))
                entry(0x41, 0xA2.toByte(), ByteArray(3), msf(sectors + 150))
                for ((n, audio, lba) in tracks) entry(if (audio) 0x01 else 0x41, bcd(n), msf(lba), msf(lba + 150))
                var position = 0L
                val count = ((bin.length() + BLOCK - 1) / BLOCK).toInt()
                require(count * 32 <= 0x100000 - 0x4000) { "disco grande demais" }
                bin.inputStream().buffered().use { input ->
                    val raw = ByteArray(BLOCK); val packed = ByteArray(BLOCK)
                    for (i in 0 until count) {
                        raw.fill(0); var got = 0
                        while (got < BLOCK) { val r = input.read(raw, got, BLOCK - got); if (r < 0) break; got += r }
                        val z = Deflater(9, true); z.setInput(raw); z.finish()
                        var size = z.deflate(packed)
                        val stored = !z.finished() || size >= BLOCK
                        z.end()
                        if (stored) size = BLOCK
                        out.seek(base + 0x100000 + position); out.write(if (stored) raw else packed, 0, size)
                        le(out, base + 0x4000 + i * 32L, position.toInt()); le(out, base + 0x4004 + i * 32L, size)
                        position += size
                        progress((disc * 100 + (i + 1) * 100 / count) / cues.size)
                    }
                }
                base = (base + 0x100000 + position + 0x7FFF) / 0x8000 * 0x8000
            }
        }
    }

    /** Extrai todos os discos para BIN + CUE; devolve os arquivos CUE. */
    fun extract(source: File, dir: File, name: String, progress: (Int) -> Unit): List<File> {
        RandomAccessFile(source, "r").use { f ->
            fun text(at: Long, n: Int): String { val b = ByteArray(n); f.seek(at); f.readFully(b); return String(b, Charsets.ISO_8859_1) }
            require(text(0, 4) == "\u0000PBP") { "não é um PBP" }
            val psar = int(f, 0x24)
            val discs = if (text(psar, 16) == "PSTITLEIMG000000")
                (0..4).map { int(f, psar + 0x200 + it * 4) }.filter { it != 0L }.map { psar + it } else listOf(psar)
            return discs.mapIndexed { disc, base ->
                require(text(base, 12) == "PSISOIMG0000") { "PBP criptografado ou não suportado" }
                val title = if (discs.size > 1) "$name (Disc ${disc + 1})" else name
                val entries = ArrayList<Pair<Long, Int>>()
                var at = base + 0x4000
                while (at < base + 0x100000) {
                    val size = (int(f, at + 4) and 0xFFFF).toInt()
                    if (size == 0) break
                    entries.add(Pair(int(f, at), size)); at += 32
                }
                require(entries.isNotEmpty()) { "índice vazio" }
                File(dir, "$title.bin").outputStream().buffered().use { out ->
                    val raw = ByteArray(BLOCK)
                    entries.forEachIndexed { i, (offset, size) ->
                        val data = ByteArray(size); f.seek(base + 0x100000 + offset); f.readFully(data)
                        if (size >= BLOCK) out.write(data, 0, BLOCK) else {
                            val z = Inflater(true); z.setInput(data)
                            var n = 0
                            while (n < BLOCK) { val r = z.inflate(raw, n, BLOCK - n); if (r == 0) break; n += r }
                            z.end(); require(n == BLOCK) { "bloco corrompido" }
                            out.write(raw)
                        }
                        progress((disc * 100 + (i + 1) * 100 / entries.size) / discs.size)
                    }
                }
                val cue = StringBuilder("FILE \"$title.bin\" BINARY\n")
                var entry = base + 0x800 + 30
                while (true) {
                    val e = ByteArray(10); f.seek(entry); f.readFully(e)
                    if (e[2].toInt() == 0) break
                    fun d(b: Byte) = (b.toInt() and 255) / 16 * 10 + (b.toInt() and 15)
                    val lba = d(e[3]) * 4500 + d(e[4]) * 75 + d(e[5])
                    cue.append("  TRACK %02d %s\n    INDEX 01 %02d:%02d:%02d\n".format(d(e[2]), if (e[0].toInt() == 1) "AUDIO" else "MODE2/2352", lba / 4500, lba / 75 % 60, lba % 75))
                    entry += 10
                }
                File(dir, "$title.cue").also { it.writeText(cue.toString()) }
            }
        }
    }
}
