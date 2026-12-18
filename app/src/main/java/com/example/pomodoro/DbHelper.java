package com.example.pomodoro;

import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

public class DbHelper extends SQLiteOpenHelper {

    private static final String DB_NAME = "pomodoro.db";
    /**
     * 版本紀錄：
     * 1 = 初版
     * 2 = 新增 distraction_count（鏡頭專注偵測的分心次數）
     */
    private static final int DB_VERSION = 2;

    public static final String TABLE = "sessions";
    public static final String COL_ID = "id";
    public static final String COL_DATE = "date";
    public static final String COL_START_TIME = "start_time";
    public static final String COL_ROUND = "round";
    public static final String COL_PLANNED = "planned_seconds";
    public static final String COL_ACTUAL = "actual_seconds";
    public static final String COL_STATUS = "status";
    public static final String COL_DISTRACTIONS = "distraction_count";

    /**
     * 分心次數欄位的定義，onCreate 和 onUpgrade 共用，確保新安裝和升級後的表長得一樣。
     * 允許 NULL：NULL = 這一輪沒開偵測；0 = 有開偵測但沒有分心。
     * （SQLite 的 CHECK 遇到 NULL 會直接通過，所以 NULL 不會被擋下）
     */
    private static final String DISTRACTIONS_DEF =
            COL_DISTRACTIONS + " INTEGER CHECK(" + COL_DISTRACTIONS + " >= 0)";

    public DbHelper(Context context) {
        // 用 ApplicationContext，避免 Repository 持有 Activity 造成記憶體洩漏
        super(context.getApplicationContext(), DB_NAME, null, DB_VERSION);
    }

    /** 新安裝（手機上還沒有資料庫）時執行：直接建立最新版的表 */
    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE " + TABLE + " ("
                + COL_ID + " INTEGER PRIMARY KEY AUTOINCREMENT, "
                + COL_DATE + " TEXT NOT NULL, "
                + COL_START_TIME + " INTEGER NOT NULL, "
                + COL_ROUND + " INTEGER NOT NULL, "
                + COL_PLANNED + " INTEGER NOT NULL, "
                + COL_ACTUAL + " INTEGER NOT NULL, "
                + COL_STATUS + " TEXT NOT NULL CHECK(" + COL_STATUS
                + " IN ('COMPLETED', 'INTERRUPTED')), "
                + DISTRACTIONS_DEF + ")");
        db.execSQL("CREATE INDEX idx_sessions_date ON " + TABLE + "(" + COL_DATE + ")");
    }

    /**
     * 已經有舊版資料庫時執行：一版一版往上升，保留使用者的紀錄。
     * 用 if 而不是 switch：從版本 1 直接升到版本 3 時，每一段都會依序執行。
     */
    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion < 2) {
            // 舊紀錄的這個欄位會是 NULL，剛好代表「當時沒開偵測」
            db.execSQL("ALTER TABLE " + TABLE + " ADD COLUMN " + DISTRACTIONS_DEF);
        }
    }
}