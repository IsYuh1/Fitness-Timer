package app.workouttimer;

import android.content.res.ColorStateList;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.LinearLayout;
import android.widget.ScrollView;

final class MovementDrag {
    private final ScrollView scroll;
    private final LinearLayout list;
    private final Move move;
    private final int slop;
    private final int edge;
    private final Runnable scrollFrame = this::scrollAtEdge;
    private final int[] location = new int[2];
    private int source = -1;
    private int target = -1;
    private float downY;
    private float pointerY;
    private boolean dragging;

    MovementDrag(ScrollView scroll, LinearLayout list, Move move) {
        this.scroll = scroll;
        this.list = list;
        this.move = move;
        slop = ViewConfiguration.get(list.getContext()).getScaledTouchSlop();
        edge = Math.round(52 * list.getResources().getDisplayMetrics().density);
    }

    void bind(View handle, int index) {
        handle.setOnTouchListener((view, event) -> {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN -> {
                    source = target = index;
                    downY = pointerY = event.getRawY();
                    view.setPressed(true);
                    view.getParent().requestDisallowInterceptTouchEvent(true);
                }
                case MotionEvent.ACTION_MOVE -> {
                    if (source < 0) return true;
                    pointerY = event.getRawY();
                    if (!dragging && Math.abs(pointerY - downY) > slop) {
                        dragging = true;
                        list.getChildAt(source).setAlpha(0.56f);
                        list.postOnAnimation(scrollFrame);
                    }
                    if (dragging) updateTarget();
                }
                case MotionEvent.ACTION_UP -> {
                    if (source < 0) return true;
                    int from = source;
                    int to = target;
                    boolean wasDragging = dragging;
                    reset(view);
                    if (wasDragging && from != to) move.reorder(from, to);
                    if (!wasDragging) view.performClick();
                }
                case MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> reset(view);
            }
            return true;
        });
    }

    private void updateTarget() {
        int destination = list.getChildCount() - 1;
        for (int i = 0; i < list.getChildCount(); i++) {
            View item = list.getChildAt(i);
            item.getLocationOnScreen(location);
            if (pointerY < location[1] + item.getHeight()) {
                destination = i;
                break;
            }
        }
        if (destination == target) return;
        list.getChildAt(target).setBackgroundTintList(null);
        target = destination;
        if (source != target) {
            list.getChildAt(target).setBackgroundTintList(ColorStateList.valueOf(MainActivity.RAISED));
        }
    }

    private void scrollAtEdge() {
        if (!dragging || !list.isAttachedToWindow()) return;
        scroll.getLocationOnScreen(location);
        float top = location[1];
        float bottom = top + scroll.getHeight();
        if (pointerY < top + edge) scroll.scrollBy(0, -speed(top + edge - pointerY));
        else if (pointerY > bottom - edge) scroll.scrollBy(0, speed(pointerY - bottom + edge));
        updateTarget();
        list.postOnAnimation(scrollFrame);
    }

    private int speed(float distance) {
        return Math.max(1, Math.round(Math.min(edge, distance) / 4));
    }

    private void reset(View handle) {
        if (source >= 0) list.getChildAt(source).setAlpha(1);
        if (target >= 0) list.getChildAt(target).setBackgroundTintList(null);
        list.removeCallbacks(scrollFrame);
        source = target = -1;
        dragging = false;
        handle.setPressed(false);
        handle.getParent().requestDisallowInterceptTouchEvent(false);
    }

    @FunctionalInterface interface Move {
        void reorder(int from, int to);
    }
}
