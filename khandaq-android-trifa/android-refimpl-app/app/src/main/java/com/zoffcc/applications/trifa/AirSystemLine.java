package com.zoffcc.applications.trifa;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.Layout;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.style.BackgroundColorSpan;
import android.text.style.CharacterStyle;
import android.text.style.UpdateAppearance;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.accessibility.AccessibilityEvent;
import android.widget.Button;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.res.ResourcesCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;
import androidx.customview.widget.ExploreByTouchHelper;

import org.khandaq.messenger.R;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * KHANDAQ (owner, 30.11.2026): the members a service line of a group names (GroupSystemLine), as a tap on the author
 * of an entry has them: each name in the member's tone and a step bolder than the line, and a tap on it opens the
 * member through the holder's own tap ({@link MemberTap}), with the rights the author's tap has. A name without a key
 * (a line stored before, a member the group did not give a key for) and our own name are words of the line.
 *
 * <p>The line is words only (NAMES.md 6, audit A-1): no link, no movement method, no parser on it. A tap is matched to
 * the names by where their words are laid out ({@link NameButtons}), so nothing else in the line can be tapped.
 *
 * <p>TalkBack: the row speaks the line, as every entry speaks itself; each name that opens a member is a button of its
 * own over its words, "Open menu for Amina". The text itself says nothing more, so the line is not read twice.
 */
final class AirSystemLine
{
    private AirSystemLine()
    {
    }

    /** What a tap on a member's name does: the holder's tap on an author, with the member's key in the group. */
    interface MemberTap
    {
        void open(View from, String key);
    }

    /** How the names are drawn and said: the tone of a key, the bolder face of a name, the words of its button. */
    interface Style
    {
        int colorOf(String key);

        @Nullable
        Typeface faceOf(String name);

        String buttonLabel(String name);
    }

    static Style style(final Context context)
    {
        return new Style()
        {
            @Override
            public int colorOf(final String key)
            {
                return AirUi.toneColor(context, AirModel.Tone.index(key));
            }

            @Nullable
            @Override
            public Typeface faceOf(final String name)
            {
                try
                {
                    return ResourcesCompat.getFont(context, hasArabic(name) ? R.font.ibm_plex_sans_arabic_medium
                                                                            : R.font.ibm_plex_sans_medium);
                }
                catch (Exception e)
                {
                    return null;
                }
            }

            @Override
            public String buttonLabel(final String name)
            {
                // KHANDAQ (UX-1): the name isolated in our words (docs/NAMES.md §6.2).
                return context.getString(R.string.group_sys_open_member_menu, NameRules.isolate(name));
            }
        };
    }

    /** The members of {@code line} whose names open them: those with a key, never our own. */
    static List<GroupSystemLine.Name> tappable(@Nullable final GroupSystemLine.Rendered line,
                                               @Nullable final String selfKey)
    {
        if (line == null)
        {
            return Collections.emptyList();
        }
        final List<GroupSystemLine.Name> names = new ArrayList<>(line.names.size());
        for (final GroupSystemLine.Name name : line.names)
        {
            if (name.end > name.start && name.end <= line.text.length()
                && GroupSystemLine.opensMember(name.key, selfKey))
            {
                names.add(name);
            }
        }
        return names;
    }

    /**
     * The line as the text shows it: each name that opens a member in their tone and a step bolder; every other name
     * plain words. {@code query}, the chat's search, is marked as in any other entry.
     */
    static SpannableString spans(final GroupSystemLine.Rendered line, final List<GroupSystemLine.Name> tappable,
                                 final Style style, @Nullable final String query)
    {
        final SpannableString text = new SpannableString(line.text);
        for (final GroupSystemLine.Name name : tappable)
        {
            text.setSpan(new NameSpan(name.key, style.colorOf(name.key)), name.start, name.end,
                         Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            final Typeface face = style.faceOf(name.fullName);
            if (face != null)
            {
                text.setSpan(new AirAdapter.FaceSpan(face), name.start, name.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
        markQuery(text, query);
        return text;
    }

    /**
     * Puts {@code line} in {@code text} with its names ({@link #spans}), their taps and their buttons for TalkBack. A
     * line without a name that opens a member is plain words: no taps, no buttons, the touch the entry's text's.
     */
    static void bind(final TextView text, @Nullable final GroupSystemLine.Rendered line, @Nullable final String selfKey,
                     final Style style, @Nullable final MemberTap tap, @Nullable final String query)
    {
        final GroupSystemLine.Rendered shown = line != null ? line : GroupSystemLine.Rendered.plain("");
        final List<GroupSystemLine.Name> names = tap == null ? Collections.<GroupSystemLine.Name>emptyList()
                                                             : tappable(shown, selfKey);
        // Never a link: the movement method an entry's text had with its links goes (it also makes the text
        // focusable and clickable again, so that is set after it).
        text.setMovementMethod(null);
        text.setText(spans(shown, names, style, query), TextView.BufferType.SPANNABLE);
        // As the text of any entry (GroupMentionHelper.bindMessageText): the touch is the text's, and the holder
        // hands a long press on it to the entry.
        text.setOnClickListener(null);
        text.setClickable(true);
        text.setLongClickable(true);
        if (names.isEmpty())
        {
            clear(text);
            return;
        }
        NameButtons buttons = buttonsOf(text);
        if (buttons == null)
        {
            buttons = new NameButtons(text);
            text.setTag(R.id.air_system_line_buttons, buttons);
        }
        buttons.set(names, style, tap);
        ViewCompat.setAccessibilityDelegate(text, buttons);
        text.setOnHoverListener((v, event) -> {
            final NameButtons own = buttonsOf(text);
            return own != null && own.dispatchHoverEvent(event);
        });
        text.setOnTouchListener((v, event) -> {
            final NameButtons own = buttonsOf(text);
            return own != null && own.onTouch(event);
        });
    }

    /** A text that showed a service line becomes an entry's text again: no taps or buttons of names over it. */
    static void clear(final TextView text)
    {
        if (buttonsOf(text) == null)
        {
            return;
        }
        text.setTag(R.id.air_system_line_buttons, null);
        ViewCompat.setAccessibilityDelegate(text, null);
        text.setOnHoverListener(null);
        text.setOnTouchListener(null);
    }

    @Nullable
    static NameButtons buttonsOf(final View text)
    {
        final Object tag = text.getTag(R.id.air_system_line_buttons);
        return tag instanceof NameButtons ? (NameButtons) tag : null;
    }

    static boolean hasArabic(@Nullable final String name)
    {
        if (name == null)
        {
            return false;
        }
        for (int i = 0; i < name.length(); )
        {
            final int c = name.codePointAt(i);
            if (Character.UnicodeScript.of(c) == Character.UnicodeScript.ARABIC)
            {
                return true;
            }
            i += Character.charCount(c);
        }
        return false;
    }

    /** The chat's search in the line, as EmojiTextViewLinks marks it in the other entries; in a forwarded line too. */
    static void markQuery(final SpannableString text, @Nullable final String query)
    {
        if (query == null || query.isEmpty())
        {
            return;
        }
        final String haystack = text.toString().toLowerCase(Locale.ROOT);
        final String needle = query.toLowerCase(Locale.ROOT);
        if (haystack.length() != text.length())
        {
            // A letter whose small form is longer would move every match: nothing is marked, not the wrong words.
            return;
        }
        int at = haystack.indexOf(needle);
        while (at >= 0)
        {
            text.setSpan(new BackgroundColorSpan(Color.YELLOW), at, at + needle.length(),
                         Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            at = haystack.indexOf(needle, at + needle.length());
        }
    }

    /** A member's name: their tone, no underline. Not a link: the tap is matched by {@link NameButtons}. */
    static final class NameSpan extends CharacterStyle implements UpdateAppearance
    {
        final String key;
        private final int color;

        NameSpan(final String key, final int color)
        {
            this.key = key;
            this.color = color;
        }

        @Override
        public void updateDrawState(@NonNull final TextPaint paint)
        {
            paint.setColor(color);
            paint.setUnderlineText(false);
        }
    }

    /**
     * The names that open members: a tap on the words of one, and for TalkBack a button of its own over them. A
     * touch elsewhere in the line, a long press and a drag are the text's, as on any entry.
     */
    static final class NameButtons extends ExploreByTouchHelper
    {
        private final TextView host;
        private final int slop;
        private List<GroupSystemLine.Name> names = Collections.emptyList();
        @Nullable
        private Style style;
        @Nullable
        private MemberTap tap;
        private int pressed = INVALID_ID;
        private float downX;
        private float downY;

        NameButtons(final TextView host)
        {
            super(host);
            this.host = host;
            this.slop = ViewConfiguration.get(host.getContext()).getScaledTouchSlop();
        }

        void set(final List<GroupSystemLine.Name> names, final Style style, @Nullable final MemberTap tap)
        {
            this.names = new ArrayList<>(names);
            this.style = style;
            this.tap = tap;
            this.pressed = INVALID_ID;
            invalidateRoot();
        }

        int count()
        {
            return names.size();
        }

        /**
         * A tap on a name opens its member: down and up on its words, within the touch slop and short of a long press.
         * Never takes the touch, so the text's own handling (the long press the holder hands to the entry) goes on.
         */
        boolean onTouch(final MotionEvent event)
        {
            switch (event.getActionMasked())
            {
                case MotionEvent.ACTION_DOWN:
                    pressed = getVirtualViewAt(event.getX(), event.getY());
                    downX = event.getX();
                    downY = event.getY();
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (Math.abs(event.getX() - downX) > slop || Math.abs(event.getY() - downY) > slop)
                    {
                        pressed = INVALID_ID;
                    }
                    break;
                case MotionEvent.ACTION_UP:
                    final int id = pressed;
                    pressed = INVALID_ID;
                    if (id != INVALID_ID
                        && event.getEventTime() - event.getDownTime() < ViewConfiguration.getLongPressTimeout()
                        && getVirtualViewAt(event.getX(), event.getY()) == id)
                    {
                        open(id);
                    }
                    break;
                case MotionEvent.ACTION_CANCEL:
                    pressed = INVALID_ID;
                    break;
                default:
                    break;
            }
            return false;
        }

        private boolean open(final int id)
        {
            if (id < 0 || id >= names.size() || tap == null)
            {
                return false;
            }
            tap.open(host, names.get(id).key);
            return true;
        }

        @Override
        protected int getVirtualViewAt(final float x, final float y)
        {
            final Rect box = new Rect();
            for (int i = 0; i < names.size(); i++)
            {
                if (boundsOf(i, box) && box.contains((int) x, (int) y))
                {
                    return i;
                }
            }
            return INVALID_ID;
        }

        @Override
        protected void getVisibleVirtualViews(final List<Integer> ids)
        {
            for (int i = 0; i < names.size(); i++)
            {
                ids.add(i);
            }
        }

        @Override
        protected void onPopulateNodeForHost(@NonNull final AccessibilityNodeInfoCompat node)
        {
            // The row says the line; the text holds only the buttons of its names.
            node.setText(null);
            node.setContentDescription(null);
            node.setFocusable(false);
            node.removeAction(AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_FOCUS);
            node.setLongClickable(false);
            node.removeAction(AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_LONG_CLICK);
            node.setClickable(false);
            node.removeAction(AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_CLICK);
        }

        @Override
        protected void onPopulateNodeForVirtualView(final int id, @NonNull final AccessibilityNodeInfoCompat node)
        {
            final Rect box = new Rect();
            if (id < 0 || id >= names.size() || style == null)
            {
                // A name gone since TalkBack asked: an empty node, as the helper wants one.
                node.setContentDescription("");
                node.setBoundsInParent(box);
                return;
            }
            node.setContentDescription(style.buttonLabel(names.get(id).fullName));
            node.setClassName(Button.class.getName());
            node.addAction(AccessibilityNodeInfoCompat.ACTION_CLICK);
            node.setClickable(true);
            boundsOf(id, box);
            node.setBoundsInParent(box);
        }

        @Override
        protected boolean onPerformActionForVirtualView(final int id, final int action,
                                                        @Nullable final Bundle arguments)
        {
            if (action != AccessibilityNodeInfoCompat.ACTION_CLICK || !open(id))
            {
                return false;
            }
            sendEventForVirtualView(id, AccessibilityEvent.TYPE_VIEW_CLICKED);
            return true;
        }

        /** The box of a name's words in the text, through its lines and directions; false while it is not laid out. */
        private boolean boundsOf(final int id, final Rect out)
        {
            out.setEmpty();
            final Layout layout = host.getLayout();
            if (layout == null || id < 0 || id >= names.size())
            {
                return false;
            }
            final GroupSystemLine.Name name = names.get(id);
            final int length = layout.getText().length();
            if (name.start >= length)
            {
                return false;
            }
            final Path path = new Path();
            layout.getSelectionPath(name.start, Math.min(name.end, length), path);
            final RectF box = new RectF();
            path.computeBounds(box, true);
            if (box.isEmpty())
            {
                return false;
            }
            final int left = host.getTotalPaddingLeft() - host.getScrollX();
            final int top = host.getTotalPaddingTop() - host.getScrollY();
            out.set(left + (int) Math.floor(box.left), top + (int) Math.floor(box.top),
                    left + (int) Math.ceil(box.right), top + (int) Math.ceil(box.bottom));
            return true;
        }
    }
}
