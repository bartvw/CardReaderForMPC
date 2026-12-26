package nl.bart.mpcexports;

import com.jcraft.jsch.ChannelSftp;
import com.jcraft.jsch.JSch;
import com.jcraft.jsch.Session;
import com.jcraft.jsch.SocketFactory;
import com.jcraft.jsch.SftpATTRS;
import com.jcraft.jsch.SftpException;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** Read-only SFTP access to the MPC: list folders and read files. There are no write operations. */
public final class MpcClient implements Closeable {
    public static final String HOST = "192.168.155.1";
    static final String EXPORT = "/MPC-Sample/Samples/User/Export";
    private static final String[][] SHORTCUTS = {{"Exports", EXPORT}, {"Projects", "/MPC-Sample/Projects"},
            {"Samples", "/MPC-Sample/Samples"}, {"Expansions", "/Expansions"}};
    private static final int TIMEOUT_MS = 8000;
    private static final int MAX_DEPTH = 6;

    /** Makes an unconnected socket, tied to the USB network on Android. */
    public interface Sockets { Socket create() throws IOException; }

    public static final class Export {
        public final String path;
        public String name;
        public final long size, modified;
        public final boolean dir;
        Export(String path, String name, SftpATTRS a) {
            this.path = path; this.name = name; size = a.getSize(); dir = a.isDir();
            modified = (a.getMTime() & 0xffffffffL) * 1000;
        }
    }

    private final Session session;
    private ChannelSftp sftp;

    /** @param knownKey host key seen earlier, or null the first time. */
    public MpcClient(String host, int port, Sockets sockets, String knownKey) throws Exception {
        session = new JSch().getSession("root", host, port);
        // The key is checked below, before any file access. No secret is sent: the login has no password.
        session.setConfig("StrictHostKeyChecking", "no");
        // What the MPC (OpenSSH 9.6) and JSch 0.1.55 share; MpcKex adds the MPC's host key type.
        session.setConfig("kex", "ecdh-sha2-nistp256");
        session.setConfig("ecdh-sha2-nistp256", MpcKex.class.getName());
        session.setConfig("server_host_key", MpcKex.TYPE);
        for (String d : new String[] {"c2s", "s2c"}) {
            session.setConfig("cipher." + d, "aes128-ctr");
            session.setConfig("mac." + d, "hmac-sha2-256");
        }
        session.setConfig("PreferredAuthentications", "none,password");
        session.setPassword("");
        session.setSocketFactory(new SocketFactory() {
            @Override public Socket createSocket(String h, int p) throws IOException {
                Socket s = sockets.create();
                try {
                    s.connect(new InetSocketAddress(h, p), TIMEOUT_MS);
                } catch (IOException e) {
                    s.close();
                    throw e;
                }
                return s;
            }
            @Override public InputStream getInputStream(Socket s) throws IOException { return s.getInputStream(); }
            @Override public OutputStream getOutputStream(Socket s) throws IOException { return s.getOutputStream(); }
        });
        try {
            session.setServerAliveInterval(5000); // notices an unplugged cable
            session.setServerAliveCountMax(2);
            session.connect(TIMEOUT_MS);
            if (knownKey != null && !knownKey.equals(hostKey())) throw new HostKeyChanged();
            sftp = (ChannelSftp) session.openChannel("sftp");
            sftp.connect(TIMEOUT_MS);
        } catch (Exception e) {
            close();
            throw e;
        }
    }

    public static final class HostKeyChanged extends Exception { }

    public String hostKey() { return MpcKex.hostKey(session.getHostKey().getKey()); }

    /** All audio exports on every mounted card, newest first. */
    public List<Export> list() throws SftpException {
        List<Export> out = new ArrayList<>();
        for (Export card : cards())
            if (exists(card.path + EXPORT)) walk(card.path + EXPORT, "", 0, out);
        Collections.sort(out, (a, b) -> Long.compare(b.modified, a.modified));
        return out;
    }

    private void walk(String dir, String prefix, int depth, List<Export> out) throws SftpException {
        for (Export e : children(dir)) {
            if (e.dir) {
                if (depth < MAX_DEPTH) walk(e.path, prefix + e.name + "/", depth + 1, out);
            } else if (isAudio(e.name)) {
                e.name = prefix + e.name;
                out.add(e);
            }
        }
    }

    /** First level in the file picker: shortcuts, then the whole card. */
    public List<Export> top() throws SftpException {
        List<Export> out = new ArrayList<>(), cards = cards();
        for (String[] s : SHORTCUTS)
            for (Export card : cards) {
                if (!exists(card.path + s[1])) continue;
                Export e = stat(card.path + s[1]);
                e.name = cards.size() > 1 ? s[0] + " (" + card.name + ")" : s[0];
                out.add(e);
            }
        for (Export card : cards) {
            card.name = "SD card " + card.name;
            out.add(card);
        }
        return out;
    }

    private List<Export> cards() throws SftpException {
        List<Export> out = children("/media");
        out.removeIf(e -> !e.dir);
        Collections.sort(out, (a, b) -> a.name.compareTo(b.name));
        return out;
    }

    private boolean exists(String path) throws SftpException {
        try {
            sftp.stat(quote(path));
            return true;
        } catch (SftpException e) {
            if (e.id == ChannelSftp.SSH_FX_NO_SUCH_FILE) return false;
            throw e;
        }
    }

    /** Everything in one folder, except hidden files and the system folders computers leave on a card. */
    public List<Export> children(String dir) throws SftpException {
        List<Export> out = new ArrayList<>();
        for (ChannelSftp.LsEntry e : ls(dir)) {
            String n = e.getFilename();
            if (n.startsWith(".") || n.equals("System Volume Information") || n.equalsIgnoreCase("$RECYCLE.BIN")) continue;
            out.add(new Export(dir + "/" + n, n, e.getAttrs()));
        }
        return out;
    }

    public Export stat(String path) throws SftpException {
        return new Export(path, path.substring(path.lastIndexOf('/') + 1), sftp.stat(quote(path)));
    }

    static boolean isAudio(String name) {
        return name.toLowerCase(Locale.ROOT).matches(".*\\.(wav|aif|aiff|flac|mp3|ogg|m4a)");
    }

    /** True only for non-hidden paths on a card, so nothing else on the MPC can be opened. */
    public static boolean isCardPath(String path) {
        if (!path.startsWith("/media/")) return false;
        for (String part : path.substring(1).split("/", -1))
            if (part.isEmpty() || part.startsWith(".")) return false;
        return true;
    }

    /** Reads one file at any position; reading on from the previous position is fast. Use one Reader per client. */
    public final class Reader {
        private static final int SKIP_MAX = 512 * 1024;
        private final String path;
        public final long size;
        private InputStream in;
        private long pos;

        Reader(String path) throws SftpException {
            this.path = path;
            size = stat(path).size;
        }

        /** Fills buf with up to len bytes; returns fewer only at the end of the file. */
        public int read(long offset, byte[] buf, int len) throws IOException { return read(offset, buf, 0, len); }

        public int read(long offset, byte[] buf, int at, int len) throws IOException {
            len = (int) Math.max(0, Math.min(len, size - offset));
            if (len == 0) return 0;
            try {
                if (in == null || offset < pos || offset - pos > SKIP_MAX) {
                    if (in != null) in.close();
                    in = null;
                    in = sftp.get(quote(path), null, offset);
                    pos = offset;
                }
                byte[] skip = new byte[(int) Math.min(8192, offset - pos)];
                while (pos < offset) fill(skip, 0, (int) Math.min(skip.length, offset - pos));
                fill(buf, at, len);
                return len;
            } catch (SftpException e) {
                throw new IOException(e);
            }
        }

        private void fill(byte[] buf, int at, int len) throws IOException {
            for (int done = 0; done < len; ) {
                int n = in.read(buf, at + done, len - done);
                if (n <= 0) throw new IOException("file ended early");
                done += n;
                pos += n;
            }
        }
    }

    public Reader open(String path) throws SftpException { return new Reader(path); }

    /** JSch treats * ? and \ in paths as patterns, so they are escaped. */
    private static String quote(String path) { return path.replaceAll("([\\\\*?])", "\\\\$1"); }

    private List<ChannelSftp.LsEntry> ls(String dir) throws SftpException {
        List<ChannelSftp.LsEntry> out = new ArrayList<>();
        sftp.ls(quote(dir), e -> {
            out.add(e);
            return ChannelSftp.LsEntrySelector.CONTINUE;
        });
        return out;
    }

    @Override public void close() {
        if (sftp != null) sftp.disconnect();
        session.disconnect();
    }
}
