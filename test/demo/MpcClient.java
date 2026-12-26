package nl.bart.mpcexports;

import java.io.Closeable;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Demo stand-in with made-up files, for screenshots. The audio is silence. */
public final class MpcClient implements Closeable {
    public static final class Export {
        public final String path;
        public String name;
        public final long size, modified;
        public final boolean dir;
        Export(String name, int seconds, long modified) {
            this.name = name; path = "/media/DEMO/" + name; dir = seconds == 0;
            size = dir ? 0 : 44 + seconds * 176400L; this.modified = modified;
        }
    }

    private static final long NEWEST = 1767034320000L; // 29 Dec 2025
    private static Export file(String name, int seconds, int hoursAgo) { return new Export(name, seconds, NEWEST - hoursAgo * 3540000L); }

    public List<Export> list() {
        return new ArrayList<>(Arrays.asList(
                file("Midnight Tram.wav", 194, 0), file("Paper Lanterns/Paper Lanterns - Mix.wav", 167, 21),
                file("Paper Lanterns/Stems/Drums.wav", 167, 21), file("Paper Lanterns/Stems/Bass.wav", 167, 22),
                file("Paper Lanterns/Stems/Keys.wav", 167, 22), file("Rooftop Sketch 03.wav", 48, 70),
                file("Dusty Corner.wav", 142, 118), file("Slow Elevator.wav", 205, 190), file("Rainy Loop 88 BPM.wav", 22, 260)));
    }
    public List<Export> top() {
        List<Export> out = new ArrayList<>();
        for (String n : new String[] {"Exports", "Projects", "Samples", "Expansions", "SD card DEMO"}) out.add(file(n, 0, 0));
        return out;
    }
    public List<Export> children(String dir) { return list(); }
    public Export stat(String path) {
        for (Export e : list()) if (e.path.equals(path)) return e;
        throw new IllegalArgumentException(path);
    }
    static boolean isAudio(String name) { return true; }
    public static boolean isCardPath(String path) { return path.startsWith("/media/DEMO/"); }
    public Reader open(String path) { return new Reader(stat(path).size); }

    public static final class Reader {
        public final long size;
        private final byte[] header;
        Reader(long size) {
            this.size = size;
            header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).put("RIFF".getBytes()).putInt((int) size - 8).put("WAVEfmt ".getBytes())
                    .putInt(16).putShort((short) 1).putShort((short) 2).putInt(44100).putInt(176400).putShort((short) 4).putShort((short) 16)
                    .put("data".getBytes()).putInt((int) size - 44).array();
        }
        public int read(long offset, byte[] buf, int len) { return read(offset, buf, 0, len); }
        public int read(long offset, byte[] buf, int at, int len) {
            len = (int) Math.max(0, Math.min(len, size - offset));
            for (int i = 0; i < len; i++) buf[at + i] = offset + i < 44 ? header[(int) offset + i] : 0;
            return len;
        }
    }
    @Override public void close() { }
}
