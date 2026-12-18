package com.example.pomodoro;

/**
 * 番茄鐘的計時邏輯。不依賴 Android，所有時間都由外部傳入
 * （TimerActivity 會傳 SystemClock.elapsedRealtime()）。
 *
 * 使用規則：處理點擊或長按前，必須先呼叫 update(now) 並處理回傳的事件，
 * 再呼叫 togglePause / interrupt，否則「剛好時間到」的那一輪會被漏記或記成中斷。
 */
public class PomodoroTimer {

    public enum Phase { FOCUS, REST }
    public enum Event { NONE, FOCUS_COMPLETED, REST_COMPLETED }

    /** 狀態快照：給 onSaveInstanceState 保存，App 被系統關掉後用 restore() 還原。 */
    public static final class State {
        public final Phase phase;
        public final int round;
        public final boolean paused;
        public final long endTime;
        public final long remainingWhenPaused;

        public State(Phase phase, int round, boolean paused,
                     long endTime, long remainingWhenPaused) {
            this.phase = phase;
            this.round = round;
            this.paused = paused;
            this.endTime = endTime;
            this.remainingWhenPaused = remainingWhenPaused;
        }
    }

    // 設定：建立後就不會改變
    private final long focusMs;
    private final long restMs;

    // 狀態：會隨著時間和操作改變
    private Phase phase;
    private int round;
    private boolean paused;
    private long endTime;              // 進行中才有意義
    private long remainingWhenPaused;  // 暫停中才有意義

    /** 建立後立刻開始專注。startRound = 今天的第幾輪（今天的紀錄筆數 + 1）。 */
    public PomodoroTimer(long focusMs, long restMs, int startRound, long now) {
        checkDurations(focusMs, restMs);
        checkRound(startRound);
        this.focusMs = focusMs;
        this.restMs = restMs;
        phase = Phase.FOCUS;
        round = startRound;
        paused = false;
        endTime = now + focusMs;
    }

    /** 只給 restore() 使用。 */
    private PomodoroTimer(long focusMs, long restMs, State s) {
        checkDurations(focusMs, restMs);
        if (s == null || s.phase == null) {
            throw new IllegalArgumentException("state 不可為 null");
        }
        checkRound(s.round);
        this.focusMs = focusMs;
        this.restMs = restMs;
        phase = s.phase;
        round = s.round;
        paused = s.paused;
        endTime = s.endTime;
        remainingWhenPaused = s.remainingWhenPaused;
    }

    public static PomodoroTimer restore(long focusMs, long restMs, State state) {
        return new PomodoroTimer(focusMs, restMs, state);
    }

    public State getState() {
        return new State(phase, round, paused, endTime, remainingWhenPaused);
    }

    /**
     * 時間到就切換到下一個階段。每次最多切換一次（B 方案：不會自動連跑），
     * 下一階段從 now 開始計算。
     */
    public Event update(long now) {
        if (paused) {
            return Event.NONE;
        }
        if (now < endTime) {
            return Event.NONE;
        }
        if (phase == Phase.FOCUS) {
            phase = Phase.REST;
            endTime = now + restMs;
            return Event.FOCUS_COMPLETED;
        } else {
            phase = Phase.FOCUS;
            round++;
            endTime = now + focusMs;
            return Event.REST_COMPLETED;
        }
    }

    /** 點擊畫面：暫停 ⇄ 繼續。呼叫前要先 update(now)。 */
    public void togglePause(long now) {
        if (paused) {
            endTime = now + remainingWhenPaused;
            paused = false;
        } else {
            remainingWhenPaused = getRemainingMs(now);
            paused = true;
        }
    }

    /**
     * 長按中斷。呼叫前要先 update(now)。
     * 專注中：回傳已專注的毫秒數（不含暫停的時間）；休息中：回傳 -1，代表不寫紀錄。
     * 中斷後這個計時器就不應該再使用。
     */
    public long interrupt(long now) {
        if (phase == Phase.REST) {
            return -1;
        }
        return focusMs - getRemainingMs(now);
    }

    /** 剩餘毫秒數，最小是 0，不會回傳負數。 */
    public long getRemainingMs(long now) {
        return paused ? remainingWhenPaused : Math.max(endTime - now, 0);
    }

    /** 跨午夜時，由 Activity 依照新一天的紀錄筆數修正輪數。 */
    public void setRound(int round) {
        checkRound(round);
        this.round = round;
    }

    public Phase getPhase() { return phase; }
    public int getRound() { return round; }
    public boolean isPaused() { return paused; }

    private static void checkDurations(long focusMs, long restMs) {
        if (focusMs <= 0 || restMs <= 0) {
            throw new IllegalArgumentException("focusMs 和 restMs 必須大於 0");
        }
    }

    private static void checkRound(int round) {
        if (round < 1) {
            throw new IllegalArgumentException("round 必須 >= 1");
        }
    }
}