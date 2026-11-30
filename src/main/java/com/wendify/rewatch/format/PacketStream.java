package com.wendify.rewatch.format;

import java.io.Closeable;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import org.jetbrains.annotations.Nullable;

/**
 * The packet stream inside a recording ({@code packets.z}, deflate-compressed): a magic header, then one record per
 * packet: {@code varint timeMs | byte phase | varint length | bytes}.
 */
public final class PacketStream {
    static final byte[] MAGIC = "RWRP".getBytes(StandardCharsets.US_ASCII);
    static final int VERSION = 1;
    /** Refuses absurd lengths from a damaged file instead of allocating gigabytes. */
    static final int MAX_PACKET = 32 * 1024 * 1024;

    private PacketStream() {
    }

    /** Writes records; not thread-safe. */
    public static final class Writer implements Closeable {
        private final OutputStream out;
        private final byte[] scratch = new byte[5];

        public Writer(OutputStream out) throws IOException {
            this.out = out;
            out.write(MAGIC);
            out.write(VERSION);
        }

        public void write(PacketRecord record) throws IOException {
            writeVarInt(record.timeMs());
            out.write(record.phase());
            writeVarInt(record.data().length);
            out.write(record.data());
        }

        private void writeVarInt(int value) throws IOException {
            int n = 0;
            while ((value & ~0x7F) != 0) {
                scratch[n++] = (byte) ((value & 0x7F) | 0x80);
                value >>>= 7;
            }
            scratch[n++] = (byte) value;
            out.write(scratch, 0, n);
        }

        public void flush() throws IOException {
            out.flush();
        }

        @Override
        public void close() throws IOException {
            out.close();
        }
    }

    /** Reads records; a stream cut short (a crash while recording) simply ends early. */
    public static final class Reader implements Closeable {
        private final DataInputStream in;
        private boolean ended;

        public Reader(InputStream in) throws IOException {
            this.in = new DataInputStream(in);
            byte[] magic = new byte[MAGIC.length];
            this.in.readFully(magic);
            if (!Arrays.equals(magic, MAGIC)) {
                throw new IOException("Not a ReWatch packet stream");
            }
            int version = this.in.readUnsignedByte();
            if (version > VERSION) {
                throw new IOException("Packet stream version " + version + " is newer than this ReWatch supports");
            }
        }

        /** The next record, or null at the end (or where a damaged stream stops making sense). */
        @Nullable
        public PacketRecord next() throws IOException {
            if (ended) {
                return null;
            }
            try {
                int first = in.read();
                if (first < 0) {
                    ended = true;
                    return null;
                }
                int time = readVarInt(first);
                byte phase = in.readByte();
                int length = readVarInt(in.readUnsignedByte());
                if (length < 0 || length > MAX_PACKET) {
                    ended = true;
                    return null;
                }
                byte[] data = new byte[length];
                in.readFully(data);
                return new PacketRecord(time, phase, data);
            } catch (EOFException e) {
                ended = true;
                return null;
            } catch (IOException e) {
                // A truncated deflate stream ("Unexpected end of ZLIB input stream") after a crash: keep what we have.
                if (String.valueOf(e.getMessage()).contains("ZLIB")) {
                    ended = true;
                    return null;
                }
                throw e;
            }
        }

        private int readVarInt(int first) throws IOException {
            int value = first & 0x7F;
            int shift = 7;
            int b = first;
            while ((b & 0x80) != 0) {
                if (shift > 28) {
                    throw new IOException("VarInt too long");
                }
                b = in.readUnsignedByte();
                value |= (b & 0x7F) << shift;
                shift += 7;
            }
            return value;
        }

        @Override
        public void close() throws IOException {
            in.close();
        }
    }
}
