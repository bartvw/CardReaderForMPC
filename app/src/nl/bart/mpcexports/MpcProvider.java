package nl.bart.mpcexports;

import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.ParcelFileDescriptor;
import android.os.ProxyFileDescriptorCallback;
import android.os.storage.StorageManager;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import android.provider.DocumentsContract.Root;
import android.provider.DocumentsProvider;
import android.system.ErrnoException;
import android.system.OsConstants;
import android.util.Log;
import android.webkit.MimeTypeMap;

import java.io.FileNotFoundException;
import java.util.Locale;

/** The MPC's SD card in Android's file picker, read-only. Files are read from the MPC while the other app reads them. */
public final class MpcProvider extends DocumentsProvider {
    static final String AUTHORITY = "nl.bart.mpcexports.docs";
    private static final String TAG = "MpcProvider", ROOT = "root";
    private static final String[] ROOT_COLUMNS = {Root.COLUMN_ROOT_ID, Root.COLUMN_TITLE, Root.COLUMN_SUMMARY,
            Root.COLUMN_DOCUMENT_ID, Root.COLUMN_FLAGS, Root.COLUMN_ICON};
    private static final String[] DOC_COLUMNS = {Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED, Document.COLUMN_FLAGS};

    static Uri uri(MpcClient.Export e) { return DocumentsContract.buildDocumentUri(AUTHORITY, e.path); }

    static String mime(String name) {
        String m = MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT));
        return m != null ? m : "application/octet-stream";
    }

    @Override public boolean onCreate() { return true; }

    @Override public Cursor queryRoots(String[] projection) {
        MatrixCursor c = new MatrixCursor(projection != null ? projection : ROOT_COLUMNS);
        c.newRow().add(Root.COLUMN_ROOT_ID, ROOT).add(Root.COLUMN_TITLE, "Card Reader for MPC").add(Root.COLUMN_SUMMARY, "SD card over USB")
                .add(Root.COLUMN_DOCUMENT_ID, ROOT).add(Root.COLUMN_ICON, R.drawable.icon)
                .add(Root.COLUMN_FLAGS, Root.FLAG_LOCAL_ONLY);
        return c;
    }

    @Override public Cursor queryDocument(String id, String[] projection) throws FileNotFoundException {
        MatrixCursor c = new MatrixCursor(projection != null ? projection : DOC_COLUMNS);
        if (id.equals(ROOT)) {
            c.newRow().add(Document.COLUMN_DOCUMENT_ID, ROOT).add(Document.COLUMN_DISPLAY_NAME, "Card Reader for MPC")
                    .add(Document.COLUMN_MIME_TYPE, Document.MIME_TYPE_DIR).add(Document.COLUMN_FLAGS, 0);
            return c;
        }
        check(id);
        try (MpcClient mpc = Mpc.get(getContext()).connect()) {
            add(c, mpc.stat(id));
            return c;
        } catch (Exception e) {
            throw notFound(e);
        }
    }

    @Override public Cursor queryChildDocuments(String id, String[] projection, String sort) throws FileNotFoundException {
        if (!id.equals(ROOT)) check(id);
        MatrixCursor c = new MatrixCursor(projection != null ? projection : DOC_COLUMNS);
        try (MpcClient mpc = Mpc.get(getContext()).connect()) {
            for (MpcClient.Export e : id.equals(ROOT) ? mpc.top() : mpc.children(id)) add(c, e);
        } catch (Exception e) {
            Log.w(TAG, "list", e);
            Bundle b = new Bundle();
            b.putString(DocumentsContract.EXTRA_ERROR, Mpc.explain(e));
            c.setExtras(b);
        }
        return c;
    }

    private static void add(MatrixCursor c, MpcClient.Export e) {
        c.newRow().add(Document.COLUMN_DOCUMENT_ID, e.path).add(Document.COLUMN_DISPLAY_NAME, e.name)
                .add(Document.COLUMN_MIME_TYPE, e.dir ? Document.MIME_TYPE_DIR : mime(e.name))
                .add(Document.COLUMN_SIZE, e.dir ? null : e.size).add(Document.COLUMN_LAST_MODIFIED, e.modified)
                .add(Document.COLUMN_FLAGS, e.dir ? Document.FLAG_DIR_PREFERS_LAST_MODIFIED : 0);
    }

    /** Gives a normal, seekable file descriptor whose reads go to the MPC. */
    @Override public ParcelFileDescriptor openDocument(String id, String mode, CancellationSignal signal) throws FileNotFoundException {
        check(id);
        if (!mode.equals("r")) throw new FileNotFoundException("read-only");
        MpcClient mpc = null;
        HandlerThread thread = new HandlerThread("mpc-read");
        try {
            mpc = Mpc.get(getContext()).connect();
            MpcClient client = mpc;
            MpcClient.Reader reader = mpc.open(id);
            thread.start();
            return getContext().getSystemService(StorageManager.class).openProxyFileDescriptor(
                    ParcelFileDescriptor.MODE_READ_ONLY, new ProxyFileDescriptorCallback() {
                @Override public long onGetSize() { return reader.size; }
                @Override public int onRead(long offset, int size, byte[] data) throws ErrnoException {
                    try {
                        return reader.read(offset, data, size);
                    } catch (Exception e) {
                        Log.w(TAG, "read", e);
                        throw new ErrnoException("read", OsConstants.EIO);
                    }
                }
                @Override public void onRelease() {
                    client.close();
                    thread.quitSafely();
                }
            }, new Handler(thread.getLooper()));
        } catch (Exception e) {
            if (mpc != null) mpc.close();
            thread.quit();
            throw notFound(e);
        }
    }

    private static void check(String id) throws FileNotFoundException {
        if (!MpcClient.isCardPath(id)) throw new FileNotFoundException("not on the card");
    }

    private static FileNotFoundException notFound(Exception e) {
        Log.w(TAG, "open", e);
        return new FileNotFoundException(Mpc.explain(e));
    }
}
