package nl.bart.mpcexports;

import android.content.Context;

import java.io.IOException;

/** Demo stand-in: always "connected". */
final class Mpc {
    private static final Mpc INSTANCE = new Mpc();
    static final class NotFound extends IOException { }
    static Mpc get(Context c) { return INSTANCE; }
    void setListener(Runnable r) { }
    MpcClient connect() { return new MpcClient(); }
    static String explain(Exception e) { return String.valueOf(e); }
}
