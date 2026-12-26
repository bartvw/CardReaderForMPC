import nl.bart.mpcexports.MpcClient;
import java.net.Socket;
import java.util.*;

public class ClientTest {
    static void check(String what, boolean ok) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) System.exit(1);
    }
    static void readTest(MpcClient c, String path, int size) throws Exception {
        byte[] want = java.nio.file.Files.readAllBytes(java.nio.file.Paths.get(path));
        MpcClient.Reader r = c.open(path);
        byte[] all = new byte[size], buf = new byte[131072];
        for (int p = 0; p < size; ) { int n = r.read(p, buf, buf.length); System.arraycopy(buf, 0, all, p, n); p += n; }
        check("streams a whole file unchanged", r.size == size && Arrays.equals(all, want));
        Random rnd = new Random(1);
        boolean ok = true;
        for (int i = 0; i < 60; i++) {
            int off = i % 3 == 0 ? size - 1 - rnd.nextInt(300000) : rnd.nextInt(size), len = 1 + rnd.nextInt(buf.length);
            int n = r.read(off, buf, len);
            ok &= n == Math.min(len, size - off) && Arrays.equals(Arrays.copyOf(buf, n), Arrays.copyOfRange(want, off, off + n));
        }
        check("jumping around gives the right bytes", ok);
        byte[] part = new byte[30];
        r.read(1000, part, 10, 15);
        check("reads into the middle of a buffer", part[9] == 0 && part[25] == 0
                && Arrays.equals(Arrays.copyOfRange(part, 10, 25), Arrays.copyOfRange(want, 1000, 1015)));
        check("reading past the end gives nothing", r.read(size, buf, 10) == 0 && r.read(size + 5L, buf, 10) == 0);
    }
    public static void main(String[] a) throws Exception {
        String key;
        try (MpcClient c = new MpcClient("127.0.0.1", 2222, Socket::new, null)) {
            key = c.hostKey();
            check("host key as the server has it", key.equals(a[0]));
            List<String> names = new ArrayList<>();
            for (MpcClient.Export e : c.list()) names.add(e.name + ":" + e.size);
            System.out.println(names);
            check("newest first, subfolders, odd names, no junk", names.equals(Arrays.asList(
                    "Bridges/sub/b [1]*?.wav:3", "Song é.wav:5", "old.WAV:1")));
        }
        String base = "/media/CARD/MPC-Sample/Samples/User/Export/";
        try (MpcClient c = new MpcClient("127.0.0.1", 2222, Socket::new, key)) {
            List<String> top = new ArrayList<>(), card = new ArrayList<>();
            for (MpcClient.Export x : c.top()) top.add(x.name);
            check("shortcuts, then the cards " + top, top.equals(Arrays.asList("Exports (CARD)", "Projects (CARD)", "Samples (CARD)",
                    "Expansions (CARD)", "SD card CARD", "SD card EMPTY")));
            for (MpcClient.Export x : c.children("/media/CARD")) card.add(x.name);
            Collections.sort(card);
            check("whole card, no hidden files " + card, card.equals(Arrays.asList("Expansions", "MPC-Sample", "readme.txt")));
            check("odd name can be opened", c.open(base + "Bridges/sub/b [1]*?.wav").read(0, new byte[9], 9) == 3);
        }
        try (MpcClient c = new MpcClient("127.0.0.1", 2222, Socket::new, key)) { readTest(c, "/t/big.wav", 9000001); }
        boolean safe = MpcClient.isCardPath(base + "a/b.wav") && MpcClient.isCardPath("/media/CARD");
        for (String bad : new String[] {"/etc/shadow", "/media", "/media/", "/media/../etc/shadow", "/media/CARD/../../etc/shadow",
                "/media/CARD/.hidden", "/media/CARD//x", "/media/CARD/", "media/CARD/x", "root", ""}) safe &= !MpcClient.isCardPath(bad);
        check("only paths on the card allowed", safe);
        try (MpcClient c = new MpcClient("127.0.0.1", 2222, Socket::new, key)) { check("same key accepted", c.list().size() == 3); }
        try { new MpcClient("127.0.0.1", 2222, Socket::new, "x y"); check("changed key refused", false); }
        catch (MpcClient.HostKeyChanged e) { check("changed key refused", true); }
        System.out.println("ALL PASS");
        System.exit(0);
    }
}
