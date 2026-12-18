package com.example.pomodoro;

import static org.junit.Assert.*;

import org.junit.Test;

public class PomodoroTimerTest {

    private static final long MIN = 60 * 1000L;
    private static final long FOCUS = 25 * MIN;
    private static final long REST = 5 * MIN;
    private static final long START = 1000L;

    private PomodoroTimer newTimer() {
        return new PomodoroTimer(FOCUS, REST, 1, START);
    }

    // ===== A：基本倒數 =====

    @Test
    public void newTimer_startsFocusWithFullTime() {
        PomodoroTimer timer = newTimer();
        assertEquals(PomodoroTimer.Phase.FOCUS, timer.getPhase());
        assertEquals(1, timer.getRound());
        assertFalse(timer.isPaused());
        assertEquals(FOCUS, timer.getRemainingMs(START));
    }

    @Test
    public void after10Seconds_remainingDecreases() {
        PomodoroTimer timer = newTimer();
        assertEquals(FOCUS - 10_000, timer.getRemainingMs(START + 10_000));
    }

    @Test
    public void beforeEnd_updateReturnsNone() {
        PomodoroTimer timer = newTimer();
        assertEquals(PomodoroTimer.Event.NONE, timer.update(START + 10_000));
        assertEquals(PomodoroTimer.Phase.FOCUS, timer.getPhase());
    }

    @Test
    public void overdueWithoutUpdate_remainingIsZero() {
        PomodoroTimer timer = newTimer();
        assertEquals(0L, timer.getRemainingMs(START + FOCUS + 5_000));
    }

    // ===== B：階段切換 =====

    @Test
    public void atEndTime_focusCompletesAndRestStarts() {
        PomodoroTimer timer = newTimer();
        long t = START + FOCUS;
        assertEquals(PomodoroTimer.Event.FOCUS_COMPLETED, timer.update(t));
        assertEquals(PomodoroTimer.Phase.REST, timer.getPhase());
        assertEquals(REST, timer.getRemainingMs(t));
    }

    @Test
    public void restEnds_backToFocusAndRoundIncrements() {
        PomodoroTimer timer = newTimer();
        long t1 = START + FOCUS;
        timer.update(t1);
        long t2 = t1 + REST;
        assertEquals(PomodoroTimer.Event.REST_COMPLETED, timer.update(t2));
        assertEquals(PomodoroTimer.Phase.FOCUS, timer.getPhase());
        assertEquals(2, timer.getRound());
        assertEquals(FOCUS, timer.getRemainingMs(t2));
    }

    @Test
    public void awayOneHour_onlyOnePhaseCompletes() {
        PomodoroTimer timer = newTimer();
        long back = START + 60 * MIN;
        assertEquals(PomodoroTimer.Event.FOCUS_COMPLETED, timer.update(back));
        assertEquals(PomodoroTimer.Phase.REST, timer.getPhase());
        assertEquals(1, timer.getRound());
        assertEquals(REST, timer.getRemainingMs(back)); // 從回來的時間開始算
    }

    @Test
    public void sameTimeUpdateTwice_secondReturnsNone() {
        PomodoroTimer timer = newTimer();
        long back = START + 60 * MIN;
        timer.update(back);
        assertEquals(PomodoroTimer.Event.NONE, timer.update(back));
    }

    // ===== C：暫停 =====

    @Test
    public void pause3MinutesThenResume_remainingUnchanged() {
        PomodoroTimer timer = newTimer();
        long pauseAt = START + 10_000;
        timer.togglePause(pauseAt);
        long resumeAt = pauseAt + 3 * MIN;
        timer.togglePause(resumeAt);
        assertFalse(timer.isPaused());
        assertEquals(FOCUS - 10_000, timer.getRemainingMs(resumeAt));
    }

    @Test
    public void whilePaused_remainingDoesNotChange() {
        PomodoroTimer timer = newTimer();
        timer.togglePause(START + 10_000);
        assertTrue(timer.isPaused());
        assertEquals(FOCUS - 10_000, timer.getRemainingMs(START + 20 * MIN));
    }

    @Test
    public void pausedLongTime_updateReturnsNone() {
        PomodoroTimer timer = newTimer();
        timer.togglePause(START + 10_000);
        assertEquals(PomodoroTimer.Event.NONE, timer.update(START + 120 * MIN));
        assertEquals(PomodoroTimer.Phase.FOCUS, timer.getPhase());
    }

    @Test
    public void tapAfterTimeUp_pausesInRestWithFullRest() {
        PomodoroTimer timer = newTimer();
        long t = START + FOCUS + 3_000;
        // Activity 的規則：先 update，再 togglePause
        assertEquals(PomodoroTimer.Event.FOCUS_COMPLETED, timer.update(t));
        timer.togglePause(t);
        assertTrue(timer.isPaused());
        assertEquals(PomodoroTimer.Phase.REST, timer.getPhase());
        assertEquals(REST, timer.getRemainingMs(t + MIN));
    }

    // ===== D：中斷 =====

    @Test
    public void interruptMidFocus_returnsFocusedTime() {
        PomodoroTimer timer = newTimer();
        assertEquals(10 * MIN, timer.interrupt(START + 10 * MIN));
    }

    @Test
    public void interruptAfterPause_excludesPausedTime() {
        PomodoroTimer timer = newTimer();
        timer.togglePause(START + 10 * MIN);   // 專注 10 分鐘後暫停
        timer.togglePause(START + 13 * MIN);   // 暫停 3 分鐘
        // 再專注 2 分鐘後中斷：總共專注 12 分鐘，不含暫停的 3 分鐘
        assertEquals(12 * MIN, timer.interrupt(START + 15 * MIN));
    }

    @Test
    public void interruptDuringRest_returnsMinusOne() {
        PomodoroTimer timer = newTimer();
        timer.update(START + FOCUS);
        assertEquals(-1L, timer.interrupt(START + FOCUS + MIN));
    }

    // ===== E：保存與還原 =====

    @Test
    public void restoreWhileRunning_sameState() {
        PomodoroTimer original = newTimer();
        PomodoroTimer restored =
                PomodoroTimer.restore(FOCUS, REST, original.getState());
        long t = START + 5 * MIN;
        assertEquals(original.getPhase(), restored.getPhase());
        assertEquals(original.getRound(), restored.getRound());
        assertEquals(original.isPaused(), restored.isPaused());
        assertEquals(original.getRemainingMs(t), restored.getRemainingMs(t));
        // 還原後仍然能正常切換
        assertEquals(PomodoroTimer.Event.FOCUS_COMPLETED, restored.update(START + FOCUS));
    }

    @Test
    public void restoreWhilePaused_sameState() {
        PomodoroTimer original = newTimer();
        original.togglePause(START + 10_000);
        PomodoroTimer restored =
                PomodoroTimer.restore(FOCUS, REST, original.getState());
        assertTrue(restored.isPaused());
        assertEquals(FOCUS - 10_000, restored.getRemainingMs(START + 30 * MIN));
    }

    // ===== F：不合理的輸入 =====

    @Test(expected = IllegalArgumentException.class)
    public void zeroFocus_throwsException() {
        new PomodoroTimer(0, REST, 1, START);
    }

    @Test(expected = IllegalArgumentException.class)
    public void zeroRest_throwsException() {
        new PomodoroTimer(FOCUS, 0, 1, START);
    }

    @Test(expected = IllegalArgumentException.class)
    public void zeroStartRound_throwsException() {
        new PomodoroTimer(FOCUS, REST, 0, START);
    }

    @Test(expected = IllegalArgumentException.class)
    public void setRoundZero_throwsException() {
        newTimer().setRound(0);
    }
}