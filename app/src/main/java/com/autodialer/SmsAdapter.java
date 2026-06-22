package com.autodialer;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class SmsAdapter extends RecyclerView.Adapter<SmsAdapter.ViewHolder> {

    private final List<SmsItem> items;
    private static final SimpleDateFormat SDF =
            new SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.getDefault());

    public SmsAdapter(List<SmsItem> items) {
        this.items = items;
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_sms, parent, false);
        return new ViewHolder(v);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder h, int position) {
        SmsItem item = items.get(position);
        h.tvTime.setText(SDF.format(new Date(item.timestamp)));
        h.tvBody.setText(item.body);
    }

    @Override
    public int getItemCount() { return items.size(); }

    static class ViewHolder extends RecyclerView.ViewHolder {
        TextView tvTime, tvBody;

        ViewHolder(View v) {
            super(v);
            tvTime = v.findViewById(R.id.tvSmsTime);
            tvBody = v.findViewById(R.id.tvSmsBody);
        }
    }
}
