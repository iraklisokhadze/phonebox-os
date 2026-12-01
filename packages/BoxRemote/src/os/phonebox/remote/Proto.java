package os.phonebox.remote;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * The few protobuf wire-format pieces the Android TV remote protocol needs: varints, length-delimited fields and a
 * simple reader. Messages on the socket are prefixed with their length as a varint.
 */
final class Proto {
    private Proto() {
    }

    /** Builds one message. */
    static final class Writer {
        private final ByteArrayOutputStream out = new ByteArrayOutputStream();

        Writer varint(int field, long value) {
            tag(field, 0);
            writeVarint(out, value);
            return this;
        }

        Writer bytes(int field, byte[] value) {
            tag(field, 2);
            writeVarint(out, value.length);
            out.write(value, 0, value.length);
            return this;
        }

        Writer string(int field, String value) {
            return bytes(field, value.getBytes(StandardCharsets.UTF_8));
        }

        Writer message(int field, Writer value) {
            return bytes(field, value.toByteArray());
        }

        byte[] toByteArray() {
            return out.toByteArray();
        }

        private void tag(int field, int wireType) {
            writeVarint(out, ((long) field << 3) | wireType);
        }
    }

    /** Reads the fields of one message in order. */
    static final class Reader {
        private final byte[] data;
        private int pos;
        int field;
        int wireType;
        long varint;
        byte[] bytes;

        Reader(byte[] data) {
            this.data = data;
        }

        /** Advances to the next field; false at the end. Varint fields set {@link #varint}, others {@link #bytes}. */
        boolean next() throws IOException {
            if (pos >= data.length) return false;
            long key = readVarint();
            field = (int) (key >>> 3);
            wireType = (int) (key & 7);
            switch (wireType) {
                case 0:
                    varint = readVarint();
                    bytes = null;
                    break;
                case 1:
                    bytes = slice(8);
                    break;
                case 2:
                    bytes = slice((int) readVarint());
                    break;
                case 5:
                    bytes = slice(4);
                    break;
                default:
                    throw new IOException("unsupported wire type " + wireType);
            }
            return true;
        }

        private byte[] slice(int n) throws IOException {
            if (n < 0 || pos + n > data.length) throw new IOException("truncated message");
            byte[] b = new byte[n];
            System.arraycopy(data, pos, b, 0, n);
            pos += n;
            return b;
        }

        private long readVarint() throws IOException {
            long result = 0;
            for (int shift = 0; shift < 64; shift += 7) {
                if (pos >= data.length) throw new IOException("truncated varint");
                int b = data[pos++] & 0xff;
                result |= (long) (b & 0x7f) << shift;
                if ((b & 0x80) == 0) return result;
            }
            throw new IOException("varint too long");
        }
    }

    static void writeVarint(OutputStream out, long value) {
        try {
            while ((value & ~0x7fL) != 0) {
                out.write((int) ((value & 0x7f) | 0x80));
                value >>>= 7;
            }
            out.write((int) value);
        } catch (IOException e) {
            throw new IllegalStateException(e); // only used with in-memory streams
        }
    }

    /** Writes one length-prefixed message. */
    static void send(OutputStream out, Writer message) throws IOException {
        byte[] body = message.toByteArray();
        ByteArrayOutputStream frame = new ByteArrayOutputStream(body.length + 5);
        writeVarint(frame, body.length);
        frame.write(body, 0, body.length);
        out.write(frame.toByteArray());
        out.flush();
    }

    /** Reads one length-prefixed message; throws EOFException when the connection closes. */
    static byte[] receive(InputStream in) throws IOException {
        long len = 0;
        for (int shift = 0; ; shift += 7) {
            int b = in.read();
            if (b < 0) throw new EOFException("connection closed");
            len |= (long) (b & 0x7f) << shift;
            if ((b & 0x80) == 0) break;
            if (shift > 28) throw new IOException("bad message length");
        }
        if (len > 1 << 20) throw new IOException("message too large: " + len);
        byte[] body = new byte[(int) len];
        int off = 0;
        while (off < body.length) {
            int n = in.read(body, off, body.length - off);
            if (n < 0) throw new EOFException("connection closed");
            off += n;
        }
        return body;
    }
}
