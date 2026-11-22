package io.github.davidgith1.vndsandroideink;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Typeface;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.content.ContextCompat;

/**
 * The per-row "⋮" popup on a library entry: "Get info from VNDB" and "Visit VNDB page" -- same
 * flat, non-animated popup style as {@link LaunchChooserDialog}.
 */
public final class VnRowMenuDialog {

    public interface Listener {
        void onEditTitle();
        void onGetInfoFromVndb();
        void onVisitVndbPage();
        void onExportSaves();
        void onImportSaves();
        void onImportGuide();
        void onViewGuide();
        void onDeleteGuide();

        /** 3DVN games only (see {@link #show}'s {@code canSync}). */
        default void onSyncSaves() {
        }
    }

    private VnRowMenuDialog() {
    }

    /** @param hasGuide whether a completion guide is already imported for this VN -- "View guide"
     *                  is only shown when there's one to view. */
    public static void show(Context context, String title, boolean hasGuide, Listener listener) {
        show(context, title, hasGuide, false, listener);
    }

    public static void show(Context context, String title, boolean hasGuide, boolean canSync, Listener listener) {
        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setBackgroundResource(R.drawable.bg_menu_panel);
        int borderPad = dp(context, 2);
        content.setPadding(borderPad, borderPad, borderPad, borderPad);

        TextView titleView = new TextView(context);
        titleView.setText(title);
        titleView.setTextColor(ContextCompat.getColor(context, R.color.eink_text));
        titleView.setTextSize(16);
        titleView.setTypeface(titleView.getTypeface(), Typeface.BOLD);
        titleView.setMaxLines(2);
        int titlePad = dp(context, 16);
        titleView.setPadding(titlePad, titlePad, titlePad, dp(context, 8));
        content.addView(titleView);

        Dialog dialog = new Dialog(context, R.style.Theme_VNDSAndroidEink_FlatDialog);

        if (canSync) {
            addDivider(context, content);
            addRow(context, content, R.string.sync_saves, () -> {
                dialog.dismiss();
                listener.onSyncSaves();
            });
        }
        addDivider(context, content);
        addRow(context, content, R.string.edit_title, () -> {
            dialog.dismiss();
            listener.onEditTitle();
        });
        addDivider(context, content);
        addRow(context, content, R.string.vndb_get_info, () -> {
            dialog.dismiss();
            listener.onGetInfoFromVndb();
        });
        addDivider(context, content);
        addRow(context, content, R.string.vndb_visit_page, () -> {
            dialog.dismiss();
            listener.onVisitVndbPage();
        });
        addDivider(context, content);
        addRow(context, content, R.string.export_saves, () -> {
            dialog.dismiss();
            listener.onExportSaves();
        });
        addDivider(context, content);
        addRow(context, content, R.string.import_saves, () -> {
            dialog.dismiss();
            listener.onImportSaves();
        });
        addDivider(context, content);
        addRow(context, content, R.string.import_guide, () -> {
            dialog.dismiss();
            listener.onImportGuide();
        });
        if (hasGuide) {
            addDivider(context, content);
            addRow(context, content, R.string.view_guide, () -> {
                dialog.dismiss();
                listener.onViewGuide();
            });
            addDivider(context, content);
            addRow(context, content, R.string.delete_guide, () -> {
                dialog.dismiss();
                listener.onDeleteGuide();
            });
        }

        content.setLayoutParams(new ViewGroup.LayoutParams(dp(context, 260), ViewGroup.LayoutParams.WRAP_CONTENT));
        dialog.setContentView(content);
        dialog.show();
    }

    private static void addRow(Context context, LinearLayout content, int textRes, Runnable onClick) {
        TextView row = new TextView(context);
        row.setText(textRes);
        row.setTextColor(ContextCompat.getColor(context, R.color.eink_text));
        row.setTextSize(16);
        row.setBackgroundResource(R.drawable.bg_library_item);
        row.setClickable(true);
        row.setFocusable(true);
        int pad = dp(context, 16);
        row.setPadding(pad, pad, pad, pad);
        row.setOnClickListener(v -> onClick.run());
        content.addView(row, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
    }

    private static void addDivider(Context context, LinearLayout content) {
        View divider = new View(context);
        divider.setBackgroundColor(ContextCompat.getColor(context, R.color.eink_divider));
        content.addView(divider, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(context, 1)));
    }

    private static int dp(Context context, int value) {
        return (int) (value * context.getResources().getDisplayMetrics().density);
    }
}
