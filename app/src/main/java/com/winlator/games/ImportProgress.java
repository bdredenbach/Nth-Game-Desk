package com.winlator.games;

import android.content.ContentResolver;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;
import java.io.*;
import java.util.*;

final class ImportProgress {
    interface Update { void show(String name, int part, int count, long copied, long total); }
    private final Map<String,Uri> documents = new LinkedHashMap<>();
    private final Map<String,Long> sizes = new HashMap<>();
    private final ContentResolver resolver;
    private final Update update;
    private long total, copied, last;
    private int part;

    ImportProgress(ContentResolver resolver, Set<Uri> uris, File storage, Update update) throws IOException {
        this.resolver = resolver;
        this.update = update;
        long known = 0;
        boolean complete = true;
        for (Uri uri : uris) {
            try (Cursor c = resolver.query(uri, new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE}, null,null,null)) {
                if (c==null || !c.moveToFirst()) throw new IOException("Cannot read the selected file.");
                int column = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (column<0 || c.isNull(column)) throw new IOException("The selected file has no name.");
                String name = c.getString(column);
                if (documents.put(name, uri)!=null) throw new IOException("Two selected files have the same name.");
                int sizeColumn = c.getColumnIndex(OpenableColumns.SIZE);
                long size = sizeColumn<0 || c.isNull(sizeColumn) ? -1 : c.getLong(sizeColumn);
                sizes.put(name, size);
                if (size < 0) complete=false;
                else if (size > Long.MAX_VALUE-known) throw new IOException("The files are too large.");
                else known+=size;
            }
        }
        if (known > storage.getUsableSpace()) throw new IOException("There is not enough space for the installer files.");
        total = complete ? known : -1;
    }

    Set<String> names() { return documents.keySet(); }

    InputStream open(String name) throws IOException {
        InputStream source = resolver.openInputStream(documents.get(name));
        if (source==null) throw new IOException("Cannot open "+name+".");
        part++;
        update.show(name, part, documents.size(), copied, total);
        return new FilterInputStream(source) {
            long size;
            @Override public int read(byte[] b, int off, int len) throws IOException {
                int n=super.read(b,off,len);
                if (n<0 && sizes.get(name)>=0 && size!=sizes.get(name)) throw new IOException(name+" was not copied completely.");
                if (n>0) { size+=n; copied+=n; }
                long now=android.os.SystemClock.elapsedRealtime();
                if (n<0 || now-last>=200) {
                    last=now;
                    update.show(name,part,documents.size(),copied,total);
                }
                return n;
            }
        };
    }
}
