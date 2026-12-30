package com.disccompressor

import java.io.File
import java.io.RandomAccessFile

object Wbfs {
    /** Recria a ISO de Wii a partir de um .wbfs de arquivo único; áreas descartadas viram zeros. */
    fun toIso(source: File, dest: File, progress: (Int) -> Unit) {
        RandomAccessFile(source, "r").use { f ->
            require(f.readInt() == 0x57424653) { "não é um arquivo WBFS" }
            f.readInt()
            val hd = 1L shl f.read()
            val block = 1L shl f.read()
            require(hd in 512L..4096L && block >= 0x8000) { "cabeçalho WBFS inválido" }
            val count = (286864L * 0x8000 / block).toInt()
            f.seek(hd + 0x100)
            val table = IntArray(count) { f.readUnsignedShort() }
            val last = table.indexOfLast { it != 0 }
            require(last >= 0) { "WBFS sem disco" }
            val size = if ((last + 1) * block > 4699979776L + block) 8511160320L else 4699979776L
            RandomAccessFile(dest, "rw").use { out ->
                out.setLength(size)
                val buffer = ByteArray(1 shl 20)
                for (i in 0..last) {
                    if (table[i] != 0) {
                        var done = 0L
                        val want = minOf(block, size - i * block)
                        while (done < want) {
                            f.seek(table[i] * block + done)
                            val n = f.read(buffer, 0, minOf(buffer.size.toLong(), want - done).toInt())
                            require(n > 0) { "WBFS incompleto (arquivos divididos não são aceitos)" }
                            out.seek(i * block + done); out.write(buffer, 0, n); done += n
                        }
                    }
                    progress((i + 1) * 100 / (last + 1))
                }
            }
        }
    }

    /** Cria um .wbfs a partir de ISO de Wii; blocos só com zeros não são gravados. */
    fun fromIso(source: File, dest: File, progress: (Int) -> Unit) {
        RandomAccessFile(source, "r").use { f ->
            f.seek(0x18); require(f.readInt() == 0x5D1C9EA3) { "não é uma ISO de Wii" }
            val block = 2L shl 20
            val count = (286864L * 0x8000 / block).toInt()
            val table = ShortArray(count)
            RandomAccessFile(dest, "rw").use { out ->
                out.setLength(0)
                val total = ((f.length() + block - 1) / block).toInt()
                val buffer = ByteArray(block.toInt())
                var next = 1
                for (i in 0 until total) {
                    val n = minOf(block, f.length() - i * block).toInt()
                    buffer.fill(0); f.seek(i * block); f.readFully(buffer, 0, n)
                    if (i == 0 || buffer.any { it.toInt() != 0 }) {
                        table[i] = next.toShort(); out.seek(next * block); out.write(buffer); next++
                    }
                    progress((i + 1) * 100 / total)
                }
                out.seek(0); out.writeInt(0x57424653); out.writeInt((out.length() / 512).toInt())
                out.write(9); out.write(21); out.seek(12); out.write(1)
                val header = ByteArray(0x100); f.seek(0); f.readFully(header)
                out.seek(512); out.write(header)
                table.forEach { out.writeShort(it.toInt()) }
            }
        }
    }
}
