package com.zoffcc.applications.trifa;

import android.content.Context;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageButton;

import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.appcompat.widget.TooltipCompat;

import org.khandaq.messenger.R;

/**
 * KHANDAQ (redesign v2, shared): the kit's search field (.query, air_query_field.xml) for every screen that searches
 * a list: the search glyph, the words and the X that clears them, on field-fill at the radius query-android. It only
 * draws the field and clears it: what the words find stays the screen's, which listens to {@link #input} as before.
 * <p>
 * The X shows while there are words and keeps its room while there are none, so the words do not move under the
 * finger; a tap on it empties the words (the screen's own listener then shows the whole list) and gives the focus
 * back to them. TalkBack reads the hint as the field's name and the X as "Clear".
 */
final class AirQueryField
{
    /** The pill; its layout params are the screen's. */
    final View root;
    final EditText input;
    final ImageButton clear;
    /** KHANDAQ (redesign v2, C02): the screen's glyph at the end while there are no words; null in a field without. */
    @Nullable
    final ImageButton action;
    /** A glyph of the screen's is set ({@link #action(int, int, Runnable)}). */
    private boolean acts = false;

    private AirQueryField(final View root, final EditText input, final ImageButton clear,
                          @Nullable final ImageButton action)
    {
        this.root = root;
        this.input = input;
        this.clear = clear;
        this.action = action;
    }

    /** A new field, for a screen built in code, in the palette of {@code themed}; {@code hint} names it. */
    static AirQueryField inflate(final Context themed, @StringRes final int hint)
    {
        final AirQueryField field = bind(LayoutInflater.from(themed).inflate(R.layout.air_query_field, null, false));
        field.input.setHint(hint);
        return field;
    }

    /** The field of a layout that includes air_query_field.xml ({@code root} its air_query): wires its X. */
    static AirQueryField bind(@NonNull final View root)
    {
        final AirQueryField field = new AirQueryField(root, root.findViewById(R.id.air_query_input),
                                                      root.findViewById(R.id.air_query_clear),
                                                      root.findViewById(R.id.air_query_action));
        field.input.addTextChangedListener(new TextWatcher()
        {
            @Override
            public void beforeTextChanged(final CharSequence s, final int start, final int count, final int after)
            {
            }

            @Override
            public void onTextChanged(final CharSequence s, final int start, final int before, final int count)
            {
            }

            @Override
            public void afterTextChanged(final Editable s)
            {
                field.showClear();
            }
        });
        field.clear.setOnClickListener(v -> {
            field.input.setText("");
            field.input.requestFocus();
        });
        field.showClear();
        wholeHint(field.input);
        return field;
    }

    /**
     * KHANDAQ (redesign v2, DIFFS.md W3, main 17.12.2026): the hint of a search field stands whole while the field is
     * empty, on as many lines as its words need with the phone's largest text, broken between words as the kit's
     * ("Find a chat or paste" / "an ID"); it was cut inside a word with an ellipsis. The words typed keep the one line
     * that scrolls sideways, as before.
     */
    static void wholeHint(@NonNull final EditText input)
    {
        input.setHyphenationFrequency(android.text.Layout.HYPHENATION_FREQUENCY_NONE);
        final int[] shown = {-1};
        final Runnable follow = () -> {
            final int empty = input.length() == 0 ? 1 : 0;
            if (empty == shown[0])
            {
                return;
            }
            shown[0] = empty;
            input.setHorizontallyScrolling(empty == 0);
            input.setMaxLines(empty == 1 ? Integer.MAX_VALUE : 1);
        };
        input.addTextChangedListener(new TextWatcher()
        {
            @Override
            public void beforeTextChanged(final CharSequence s, final int start, final int count, final int after)
            {
            }

            @Override
            public void onTextChanged(final CharSequence s, final int start, final int before, final int count)
            {
            }

            @Override
            public void afterTextChanged(final Editable s)
            {
                follow.run();
            }
        });
        follow.run();
    }

    /**
     * KHANDAQ (redesign v2, C02): a glyph of the screen's at the end of the field while it holds no words, a target of
     * 48 named {@code label} (the chat list's Scan QR, the kit's QR at the end of its search); the X takes its place
     * while there are words. Without one the X keeps its room while there are none, as before.
     */
    AirQueryField action(@DrawableRes final int glyph, @StringRes final int label, final Runnable onTap)
    {
        if (action == null)
        {
            return this;
        }
        action.setImageResource(glyph);
        final CharSequence words = action.getContext().getString(label);
        action.setContentDescription(words);
        TooltipCompat.setTooltipText(action, words);
        action.setOnClickListener(v -> onTap.run());
        acts = true;
        showClear();
        return this;
    }

    private void showClear()
    {
        final boolean words = input.length() > 0;
        if (acts && action != null)
        {
            clear.setVisibility(words ? View.VISIBLE : View.GONE);
            action.setVisibility(words ? View.GONE : View.VISIBLE);
            return;
        }
        clear.setVisibility(words ? View.VISIBLE : View.INVISIBLE);
    }
}
