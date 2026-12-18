package com.example.pomodoro;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** 鬧鐘時間到時由系統呼叫，即使 App 已經被關掉也一樣。 */
public class PhaseAlarmReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        String phaseName = intent.getStringExtra(PhaseAlerts.EXTRA_PHASE);
        if (phaseName == null) {
            return;
        }
        int round = intent.getIntExtra(PhaseAlerts.EXTRA_ROUND, 1);
        PhaseAlerts.showPhaseEnd(context, PomodoroTimer.Phase.valueOf(phaseName), round);
    }
}