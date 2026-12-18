package com.example.pomodoro;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class DistractionDetectorTest {

    // 測試固定用這組數字，之後調整預設值也不會讓測試壞掉
    private static final long T = 10_000;      // 分心門檻
    private static final long DOWN = 60_000;   // 低頭消失門檻
    private static final long R = 1_000;       // 回來門檻
    private static final float A = 22f;        // 左右門檻
    private static final float P = -15f;       // 低頭門檻
    private static final float RY = 40f;       // 讀書時 yaw 上限
    private static final float DP = -44f;      // 消失時算「很低的頭」的門檻
    private static final long FRAME = 100;     // 模擬每 100ms 一幀

    private final DistractionDetector d = new DistractionDetector(T, DOWN, R, A, P, RY, DP);

    /** 從 from 到 to（含）每 FRAME 毫秒餵一幀，回傳這段期間新增幾次分心 */
    private int feed(long from, long to, boolean face, float yaw, float pitch) {
        int added = 0;
        for (long t = from; t <= to; t += FRAME) {
            if (d.onFrame(t, face, yaw, pitch)) {
                added++;
            }
        }
        return added;
    }

    /** 正面、不低頭（pitch = 0） */
    private int feed(long from, long to, boolean face, float yaw) {
        return feed(from, to, face, yaw, 0f);
    }

    // ===================== 基本規則 =====================

    @Test
    public void 一開始是零次() {
        assertEquals(0, d.getCount());
        assertEquals(DistractionDetector.State.FOCUSED, d.getState());
    }

    @Test
    public void 一直看著不算分心() {
        feed(0, 60_000, true, 0f);
        assertEquals(0, d.getCount());
    }

    @Test
    public void 沒有臉差一點滿十秒不算() {
        feed(0, 9_900, false, 0f);
        assertEquals(0, d.getCount());
        assertEquals(DistractionDetector.State.AWAY, d.getState());
    }

    @Test
    public void 沒有臉剛好十秒算一次而且只在那一幀回傳true() {
        feed(0, 9_900, false, 0f);
        assertTrue(d.onFrame(10_000, false, 0f, 0f));
        assertFalse(d.onFrame(10_100, false, 0f, 0f));
        assertEquals(1, d.getCount());
    }

    @Test
    public void 離開很久只算一次() {
        assertEquals(1, feed(0, 600_000, false, 0f));
        assertEquals(1, d.getCount());
    }

    @Test
    public void 回來滿一秒後再離開會算第二次() {
        feed(0, 10_000, false, 0f);
        feed(10_100, 11_100, true, 0f);
        assertEquals(DistractionDetector.State.FOCUSED, d.getState());
        feed(11_200, 21_200, false, 0f);
        assertEquals(2, d.getCount());
    }

    @Test
    public void 已分心時短暫看一下不算回來() {
        feed(0, 10_000, false, 0f);
        feed(10_100, 10_900, true, 0f);
        feed(11_000, 30_000, false, 0f);
        assertEquals(1, d.getCount());
    }

    @Test
    public void 疑似分心時短暫看一下計時不重來() {
        feed(0, 5_000, false, 0f);
        feed(5_100, 5_500, true, 0f);
        feed(5_600, 9_900, false, 0f);
        assertEquals(0, d.getCount());
        assertTrue(d.onFrame(10_000, false, 0f, 0f));
    }

    @Test
    public void 疑似分心時回來滿一秒計時重來() {
        feed(0, 5_000, false, 0f);
        feed(5_100, 6_100, true, 0f);
        feed(6_200, 15_000, false, 0f);
        assertEquals(0, d.getCount());
    }

    @Test
    public void 疑似分心時兩次短暫回看不能加總() {
        feed(0, 3_000, false, 0f);
        feed(3_100, 3_600, true, 0f);
        feed(3_700, 4_000, false, 0f);
        feed(4_100, 4_600, true, 0f);
        assertEquals(DistractionDetector.State.AWAY, d.getState());
        feed(4_700, 10_000, false, 0f);
        assertEquals(1, d.getCount());
    }

    @Test
    public void 已分心時兩次短暫回看不能加總() {
        feed(0, 10_000, false, 0f);
        feed(10_100, 10_600, true, 0f);
        feed(10_700, 11_000, false, 0f);
        feed(11_100, 11_600, true, 0f);
        assertEquals(DistractionDetector.State.DISTRACTED, d.getState());
    }

    @Test
    public void 回來剛好一秒的邊界() {
        feed(0, 10_000, false, 0f);
        d.onFrame(10_100, true, 0f, 0f);
        d.onFrame(11_000, true, 0f, 0f);
        assertEquals(DistractionDetector.State.DISTRACTED, d.getState());
        d.onFrame(11_100, true, 0f, 0f);
        assertEquals(DistractionDetector.State.FOCUSED, d.getState());
    }

    // ===================== 左右轉頭 =====================

    @Test
    public void 轉頭超過門檻算離開_左右都算() {
        feed(0, 10_000, true, 30f);
        assertEquals(1, d.getCount());
        feed(10_100, 11_100, true, 0f);
        feed(11_200, 21_200, true, -30f);
        assertEquals(2, d.getCount());
    }

    @Test
    public void 轉頭剛好等於門檻算看著() {
        feed(0, 20_000, true, 22f);
        feed(20_100, 40_000, true, -22f);
        assertEquals(0, d.getCount());
    }

    @Test
    public void 角度是NaN算離開() {
        feed(0, 10_000, true, Float.NaN);
        assertEquals(1, d.getCount());
    }

    // ===================== 低頭讀書 =====================

    @Test
    public void 低頭讀書就算yaw超過22也算看著() {
        feed(0, 120_000, true, -28f, -30f);   // 實測：讀書 yaw 到 -28
        assertEquals(0, d.getCount());
    }

    @Test
    public void 低頭門檻邊界_剛好負15算讀書_負14點9不算() {
        assertEquals(DistractionDetector.Pose.READING, d.classify(true, 30f, -15f));
        assertEquals(DistractionDetector.Pose.TURNED, d.classify(true, 30f, -14.9f));
    }

    @Test
    public void 讀書yaw上限邊界_40算讀書_40點1算轉頭() {
        assertEquals(DistractionDetector.Pose.READING, d.classify(true, -40f, -30f));
        assertEquals(DistractionDetector.Pose.TURNED, d.classify(true, -40.1f, -30f));
    }

    @Test
    public void 邊低頭邊大轉頭算離開() {
        feed(0, 10_000, true, 63f, -18f);     // 實測：往左轉時 pitch 到 -18
        assertEquals(1, d.getCount());
    }

    @Test
    public void 低頭到看不見臉_不滿60秒不算() {
        feed(0, 2_000, true, 0f, -50f);       // 低頭讀書
        feed(2_100, 62_000, false, 0f);       // 消失 59.9 秒
        assertEquals(0, d.getCount());
    }

    @Test
    public void 低頭到看不見臉_滿60秒算一次() {
        feed(0, 2_000, true, 0f, -50f);
        feed(2_100, 61_900, false, 0f);
        assertTrue(d.onFrame(62_100, false, 0f, 0f));   // 從 2.1 秒算起剛好 60 秒
        assertEquals(1, d.getCount());
    }

    @Test
    public void 低頭讀書時短暫消失又回來不算() {
        for (int i = 0; i < 10; i++) {        // 重複 10 次：讀 5 秒、消失 3 秒
            long base = i * 8_000L;
            feed(base, base + 4_900, true, 0f, -30f);
            feed(base + 5_000, base + 7_900, false, 0f);
        }
        assertEquals(0, d.getCount());
    }

    @Test
    public void 正面後消失_站起來_十秒就算() {
        feed(0, 2_000, true, 0f, -8.6f);      // 實測：站起來前 pitch -8.6（不夠低，不算讀書）
        feed(2_100, 12_000, false, 0f);       // 消失 9.9 秒
        assertEquals(0, d.getCount());
        assertTrue(d.onFrame(12_100, false, 0f, 0f));   // 滿 10 秒就算，不是 60 秒
    }

    @Test
    public void 抬頭後消失十秒就算() {
        feed(0, 2_000, true, 0f, 20f);
        feed(2_100, 12_100, false, 0f);
        assertEquals(1, d.getCount());
    }

    @Test
    public void 轉頭後消失十秒就算_即使有點低頭() {
        feed(0, 2_000, true, 0f, 0f);
        feed(2_100, 3_000, true, 55f, -18f);  // 轉頭（yaw 超過 40，不算讀書）
        feed(3_100, 13_100, false, 0f);
        assertEquals(1, d.getCount());
    }

    @Test
    public void 低頭消失30秒後臉出現但轉頭_立刻記一次() {
        feed(0, 2_000, true, 0f, -50f);
        feed(2_100, 32_000, false, 0f);       // 低頭消失約 30 秒，還不滿 60
        assertEquals(0, d.getCount());
        assertTrue(d.onFrame(32_100, true, 50f, 0f));  // 已經離開 30 秒 ≥ 10 秒
    }

    @Test
    public void reset清掉低頭記憶() {
        feed(0, 2_000, true, 0f, -50f);       // 最後看到的是低頭
        d.reset();                            // 例如暫停後繼續
        feed(10_000, 20_000, false, 0f);      // 不知道之前的姿勢，用 10 秒
        assertEquals(1, d.getCount());
    }

    // ===================== 消失時的「很低的頭」門檻 =====================

    @Test
    public void 看螢幕時pitch負30_遮住鏡頭十秒就算() {
        feed(0, 2_000, true, 0f, -30f);       // 筆電鏡頭在上方，看螢幕也會低頭（READING）
        feed(2_100, 12_000, false, 0f);       // 遮住 9.9 秒
        assertEquals(0, d.getCount());
        assertTrue(d.onFrame(12_100, false, 0f, 0f));   // 滿 10 秒，不是 60 秒
    }

    @Test
    public void 消失前剛好負44算很低_要60秒() {
        feed(0, 2_000, true, 0f, -44f);
        feed(2_100, 61_900, false, 0f);
        assertEquals(0, d.getCount());
        assertTrue(d.onFrame(62_100, false, 0f, 0f));
    }

    @Test
    public void 消失前負43點9不算很低_十秒就算() {
        feed(0, 2_000, true, 0f, -43.9f);
        feed(2_100, 12_100, false, 0f);
        assertEquals(1, d.getCount());
    }

    @Test
    public void 很低但大轉頭後消失_十秒就算() {
        feed(0, 2_000, true, 50f, -50f);      // yaw 超過 40，是 TURNED 不是 READING
        feed(2_100, 12_100, false, 0f);
        assertEquals(1, d.getCount());
    }

    @Test(expected = IllegalArgumentException.class)
    public void 參數不合理要丟例外_很低門檻比讀書門檻高() {
        new DistractionDetector(T, DOWN, R, A, P, RY, P + 1);
    }

    // ===================== reset／還原／新一輪 =====================

    @Test
    public void reset作廢進行中的離開() {
        feed(0, 9_000, false, 0f);
        d.reset();
        feed(20_000, 29_000, false, 0f);
        assertEquals(0, d.getCount());
    }

    @Test
    public void reset保留已經記的次數() {
        feed(0, 10_000, false, 0f);
        d.reset();
        assertEquals(1, d.getCount());
        assertEquals(DistractionDetector.State.FOCUSED, d.getState());
    }

    @Test
    public void restoreCount還原次數() {
        d.restoreCount(3);
        assertEquals(3, d.getCount());
        feed(0, 10_000, false, 0f);
        assertEquals(4, d.getCount());
    }

    @Test
    public void startNewRound歸零() {
        feed(0, 10_000, false, 0f);
        d.startNewRound();
        assertEquals(0, d.getCount());
        assertEquals(DistractionDetector.State.FOCUSED, d.getState());
    }

    @Test
    public void 時間倒退的幀被忽略() {
        feed(0, 5_000, false, 0f);
        assertFalse(d.onFrame(1_000, true, 0f, 0f));
        feed(5_100, 10_000, false, 0f);
        assertEquals(1, d.getCount());
    }

    @Test
    public void 預設建構子可以用() {
        DistractionDetector def = new DistractionDetector();
        assertEquals(0, def.getCount());
    }

    @Test(expected = IllegalArgumentException.class)
    public void 參數不合理要丟例外_分心門檻為零() {
        new DistractionDetector(0, DOWN, R, A, P, RY, DP);
    }

    @Test(expected = IllegalArgumentException.class)
    public void 參數不合理要丟例外_低頭門檻比分心門檻短() {
        new DistractionDetector(T, T - 1, R, A, P, RY, DP);
    }

    @Test(expected = IllegalArgumentException.class)
    public void 參數不合理要丟例外_讀書yaw上限比一般門檻小() {
        new DistractionDetector(T, DOWN, R, A, P, A - 1, DP);
    }

    @Test(expected = IllegalArgumentException.class)
    public void 還原負數要丟例外() {
        d.restoreCount(-1);
    }
}