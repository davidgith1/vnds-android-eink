package io.github.davidgith1.vndsandroideink;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Typeface;
import android.text.Layout;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.core.content.ContextCompat;

/**
 * A plain-text guide (a walkthrough .txt, as 3DVN reads from games/&lt;name&gt;.txt) shown full
 * screen, e-ink style: page buttons that jump instantly (no smooth scrolling), monospaced text
 * so ASCII tables line up, and it reopens where the reader left off (remembered as a character
 * offset, so it survives a font or screen change).
 */
public final class TextGuideDialog {

    private TextGuideDialog() {
    }

    public static void show(Context context, String vnKey, String title, Runnable onDismiss) {
        String text = GuideManager.loadTextGuide(context, vnKey);
        int ink = ContextCompat.getColor(context, R.color.eink_text);

        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setBackgroundColor(ContextCompat.getColor(context, R.color.eink_background));

        TextView heading = new TextView(context);
        heading.setText(title);
        heading.setTextColor(ink);
        heading.setTextSize(20);
        heading.setTypeface(heading.getTypeface(), Typeface.BOLD);
        int pad = dp(context, 16);
        heading.setPadding(pad, pad, pad, dp(context, 8));
        content.addView(heading, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        TextView body = new TextView(context);
        body.setText(text != null ? text : context.getString(R.string.guide_empty));
        body.setTextColor(ink);
        body.setTextSize(13);
        body.setTypeface(Typeface.MONOSPACE);
        body.setPadding(pad, 0, pad, pad);
        body.setTextIsSelectable(false);

        ScrollView scrollView = new ScrollView(context);
        scrollView.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scrollView.setVerticalFadingEdgeEnabled(false);
        scrollView.addView(body, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));
        content.addView(scrollView, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout buttonRow = new LinearLayout(context);
        buttonRow.setOrientation(LinearLayout.HORIZONTAL);
        TextView up = button(context, context.getString(R.string.settings_scroll_up), 26f);
        TextView close = button(context, context.getString(R.string.close), 16f);
        TextView down = button(context, context.getString(R.string.settings_scroll_down), 26f);
        up.setContentDescription(context.getString(R.string.settings_scroll_up_desc));
        down.setContentDescription(context.getString(R.string.settings_scroll_down_desc));
        for (TextView b : new TextView[]{up, close, down}) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
            lp.leftMargin = lp.rightMargin = dp(context, 4);
            buttonRow.addView(b, lp);
        }
        content.addView(buttonRow, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(context, 56)));
        EdgeToEdge.applyInsets(content);

        // A page is the visible height minus one line, so the last line stays in view as context.
        up.setOnClickListener(v -> scrollView.scrollBy(0, -(scrollView.getHeight() - body.getLineHeight())));
        down.setOnClickListener(v -> scrollView.scrollBy(0, scrollView.getHeight() - body.getLineHeight()));

        Dialog dialog = new Dialog(context, android.R.style.Theme_Black_NoTitleBar);
        dialog.setContentView(content, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        close.setOnClickListener(v -> dialog.dismiss());
        dialog.setOnDismissListener(d -> {
            Layout layout = body.getLayout();
            if (layout != null) {
                int line = layout.getLineForVertical(Math.max(0, scrollView.getScrollY() - body.getPaddingTop()));
                GuideManager.setTextPosition(context, vnKey, layout.getLineStart(line));
            }
            if (onDismiss != null) {
                onDismiss.run();
            }
        });
        int saved = GuideManager.getTextPosition(context, vnKey);
        if (saved > 0) {
            // after layout: only then do the lines have positions to scroll to
            body.post(() -> {
                Layout layout = body.getLayout();
                if (layout != null) {
                    int line = layout.getLineForOffset(Math.min(saved, body.length()));
                    scrollView.scrollTo(0, layout.getLineTop(line) + body.getPaddingTop());
                }
            });
        }
        dialog.show();
    }

    private static TextView button(Context context, String label, float size) {
        TextView button = new TextView(context);
        button.setText(label);
        button.setGravity(Gravity.CENTER);
        button.setTextColor(ContextCompat.getColorStateList(context, R.color.choice_button_text));
        button.setBackground(ContextCompat.getDrawable(context, R.drawable.bg_choice_button));
        button.setTextSize(size);
        button.setClickable(true);
        button.setFocusable(true);
        return button;
    }

    private static int dp(Context context, int value) {
        return (int) (value * context.getResources().getDisplayMetrics().density);
    }
}
