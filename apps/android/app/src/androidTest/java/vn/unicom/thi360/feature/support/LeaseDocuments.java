package vn.unicom.thi360.feature.support;

import android.database.MatrixCursor;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract.Document;
import android.provider.DocumentsContract.Root;
import android.provider.DocumentsProvider;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;

/** DocumentsUI starts the test APK in its own process, without the target APK's Kotlin runtime. */
public final class LeaseDocuments extends DocumentsProvider {
    private static final String ROOT = "lease", TITLE = "Support lease documents";
    private static final String SAMPLE = "sample.png", OTHER = "unselected.png";
    private static final String[] ROOT_COLUMNS = {Root.COLUMN_ROOT_ID, Root.COLUMN_DOCUMENT_ID,
            Root.COLUMN_TITLE, Root.COLUMN_FLAGS, Root.COLUMN_MIME_TYPES, Root.COLUMN_ICON};
    private static final String[] DOC_COLUMNS = {Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_MIME_TYPE, Document.COLUMN_FLAGS};

    @Override public boolean onCreate() { return true; }

    @Override public MatrixCursor queryRoots(String[] projection) {
        MatrixCursor rows = new MatrixCursor(projection == null ? ROOT_COLUMNS : projection);
        rows.newRow().add(Root.COLUMN_ROOT_ID, ROOT).add(Root.COLUMN_DOCUMENT_ID, ROOT)
                .add(Root.COLUMN_TITLE, TITLE).add(Root.COLUMN_FLAGS, Root.FLAG_LOCAL_ONLY)
                .add(Root.COLUMN_MIME_TYPES, "image/png").add(Root.COLUMN_ICON, android.R.drawable.ic_menu_gallery);
        return rows;
    }

    private MatrixCursor documents(String[] projection, String... ids) {
        MatrixCursor rows = new MatrixCursor(projection == null ? DOC_COLUMNS : projection);
        for (String id : ids) {
            boolean root = ROOT.equals(id);
            rows.newRow().add(Document.COLUMN_DOCUMENT_ID, id).add(Document.COLUMN_DISPLAY_NAME, root ? TITLE : id)
                    .add(Document.COLUMN_MIME_TYPE, root ? Document.MIME_TYPE_DIR : "image/png")
                    .add(Document.COLUMN_FLAGS, 0);
        }
        return rows;
    }

    @Override public MatrixCursor queryDocument(String id, String[] projection) throws FileNotFoundException {
        if (!ROOT.equals(id) && !SAMPLE.equals(id) && !OTHER.equals(id)) throw new FileNotFoundException();
        return documents(projection, id);
    }

    @Override public MatrixCursor queryChildDocuments(String parent, String[] projection, String order) {
        return ROOT.equals(parent) ? documents(projection, SAMPLE, OTHER) : documents(projection);
    }

    @Override public ParcelFileDescriptor openDocument(String id, String mode, CancellationSignal signal)
            throws FileNotFoundException {
        if (!"r".equals(mode) || (!SAMPLE.equals(id) && !OTHER.equals(id))) throw new FileNotFoundException();
        File entry = new File(getContext().getCacheDir(), id);
        try (FileOutputStream out = new FileOutputStream(entry)) {
            if (SAMPLE.equals(id)) {
                try (InputStream bytes = getContext().getAssets().open(SAMPLE)) {
                    byte[] buffer = new byte[8192];
                    for (int n; (n = bytes.read(buffer)) != -1;) out.write(buffer, 0, n);
                }
            } else {
                Bitmap image = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888);
                try {
                    image.eraseColor(Color.GREEN);
                    if (!image.compress(Bitmap.CompressFormat.PNG, 100, out)) throw new IOException();
                } finally { image.recycle(); }
            }
        } catch (IOException e) {
            FileNotFoundException err = new FileNotFoundException(id);
            err.initCause(e);
            throw err;
        }
        return ParcelFileDescriptor.open(entry, ParcelFileDescriptor.MODE_READ_ONLY);
    }
}
