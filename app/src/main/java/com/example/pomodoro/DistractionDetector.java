package com.example.pomodoro;

/**
 * 分心判斷（純 Java，不依賴 Android，可以用 JUnit 測試）。
 *
 * 每一幀先分成四種姿勢：
 *  - READING：有臉，pitch ≤ readingPitchDeg 而且 |yaw| ≤ readingMaxYawDeg（低頭看書寫字）
 *  - LOOKING：有臉，|yaw| ≤ maxYawDeg（看著前方）
 *  - TURNED ：有臉，但轉頭
 *  - NO_FACE：沒有臉
 * READING、LOOKING 算「看著」；TURNED、NO_FACE 算「離開」。
 *
 * 規則：
 *  - 離開持續 ≥ distractMs → 記一次分心
 *  - 例外：沒有臉，而且消失前最後一次看到的是「很低的頭」
 *    （READING 而且 pitch ≤ downLostPitchDeg，頭低到拍不到臉）
 *    → 要持續 ≥ downLostMs 才記（安全網：趴睡、彎腰拿東西還是抓得到）
 *  - pitch 有兩個門檻：readingPitchDeg 決定「臉看得到時算不算讀書」，
 *    downLostPitchDeg 決定「臉消失時要不要多等」。分開的原因：筆電鏡頭在螢幕上緣，
 *    看螢幕的 pitch 也會到 −39.8，只用 readingPitchDeg 的話，看螢幕時遮鏡頭也會被當成低頭
 *  - 看著的狀態要持續 ≥ returnMs 才算回來；回來之前，一次離開只算一次
 *  - 回來之前短暫看一下又離開（< returnMs），算同一次離開，計時不重來
 *
 * 門檻是用筆電鏡頭（Webcam0，鏡頭在臉的上方）實測決定的，換成實機要重新量。
 * 時間一律用 SystemClock.elapsedRealtime() 的毫秒值，由呼叫的人傳進來。
 */
public class DistractionDetector {

    // ===== 預設值（實測結果，見交接文件） =====
    public static final long DEFAULT_DISTRACT_MS = 10_000;
    public static final long DEFAULT_DOWN_LOST_MS = 60_000;
    public static final long DEFAULT_RETURN_MS = 1_000;
    public static final float DEFAULT_MAX_YAW_DEG = 22f;          // 看螢幕最大 18，轉頭最小 25
    public static final float DEFAULT_READING_PITCH_DEG = -15f;   // 低頭消失 ≤ -20.9，站起來 -8.6
    public static final float DEFAULT_READING_MAX_YAW_DEG = 40f;  // 讀書最大 28，轉頭消失 ≥ 49.8
    public static final float DEFAULT_DOWN_LOST_PITCH_DEG = -44f; // 看螢幕最低 -39.8，低頭消失 ≤ -47.5

    enum State {
        FOCUSED,     // 正常看著
        AWAY,        // 疑似分心：已經離開，但還沒滿門檻
        DISTRACTED   // 已經記過一次分心，等使用者回來
    }

    enum Pose { READING, LOOKING, TURNED, NO_FACE }

    private static final long NONE = -1;

    private final long distractMs;
    private final long downLostMs;
    private final long returnMs;
    private final float maxYawDeg;
    private final float readingPitchDeg;
    private final float readingMaxYawDeg;
    private final float downLostPitchDeg;

    private State state = State.FOCUSED;
    private long awayStartMs = NONE;       // 這次離開的開始時間
    private long lookingSinceMs = NONE;    // 離開期間，最近一次開始看著的時間；NONE = 目前沒在看
    private long lastFrameMs = NONE;
    private boolean lastSeenDeepDown = false; // 最後一次看到臉時，是不是「很低的頭」
    private int count = 0;

    /** 用實測的預設值 */
    public DistractionDetector() {
        this(DEFAULT_DISTRACT_MS, DEFAULT_DOWN_LOST_MS, DEFAULT_RETURN_MS,
                DEFAULT_MAX_YAW_DEG, DEFAULT_READING_PITCH_DEG, DEFAULT_READING_MAX_YAW_DEG,
                DEFAULT_DOWN_LOST_PITCH_DEG);
    }

    public DistractionDetector(long distractMs, long downLostMs, long returnMs,
                               float maxYawDeg, float readingPitchDeg, float readingMaxYawDeg,
                               float downLostPitchDeg) {
        if (distractMs <= 0 || downLostMs < distractMs || returnMs < 0
                || maxYawDeg <= 0 || readingMaxYawDeg < maxYawDeg
                || downLostPitchDeg > readingPitchDeg) {   // 「很低的頭」一定要比「讀書」更低
            throw new IllegalArgumentException("參數不合理");
        }
        this.distractMs = distractMs;
        this.downLostMs = downLostMs;
        this.returnMs = returnMs;
        this.maxYawDeg = maxYawDeg;
        this.readingPitchDeg = readingPitchDeg;
        this.readingMaxYawDeg = readingMaxYawDeg;
        this.downLostPitchDeg = downLostPitchDeg;
    }

    /**
     * 每分析完一幀呼叫一次。
     *
     * @param nowMs     elapsedRealtime
     * @param faceFound 有沒有偵測到臉
     * @param yawDeg    左右轉角（沒有臉時忽略）
     * @param pitchDeg  上下角度，低頭為負（沒有臉時忽略）
     * @return 這一幀是否「新增了一次分心」
     */
    public boolean onFrame(long nowMs, boolean faceFound, float yawDeg, float pitchDeg) {
        // 時間倒退的幀直接丟掉，避免算出負的經過時間
        if (lastFrameMs != NONE && nowMs < lastFrameMs) {
            return false;
        }
        lastFrameMs = nowMs;

        Pose pose = classify(faceFound, yawDeg, pitchDeg);
        if (pose != Pose.NO_FACE) {
            lastSeenDeepDown = (pose == Pose.READING && pitchDeg <= downLostPitchDeg);
        }
        boolean looking = (pose == Pose.READING || pose == Pose.LOOKING);

        switch (state) {
            case FOCUSED:
                if (!looking) {
                    state = State.AWAY;
                    awayStartMs = nowMs;
                    lookingSinceMs = NONE;
                }
                return false;

            case AWAY:
                if (looking) {
                    if (hasReturned(nowMs)) {
                        backToFocused();
                    }
                    return false;
                }
                lookingSinceMs = NONE;   // 又離開了：回來的計時作廢，但離開的計時繼續
                if (nowMs - awayStartMs >= requiredAwayMs(pose)) {
                    state = State.DISTRACTED;
                    count++;
                    return true;
                }
                return false;

            case DISTRACTED:
            default:
                if (looking) {
                    if (hasReturned(nowMs)) {
                        backToFocused();
                    }
                } else {
                    lookingSinceMs = NONE;
                }
                return false;
        }
    }

    /** 判斷這一幀的姿勢。NaN 的比較都是 false，所以 NaN 角度最後會落到 TURNED（算離開） */
    Pose classify(boolean faceFound, float yawDeg, float pitchDeg) {
        if (!faceFound) {
            return Pose.NO_FACE;
        }
        float absYaw = Math.abs(yawDeg);
        if (pitchDeg <= readingPitchDeg && absYaw <= readingMaxYawDeg) {
            return Pose.READING;
        }
        if (absYaw <= maxYawDeg) {
            return Pose.LOOKING;
        }
        return Pose.TURNED;
    }

    /** 這一幀的離開要持續多久才算分心 */
    private long requiredAwayMs(Pose pose) {
        if (pose == Pose.NO_FACE && lastSeenDeepDown) {
            return downLostMs;   // 頭低到拍不到臉，多給一些時間
        }
        return distractMs;
    }

    /** 看著的狀態是否已持續 ≥ returnMs（第一次看著時先記下開始時間） */
    private boolean hasReturned(long nowMs) {
        if (lookingSinceMs == NONE) {
            lookingSinceMs = nowMs;
        }
        return nowMs - lookingSinceMs >= returnMs;
    }

    private void backToFocused() {
        state = State.FOCUSED;
        awayStartMs = NONE;
        lookingSinceMs = NONE;
    }

    /**
     * 作廢進行中的離開（暫停、離開畫面回來時呼叫）。已經記下的次數保留。
     * 時間有斷層，不知道使用者最後的姿勢，所以「消失前是低頭」也一起清掉。
     */
    public void reset() {
        backToFocused();
        lastFrameMs = NONE;
        lastSeenDeepDown = false;
    }

    public int getCount() {
        return count;
    }

    /** 還原用（onSaveInstanceState），同時作廢進行中的離開 */
    public void restoreCount(int count) {
        if (count < 0) {
            throw new IllegalArgumentException("次數不能是負的");
        }
        this.count = count;
        reset();
    }

    /** 新一輪專注開始時呼叫 */
    public void startNewRound() {
        count = 0;
        reset();
    }

    State getState() {   // 只給測試用（package-private）
        return state;
    }
}