package com.disccompressor.engine;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

/** Leitura e escrita de CSO v1 (deflate) e ZSO (LZ4). Só entrada ISO de 2048 bytes por setor. */
public final class DiscCodec {
    public enum Format { CSO, ZSO }

    public static volatile int level = 9;

    public interface Progress {
        void update(long done, long total);
        boolean cancelled();
    }

    public static final class Cancelled extends IOException {
        Cancelled() { super("Cancelado"); }
    }

    private static final int BLOCK = 2048;
    private static final int HEADER = 24;
    private static final int MAGIC_CSO = 0x4F534943; // "CISO"
    private static final int MAGIC_ZSO = 0x4F53495A; // "ZISO"
    private static final long PLAIN = 0x80000000L;
    private static final long MAX_SIZE = 16L << 30;

    private DiscCodec() {}

    /** Comprime e devolve o SHA-1 da ISO original. out deve estar vazio e permitir acesso aleatório. */
    public static byte[] compress(FileChannel in, FileChannel out, Format format, Progress p) throws IOException {
        long size = in.size();
        checkIso(in, size);
        int blocks = (int) (size / BLOCK);
        long dataStart = HEADER + 4L * (blocks + 1);

        // Deslocamento do índice: os offsets precisam caber em 31 bits, mesmo no pior caso.
        int shift = 0;
        while (((dataStart + size + ((long) (blocks + 1) << shift)) >>> shift) >= PLAIN) shift++;
        long align = 1L << shift;

        ByteBuffer index = ByteBuffer.allocate(4 * (blocks + 1)).order(ByteOrder.LITTLE_ENDIAN);
        byte[] raw = new byte[BLOCK];
        byte[] packed = new byte[BLOCK];
        MessageDigest sha = sha1();
        Deflater deflater = new Deflater(level, true);
        Lz4Block lz4 = new Lz4Block();
        ByteBuffer pending = ByteBuffer.allocate(1 << 20);
        long pos = roundUp(dataStart, align); // posição lógica de escrita
        long flushed = pos;
        try {
            for (int i = 0; i < blocks; i++) {
                if (p.cancelled()) throw new Cancelled();
                readFully(in, ByteBuffer.wrap(raw), (long) i * BLOCK);
                sha.update(raw);

                int n;
                if (format == Format.CSO) {
                    deflater.reset();
                    deflater.setInput(raw);
                    deflater.finish();
                    n = deflater.deflate(packed);
                    if (!deflater.finished()) n = -1;
                } else {
                    n = lz4.compress(raw, BLOCK, packed);
                }
                boolean plain = n < 0 || roundUp(n, align) >= BLOCK;
                int len = plain ? BLOCK : n;
                int padded = (int) roundUp(len, align);

                index.putInt((int) ((pos >>> shift) | (plain ? PLAIN : 0)));
                if (pending.remaining() < padded) flushed = flush(out, pending, flushed);
                pending.put(plain ? raw : packed, 0, len);
                for (int k = len; k < padded; k++) pending.put((byte) 0);
                pos += padded;

                if ((i & 511) == 0) p.update((long) i * BLOCK, size);
            }
        } finally {
            deflater.end();
        }
        flush(out, pending, flushed);
        index.putInt((int) (pos >>> shift));

        ByteBuffer header = ByteBuffer.allocate(HEADER).order(ByteOrder.LITTLE_ENDIAN);
        header.putInt(format == Format.CSO ? MAGIC_CSO : MAGIC_ZSO);
        header.putInt(HEADER).putLong(size).putInt(BLOCK);
        header.put((byte) 1).put((byte) shift).putShort((short) 0);
        header.flip();
        writeFully(out, header, 0);
        index.flip();
        writeFully(out, index, HEADER);
        p.update(size, size);
        return sha.digest();
    }

    /**
     * Descomprime CSO/ZSO e devolve o SHA-1 da ISO resultante.
     * Se out for null, apenas verifica (nada é gravado).
     */
    public static byte[] decompress(FileChannel in, FileChannel out, Progress p) throws IOException {
        ByteBuffer h = ByteBuffer.allocate(HEADER).order(ByteOrder.LITTLE_ENDIAN);
        readFully(in, h, 0);
        h.flip();
        int magic = h.getInt();
        h.getInt();
        long size = h.getLong();
        int block = h.getInt();
        int version = h.get() & 255;
        int shift = h.get() & 255;
        if (magic != MAGIC_CSO && magic != MAGIC_ZSO) throw new IOException("Não é um arquivo CSO nem ZSO");
        if (version > 1) throw new IOException("Versão " + version + " não suportada (ex.: CSO v2)");
        if (block < BLOCK || block > 1 << 20 || Integer.bitCount(block) != 1 || shift > 16
                || size <= 0 || size > MAX_SIZE) {
            throw new IOException("Cabeçalho inválido");
        }
        int blocks = (int) ((size + block - 1) / block);
        if (HEADER + 4L * (blocks + 1) > in.size()) throw new IOException("Arquivo truncado");
        ByteBuffer index = ByteBuffer.allocate(4 * (blocks + 1)).order(ByteOrder.LITTLE_ENDIAN);
        readFully(in, index, HEADER);

        byte[] packed = new byte[block + (1 << shift)];
        byte[] raw = new byte[block];
        MessageDigest sha = sha1();
        Inflater inflater = new Inflater(true);
        ByteBuffer pending = ByteBuffer.allocate(Math.max(1 << 20, block));
        long flushed = 0;
        try {
            for (int i = 0; i < blocks; i++) {
                if (p.cancelled()) throw new Cancelled();
                long entry = index.getInt(4 * i) & 0xFFFFFFFFL;
                long start = (entry & (PLAIN - 1)) << shift;
                long end = (index.getInt(4 * i + 4) & (PLAIN - 1)) << shift;
                int want = (int) Math.min(block, size - (long) i * block);
                boolean plain = (entry & PLAIN) != 0;
                long stored = plain ? want : end - start;
                if (stored <= 0 || stored > packed.length || start + stored > in.size()) {
                    throw new IOException("Índice corrompido no bloco " + i);
                }
                int len = (int) stored;
                readFully(in, ByteBuffer.wrap(packed, 0, len), start);
                if (plain) {
                    System.arraycopy(packed, 0, raw, 0, want);
                } else if (magic == MAGIC_ZSO) {
                    Lz4Block.decompress(packed, len, raw, want);
                } else {
                    inflate(inflater, packed, len, raw, want);
                }
                sha.update(raw, 0, want);
                if (out != null) {
                    if (pending.remaining() < want) flushed = flush(out, pending, flushed);
                    pending.put(raw, 0, want);
                }
                if ((i & 511) == 0) p.update((long) i * block, size);
            }
        } finally {
            inflater.end();
        }
        if (out != null) flush(out, pending, flushed);
        p.update(size, size);
        return sha.digest();
    }

    private static void inflate(Inflater inf, byte[] src, int len, byte[] dst, int want) throws IOException {
        inf.reset();
        inf.setInput(src, 0, len);
        int got = 0;
        try {
            while (got < want) {
                int n = inf.inflate(dst, got, want - got);
                if (n == 0) throw new IOException("Bloco deflate truncado");
                got += n;
            }
        } catch (DataFormatException e) {
            throw new IOException("Bloco deflate corrompido", e);
        }
    }

    /** Rejeita BIN de 2352 bytes/setor e arquivos que não são ISO 9660/UDF. */
    private static void checkIso(FileChannel in, long size) throws IOException {
        if (size < 17L * BLOCK || size % BLOCK != 0 || size > MAX_SIZE) {
            throw new IOException("A entrada não é uma ISO com setores de 2048 bytes (BIN/CUE não é aceito)");
        }
        ByteBuffer id = ByteBuffer.allocate(5);
        readFully(in, id, 16L * BLOCK + 1);
        String s = new String(id.array(), java.nio.charset.StandardCharsets.US_ASCII);
        if (!s.equals("CD001") && !s.equals("BEA01")) {
            throw new IOException("Não encontrei um sistema de arquivos ISO 9660/UDF na entrada");
        }
    }

    private static MessageDigest sha1() {
        try {
            return MessageDigest.getInstance("SHA-1");
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
    }

    private static long roundUp(long v, long align) {
        return (v + align - 1) & -align;
    }

    private static long flush(FileChannel out, ByteBuffer pending, long at) throws IOException {
        pending.flip();
        int n = pending.remaining();
        writeFully(out, pending, at);
        pending.clear();
        return at + n;
    }

    private static void readFully(FileChannel c, ByteBuffer b, long at) throws IOException {
        while (b.hasRemaining()) {
            int n = c.read(b, at);
            if (n < 0) throw new IOException("Fim inesperado do arquivo");
            at += n;
        }
    }

    private static void writeFully(FileChannel c, ByteBuffer b, long at) throws IOException {
        while (b.hasRemaining()) at += c.write(b, at);
    }
}
