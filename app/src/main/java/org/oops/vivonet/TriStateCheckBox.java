package org.oops.vivonet;

import android.content.Context;
import android.os.Build;
import android.util.AttributeSet;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.CheckBox;

/** CheckBox with an extra partial (indeterminate) state. */
public final class TriStateCheckBox extends CheckBox {

    private static final int[] STATE_PARTIAL = {R.attr.state_partial};

    private boolean partial;

    public TriStateCheckBox(Context context) {
        this(context, null);
    }

    public TriStateCheckBox(Context context, AttributeSet attrs) {
        this(context, attrs, android.R.attr.checkboxStyle);
    }

    public TriStateCheckBox(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    public void setPartial(boolean partial) {
        if (this.partial == partial) return;
        this.partial = partial;
        refreshDrawableState();
        if (isShown()) {
            sendAccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED);
        }
    }

    @Override
    protected int[] onCreateDrawableState(int extraSpace) {
        int[] states = super.onCreateDrawableState(extraSpace + 1);
        if (partial) mergeDrawableStates(states, STATE_PARTIAL);
        return states;
    }

    @Override
    public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        if (!partial) return;
        String description = getContext().getString(R.string.partially_selected);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            info.setStateDescription(description);
        } else {
            CharSequence text = getText();
            info.setText(text == null ? description : text + ", " + description);
        }
    }
}
