package com.example.pomodoro;

import android.content.Context;
import android.content.res.ColorStateList;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

public class HistoryAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

    public interface OnRecordLongClickListener {
        void onRecordLongClick(SessionRecord record);
    }

    private static final int TYPE_HEADER = 0;
    private static final int TYPE_RECORD = 1;

    /** 清單中的一列：日期標題列或紀錄列 */
    abstract static class Item { }

    static final class HeaderItem extends Item {
        final String date;
        final int completedRounds;
        final int completedSeconds;

        HeaderItem(String date, int completedRounds, int completedSeconds) {
            this.date = date;
            this.completedRounds = completedRounds;
            this.completedSeconds = completedSeconds;
        }
    }

    static final class RecordItem extends Item {
        final SessionRecord record;

        RecordItem(SessionRecord record) {
            this.record = record;
        }
    }

    private final List<Item> items = new ArrayList<>();
    private final OnRecordLongClickListener listener;

    public HistoryAdapter(OnRecordLongClickListener listener) {
        this.listener = listener;
    }

    public void setRecords(List<SessionRecord> records) {
        items.clear();
        items.addAll(buildItems(records));
        notifyDataSetChanged();
    }

    /**
     * 把紀錄分組：每一天前面插入一個標題列。
     * 前提：records 已經依照日期排序（SessionRepository.getAll 保證）。
     */
    static List<Item> buildItems(List<SessionRecord> records) {
        List<Item> result = new ArrayList<>();
        int i = 0;
        while (i < records.size()) {
            String date = records.get(i).date;
            int j = i;
            int rounds = 0;
            int seconds = 0;
            while (j < records.size() && records.get(j).date.equals(date)) {
                SessionRecord r = records.get(j);
                if (r.isCompleted()) {       // 統計只算完成的紀錄
                    rounds++;
                    seconds += r.actualSeconds;
                }
                j++;
            }
            result.add(new HeaderItem(date, rounds, seconds));
            for (int k = i; k < j; k++) {
                result.add(new RecordItem(records.get(k)));
            }
            i = j;
        }
        return result;
    }

    @Override
    public int getItemViewType(int position) {
        return items.get(position) instanceof HeaderItem ? TYPE_HEADER : TYPE_RECORD;
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        LayoutInflater inflater = LayoutInflater.from(parent.getContext());
        if (viewType == TYPE_HEADER) {
            return new HeaderViewHolder(
                    inflater.inflate(R.layout.item_history_header, parent, false));
        }
        return new RecordViewHolder(
                inflater.inflate(R.layout.item_history_record, parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        Item item = items.get(position);
        if (holder instanceof HeaderViewHolder) {
            ((HeaderViewHolder) holder).bind((HeaderItem) item);
        } else {
            ((RecordViewHolder) holder).bind(((RecordItem) item).record, listener);
        }
    }

    static class HeaderViewHolder extends RecyclerView.ViewHolder {
        private final TextView tvDate;
        private final TextView tvDaySummary;

        HeaderViewHolder(View v) {
            super(v);
            tvDate = v.findViewById(R.id.tvDate);
            tvDaySummary = v.findViewById(R.id.tvDaySummary);
        }

        void bind(HeaderItem h) {
            tvDate.setText(h.date.replace('-', '/'));   // 2026-11-23 → 2026/11/23
            tvDaySummary.setText(itemView.getContext().getString(
                    R.string.header_summary, h.completedRounds, h.completedSeconds / 60));
        }
    }

    static class RecordViewHolder extends RecyclerView.ViewHolder {
        private final TextView tvRound;
        private final TextView tvStatus;
        private final TextView tvDetail;
        private final TextView tvDistraction;
        /** 版面原本的文字顏色，「完成」時設回這個顏色 */
        private final ColorStateList defaultStatusColor;

        RecordViewHolder(View v) {
            super(v);
            tvRound = v.findViewById(R.id.tvRound);
            tvStatus = v.findViewById(R.id.tvStatus);
            tvDetail = v.findViewById(R.id.tvDetail);
            tvDistraction = v.findViewById(R.id.tvDistraction);
            defaultStatusColor = tvStatus.getTextColors();
        }

        void bind(SessionRecord r, OnRecordLongClickListener listener) {
            Context ctx = itemView.getContext();
            tvRound.setText(ctx.getString(R.string.round_format, r.round));

            // 兩個分支都要設定顏色：列會被重複使用，只設紅色的話，捲動後會出現紅色的「完成」
            if (r.isCompleted()) {
                tvStatus.setText(R.string.status_completed);
                tvStatus.setTextColor(defaultStatusColor);
            } else {
                tvStatus.setText(R.string.status_interrupted);
                tvStatus.setTextColor(ContextCompat.getColor(ctx, R.color.status_interrupted));
            }

            tvDetail.setText(ctx.getString(R.string.record_detail,
                    r.plannedSeconds / 60, r.actualSeconds / 60, r.actualSeconds % 60));

            // 分心次數：兩個分支都要設定，理由和狀態顏色一樣（列會被重複使用）
            // 沒開偵測（null）→ 整行隱藏；有開偵測 → 顯示，0 次也顯示
            if (r.hasDistractionData()) {
                tvDistraction.setVisibility(View.VISIBLE);
                tvDistraction.setText(ctx.getString(R.string.distraction_count, r.distractionCount));
            } else {
                tvDistraction.setVisibility(View.GONE);
            }

            itemView.setOnLongClickListener(v -> {
                listener.onRecordLongClick(r);
                return true;
            });
        }
    }
}