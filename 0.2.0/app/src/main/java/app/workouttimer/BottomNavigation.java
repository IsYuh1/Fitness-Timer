package app.workouttimer;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.function.IntConsumer;

final class BottomNavigation extends LinearLayout {
    private static final String[] LABELS = {"今日训练", "预设训练", "历史训练", "导出数据"};
    private final LinearLayout[] items = new LinearLayout[LABELS.length];
    private final TabIcon[] icons = new TabIcon[LABELS.length];
    private final TextView[] labels = new TextView[LABELS.length];

    BottomNavigation(Context context, IntConsumer navigate) {
        super(context);
        setOrientation(HORIZONTAL);
        setBaselineAligned(false);
        setPadding(dp(8), dp(4), dp(8), dp(6));
        setBackgroundColor(0xff181f18);
        for (int i = 0; i < LABELS.length; i++) {
            int index = i;
            LinearLayout item = new LinearLayout(context);
            item.setOrientation(VERTICAL);
            item.setGravity(Gravity.TOP | Gravity.CENTER_HORIZONTAL);
            item.setPadding(dp(2), dp(7), dp(2), dp(5));
            item.setMinimumHeight(dp(57));
            item.setContentDescription(LABELS[i]);
            item.setFocusable(true);
            item.setOnClickListener(view -> navigate.accept(index));

            TabIcon icon = new TabIcon(context, i, MainActivity.MUTED);
            LayoutParams iconParams = new LayoutParams(dp(22), dp(22));
            iconParams.gravity = Gravity.CENTER_HORIZONTAL;
            item.addView(icon, iconParams);

            TextView label = new TextView(context);
            label.setText(LABELS[i]);
            label.setTextSize(11);
            label.setGravity(Gravity.TOP | Gravity.CENTER_HORIZONTAL);
            label.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);
            label.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            label.setMaxLines(2);
            label.setEllipsize(TextUtils.TruncateAt.END);
            label.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            LayoutParams labelParams = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
            labelParams.topMargin = dp(4);
            item.addView(label, labelParams);

            LayoutParams itemParams = new LayoutParams(0, LayoutParams.MATCH_PARENT, 1);
            itemParams.setMargins(dp(2), 0, dp(2), 0);
            addView(item, itemParams);
            items[i] = item;
            icons[i] = icon;
            labels[i] = label;
        }
    }

    void select(int index) {
        for (int i = 0; i < LABELS.length; i++) {
            boolean selected = i == index;
            int color = selected ? MainActivity.ACCENT : MainActivity.MUTED;
            items[i].setSelected(selected);
            items[i].setBackground(new RippleDrawable(ColorStateList.valueOf(0x25ffffff),
                    shape(selected ? MainActivity.RAISED : Color.TRANSPARENT), shape(Color.WHITE)));
            icons[i].setTint(color);
            labels[i].setTextColor(color);
        }
    }

    private GradientDrawable shape(int fill) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(fill);
        shape.setCornerRadius(dp(17));
        return shape;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
