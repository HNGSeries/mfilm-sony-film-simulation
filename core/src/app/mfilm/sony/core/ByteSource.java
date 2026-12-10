package app.mfilm.sony.core;

import java.io.IOException;
import java.io.RandomAccessFile;

/**
 * Random-access bytes with TIFF byte order. Backed by a file or by an in-memory
 * buffer that represents the file region starting at {@code base}.
 */
public abstract class ByteSource {
    protected boolean littleEndian = true;

    public void setLittleEndian(boolean le) {
        littleEndian = le;
    }

    public boolean isLittleEndian() {
        return littleEndian;
    }

    public abstract void read(long offset, byte[] dst, int dstOff, int len) throws IOException;

    public abstract long length() throws IOException;

    public int u8(long off) throws IOException {
        byte[] b = new byte[1];
        read(off, b, 0, 1);
        return b[0] & 0xff;
    }

    public int u16(long off) throws IOException {
        byte[] b = new byte[2];
        read(off, b, 0, 2);
        return littleEndian ? (b[0] & 0xff) | (b[1] & 0xff) << 8 : (b[0] & 0xff) << 8 | (b[1] & 0xff);
    }

    public long u32(long off) throws IOException {
        byte[] b = new byte[4];
        read(off, b, 0, 4);
        long v;
        if (littleEndian) {
            v = (b[0] & 0xffL) | (b[1] & 0xffL) << 8 | (b[2] & 0xffL) << 16 | (b[3] & 0xffL) << 24;
        } else {
            v = (b[0] & 0xffL) << 24 | (b[1] & 0xffL) << 16 | (b[2] & 0xffL) << 8 | (b[3] & 0xffL);
        }
        return v;
    }

    public String ascii(long off, int len) throws IOException {
        byte[] b = new byte[len];
        read(off, b, 0, len);
        int n = 0;
        while (n < len && b[n] != 0) n++;
        return new String(b, 0, n, "US-ASCII").trim();
    }

    /** File-backed source. */
    public static final class FileSource extends ByteSource {
        private final RandomAccessFile raf;

        public FileSource(RandomAccessFile raf) {
            this.raf = raf;
        }

        @Override
        public void read(long offset, byte[] dst, int dstOff, int len) throws IOException {
            raf.seek(offset);
            raf.readFully(dst, dstOff, len);
        }

        @Override
        public long length() throws IOException {
            return raf.length();
        }
    }

    /** In-memory source: byte 0 of {@code buf} is file offset {@code base}. */
    public static final class BufferSource extends ByteSource {
        private final byte[] buf;
        private final long base;

        public BufferSource(byte[] buf, long base, boolean littleEndian) {
            this.buf = buf;
            this.base = base;
            this.littleEndian = littleEndian;
        }

        @Override
        public void read(long offset, byte[] dst, int dstOff, int len) throws IOException {
            long p = offset - base;
            if (p < 0 || p + len > buf.length) {
                throw new IOException("read outside buffer: " + offset + "+" + len);
            }
            System.arraycopy(buf, (int) p, dst, dstOff, len);
        }

        @Override
        public long length() {
            return base + buf.length;
        }
    }
}
