package cn.smsrelay.app;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** The job scheduler only receives IDs. The SMS payload stays encrypted in this private database. */
final class DeliveryQueue extends SQLiteOpenHelper {
    private static DeliveryQueue instance;

    static synchronized DeliveryQueue get(Context context) {
        if (instance == null) instance = new DeliveryQueue(context.getApplicationContext());
        return instance;
    }

    private DeliveryQueue(Context context) {
        super(context, "deliveries.db", null, 2);
    }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE deliveries (id TEXT PRIMARY KEY, revision TEXT NOT NULL, " +
                "payload BLOB, finished_at INTEGER, received_at INTEGER NOT NULL DEFAULT 0)");
    }

    @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion < 2)
            db.execSQL("ALTER TABLE deliveries ADD COLUMN received_at INTEGER NOT NULL DEFAULT 0");
    }

    boolean add(String id, String revision, byte[] payload, long receivedAt) {
        SQLiteDatabase db = getWritableDatabase();
        String cutoff = Long.toString(System.currentTimeMillis() - TimeUnit.DAYS.toMillis(1));
        db.delete("deliveries", "finished_at < ?", new String[]{cutoff});
        ContentValues row = new ContentValues();
        row.put("id", id);
        row.put("revision", revision);
        row.put("payload", payload);
        row.put("received_at", receivedAt);
        return db.insertWithOnConflict("deliveries", null, row, SQLiteDatabase.CONFLICT_IGNORE) != -1;
    }

    static final class Entry {
        final byte[] payload;
        final long receivedAt;

        Entry(byte[] payload, long receivedAt) {
            this.payload = payload;
            this.receivedAt = receivedAt;
        }
    }

    Entry read(String id, String revision) {
        try (Cursor rows = getReadableDatabase().query("deliveries", new String[]{"payload", "received_at"},
                "id = ? AND revision = ? AND payload IS NOT NULL", new String[]{id, revision},
                null, null, null)) {
            return rows.moveToFirst() ? new Entry(rows.getBlob(0), rows.getLong(1)) : null;
        }
    }

    List<String> pending(String revision) {
        List<String> ids = new ArrayList<>();
        try (Cursor rows = getReadableDatabase().query("deliveries", new String[]{"id"},
                "revision = ? AND payload IS NOT NULL", new String[]{revision}, null, null, null)) {
            while (rows.moveToNext()) ids.add(rows.getString(0));
        }
        return ids;
    }

    void finish(String id) {
        // Keep just a receipt for repeat broadcasts from the telephony framework.
        ContentValues row = new ContentValues();
        row.putNull("payload");
        row.put("finished_at", System.currentTimeMillis());
        getWritableDatabase().update("deliveries", row, "id = ?", new String[]{id});
    }

    void removeOlderConfigurations(String revision) {
        getWritableDatabase().delete("deliveries", "revision != ?", new String[]{revision});
    }
}
