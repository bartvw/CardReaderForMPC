package nl.bart.mpcexports;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;

import java.io.IOException;

/** Finds the MPC on the USB network, for the app screen and the file picker. */
final class Mpc {
    private static Mpc instance;

    static synchronized Mpc get(Context c) {
        if (instance == null) instance = new Mpc(c.getApplicationContext());
        return instance;
    }

    private final SharedPreferences prefs;
    private Network usb;
    private Runnable listener;

    private Mpc(Context c) {
        prefs = c.getSharedPreferences("mpc", Context.MODE_PRIVATE);
        // Asking for Ethernet, without requiring internet, keeps Wi-Fi and mobile data as the phone's default.
        // The request stays for as long as this process lives, so an upload isn't cut off when the screen closes.
        c.getSystemService(ConnectivityManager.class).requestNetwork(new NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET).build(), new ConnectivityManager.NetworkCallback() {
            @Override public void onLinkPropertiesChanged(Network n, LinkProperties lp) {
                for (LinkAddress a : lp.getLinkAddresses())
                    if (a.getAddress().getHostAddress().startsWith("192.168.155.")) set(n);
            }
            @Override public void onLost(Network n) { if (n.equals(network())) set(null); }
        });
    }

    private void set(Network n) {
        Runnable l;
        synchronized (this) {
            if (n == null ? usb == null : n.equals(usb)) return;
            usb = n;
            l = listener;
            notifyAll();
        }
        if (l != null) l.run();
    }

    synchronized Network network() { return usb; }

    /** Called on a background thread whenever the MPC appears or disappears. */
    synchronized void setListener(Runnable r) { listener = r; }

    static final class NotFound extends IOException {
        NotFound() { super("Connect it over USB. Still nothing? Restart it with the cable plugged in and Developer Mode on."); }
    }

    /** Connects, waiting a moment for the USB network. Not for the UI thread. */
    MpcClient connect() throws Exception {
        Network n;
        synchronized (this) {
            long end = System.nanoTime() + 5_000_000_000L;
            for (long left; usb == null && (left = (end - System.nanoTime()) / 1_000_000) > 0; ) wait(left);
            n = usb;
        }
        if (n == null) throw new NotFound();
        MpcClient c = new MpcClient(MpcClient.HOST, 22, () -> n.getSocketFactory().createSocket(), prefs.getString("hostkey", null));
        prefs.edit().putString("hostkey", c.hostKey()).apply();
        return c;
    }

    static String explain(Exception e) {
        if (e instanceof NotFound) return e.getMessage();
        if (e instanceof MpcClient.HostKeyChanged)
            return "This is a different sampler than before (its SSH key changed). If that is right, clear this app's data.";
        return "Connection failed: " + e;
    }
}
