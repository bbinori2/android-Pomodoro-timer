package com.example.pomodoro;

/** 一筆專注紀錄，對應資料表 sessions 的一列。 */
public class SessionRecord {

    public static final String STATUS_COMPLETED = "COMPLETED";
    public static final String STATUS_INTERRUPTED = "INTERRUPTED";

    public final long id;
    public final String date;          // yyyy-MM-dd，依開始時間計算
    public final long startTime;       // currentTimeMillis
    public final int round;
    public final int plannedSeconds;
    public final int actualSeconds;
    public final String status;
    /** 分心次數；null = 這一輪沒開鏡頭偵測（用 Integer 而不是 int，才能存 null） */
    public final Integer distractionCount;

    public SessionRecord(long id, String date, long startTime, int round,
                         int plannedSeconds, int actualSeconds, String status,
                         Integer distractionCount) {
        this.id = id;
        this.date = date;
        this.startTime = startTime;
        this.round = round;
        this.plannedSeconds = plannedSeconds;
        this.actualSeconds = actualSeconds;
        this.status = status;
        this.distractionCount = distractionCount;
    }

    public boolean isCompleted() {
        return STATUS_COMPLETED.equals(status);
    }

    /** 這一輪有沒有開鏡頭偵測 */
    public boolean hasDistractionData() {
        return distractionCount != null;
    }
}