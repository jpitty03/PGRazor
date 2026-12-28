package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.Toast;
import java.io.*;
import java.util.function.Consumer;

/** Keep picker grants separate from the app's own pending Downloads entries. */
final class DocumentExport {
    private DocumentExport() {}
    private static final String FOLDER = Environment.DIRECTORY_DOWNLOADS + "/PGRazor/";

    // Some Android builds fail to grant access via the Downloads shortcut. Prefer the
    // same folder through internal storage. The user can still choose any provider.
    static void startInDownloads(Intent intent) { startIn(intent, Environment.DIRECTORY_DOWNLOADS); }

    static void startIn(Intent intent, String directory) {
        if (Build.VERSION.SDK_INT >= 26) intent.putExtra(DocumentsContract.EXTRA_INITIAL_URI,
            DocumentsContract.buildDocumentUri("com.android.externalstorage.documents",
                "primary:" + directory));
    }

    static void choose(Activity activity, int request, String name, String mime, Runnable downloads) {
        Runnable picker = () -> {
            Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType(mime).putExtra(Intent.EXTRA_TITLE, name);
            startInDownloads(intent);
            try { activity.startActivityForResult(intent, request); }
            catch (ActivityNotFoundException | SecurityException e) { Toast.makeText(activity,"Cannot open the file picker.",Toast.LENGTH_LONG).show(); }
        };
        choose(activity, name, downloads, picker);
    }

    /** For an export of several files: one folder for all of them. Cancelling does nothing. */
    static void chooseFolder(Activity activity, String name, Runnable downloads, Consumer<Uri> folder) {
        choose(activity, name, downloads, () -> GpxDocuments.openFolder(activity, new GpxDocuments.Callback() {
            public void onPicked(Uri uri) { folder.accept(uri); }
            public void onCancelled() { }
        }));
    }

    private static void choose(Activity activity, String name, Runnable downloads, Runnable picker) {
        if (Build.VERSION.SDK_INT < 29) { picker.run(); return; }
        Context ui = Theme.wrap(activity);
        LinearLayout actions = new LinearLayout(ui);
        actions.setOrientation(LinearLayout.VERTICAL);
        Button direct = destination(actions, "Save to Downloads/PGRazor");
        Button browse = destination(actions, "Choose another location…");
        AlertDialog dialog = new AlertDialog.Builder(ui).setTitle("Save " + name)
            .setView(actions).setNegativeButton("Cancel", null).create();
        direct.setOnClickListener(v -> { dialog.dismiss(); downloads.run(); });
        browse.setOnClickListener(v -> { dialog.dismiss(); picker.run(); });
        dialog.setOnShowListener(d -> {
            Theme.apply(dialog, actions);
            Theme.selected(direct, true);
        });
        dialog.show();
    }

    private static Button destination(LinearLayout actions, String label) {
        Button button = new Button(actions.getContext());
        button.setText(label);
        button.setMinHeight(Theme.dp(actions.getContext(), 52));
        button.setSingleLine(false);
        actions.addView(button);
        return button;
    }

    static VerifiedExport.Destination picked(Context context, Uri uri) throws IOException {
        if (uri == null || !"content".equals(uri.getScheme())) throw new IOException("Select a document to save.");
        return document(context.getContentResolver(), uri, false);
    }

    /** A file in a picked folder. Reuses the file of that name, since a provider would otherwise number the new one. */
    static VerifiedExport.Destination inFolder(Context context, Uri folder, String name, String mime) throws IOException {
        ContentResolver resolver = context.getContentResolver();
        try {
            String root = DocumentsContract.getTreeDocumentId(folder);
            Uri uri = null;
            try (Cursor files = resolver.query(DocumentsContract.buildChildDocumentsUriUsingTree(folder, root),
                    new String[] {DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME},
                    null, null, null)) {
                if (files == null) throw new IOException("Could not read the selected folder.");
                while (uri == null && files.moveToNext())
                    if (name.equals(files.getString(1))) uri = DocumentsContract.buildDocumentUriUsingTree(folder, files.getString(0));
            }
            if (uri == null) uri = DocumentsContract.createDocument(resolver,
                DocumentsContract.buildDocumentUriUsingTree(folder, root), mime, name);
            if (uri == null) throw new IOException("Could not create " + name + " in the selected folder.");
            return document(resolver, uri, false);
        } catch (RuntimeException error) { throw new IOException("The selected folder is unavailable.", error); }
    }

    /** As {@link #downloads}, but replaces our earlier file of that name instead of adding a numbered one. */
    static VerifiedExport.Destination replaceDownload(Context context, String name, String mime) throws IOException {
        if (Build.VERSION.SDK_INT < 29) throw new IOException("Use the file picker on this Android version.");
        try {
            context.getContentResolver().delete(MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                MediaStore.MediaColumns.DISPLAY_NAME + "=? AND " + MediaStore.MediaColumns.RELATIVE_PATH + "=?",
                new String[] {name, FOLDER});
        } catch (RuntimeException error) { throw new IOException("Downloads is unavailable. Choose another location.", error); }
        return downloads(context, name, mime);
    }

    static VerifiedExport.Destination downloads(Context context, String name, String mime) throws IOException {
        if (Build.VERSION.SDK_INT < 29) throw new IOException("Use the file picker on this Android version.");
        ContentResolver resolver = context.getContentResolver();
        ContentValues values = new ContentValues();
        values.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
        values.put(MediaStore.MediaColumns.MIME_TYPE, mime);
        values.put(MediaStore.MediaColumns.RELATIVE_PATH, FOLDER);
        values.put(MediaStore.MediaColumns.IS_PENDING, 1);
        try {
            Uri uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
            if (uri == null) throw new IOException("Could not create a file in Downloads.");
            return document(resolver, uri, true);
        } catch (RuntimeException error) { throw new IOException("Downloads is unavailable. Choose another location.", error); }
    }

    private static VerifiedExport.Destination document(ContentResolver resolver, Uri uri, boolean pending) {
        return new VerifiedExport.Destination() {
            public OutputStream openWrite() throws IOException { return resolver.openOutputStream(uri, "wt"); }
            public InputStream openRead() throws IOException { return resolver.openInputStream(uri); }
            public void publish() throws IOException {
                if (!pending) return;
                ContentValues values = new ContentValues();
                values.put(MediaStore.MediaColumns.IS_PENDING, 0);
                if (resolver.update(uri, values, null, null) != 1) throw new IOException("Could not publish the download.");
            }
            public boolean discard() throws IOException {
                return pending ? resolver.delete(uri, null, null) == 1 : DocumentsContract.deleteDocument(resolver, uri);
            }
        };
    }

    static String failure(IOException error, boolean picked) {
        String hint = picked && Build.VERSION.SDK_INT >= 29 ? " Try Save to Downloads/PGRazor." : "";
        return "Save failed. " + error.getMessage() + hint;
    }
}
