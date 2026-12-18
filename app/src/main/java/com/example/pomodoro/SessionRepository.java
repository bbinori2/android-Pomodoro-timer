package com.example.pomodoro;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.DatabaseUtils;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.HashMap;
import java.util.Map;

/** 所有 SQL 都集中在這裡，Activity 不直接碰資料庫。 */
public class SessionRepository {

    private final DbHelper helper;

    public SessionRepository(Context context) {
        helper = new DbHelper(context);
    }

    /** 把真實時間轉成 yyyy-MM-dd（使用手機的時區）。 */
    public static String toDate(long wallMs) {
        // SimpleDateFormat 不是 thread-safe，所以每次 new 一個，不共用
        return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date(wallMs));
    }

    /**
     * @param distractionCount 分心次數；null = 這一輪沒開鏡頭偵測
     */
    public long insert(long startTime, int round, int plannedSeconds,
                       int actualSeconds, String status, Integer distractionCount) {
        ContentValues v = new ContentValues();
        v.put(DbHelper.COL_DATE, toDate(startTime));
        v.put(DbHelper.COL_START_TIME, startTime);
        v.put(DbHelper.COL_ROUND, round);
        v.put(DbHelper.COL_PLANNED, plannedSeconds);
        v.put(DbHelper.COL_ACTUAL, actualSeconds);
        v.put(DbHelper.COL_STATUS, status);
        if (distractionCount == null) {
            v.putNull(DbHelper.COL_DISTRACTIONS);
        } else {
            v.put(DbHelper.COL_DISTRACTIONS, distractionCount);
        }
        return helper.getWritableDatabase().insert(DbHelper.TABLE, null, v); // 失敗回傳 -1
    }

    /** 某一天的紀錄筆數（含中斷），用來算下一輪是第幾輪。 */
    public int countByDate(String date) {
        return (int) DatabaseUtils.queryNumEntries(helper.getReadableDatabase(),
                DbHelper.TABLE, DbHelper.COL_DATE + " = ?", new String[]{date});
    }

    /** 全部紀錄，最新的在前面；同一天的紀錄保證排在一起。 */
    public List<SessionRecord> getAll() {
        List<SessionRecord> list = new ArrayList<>();
        try (Cursor c = helper.getReadableDatabase().query(DbHelper.TABLE, null,
                null, null, null, null,
                DbHelper.COL_DATE + " DESC, " + DbHelper.COL_START_TIME + " DESC")) {
            int iId = c.getColumnIndexOrThrow(DbHelper.COL_ID);
            int iDate = c.getColumnIndexOrThrow(DbHelper.COL_DATE);
            int iStart = c.getColumnIndexOrThrow(DbHelper.COL_START_TIME);
            int iRound = c.getColumnIndexOrThrow(DbHelper.COL_ROUND);
            int iPlanned = c.getColumnIndexOrThrow(DbHelper.COL_PLANNED);
            int iActual = c.getColumnIndexOrThrow(DbHelper.COL_ACTUAL);
            int iStatus = c.getColumnIndexOrThrow(DbHelper.COL_STATUS);
            int iDistractions = c.getColumnIndexOrThrow(DbHelper.COL_DISTRACTIONS);
            while (c.moveToNext()) {
                // getInt 遇到 NULL 會回傳 0，所以要先用 isNull 判斷，才分得出「沒開偵測」和「0 次」
                Integer distractions = c.isNull(iDistractions) ? null : c.getInt(iDistractions);
                list.add(new SessionRecord(c.getLong(iId), c.getString(iDate),
                        c.getLong(iStart), c.getInt(iRound), c.getInt(iPlanned),
                        c.getInt(iActual), c.getString(iStatus), distractions));
            }
        }
        return list;
    }

    /** 長按切換狀態用。回傳是否真的更新到一筆。 */
    public boolean updateStatus(long id, String status) {
        if (!SessionRecord.STATUS_COMPLETED.equals(status)
                && !SessionRecord.STATUS_INTERRUPTED.equals(status)) {
            throw new IllegalArgumentException("未知的狀態：" + status);
        }
        ContentValues v = new ContentValues();
        v.put(DbHelper.COL_STATUS, status);
        int rows = helper.getWritableDatabase().update(DbHelper.TABLE, v,
                DbHelper.COL_ID + " = ?", new String[]{String.valueOf(id)});
        return rows == 1;
    }

    /** 某一天的完成統計：輪數與總秒數（只算 COMPLETED） */
    public static final class DayStats {
        public final int completedRounds;
        public final int completedSeconds;

        DayStats(int completedRounds, int completedSeconds) {
            this.completedRounds = completedRounds;
            this.completedSeconds = completedSeconds;
        }
    }

    public DayStats getCompletedStatsByDate(String date) {
        String sql = "SELECT COUNT(*), COALESCE(SUM(" + DbHelper.COL_ACTUAL + "), 0)"
                + " FROM " + DbHelper.TABLE
                + " WHERE " + DbHelper.COL_DATE + " = ? AND " + DbHelper.COL_STATUS + " = ?";
        try (Cursor c = helper.getReadableDatabase().rawQuery(sql,
                new String[]{date, SessionRecord.STATUS_COMPLETED})) {
            c.moveToFirst();   // 聚合查詢一定會回傳一列
            return new DayStats(c.getInt(0), c.getInt(1));
        }
    }

    /** 一段日期內，每天完成的總秒數（只算 COMPLETED）。沒有紀錄的日期不會出現在 Map 裡。 */
    public Map<String, Integer> getCompletedSecondsPerDay(String fromDate, String toDate) {
        Map<String, Integer> result = new HashMap<>();
        String sql = "SELECT " + DbHelper.COL_DATE + ", SUM(" + DbHelper.COL_ACTUAL + ")"
                + " FROM " + DbHelper.TABLE
                + " WHERE " + DbHelper.COL_STATUS + " = ?"
                + " AND " + DbHelper.COL_DATE + " BETWEEN ? AND ?"
                + " GROUP BY " + DbHelper.COL_DATE;
        try (Cursor c = helper.getReadableDatabase().rawQuery(sql,
                new String[]{SessionRecord.STATUS_COMPLETED, fromDate, toDate})) {
            while (c.moveToNext()) {
                result.put(c.getString(0), c.getInt(1));
            }
        }
        return result;
    }

    public void close() {
        helper.close();
    }
}