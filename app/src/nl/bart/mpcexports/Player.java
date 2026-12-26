package nl.bart.mpcexports;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaDataSource;
import android.media.MediaPlayer;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Previews one file straight from the MPC. Used from the UI thread; network work happens elsewhere. */
final class Player {
    enum State { IDLE, LOADING, PLAYING, PAUSED, FAILED }

    private static final AudioAttributes MUSIC = new AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build();

    private final Context context;
    private final Runnable changed;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newCachedThreadPool();
    private final AudioManager audio;
    private final AudioFocusRequest focus;

    private MpcClient.Export file;
    private State state = State.IDLE;
    private Source source;
    private MediaPlayer player;
    private int request; // the latest play or stop; anything older is dropped

    Player(Context c, Runnable changed) {
        context = c.getApplicationContext();
        this.changed = changed;
        audio = context.getSystemService(AudioManager.class);
        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(MUSIC)
                .setOnAudioFocusChangeListener(f -> { if (f < 0) pause(); }, ui).build();
    }

    MpcClient.Export file() { return file; }
    State state() { return state; }
    private boolean ready() { return state == State.PLAYING || state == State.PAUSED; }
    int position() { return ready() ? player.getCurrentPosition() : 0; }
    int duration() { return ready() ? Math.max(0, player.getDuration()) : 0; }
    void seek(int ms) { if (ready()) player.seekTo(ms, MediaPlayer.SEEK_CLOSEST); }

    void play(MpcClient.Export e) {
        stop();
        int mine = ++request;
        file = e;
        set(State.LOADING);
        worker.execute(() -> {
            Source s = null;
            try {
                s = new Source(Mpc.get(context).connect(), e.path);
                Source opened = s;
                ui.post(() -> prepare(mine, opened));
            } catch (Exception x) {
                Log.w("Player", "open", x);
                ui.post(() -> { if (mine == request) set(State.FAILED); });
            }
        });
    }

    private void prepare(int mine, Source s) {
        if (mine != request) { s.close(); return; }
        source = s;
        player = new MediaPlayer();
        player.setAudioAttributes(MUSIC);
        player.setOnPreparedListener(p -> { if (mine == request) resume(); });
        player.setOnCompletionListener(p -> { if (mine == request && ready()) { p.seekTo(0); set(State.PAUSED); } });
        player.setOnErrorListener((p, what, extra) -> {
            Log.w("Player", "error " + what + " " + extra);
            if (mine == request) fail();
            return true;
        });
        try {
            player.setDataSource(s);
            player.prepareAsync();
        } catch (RuntimeException x) {
            Log.w("Player", "prepare", x);
            fail();
        }
    }

    void toggle() {
        if (state == State.PLAYING) pause();
        else if (state == State.PAUSED) resume();
        else if (state == State.FAILED) play(file);
    }

    private void resume() {
        if (audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) { set(State.PAUSED); return; }
        player.start();
        set(State.PLAYING);
    }

    void pause() {
        if (state != State.PLAYING) return;
        player.pause();
        set(State.PAUSED);
    }

    private void fail() {
        MpcClient.Export e = file;
        stop();
        file = e;
        set(State.FAILED);
    }

    void stop() {
        request++;
        MediaPlayer p = player;
        Source s = source;
        player = null;
        source = null;
        file = null;
        if (p != null || s != null) {
            audio.abandonAudioFocusRequest(focus);
            // Closing first ends a read that is still waiting, so release() can't hang. Never on the UI thread.
            worker.execute(() -> {
                if (s != null) s.close();
                if (p != null) p.release();
            });
        }
        set(State.IDLE);
    }

    private void set(State s) {
        state = s;
        changed.run();
    }

    private static final class Source extends MediaDataSource {
        private final MpcClient client;
        private final MpcClient.Reader reader;

        Source(MpcClient client, String path) throws Exception {
            this.client = client;
            try {
                reader = client.open(path);
            } catch (Exception e) {
                client.close();
                throw e;
            }
        }

        @Override public synchronized int readAt(long position, byte[] buffer, int offset, int size) throws IOException {
            if (size == 0) return 0;
            int n = reader.read(position, buffer, offset, size);
            return n == 0 ? -1 : n;
        }
        @Override public long getSize() { return reader.size; }
        /** Not synchronized, so it can interrupt a read. On its own thread: it uses the network. */
        @Override public void close() { new Thread(client::close, "mpc-close").start(); }
    }
}
