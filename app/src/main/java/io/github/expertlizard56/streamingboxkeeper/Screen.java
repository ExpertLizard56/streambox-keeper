package io.github.expertlizard56.streamingboxkeeper;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

/**
 * The one look of the app's own pages (like Apps To Keep Updated): a dark page, a title and a line under it, then
 * cards, each a title, a detail and maybe a status, that light up with a white edge when chosen with the remote. A card
 * can have a switch, or be a step that needs doing (its status in yellow). start, the cards, then settle.
 */
final class Screen {

    /** The colour of a card's status line, and of one that needs doing. */
    static final int STATUS = 0xFF8AB4F8;
    private static final int TODO = 0xFFFDD663;

    interface Flip {
        void to(boolean on);
    }

    private final Activity activity;
    final LinearLayout column;
    private TextView about;
    /** The card chosen before the page was drawn again. */
    private Object chosen;

    Screen(Activity activity) {
        this.activity = activity;
        ScrollView scroll = new ScrollView(activity);
        scroll.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[] {0xFF161B22, 0xFF0B0E12}));
        column = new LinearLayout(activity);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setPadding(dp(64), dp(40), dp(64), dp(40));
        scroll.addView(column);
        activity.setContentView(scroll);
    }

    /** Clears the page and puts the title and the line under it. */
    void start(String title, CharSequence about) {
        View focus = column.getFocusedChild();
        if (focus != null) chosen = focus.getTag();
        column.removeAllViews();
        TextView t = text(title, 34, Color.WHITE);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        column.addView(t);
        this.about = text(about, 16, 0x99FFFFFF);
        this.about.setPadding(0, dp(6), 0, dp(24));
        column.addView(this.about);
    }

    /** Changes the line under the title. */
    void about(CharSequence line) {
        about.setText(line);
    }

    /** The next settle goes to the top. */
    void toTop() {
        chosen = null;
    }

    /** When the cards are in: back to the card chosen before, else the first that can be. */
    void settle() {
        View first = null;
        for (int i = 0; i < column.getChildCount(); i++) {
            View card = column.getChildAt(i);
            if (!card.isFocusable()) continue;
            if (first == null) first = card;
            if (chosen != null && chosen.equals(card.getTag())) {
                card.requestFocus();
                return;
            }
        }
        if (first != null) first.requestFocus();
    }

    /** A card; with onClick it can be chosen. Returns it. */
    View card(CharSequence title, CharSequence detail, CharSequence status, View.OnClickListener onClick) {
        return card(title, detail, status, STATUS, onClick);
    }

    /** A step that needs doing; action says what OK does. */
    void todo(CharSequence title, CharSequence detail, CharSequence action, View.OnClickListener onClick) {
        card(title, detail, action, TODO, onClick);
    }

    /** Changes the status line of a card that has one. */
    static void say(View card, CharSequence status) {
        LinearLayout words = (LinearLayout) card;
        ((TextView) words.getChildAt(words.getChildCount() - 1)).setText(status);
    }

    /** A card with a switch, which OK flips. */
    void toggle(CharSequence title, CharSequence detail, CharSequence status, boolean on, Flip flip) {
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout words = new LinearLayout(activity);
        words.setOrientation(LinearLayout.VERTICAL);
        fill(words, title, detail, status, STATUS);
        row.addView(words, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        Switch toggle = new Switch(activity);
        toggle.setChecked(on);
        toggle.setFocusable(false);
        toggle.setClickable(false);
        LinearLayout.LayoutParams end = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        end.leftMargin = dp(24);
        row.addView(toggle, end);
        add(row, title, v -> {
            toggle.setChecked(!toggle.isChecked());
            flip.to(toggle.isChecked());
        });
    }

    private View card(CharSequence title, CharSequence detail, CharSequence status, int statusColor,
            View.OnClickListener onClick) {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.VERTICAL);
        fill(row, title, detail, status, statusColor);
        add(row, title, onClick);
        return row;
    }

    private void fill(LinearLayout words, CharSequence title, CharSequence detail, CharSequence status, int statusColor) {
        words.addView(text(title, 22, Color.WHITE));
        if (detail != null) words.addView(text(detail, 15, 0x99FFFFFF));
        if (status != null) words.addView(text(status, 15, statusColor));
    }

    private void add(LinearLayout row, CharSequence title, View.OnClickListener onClick) {
        row.setTag(title.toString());
        row.setPadding(dp(24), dp(16), dp(24), dp(16));
        if (onClick != null) {
            row.setFocusable(true);
            row.setOnClickListener(onClick);
            row.setBackground(chosenEdge());
        } else {
            GradientDrawable plain = new GradientDrawable();
            plain.setCornerRadius(dp(16));
            plain.setColor(0xFF1C222B);
            row.setBackground(plain);
        }
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        size.bottomMargin = dp(12);
        column.addView(row, size);
    }

    /** Text size in pixels, for a symbol drawn into text (InputKey.label). */
    float px(int sp) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, activity.getResources().getDisplayMetrics());
    }

    private StateListDrawable chosenEdge() {
        GradientDrawable focused = new GradientDrawable();
        focused.setCornerRadius(dp(16));
        focused.setColor(0xFF2A3340);
        focused.setStroke(dp(3), Color.WHITE);
        GradientDrawable normal = new GradientDrawable();
        normal.setCornerRadius(dp(16));
        normal.setColor(0xFF263040);
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[] {android.R.attr.state_focused}, focused);
        states.addState(new int[0], normal);
        return states;
    }

    private TextView text(CharSequence s, int sp, int color) {
        TextView t = new TextView(activity);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        return t;
    }

    private int dp(int v) {
        return Math.round(v * activity.getResources().getDisplayMetrics().density);
    }
}
