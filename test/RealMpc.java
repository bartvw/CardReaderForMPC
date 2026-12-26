import nl.bart.mpcexports.MpcClient;
import java.net.Socket;

/** Lists the exports on the real MPC, read-only. */
public class RealMpc {
    public static void main(String[] a) throws Exception {
        try (MpcClient c = new MpcClient(MpcClient.HOST, 22, Socket::new, null)) {
            System.out.println("host key " + c.hostKey());
            MpcClient.Export f = c.list().get(0);
            MpcClient.Reader r = c.open(f.path);
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[131072];
            long t = System.nanoTime();
            for (long p = 0; p < r.size; ) { int n = r.read(p, buf, buf.length); md.update(buf, 0, n); p += n; }
            System.out.printf("%d bytes in %.1f s, sha256 %064x  %s%n", r.size, (System.nanoTime() - t) / 1e9, new java.math.BigInteger(1, md.digest()), f.path);
            for (MpcClient.Export e : c.list()) System.out.println(e.size + "  " + new java.util.Date(e.modified) + "  " + e.name);
        }
        System.exit(0);
    }
}
