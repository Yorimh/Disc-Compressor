package com.disccompressor.engine;

import java.io.IOException;
import java.util.Arrays;

/** Formato de bloco LZ4 (sem frame), usado pelo ZSO. Java puro. */
final class Lz4Block {
    private static final int HASH_BITS = 12;
    private final int[] table = new int[1 << HASH_BITS];

    /** Retorna o tamanho comprimido, ou -1 se não couber em dst. */
    int compress(byte[] src, int len, byte[] dst) {
        Arrays.fill(table, -1);
        int anchor = 0, i = 0, out = 0;
        // Regras do formato: a última sequência começa >= 12 bytes antes do fim
        // e os últimos 5 bytes são sempre literais.
        int matchStartLimit = len - 12;
        int matchEndLimit = len - 5;
        while (i <= matchStartLimit) {
            int seq = read32(src, i);
            int h = (seq * -1640531535) >>> (32 - HASH_BITS);
            int ref = table[h];
            table[h] = i;
            if (ref < 0 || i - ref > 65535 || read32(src, ref) != seq) {
                i++;
                continue;
            }
            int m = 4;
            while (i + m < matchEndLimit && src[ref + m] == src[i + m]) m++;
            out = sequence(src, anchor, i - anchor, i - ref, m, dst, out);
            if (out < 0) return -1;
            i += m;
            anchor = i;
        }
        return sequence(src, anchor, len - anchor, 0, 0, dst, out);
    }

    private static int sequence(byte[] src, int litStart, int lit, int offset, int match,
                                byte[] dst, int out) {
        int worst = 1 + lit / 255 + 1 + lit + 2 + match / 255 + 1;
        if (out + worst > dst.length) return -1;
        int ml = match == 0 ? 0 : match - 4;
        dst[out++] = (byte) ((Math.min(lit, 15) << 4) | Math.min(ml, 15));
        if (lit >= 15) out = length(lit - 15, dst, out);
        System.arraycopy(src, litStart, dst, out, lit);
        out += lit;
        if (match != 0) {
            dst[out++] = (byte) offset;
            dst[out++] = (byte) (offset >>> 8);
            if (ml >= 15) out = length(ml - 15, dst, out);
        }
        return out;
    }

    private static int length(int n, byte[] dst, int out) {
        while (n >= 255) {
            dst[out++] = (byte) 255;
            n -= 255;
        }
        dst[out++] = (byte) n;
        return out;
    }

    /** Descomprime exatamente expected bytes; ignora o preenchimento de alinhamento ao final. */
    static void decompress(byte[] src, int len, byte[] dst, int expected) throws IOException {
        int in = 0, out = 0;
        try {
            while (out < expected) {
                if (in >= len) throw new IOException("Bloco LZ4 truncado");
                int token = src[in++] & 255;
                int lit = token >>> 4;
                if (lit == 15) {
                    int b;
                    do { b = src[in++] & 255; lit += b; } while (b == 255);
                }
                if (lit > len - in || lit > expected - out) throw new IOException("Bloco LZ4 inválido");
                System.arraycopy(src, in, dst, out, lit);
                in += lit;
                out += lit;
                if (out == expected) return;
                int offset = (src[in++] & 255) | ((src[in++] & 255) << 8);
                int m = (token & 15) + 4;
                if ((token & 15) == 15) {
                    int b;
                    do { b = src[in++] & 255; m += b; } while (b == 255);
                }
                if (offset == 0 || offset > out || m > expected - out) throw new IOException("Bloco LZ4 inválido");
                for (int k = 0; k < m; k++, out++) dst[out] = dst[out - offset];
            }
        } catch (IndexOutOfBoundsException e) {
            throw new IOException("Bloco LZ4 corrompido", e);
        }
    }

    private static int read32(byte[] b, int i) {
        return (b[i] & 255) | (b[i + 1] & 255) << 8 | (b[i + 2] & 255) << 16 | b[i + 3] << 24;
    }
}
