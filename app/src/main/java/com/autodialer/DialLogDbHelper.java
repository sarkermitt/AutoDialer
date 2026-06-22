package com.autodialer;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class DialLogDbHelper extends SQLiteOpenHelper {

    private static final String DB_NAME = "dial_log.db";
    private static final int DB_VERSION = 1;

    private static final String TABLE = "dial_log";
    private static final String COL_ID = "_id";
    private static final String COL_RECHARGE_ID = "recharge_id";
    private static final String COL_USER = "user_name";
    private static final String COL_PHONE = "phone_number";
    private static final String COL_AMOUNT = "amount";
    private static final String COL_USSD = "ussd";
    private static final String COL_RESPONSE = "response";
    private static final String COL_STATUS = "status";
    private static final String COL_DIALED_AT = "dialed_at";

    public DialLogDbHelper(Context context) {
        super(context, DB_NAME, null, DB_VERSION);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE " + TABLE + " ("
                + COL_ID + " INTEGER PRIMARY KEY AUTOINCREMENT, "
                + COL_RECHARGE_ID + " INTEGER UNIQUE, "
                + COL_USER + " TEXT, "
                + COL_PHONE + " TEXT, "
                + COL_AMOUNT + " TEXT, "
                + COL_USSD + " TEXT, "
                + COL_RESPONSE + " TEXT, "
                + COL_STATUS + " TEXT, "
                + COL_DIALED_AT + " TEXT DEFAULT (datetime('now','localtime'))"
                + ")");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        db.execSQL("DROP TABLE IF EXISTS " + TABLE);
        onCreate(db);
    }

    public long insertLog(int rechargeId, String user, String phone, String amount, String ussd) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues cv = new ContentValues();
        cv.put(COL_RECHARGE_ID, rechargeId);
        cv.put(COL_USER, user);
        cv.put(COL_PHONE, phone);
        cv.put(COL_AMOUNT, amount);
        cv.put(COL_USSD, ussd);
        cv.put(COL_STATUS, "dialing");
        return db.insertWithOnConflict(TABLE, null, cv, SQLiteDatabase.CONFLICT_IGNORE);
    }

    public void updateResponse(int rechargeId, String response, String status) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues cv = new ContentValues();
        cv.put(COL_RESPONSE, response);
        cv.put(COL_STATUS, status);
        db.update(TABLE, cv, COL_RECHARGE_ID + "=?", new String[]{String.valueOf(rechargeId)});
    }

    public boolean isAlreadyDialed(int rechargeId) {
        SQLiteDatabase db = getReadableDatabase();
        Cursor c = db.query(TABLE, new String[]{COL_ID}, COL_RECHARGE_ID + "=?",
                new String[]{String.valueOf(rechargeId)}, null, null, null);
        boolean exists = c.getCount() > 0;
        c.close();
        return exists;
    }

    public Set<Integer> getDialedIds() {
        Set<Integer> ids = new HashSet<>();
        SQLiteDatabase db = getReadableDatabase();
        Cursor c = db.query(TABLE, new String[]{COL_RECHARGE_ID}, null, null, null, null, null);
        while (c.moveToNext()) {
            ids.add(c.getInt(0));
        }
        c.close();
        return ids;
    }

    public List<DialLogEntry> getRecentLogs(int limit) {
        List<DialLogEntry> logs = new ArrayList<>();
        SQLiteDatabase db = getReadableDatabase();
        Cursor c = db.query(TABLE, null, null, null, null, null, COL_DIALED_AT + " DESC", String.valueOf(limit));
        while (c.moveToNext()) {
            DialLogEntry entry = new DialLogEntry();
            entry.rechargeId = c.getInt(c.getColumnIndexOrThrow(COL_RECHARGE_ID));
            entry.user = c.getString(c.getColumnIndexOrThrow(COL_USER));
            entry.phone = c.getString(c.getColumnIndexOrThrow(COL_PHONE));
            entry.amount = c.getString(c.getColumnIndexOrThrow(COL_AMOUNT));
            entry.ussd = c.getString(c.getColumnIndexOrThrow(COL_USSD));
            entry.response = c.getString(c.getColumnIndexOrThrow(COL_RESPONSE));
            entry.status = c.getString(c.getColumnIndexOrThrow(COL_STATUS));
            entry.dialedAt = c.getString(c.getColumnIndexOrThrow(COL_DIALED_AT));
            logs.add(entry);
        }
        c.close();
        return logs;
    }

    public static class DialLogEntry {
        public int rechargeId;
        public String user;
        public String phone;
        public String amount;
        public String ussd;
        public String response;
        public String status;
        public String dialedAt;
    }
}
