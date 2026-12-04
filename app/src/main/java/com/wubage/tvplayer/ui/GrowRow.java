package com.wubage.tvplayer.ui;

import android.content.Context;
import android.graphics.Rect;
import android.util.AttributeSet;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.wubage.tvplayer.R;

/**
 * 可展开的列表行：未选中时标题单行省略；被选中或获得焦点后标题自动换成多行，完整显示。
 * AbsListView 在选中项变化时会调用子视图 setSelected()，焦点变化走 onFocusChanged()，两条路径都会触发。
 */
public class GrowRow extends LinearLayout {
    private int expandLines = 6;
    private TextView title, sub;

    public GrowRow(Context c) { super(c); }
    public GrowRow(Context c, AttributeSet a) { super(c, a); }

    public void setExpandLines(int n) { expandLines = n; apply(); }

    @Override protected void onFinishInflate() {
        super.onFinishInflate();
        title = findViewById(R.id.title);
        sub = findViewById(R.id.sub);
        apply();
    }

    @Override public void setSelected(boolean s) { super.setSelected(s); apply(); }

    @Override protected void onFocusChanged(boolean gainFocus, int direction, Rect previouslyFocusedRect) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect);
        apply();
    }

    void apply() {
        if (title == null) return;
        boolean open = isSelected() || hasFocus();
        int lines = open ? expandLines : 1;
        int subLines = open ? 2 : 1;
        if (title.getMaxLines() == lines && (sub == null || sub.getMaxLines() == subLines)) return;
        title.setMaxLines(lines);
        if (sub != null) sub.setMaxLines(subLines);
        requestLayout();
    }
}
