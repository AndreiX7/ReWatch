package com.wendify.rewatch.render;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

/**
 * Marks an MP4 as a 360° video, so YouTube, VLC and other players let the viewer look around. It adds the "Spherical
 * Video V1" box (an XML description in a {@code uuid} box) to the video track, as described in Google's public
 * spatial-media specification.
 *
 * <p>The file must have its {@code moov} box at the end (FFmpeg's default without {@code +faststart}): then the box can
 * grow without moving the video data, so no chunk offsets need fixing.
 */
public final class SphericalMetadata {
    private static final byte[] UUID = {
            (byte) 0xFF, (byte) 0xCC, (byte) 0x82, (byte) 0x63, (byte) 0xF8, (byte) 0x55, (byte) 0x4A, (byte) 0x93,
            (byte) 0x88, (byte) 0x14, (byte) 0x58, (byte) 0x7A, (byte) 0x02, (byte) 0x52, (byte) 0x1F, (byte) 0xDD};

    private static final String XML = "<?xml version=\"1.0\"?>"
            + "<rdf:SphericalVideo xmlns:rdf=\"http://www.w3.org/1999/02/22-rdf-syntax-ns#\""
            + " xmlns:GSpherical=\"http://ns.google.com/videos/1.0/spherical/\">"
            + "<GSpherical:Spherical>true</GSpherical:Spherical>"
            + "<GSpherical:Stitched>true</GSpherical:Stitched>"
            + "<GSpherical:StitchingSoftware>ReWatch</GSpherical:StitchingSoftware>"
            + "<GSpherical:ProjectionType>equirectangular</GSpherical:ProjectionType>"
            + "</rdf:SphericalVideo>";

    private SphericalMetadata() {
    }

    public static void inject(Path file) throws IOException {
        try (RandomAccessFile f = new RandomAccessFile(file.toFile(), "rw")) {
            long length = f.length();
            long pos = 0, moovAt = -1, moovSize = 0;
            while (pos + 8 <= length) {
                f.seek(pos);
                long size = f.readInt() & 0xFFFFFFFFL;
                int type = f.readInt();
                if (size == 1) {
                    size = f.readLong();
                } else if (size == 0) {
                    size = length - pos;
                }
                if (size < 8) {
                    throw new IOException("Broken MP4 box at " + pos);
                }
                if (type == fourCc("moov")) {
                    moovAt = pos;
                    moovSize = size;
                }
                pos += size;
            }
            if (moovAt < 0) {
                throw new IOException("No moov box");
            }
            if (moovAt + moovSize != length) {
                throw new IOException("The moov box is not at the end of the file");
            }
            if (moovSize > Integer.MAX_VALUE / 2) {
                throw new IOException("The moov box is too large");
            }
            byte[] moov = new byte[(int) moovSize];
            f.seek(moovAt);
            f.readFully(moov);
            byte[] patched = patchMoov(moov);
            f.seek(moovAt);
            f.write(patched);
            f.setLength(moovAt + patched.length);
        }
    }

    /** Returns the moov box with the spherical box added to its first video track. */
    static byte[] patchMoov(byte[] moov) throws IOException {
        ByteBuffer b = ByteBuffer.wrap(moov);
        if (b.getInt(0) != moov.length) {
            throw new IOException("Unexpected moov size");
        }
        int pos = 8;
        while (pos + 8 <= moov.length) {
            int size = b.getInt(pos);
            int type = b.getInt(pos + 4);
            if (size < 8 || pos + size > moov.length) {
                throw new IOException("Broken box inside moov");
            }
            if (type == fourCc("trak") && isVideoTrack(b, pos, size)) {
                if (contains(moov, pos, size, UUID)) {
                    return moov; // already tagged
                }
                byte[] box = uuidBox();
                byte[] out = new byte[moov.length + box.length];
                int end = pos + size;
                System.arraycopy(moov, 0, out, 0, end);
                System.arraycopy(box, 0, out, end, box.length);
                System.arraycopy(moov, end, out, end + box.length, moov.length - end);
                ByteBuffer o = ByteBuffer.wrap(out);
                o.putInt(0, out.length);
                o.putInt(pos, size + box.length);
                return out;
            }
            pos += size;
        }
        throw new IOException("No video track");
    }

    private static boolean isVideoTrack(ByteBuffer b, int trak, int trakSize) {
        // trak > mdia > hdlr, whose handler type (after version/flags and pre_defined) is "vide".
        int mdia = child(b, trak + 8, trak + trakSize, "mdia");
        if (mdia < 0) {
            return false;
        }
        int hdlr = child(b, mdia + 8, mdia + b.getInt(mdia), "hdlr");
        return hdlr >= 0 && b.getInt(hdlr + 16) == fourCc("vide");
    }

    private static int child(ByteBuffer b, int from, int to, String type) {
        int want = fourCc(type);
        int pos = from;
        while (pos + 8 <= to) {
            int size = b.getInt(pos);
            if (size < 8) {
                return -1;
            }
            if (b.getInt(pos + 4) == want) {
                return pos;
            }
            pos += size;
        }
        return -1;
    }

    private static boolean contains(byte[] data, int from, int len, byte[] needle) {
        outer:
        for (int i = from; i + needle.length <= from + len; i++) {
            for (int k = 0; k < needle.length; k++) {
                if (data[i + k] != needle[k]) {
                    continue outer;
                }
            }
            return true;
        }
        return false;
    }

    private static byte[] uuidBox() {
        byte[] xml = XML.getBytes(StandardCharsets.UTF_8);
        ByteBuffer box = ByteBuffer.allocate(8 + 16 + xml.length);
        box.putInt(box.capacity()).putInt(fourCc("uuid")).put(UUID).put(xml);
        return box.array();
    }

    private static int fourCc(String s) {
        return s.charAt(0) << 24 | s.charAt(1) << 16 | s.charAt(2) << 8 | s.charAt(3);
    }
}
