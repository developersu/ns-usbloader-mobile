package com.blogspot.developersu.ns_usbloader.view;

import static com.blogspot.developersu.ns_usbloader.NsUtils.getCuteSize;

import android.view.View;
import android.widget.CheckedTextView;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;

import com.blogspot.developersu.ns_usbloader.R;

public class NspViewHolder extends RecyclerView.ViewHolder {
    private final CheckedTextView nspCTV;
    private final TextView sizeTV;
    private final TextView statusTV;
    private NSPElement element;

    NspViewHolder(View itemTV) {
        super(itemTV);
        nspCTV = itemTV.findViewById(R.id.checkedCTV);
        sizeTV = itemTV.findViewById(R.id.sizeTV);
        statusTV = itemTV.findViewById(R.id.statusTV);
        nspCTV.setOnClickListener(e -> {
            nspCTV.toggle();
            element.setSelected(nspCTV.isChecked());
        });
    }

    void setData(NSPElement element) {
        this.element = element;
        nspCTV.setText(element.getFilename());
        sizeTV.setText(getCuteSize(element.getSize()));
        nspCTV.setChecked(element.isSelected());
        statusTV.setText(element.getStatus());
    }

    public NSPElement getData() {
        return element;
    }
}