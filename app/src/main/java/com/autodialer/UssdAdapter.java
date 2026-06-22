package com.autodialer;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.ImageButton;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;
import java.util.List;

public class UssdAdapter extends RecyclerView.Adapter<UssdAdapter.ViewHolder> {

    interface Listener {
        void onDelete(int position);
        void onToggle(int position, boolean enabled);
    }

    private final List<UssdItem> items;
    private final Listener listener;

    public UssdAdapter(List<UssdItem> items, Listener listener) {
        this.items = items;
        this.listener = listener;
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_ussd, parent, false);
        return new ViewHolder(v);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder h, int position) {
        UssdItem item = items.get(position);
        h.tvLabel.setText(item.getLabel());
        h.tvCode.setText(item.getCode());
        h.cbEnabled.setOnCheckedChangeListener(null);
        h.cbEnabled.setChecked(item.isEnabled());
        h.cbEnabled.setOnCheckedChangeListener((btn, checked) -> {
            int pos = h.getAdapterPosition();
            if (pos != RecyclerView.NO_ID) listener.onToggle(pos, checked);
        });
        h.btnDelete.setOnClickListener(v -> {
            int pos = h.getAdapterPosition();
            if (pos != RecyclerView.NO_ID) listener.onDelete(pos);
        });
    }

    @Override
    public int getItemCount() { return items.size(); }

    static class ViewHolder extends RecyclerView.ViewHolder {
        TextView tvLabel, tvCode;
        CheckBox cbEnabled;
        ImageButton btnDelete;

        ViewHolder(View v) {
            super(v);
            tvLabel = v.findViewById(R.id.tvLabel);
            tvCode = v.findViewById(R.id.tvCode);
            cbEnabled = v.findViewById(R.id.cbEnabled);
            btnDelete = v.findViewById(R.id.btnDelete);
        }
    }
}
