package com.example.pomodoro;

import android.os.Bundle;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.DividerItemDecoration;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.github.mikephil.charting.charts.BarChart;
import com.github.mikephil.charting.components.XAxis;
import com.github.mikephil.charting.components.YAxis;
import com.github.mikephil.charting.data.BarData;
import com.github.mikephil.charting.data.BarDataSet;
import com.github.mikephil.charting.data.BarEntry;
import com.github.mikephil.charting.formatter.IndexAxisValueFormatter;
import com.github.mikephil.charting.formatter.ValueFormatter;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Map;

public class HistoryActivity extends AppCompatActivity {

    private static final int CHART_DAYS = 7;

    private SessionRepository repository;
    private HistoryAdapter adapter;
    private RecyclerView rvHistory;
    private TextView tvEmpty;
    private View chartContainer;
    private BarChart chartWeek;
    private int textColor;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_history);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main), (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom);
            return insets;
        });

        repository = new SessionRepository(this);
        rvHistory = findViewById(R.id.rvHistory);
        tvEmpty = findViewById(R.id.tvEmpty);
        chartContainer = findViewById(R.id.chartContainer);
        chartWeek = findViewById(R.id.chartWeek);

        // 借用已經套用主題的 TextView 顏色，深色模式下圖表文字才看得到
        textColor = tvEmpty.getCurrentTextColor();
        setupChart();

        rvHistory.setLayoutManager(new LinearLayoutManager(this));
        rvHistory.addItemDecoration(
                new DividerItemDecoration(this, DividerItemDecoration.VERTICAL));
        adapter = new HistoryAdapter(this::toggleStatus);
        rvHistory.setAdapter(adapter);

        reload();
    }

    /** 圖表的固定外觀：只設定一次 */
    private void setupChart() {
        chartWeek.getDescription().setEnabled(false);
        chartWeek.getLegend().setEnabled(false);
        chartWeek.setScaleEnabled(false);              // 只有 7 根，不需要縮放
        chartWeek.setDoubleTapToZoomEnabled(false);
        chartWeek.setHighlightPerTapEnabled(false);
        chartWeek.setNoDataText("");

        XAxis x = chartWeek.getXAxis();
        x.setPosition(XAxis.XAxisPosition.BOTTOM);
        x.setDrawGridLines(false);
        x.setGranularity(1f);
        x.setLabelCount(CHART_DAYS);
        x.setTextColor(textColor);

        YAxis left = chartWeek.getAxisLeft();
        left.setAxisMinimum(0f);
        left.setGranularity(1f);                       // 刻度只顯示整數分鐘
        left.setTextColor(textColor);
        chartWeek.getAxisRight().setEnabled(false);
    }

    /** 重新查詢資料庫並更新清單和圖表；沒有任何紀錄時只顯示空狀態 */
    private void reload() {
        List<SessionRecord> records = repository.getAll();
        adapter.setRecords(records);
        boolean empty = records.isEmpty();
        rvHistory.setVisibility(empty ? View.GONE : View.VISIBLE);
        chartContainer.setVisibility(empty ? View.GONE : View.VISIBLE);
        tvEmpty.setVisibility(empty ? View.VISIBLE : View.GONE);
        if (!empty) {
            updateChart();
        }
    }

    /** 最近 7 天（含今天），每天一根；沒有紀錄的日子是 0 */
    private void updateChart() {
        Calendar cal = Calendar.getInstance();
        cal.add(Calendar.DAY_OF_YEAR, -(CHART_DAYS - 1));
        String from = SessionRepository.toDate(cal.getTimeInMillis());
        String to = SessionRepository.toDate(System.currentTimeMillis());
        Map<String, Integer> perDay = repository.getCompletedSecondsPerDay(from, to);

        List<BarEntry> entries = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        int maxMinutes = 0;
        for (int i = 0; i < CHART_DAYS; i++) {
            String date = SessionRepository.toDate(cal.getTimeInMillis());
            Integer seconds = perDay.get(date);
            int minutes = (seconds == null) ? 0 : seconds / 60;
            maxMinutes = Math.max(maxMinutes, minutes);
            entries.add(new BarEntry(i, minutes));
            labels.add(date.substring(5).replace('-', '/'));   // 2026-12-14 → 12/14
            cal.add(Calendar.DAY_OF_YEAR, 1);
        }

        BarDataSet set = new BarDataSet(entries, "");
        set.setColor(ContextCompat.getColor(this, R.color.chart_bar));
        set.setValueTextColor(textColor);
        set.setValueTextSize(11f);
        set.setValueFormatter(new ValueFormatter() {
            @Override
            public String getFormattedValue(float value) {
                return value == 0f ? "" : String.valueOf((int) value);   // 0 分鐘不顯示數字
            }
        });

        BarData data = new BarData(set);
        data.setBarWidth(0.6f);

        // 7 天都是 0 時，y 軸範圍會變成 0～0，圖表會很奇怪，所以先給一個最大值
        YAxis left = chartWeek.getAxisLeft();
        if (maxMinutes == 0) {
            left.setAxisMaximum(10f);
        } else {
            left.resetAxisMaximum();
        }

        chartWeek.getXAxis().setValueFormatter(new IndexAxisValueFormatter(labels));
        chartWeek.setData(data);
        chartWeek.invalidate();   // 通知圖表重畫
    }

    /** 長按：完成 ⇄ 中斷。actual_seconds 不變，統計以目前的狀態為準 */
    private void toggleStatus(SessionRecord r) {
        boolean toCompleted = !r.isCompleted();
        String newStatus = toCompleted
                ? SessionRecord.STATUS_COMPLETED : SessionRecord.STATUS_INTERRUPTED;
        if (repository.updateStatus(r.id, newStatus)) {
            reload();   // 清單、標題列、圖表一起更新
            String label = getString(toCompleted
                    ? R.string.status_completed : R.string.status_interrupted);
            Toast.makeText(this, getString(R.string.toast_status_changed, label),
                    Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        repository.close();
    }
}