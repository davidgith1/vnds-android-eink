package io.github.davidgith1.vndsandroideink;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.content.ContextCompat;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

import io.github.davidgith1.vndsandroideink.vn3d.Vn3dSync;

/**
 * Sync a 3DVN game's saves with a game-sync FTP server on the home network (the same server
 * and files the 3DS / Wii U / PC versions use). Flat, animation-free like the app's other
 * dialogs: enter the server's address, Check, then see each slot as newer here / newer on the
 * server / only on one side and choose Pull, Push or Newest of each.
 */
public final class SyncSavesDialog {

    private SyncSavesDialog() {
    }

    public static void show(Context context, String game, Runnable onSynced) {
        if (context instanceof android.app.Activity) {
            Vn3dSync.askLocalNetwork((android.app.Activity) context);
        }
        Handler main = new Handler(Looper.getMainLooper());
        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setBackgroundResource(R.drawable.bg_menu_panel);
        int pad = dp(context, 20);
        content.setPadding(pad, pad, pad, pad);
        int text = ContextCompat.getColor(context, R.color.eink_text);

        TextView title = new TextView(context);
        title.setText(R.string.sync_saves);
        title.setTextColor(text);
        title.setTextSize(18);
        title.setTypeface(title.getTypeface(), Typeface.BOLD);
        content.addView(title);

        EditText address = new EditText(context);
        address.setHint(R.string.sync_address_hint);
        address.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        address.setSingleLine(true);
        address.setText(Vn3dSync.savedAddress(context));
        address.setTextColor(text);
        address.setHintTextColor(text);
        LinearLayout.LayoutParams fill = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        fill.topMargin = dp(context, 12);
        content.addView(address, fill);

        TextView autoToggle = flatButton(context, "");
        Runnable showAuto = () -> autoToggle.setText(context.getString(R.string.sync_auto,
                context.getString(Vn3dSync.autoSyncSetting(context) ? R.string.on : R.string.off)));
        showAuto.run();
        autoToggle.setOnClickListener(v -> {
            Vn3dSync.setAutoSync(context, !Vn3dSync.autoSyncSetting(context));
            showAuto.run();
        });
        LinearLayout.LayoutParams autoLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        autoLp.topMargin = dp(context, 8);
        content.addView(autoToggle, autoLp);

        TextView status = new TextView(context);
        status.setTextColor(text);
        status.setTextSize(14);
        status.setTypeface(Typeface.MONOSPACE);
        status.setText(R.string.sync_explain);
        LinearLayout.LayoutParams statusLp = new LinearLayout.LayoutParams(fill);
        statusLp.topMargin = dp(context, 12);
        content.addView(status, statusLp);

        LinearLayout choices = new LinearLayout(context);
        choices.setOrientation(LinearLayout.VERTICAL);
        choices.setVisibility(View.GONE);
        content.addView(choices, new LinearLayout.LayoutParams(fill));
        TextView pull = flatButton(context, context.getString(R.string.sync_pull));
        TextView push = flatButton(context, context.getString(R.string.sync_push));
        TextView newest = flatButton(context, context.getString(R.string.sync_newest));
        for (TextView button : new TextView[]{pull, push, newest}) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(fill);
            lp.topMargin = dp(context, 8);
            choices.addView(button, lp);
        }

        LinearLayout buttonRow = new LinearLayout(context);
        buttonRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(fill);
        rowLp.topMargin = dp(context, 16);
        content.addView(buttonRow, rowLp);
        TextView close = flatButton(context, context.getString(R.string.close));
        TextView check = flatButton(context, context.getString(R.string.sync_check));
        LinearLayout.LayoutParams half = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        half.rightMargin = dp(context, 8);
        buttonRow.addView(close, half);
        buttonRow.addView(check, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        Dialog dialog = new Dialog(context, R.style.Theme_VNDSAndroidEink_FlatDialog);
        content.setLayoutParams(new ViewGroup.LayoutParams(dp(context, 320), ViewGroup.LayoutParams.WRAP_CONTENT));
        dialog.setContentView(content);

        final Vn3dSync.Server[] server = new Vn3dSync.Server[1];
        final List<?>[] found = new List<?>[1];

        close.setOnClickListener(v -> dialog.dismiss());
        check.setOnClickListener(v -> {
            server[0] = Vn3dSync.server(context, address.getText().toString());
            status.setText(R.string.sync_connecting);
            choices.setVisibility(View.GONE);
            check.setEnabled(false);
            new Thread(() -> {
                String message;
                List<Vn3dSync.Item> items = null;
                try {
                    items = Vn3dSync.scan(context, server[0], game);
                    message = describe(context, items);
                } catch (Exception e) {
                    message = context.getString(R.string.sync_failed, e.getMessage());
                }
                List<Vn3dSync.Item> result = items;
                String shown = message;
                main.post(() -> {
                    check.setEnabled(true);
                    status.setText(shown);
                    found[0] = result;
                    if (result != null) {
                        int pullCount = 0, pushCount = 0;
                        for (Vn3dSync.Item item : result) {
                            if (item.status == Vn3dSync.Status.SAME) {
                                continue;
                            }
                            pullCount += item.status != Vn3dSync.Status.LOCAL_ONLY ? 1 : 0;
                            pushCount += item.status != Vn3dSync.Status.REMOTE_ONLY ? 1 : 0;
                        }
                        pull.setText(context.getString(R.string.sync_pull) + " (" + pullCount + ")");
                        push.setText(context.getString(R.string.sync_push) + " (" + pushCount + ")");
                        Vn3dSync.Mode suggested = Vn3dSync.suggestion(result);
                        pull.setSelected(suggested == Vn3dSync.Mode.PULL);
                        push.setSelected(suggested == Vn3dSync.Mode.PUSH);
                        newest.setSelected(suggested == Vn3dSync.Mode.NEWEST);
                        choices.setVisibility(View.VISIBLE);
                    }
                });
            }).start();
        });

        View.OnClickListener applier = v -> {
            @SuppressWarnings("unchecked")
            List<Vn3dSync.Item> items = (List<Vn3dSync.Item>) found[0];
            if (items == null) {
                return;
            }
            Vn3dSync.Mode mode = v == pull ? Vn3dSync.Mode.PULL : v == push ? Vn3dSync.Mode.PUSH : Vn3dSync.Mode.NEWEST;
            choices.setVisibility(View.GONE);
            status.setText(R.string.sync_working);
            new Thread(() -> {
                String message;
                try {
                    message = Vn3dSync.apply(context, server[0], game, items, mode);
                } catch (Exception e) {
                    message = context.getString(R.string.sync_failed, e.getMessage());
                }
                String shown = message;
                main.post(() -> {
                    status.setText(shown);
                    found[0] = null;
                    if (onSynced != null) {
                        onSynced.run();
                    }
                });
            }).start();
        };
        pull.setOnClickListener(applier);
        push.setOnClickListener(applier);
        newest.setOnClickListener(applier);

        dialog.show();
    }

    private static String describe(Context context, List<Vn3dSync.Item> items) {
        if (items.isEmpty()) {
            return context.getString(R.string.sync_nothing);
        }
        SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault());
        StringBuilder out = new StringBuilder(String.format(Locale.ROOT, "%-4s %-11s %-11s", "Slot", "Here", "Server"));
        for (Vn3dSync.Item item : items) {
            String here = item.localTime > 0 ? format.format(new Date(item.localTime * 1000)) : "-";
            String there = item.remoteTime > 0 ? format.format(new Date(item.remoteTime * 1000)) : "-";
            String slot = item.slot == SaveManager.SLOT_RESUME ? "Res." : String.valueOf(item.slot);
            out.append(String.format(Locale.ROOT, "\n%-4s %-11s %-11s %s", slot, here, there,
                    context.getString(statusText(item.status))));
        }
        return out.toString();
    }

    private static int statusText(Vn3dSync.Status status) {
        switch (status) {
            case LOCAL_NEWER: return R.string.sync_newer_here;
            case REMOTE_NEWER: return R.string.sync_newer_server;
            case LOCAL_ONLY: return R.string.sync_only_here;
            case REMOTE_ONLY: return R.string.sync_only_server;
            default: return R.string.sync_same;
        }
    }

    private static TextView flatButton(Context context, String label) {
        TextView button = new TextView(context);
        button.setText(label);
        button.setGravity(Gravity.CENTER);
        button.setTextColor(ContextCompat.getColorStateList(context, R.color.choice_button_text));
        button.setBackground(ContextCompat.getDrawable(context, R.drawable.bg_choice_button));
        button.setTextSize(15);
        int pad = dp(context, 10);
        button.setPadding(pad, pad, pad, pad);
        button.setClickable(true);
        button.setFocusable(true);
        return button;
    }

    private static int dp(Context context, int value) {
        return (int) (value * context.getResources().getDisplayMetrics().density);
    }
}
