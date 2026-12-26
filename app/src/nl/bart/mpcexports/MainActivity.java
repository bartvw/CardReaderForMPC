package nl.bart.mpcexports;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.text.TextUtils;
import android.text.format.Formatter;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;
import android.widget.BaseAdapter;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Shows the exports, newest first, and lets you browse the card. Tap a file to hear it. */
public final class MainActivity extends Activity {
    private static final String LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK";
    private static final int FILL = ViewGroup.LayoutParams.MATCH_PARENT, WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final List<MpcClient.Export> items = new ArrayList<>();
    private final List<MpcClient.Export> shortcuts = new ArrayList<>();
    /** Open folders: first the shortcut, last the one on screen. Empty means the exports list. */
    private final ArrayDeque<MpcClient.Export> trail = new ArrayDeque<>();
    private final OnBackInvokedCallback back = this::up;
    private boolean backActive;
    private int request; // the latest load; older answers are ignored
    private final SimpleDateFormat date = new SimpleDateFormat("d MMM yyyy  HH:mm", Locale.ENGLISH);
    private PadGrid pads;
    private TextView title, detail;
    private Rows rows;
    private LinearLayout chips;
    private LinearLayout bar;
    private TextView barName, barTime, barButton;
    private SeekBar seek;
    private Player player;
    private boolean seeking;
    private final Runnable tick = this::showTime;
    private ListView list;
    private boolean askedPermission;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        int gap = Look.dp(this, 16);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setOnApplyWindowInsetsListener((v, in) -> {
            android.graphics.Insets i = in.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            v.setPadding(i.left + gap, i.top + gap, i.right + gap, i.bottom);
            return WindowInsets.CONSUMED;
        });

        TextView name = Look.text(this, 22, Look.TEXT, Typeface.create("sans-serif-black", Typeface.NORMAL));
        name.setText("CARD READER");
        name.setLetterSpacing(0.18f);
        body.addView(name);
        TextView sub = Look.text(this, 13, Look.DIM, Typeface.create("sans-serif-medium", Typeface.NORMAL));
        sub.setText("for MPC");
        sub.setLetterSpacing(0.08f);
        TextView licenses = Look.text(this, 13, Look.DIM, Typeface.create("sans-serif-medium", Typeface.NORMAL));
        licenses.setText("Licenses");
        licenses.setGravity(Gravity.CENTER);
        licenses.setMinHeight(Look.dp(this, 48));
        licenses.setPadding(gap, 0, gap, 0);
        licenses.setBackground(Look.pressable(this, Look.PAD, 8));
        licenses.setOnClickListener(v -> showLicenses());
        LinearLayout under = new LinearLayout(this);
        under.setGravity(Gravity.CENTER_VERTICAL);
        under.addView(sub, new LinearLayout.LayoutParams(0, WRAP, 1));
        under.addView(licenses);
        body.addView(under);

        // The "display": pad grid as status light, with the status in words next to it.
        LinearLayout screen = new LinearLayout(this);
        screen.setGravity(Gravity.CENTER_VERTICAL);
        screen.setPadding(gap, gap, gap, gap);
        screen.setBackground(Look.panel(this, Look.SCREEN, 10));
        pads = new PadGrid(this);
        screen.addView(pads, new LinearLayout.LayoutParams(Look.dp(this, 56), Look.dp(this, 56)));
        LinearLayout words = new LinearLayout(this);
        words.setOrientation(LinearLayout.VERTICAL);
        words.setPadding(gap, 0, 0, 0);
        title = Look.text(this, 17, Look.ACCENT, Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        detail = Look.text(this, 13, Look.SCREEN_TEXT, Typeface.MONOSPACE);
        detail.setTextIsSelectable(true);
        words.addView(title);
        words.addView(detail);
        words.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        screen.addView(words, new LinearLayout.LayoutParams(0, WRAP, 1));
        body.addView(screen, margins(gap, 0));

        HorizontalScrollView strip = new HorizontalScrollView(this);
        strip.setHorizontalScrollBarEnabled(false);
        chips = new LinearLayout(this);
        strip.addView(chips);
        body.addView(strip, margins(gap, 0));

        rows = new Rows();
        list = new ListView(this);
        list.setAdapter(rows);
        list.setDivider(null);
        list.setDividerHeight(Look.dp(this, 8));
        list.setSelector(android.R.color.transparent);
        list.setVerticalScrollBarEnabled(false);
        list.setOnItemClickListener((p, v, i, id) -> tap(items.get(i)));
        LinearLayout.LayoutParams fill = new LinearLayout.LayoutParams(FILL, 0, 1);
        fill.topMargin = gap;
        body.addView(list, fill);

        player = new Player(this, this::showPlayer);
        makeBar(gap);
        body.addView(bar, margins(gap / 2, 0));

        TextView refresh = Look.text(this, 15, Look.SCREEN, Typeface.create("sans-serif-medium", Typeface.BOLD));
        refresh.setText("REFRESH");
        refresh.setLetterSpacing(0.12f);
        refresh.setGravity(Gravity.CENTER);
        refresh.setMinHeight(Look.dp(this, 52));
        refresh.setBackground(Look.pressable(this, Look.ACCENT, 8));
        refresh.setOnClickListener(v -> load());
        body.addView(refresh, margins(gap / 2, gap));
        setContentView(body);
    }

    /** The app's own license and those of the libraries in it, from the same files as in the repository. */
    private void showLicenses() {
        StringBuilder all = new StringBuilder("Card Reader for MPC\n\n");
        try {
            for (String f : new String[] {"LICENSE", "THIRD_PARTY_NOTICES.md"})
                try (InputStream in = getAssets().open(f)) {
                    all.append(new String(in.readAllBytes(), StandardCharsets.UTF_8).replaceAll("(?m)^(```.*\\R|#+ )", "")).append("\n\n");
                }
        } catch (IOException e) {
            throw new IllegalStateException(e); // they are part of the app
        }
        all.append("Not affiliated with or endorsed by Akai Professional or inMusic.");
        int pad = Look.dp(this, 20);
        TextView text = Look.text(this, 12, Look.TEXT, Typeface.MONOSPACE);
        text.setText(all);
        text.setTextIsSelectable(true);
        text.setPadding(pad, pad, pad, pad);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(text);
        AlertDialog d = new AlertDialog.Builder(this).setView(scroll).setPositiveButton("Close", null).create();
        d.getWindow().setBackgroundDrawable(Look.panel(this, Look.PAD, 12));
        d.show();
        d.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(Look.ACCENT);
    }

    /** The player at the bottom; only visible once a file is chosen. */
    private void makeBar(int gap) {
        bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(gap / 2, gap / 2, gap, gap / 2);
        bar.setBackground(Look.panel(this, Look.SCREEN, 10));
        bar.setVisibility(View.GONE);
        barButton = Look.text(this, 22, Look.SCREEN, Typeface.DEFAULT);
        barButton.setGravity(Gravity.CENTER);
        barButton.setBackground(Look.pressable(this, Look.ACCENT, 8));
        barButton.setOnClickListener(v -> player.toggle());
        bar.addView(barButton, new LinearLayout.LayoutParams(Look.dp(this, 56), Look.dp(this, 56)));
        LinearLayout words = new LinearLayout(this);
        words.setOrientation(LinearLayout.VERTICAL);
        barName = Look.text(this, 14, Look.TEXT, Typeface.create("sans-serif-medium", Typeface.NORMAL));
        barName.setSingleLine();
        barName.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        barName.setPadding(gap, 0, 0, 0);
        seek = new SeekBar(this);
        seek.setProgressTintList(ColorStateList.valueOf(Look.ACCENT));
        seek.setThumbTintList(ColorStateList.valueOf(Look.ACCENT));
        seek.setContentDescription("Position");
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int ms, boolean user) {
                if (!user) return;
                barTime.setText(time(ms) + " / " + time(s.getMax()));
                if (!seeking) player.seek(ms); // keyboard or accessibility
            }
            @Override public void onStartTrackingTouch(SeekBar s) { seeking = true; }
            @Override public void onStopTrackingTouch(SeekBar s) { seeking = false; player.seek(s.getProgress()); }
        });
        barTime = Look.text(this, 13, Look.SCREEN_TEXT, Typeface.MONOSPACE);
        barTime.setPadding(gap, 0, 0, 0);
        words.addView(barName);
        words.addView(seek, new LinearLayout.LayoutParams(FILL, WRAP));
        words.addView(barTime);
        bar.addView(words, new LinearLayout.LayoutParams(0, WRAP, 1));
    }

    private void showPlayer() {
        Player.State s = player.state();
        rows.notifyDataSetChanged();
        bar.setVisibility(s == Player.State.IDLE ? View.GONE : View.VISIBLE);
        if (s == Player.State.IDLE) { bar.removeCallbacks(tick); return; }
        String name = player.file().name;
        barName.setText(name.substring(name.lastIndexOf('/') + 1));
        boolean playing = s == Player.State.PLAYING;
        barButton.setText(playing ? "\u275A\u275A" : s == Player.State.LOADING ? "\u2026" : "\u25B6\uFE0E");
        barButton.setContentDescription(playing ? "Pause" : s == Player.State.LOADING ? "Loading" : "Play");
        seek.setEnabled(playing || s == Player.State.PAUSED);
        showTime();
    }

    private void showTime() {
        bar.removeCallbacks(tick);
        Player.State s = player.state();
        if (s == Player.State.LOADING) barTime.setText("Loading");
        else if (s == Player.State.FAILED) barTime.setText("Can't play this file");
        else if (!seeking) {
            seek.setMax(player.duration());
            seek.setProgress(player.position());
            barTime.setText(time(player.position()) + " / " + time(player.duration()));
        }
        if (s == Player.State.PLAYING) bar.postDelayed(tick, 250);
    }

    private static String time(int ms) { return String.format(Locale.ROOT, "%d:%02d", ms / 60000, ms / 1000 % 60); }

    private static LinearLayout.LayoutParams margins(int top, int bottom) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(FILL, WRAP);
        p.topMargin = top;
        p.bottomMargin = bottom;
        return p;
    }

    /** One pad-like row per file or folder: number, name, then folder, size and date. */
    private final class Rows extends BaseAdapter {
        @Override public int getCount() { return items.size(); }
        @Override public Object getItem(int i) { return items.get(i); }
        @Override public long getItemId(int i) { return i; }

        @Override public View getView(int i, View old, ViewGroup parent) {
            LinearLayout row = old != null ? (LinearLayout) old : make();
            MpcClient.Export e = items.get(i);
            int slash = e.name.lastIndexOf('/');
            LinearLayout words = (LinearLayout) row.getChildAt(1);
            ((TextView) row.getChildAt(0)).setText(e.dir ? "\u25B8" : isCurrent(e) ? "\u25B6\uFE0E" : String.format(Locale.ROOT, "%02d", i + 1));
            ((TextView) words.getChildAt(0)).setText(e.name.substring(slash + 1));
            ((TextView) words.getChildAt(1)).setText((slash < 0 ? "" : e.name.substring(0, slash) + "  ·  ")
                    + (e.dir ? "Folder" : Formatter.formatShortFileSize(MainActivity.this, e.size)) + "  ·  " + date.format(new Date(e.modified)));
            TextView share = (TextView) row.getChildAt(2);
            share.setVisibility(e.dir ? View.GONE : View.VISIBLE);
            share.setContentDescription("Share " + e.name);
            share.setOnClickListener(v -> share(e));
            return row;
        }

        private boolean isCurrent(MpcClient.Export e) { return player.file() != null && player.file().path.equals(e.path); }

        private LinearLayout make() {
            MainActivity c = MainActivity.this;
            LinearLayout row = new LinearLayout(c), words = new LinearLayout(c);
            int p = Look.dp(c, 14);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(p, p, p, p);
            row.setBackground(Look.pressable(c, Look.PAD, 8));
            TextView number = Look.text(c, 15, Look.ACCENT, Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
            row.addView(number, new LinearLayout.LayoutParams(Look.dp(c, 36), WRAP));
            words.setOrientation(LinearLayout.VERTICAL);
            TextView file = Look.text(c, 16, Look.TEXT, Typeface.create("sans-serif-medium", Typeface.NORMAL));
            file.setMaxLines(2);
            file.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            words.addView(file);
            words.addView(Look.text(c, 13, Look.DIM, Typeface.DEFAULT));
            row.addView(words, new LinearLayout.LayoutParams(0, WRAP, 1));
            TextView share = Look.text(c, 12, Look.ACCENT, Typeface.create("sans-serif-medium", Typeface.BOLD));
            share.setText("SHARE");
            share.setGravity(Gravity.CENTER);
            share.setFocusable(false); // keeps the row itself tappable
            share.setBackground(Look.pressable(c, Look.PAD, 8));
            LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(Look.dp(c, 60), Look.dp(c, 48));
            sp.setMarginStart(p / 2);
            row.addView(share, sp);
            return row;
        }
    }

    @Override protected void onStart() {
        super.onStart();
        Mpc.get(this).setListener(() -> runOnUiThread(this::load));
        load();
    }

    @Override protected void onStop() {
        super.onStop();
        Mpc.get(this).setListener(null);
        player.stop(); // a preview, not background music
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        worker.shutdown();
    }

    private void load() {
        int mine = ++request;
        String folder = trail.isEmpty() ? null : trail.getLast().path;
        status(PadGrid.State.SEARCHING, "READING", shortcuts.isEmpty() ? "Looking for your MPC over USB" : where());
        worker.execute(() -> {
            try (MpcClient c = Mpc.get(this).connect()) {
                List<MpcClient.Export> top = c.top(), found = folder == null ? c.list() : c.children(folder);
                if (folder != null) found.sort((x, y) -> x.dir != y.dir ? (x.dir ? -1 : 1) : x.name.compareToIgnoreCase(y.name));
                runOnUiThread(() -> { if (mine == request) show(top, found); });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (mine != request) return;
                    show(new ArrayList<>(), new ArrayList<>());
                    status(PadGrid.State.OFF, "NOT CONNECTED", Mpc.explain(e));
                    if (!(e instanceof Mpc.NotFound)) askLocalNetwork();
                });
            }
        });
    }

    private void tap(MpcClient.Export e) {
        if (!e.dir) {
            if (!MpcClient.isAudio(e.name)) share(e);
            else if (player.file() != null && player.file().path.equals(e.path)) player.toggle();
            else player.play(e);
            return;
        }
        trail.addLast(e);
        moved();
    }

    private void up() {
        if (!trail.isEmpty()) trail.removeLast();
        moved();
    }

    /** After changing folder. Back goes up one folder, and leaves the app from the exports list. */
    private void moved() {
        boolean want = !trail.isEmpty();
        if (want != backActive) {
            if (want) getOnBackInvokedDispatcher().registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, back);
            else getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(back);
            backActive = want;
        }
        items.clear();
        rows.notifyDataSetChanged();
        list.setSelection(0);
        drawChips();
        load();
    }

    private String where() {
        if (trail.isEmpty()) return "Exports, newest first";
        StringBuilder b = new StringBuilder();
        for (MpcClient.Export e : trail) b.append(b.length() == 0 ? "" : " / ").append(e.name);
        return b.toString();
    }

    private void drawChips() {
        chips.removeAllViews();
        for (int i = 0; i < shortcuts.size(); i++) {
            MpcClient.Export s = shortcuts.get(i);
            boolean exports = s.name.startsWith("Exports");
            boolean on = trail.isEmpty() ? exports : trail.getFirst().path.equals(s.path);
            TextView chip = Look.text(this, 14, on ? Look.SCREEN : Look.TEXT, Typeface.create("sans-serif-medium", Typeface.BOLD));
            chip.setText(s.name);
            chip.setSelected(on);
            chip.setGravity(Gravity.CENTER);
            chip.setMinHeight(Look.dp(this, 48));
            chip.setPadding(Look.dp(this, 16), 0, Look.dp(this, 16), 0);
            chip.setBackground(Look.pressable(this, on ? Look.ACCENT : Look.PAD, 8));
            chip.setOnClickListener(v -> {
                trail.clear();
                if (!exports) trail.add(s);
                moved();
            });
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(WRAP, WRAP);
            p.setMarginEnd(Look.dp(this, 8));
            chips.addView(chip, p);
        }
    }

    private void status(PadGrid.State s, String head, String text) {
        pads.set(s);
        title.setText(head);
        detail.setText(text);
    }

    private void show(List<MpcClient.Export> top, List<MpcClient.Export> found) {
        shortcuts.clear();
        shortcuts.addAll(top);
        items.clear();
        items.addAll(found);
        rows.notifyDataSetChanged();
        drawChips();
        status(PadGrid.State.CONNECTED, "CONNECTED", where() + "\n" + (found.isEmpty() ? "Nothing here"
                : found.size() + (found.size() == 1 ? " item" : " items") + " - tap a file to play"));
    }

    /** Shares a file straight from the sampler; the other app reads it over USB. */
    private void share(MpcClient.Export e) {
        Uri uri = MpcProvider.uri(e);
        Intent send = new Intent(Intent.ACTION_SEND).setType(MpcProvider.mime(e.name)).putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        send.setClipData(ClipData.newRawUri(null, uri));
        startActivity(Intent.createChooser(send, null));
    }

    /** Asks once, only on Android versions that have this permission. */
    private void askLocalNetwork() {
        if (askedPermission || checkSelfPermission(LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED) return;
        try {
            getPackageManager().getPermissionInfo(LOCAL_NETWORK, 0);
        } catch (PackageManager.NameNotFoundException e) {
            return;
        }
        askedPermission = true;
        requestPermissions(new String[] {LOCAL_NETWORK}, 1);
    }

    @Override public void onRequestPermissionsResult(int code, String[] p, int[] r) { load(); }
}
