/**
 * [TRIfA], Java part of Tox Reference Implementation for Android
 * Copyright (C) 2017 Zoff <zoff@zoff.cc>
 * <p>
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU General Public License
 * version 2 as published by the Free Software Foundation.
 * <p>
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License
 * along with this program; if not, write to the
 * Free Software Foundation, Inc., 51 Franklin Street, Fifth Floor,
 * Boston, MA  02110-1301, USA.
 */

package com.luseen.autolinklibrary;


import com.zoffcc.applications.trifa.KqType;
import com.zoffcc.applications.trifa.TextFormatOnWords;
import com.zoffcc.applications.trifa.WebAddress;


import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Color;
import android.text.Selection;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.TextUtils;
import android.text.style.BackgroundColorSpan;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.LinkedList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import androidx.annotation.ColorInt;
import androidx.annotation.FloatRange;
import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;

import static com.zoffcc.applications.trifa.TRIFAGlobals.MESSAGE_LETTER_SPACING;
import static com.zoffcc.applications.trifa.TRIFAGlobals.MESSAGE_LINE_SPACING_MULTIPLIER;

public class EmojiTextViewLinks extends com.vanniktech.emoji.EmojiTextView implements TextFormatOnWords.Inks
{
    private static final String TAG = "trifa.EmojiTextV";

    private static final int MIN_PHONE_NUMBER_LENGTH = 8;
    private static final int DEFAULT_COLOR = Color.RED;

    private AutoLinkOnClickListener autoLinkOnClickListener;
    private AutoLinkMode[] autoLinkModes;
    private String customRegex;

    private boolean isUnderLineEnabled = false;

    // KHANDAQ: LinkTouchMovementMethod consumes the touch stream on a Spannable TextView and
    // swallows long-press (message selection) on long, text-filled bubbles. Track whether the
    // last text actually had tappable links so we install the movement method only when needed.
    private boolean lastTextHadLinks = false;

    // KHANDAQ (owner task 1, copy link): a long press, on a link too, opens the menu of the message. The movement
    // method clicks the link under the finger when it lifts whatever came before, so after a long press the lift
    // reaches it as a cancel: the link does not open over the menu.
    private boolean longPressed = false;

    private int mentionModeColor = DEFAULT_COLOR;
    private int hashtagModeColor = DEFAULT_COLOR;
    private int urlModeColor = DEFAULT_COLOR;
    private int phoneModeColor = DEFAULT_COLOR;
    private int emailModeColor = DEFAULT_COLOR;
    private int customModeColor = DEFAULT_COLOR;
    private int defaultSelectedColor = Color.LTGRAY;

    /**
     * KHANDAQ (X-6, docs/TEXT-FORMATTING.md, MSG-32): the next words set are those of a message, formatted as the
     * choice of Settings > Chats says (formatNextWords), with these mentions; then neither. Words set otherwise (a name,
     * a file's, a system line) are never formatted.
     */
    private boolean formatNext = false;
    @Nullable
    private List<int[]> formatMentions = null;
    /** The bubble's meta colour and its plate, for a quote line and for code (setFormatInks); 0 for none. */
    private int formatMeta = 0;
    private int formatPlate = 0;

    public EmojiTextViewLinks(Context context, AttributeSet attrs)
    {
        super(context, attrs);
        initChatTypography(context);
    }

    public EmojiTextViewLinks(Context context)
    {
        super(context);
        initChatTypography(context);
    }

    private void initChatTypography(Context context)
    {
        // KHANDAQ (task 16): the face of people's words from the app's own fonts, chosen by the script of the
        // text (KqType); it asked the Google Fonts provider for Inter here, blocking up to 500 ms without a cache.
        KqType.apply(this, KqType.REGULAR);

        setLineSpacing(0, MESSAGE_LINE_SPACING_MULTIPLIER);
        setLetterSpacing(MESSAGE_LETTER_SPACING);

        final float density = context.getResources().getDisplayMetrics().density;
        final int padH = (int) (10 * density);
        final int padV = (int) (7 * density);
        setPadding(Math.max(getPaddingLeft(), padH), Math.max(getPaddingTop(), padV),
                   Math.max(getPaddingRight(), padH), Math.max(getPaddingBottom(), padV));
    }

    @Override
    public void setHighlightColor(int color)
    {
        super.setHighlightColor(Color.TRANSPARENT);
    }

    /**
     * KHANDAQ (inbox #20, 27.11): the size of the emoji pictures of the texts set from now on, without setting the
     * current text again. EmojiTextView.setEmojiSize(int) did, and that searched all of it for emoji and laid it
     * out anew for nothing: EmojiTextView.setText keeps the pictures the text has, so the current ones kept their
     * size either way.
     */
    public void applyEmojiSize(final int pixels)
    {
        setEmojiSize(pixels, false);
    }

    /**
     * KHANDAQ (X-6, docs/TEXT-FORMATTING.md): the next words given to setAutoLinkText or setAutoLinkTextHighlight are
     * the words of a message, a caption or a long text: formatted as Settings > Chats says, quote lines drawn under
     * every choice; {@code mentions} are the ones it holds ([start, end) in UTF-16 units), never marks.
     */
    public void formatNextWords(@Nullable final List<int[]> mentions)
    {
        formatNext = true;
        formatMentions = mentions;
    }

    /** KHANDAQ (X-6): the bubble's meta colour (a quote line) and plate (the ground of code); 0 for none. */
    public void setFormatInks(final int meta, final int plate)
    {
        formatMeta = meta;
        formatPlate = plate;
        invalidate();
    }

    @Override
    public int formatInk()
    {
        return getCurrentTextColor();
    }

    @Override
    public int formatMeta()
    {
        return formatMeta;
    }

    @Override
    public int formatPlate()
    {
        return formatPlate;
    }

    public void setAutoLinkText(String text)
    {
        Spannable spannableString = makeSpannableString(text);
        // KHANDAQ (inbox #20, 27.11): a text with links is set as a Spannable. TextView.setMovementMethod sets a
        // text that is not one again, and each setting searched the whole text for emoji and laid it out anew: a
        // long bubble with links took two of them here. A text without links is set as before.
        setText(spannableString, lastTextHadLinks ? BufferType.SPANNABLE : BufferType.NORMAL);
        // KHANDAQ: install the link movement method ONLY when the text has tappable links;
        // on plain text it swallows long-press (message selection) — the cause of long
        // incoming bubbles not being selectable.
        setMovementMethod(lastTextHadLinks ? new LinkTouchMovementMethod() : null);
    }

    /**
     * Build a spannable String for use in highlighting text colors
     *
     * @param tv              The TextView to operate on
     * @param textToHighlight The text / query that determines what to highlight
     * @param ignoreCase      Whether or not to ignore case. If true, will ignore and "test" will have
     *                        the same return as "TEST". If false, will return an item as highlighted
     *                        only if it matches it case specficic.
     * @param highlightColor  The highlight color to use. IE {@link Color#YELLOW} || {@link Color#BLUE}
     * @param colorAlpha      Alpha to adjust how transparent the color is. 1.0 means it looks exactly
     *                        as it should normally where as 0.0 means it is completely transparent and
     *                        see-through. 0.5 means it is 50% transparent. Useful for darker colors
     */
    SpannableString buildHighlightString(TextView tv, String textToHighlight, boolean ignoreCase, @ColorInt int highlightColor, @FloatRange(from = 0.0, to = 1.0) float colorAlpha)
    {
        String originalText = tv.getText().toString();

        SpannableString spannableString = (SpannableString) (tv.getText());
        if (TextUtils.isEmpty(originalText) || TextUtils.isEmpty(textToHighlight))
        {
            return spannableString;
        }
        String lowercaseOriginalString = originalText.toLowerCase();
        String lowercaseTextToHighlight = textToHighlight.toLowerCase();
        if (colorAlpha < 1)
        {
            highlightColor = ColorUtils.setAlphaComponent(highlightColor, ((int) (255 * colorAlpha)));
        }

        //Search for all occurrences of the keyword in the string
        int indexOfKeyword = (ignoreCase) ? lowercaseOriginalString.indexOf(
                lowercaseTextToHighlight) : originalText.indexOf(textToHighlight);

        while (indexOfKeyword != -1)
        {
            //Create a background color span on the keyword
            spannableString.setSpan(new BackgroundColorSpan(highlightColor), indexOfKeyword,
                                    indexOfKeyword + (textToHighlight.length()), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);

            //Get the next index of the keyword
            indexOfKeyword = (ignoreCase) ? lowercaseOriginalString.indexOf(lowercaseTextToHighlight, (indexOfKeyword) +
                                                                                                      textToHighlight.length()) : originalText.indexOf(
                    textToHighlight, (indexOfKeyword) + textToHighlight.length());
        }
        return spannableString;
    }

    // TextView.onTouchEvent still clicks: only the lift after a long press reaches it as a cancel.
    @SuppressLint("ClickableViewAccessibility")
    @Override
    public boolean onTouchEvent(MotionEvent event)
    {
        final int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN)
        {
            longPressed = false;
        }
        else if (action == MotionEvent.ACTION_UP && longPressed)
        {
            final MotionEvent cancel = MotionEvent.obtain(event);
            cancel.setAction(MotionEvent.ACTION_CANCEL);
            try
            {
                return super.onTouchEvent(cancel);
            }
            finally
            {
                cancel.recycle();
            }
        }
        return super.onTouchEvent(event);
    }

    @Override
    public boolean performLongClick()
    {
        final boolean handled = super.performLongClick();
        longPressed |= handled;
        return handled;
    }

    /**
     * KHANDAQ (owner task 1, copy link): the pattern this view finds the words of {@code mode} with (the library's,
     * {@code customRegex} for MODE_CUSTOM), so Copy link of a message's menu finds its links as the bubble shows them.
     * A web address is found by WebAddress, not by a pattern.
     */
    public static String regexOf(final AutoLinkMode mode, @Nullable final String customRegex)
    {
        return Utils.getRegexByAutoLinkMode(mode, customRegex);
    }

    /**
     * KHANDAQ (owner task 1, copy link): the words of the link the finger is on while this text is held down, as
     * this view matched them; null off a link. LinkTouchMovementMethod selects the link it presses from the touch
     * down until the finger lifts or leaves it, so a long press on a link still finds it when the menu opens.
     */
    @Nullable
    public String pressedLinkText()
    {
        final CharSequence shown = getText();
        if (!isPressed() || !(shown instanceof Spanned))
        {
            return null;
        }
        final int start = Selection.getSelectionStart(shown);
        final int end = Selection.getSelectionEnd(shown);
        if (start < 0 || end <= start || end > shown.length())
        {
            return null;
        }
        return shown.subSequence(start, end).toString();
    }

    public void setAutoLinkTextHighlight(String text, String highlight_text)
    {
        Spannable spannableString = makeSpannableString(text);
        setText(spannableString, BufferType.SPANNABLE);
        buildHighlightString(this, highlight_text, true, Color.YELLOW, 1.0F);
        // KHANDAQ: see setAutoLinkText — only install the movement method when links exist.
        setMovementMethod(lastTextHadLinks ? new LinkTouchMovementMethod() : null);
    }

    private Spannable makeSpannableString(String text)
    {
        final boolean format = formatNext;
        final List<int[]> mentions = formatMentions;
        formatNext = false;
        formatMentions = null;
        // KHANDAQ (task 16): the runs another of the faces chosen for message text draws carry a span of it, on
        // Android 8 and 9, and with the system's Latin on every version (KqType.messageScripted).
        final CharSequence scripted = KqType.messageScripted(getContext(), text, KqType.REGULAR);
        List<AutoLinkItem> autoLinkItems = matchedRanges(text);
        lastTextHadLinks = !autoLinkItems.isEmpty();
        // KHANDAQ (X-6, docs/TEXT-FORMATTING.md): the spans of the formatting before the links, so that a link keeps
        // its colour over a quote line; the marks Hide the marks leaves out go after them, and every span moves along.
        SpannableStringBuilder styled = null;
        if (format && text != null)
        {
            final List<int[]> addresses = new ArrayList<>();
            for (final AutoLinkItem item : autoLinkItems)
            {
                if (item.getAutoLinkMode() == AutoLinkMode.MODE_URL)
                {
                    addresses.add(new int[]{item.getStartPoint(), item.getEndPoint()});
                }
            }
            styled = TextFormatOnWords.styled(getContext(), scripted, text, addresses, mentions, this);
        }
        final Spannable spannableString = styled != null ? styled : new SpannableString(scripted);

        for (final AutoLinkItem autoLinkItem : autoLinkItems)
        {
            final AutoLinkMode mode = autoLinkItem.getAutoLinkMode();
            int currentColor = getColorByMode(mode);
            // KHANDAQ (01.12.2026, #102): a link is underlined, a mention is not.
            final boolean underlined = isUnderLineEnabled && mode != AutoLinkMode.MODE_MENTION;

            TouchableSpan clickableSpan = new TouchableSpan(currentColor, defaultSelectedColor, underlined)
            {
                private boolean pressed;

                @Override
                void setPressed(final boolean isSelected)
                {
                    super.setPressed(isSelected);
                    pressed = isSelected;
                }

                /**
                 * KHANDAQ (MSG-17, 10.12.2026): drawn in the inks the view has when it draws, as a link of the system
                 * is (URLSpan, in the view's link colour), not in those it had when the link was made. The caption of
                 * a file is set before its entry gives it the inks of its bubble (AirFileEntry), so its links stood in
                 * the red this view starts with, not underlined, beside the links of a text.
                 */
                @Override
                public void updateDrawState(final TextPaint ds)
                {
                    super.updateDrawState(ds);
                    ds.setColor(pressed ? defaultSelectedColor : getColorByMode(mode));
                    ds.setUnderlineText(isUnderLineEnabled && mode != AutoLinkMode.MODE_MENTION);
                }

                @Override
                public void onClick(View widget)
                {
                    if (autoLinkOnClickListener != null)
                    {
                        autoLinkOnClickListener.onAutoLinkTextClick(autoLinkItem.getAutoLinkMode(),
                                                                    autoLinkItem.getMatchedText());
                    }
                }
            };

            spannableString.setSpan(clickableSpan, autoLinkItem.getStartPoint(), autoLinkItem.getEndPoint(),
                                    Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        if (styled != null)
        {
            TextFormatOnWords.dropHidden(styled);
        }

        return spannableString;
    }

    private List<AutoLinkItem> matchedRanges(String text)
    {

        List<AutoLinkItem> autoLinkItems = new LinkedList<>();

        if (autoLinkModes == null)
        {
            autoLinkModes = new AutoLinkMode[]{AutoLinkMode.MODE_URL};
            // throw new NullPointerException("Please add at least one mode");
        }

        for (AutoLinkMode anAutoLinkMode : autoLinkModes)
        {
            if (anAutoLinkMode == AutoLinkMode.MODE_URL)
            {
                // KHANDAQ (links in the words, 0.2.99): the address alone, without the space or the sign before it,
                // which opened with it, and with all of it up to the signs of the sentence (WebAddress).
                for (final int[] address : WebAddress.find(text))
                {
                    autoLinkItems.add(new AutoLinkItem(address[0], address[1],
                                                       text.substring(address[0], address[1]), anAutoLinkMode));
                }
                continue;
            }
            String regex = Utils.getRegexByAutoLinkMode(anAutoLinkMode, customRegex);
            Pattern pattern = Pattern.compile(regex);
            Matcher matcher = pattern.matcher(text);

            if (anAutoLinkMode == AutoLinkMode.MODE_PHONE)
            {
                while (matcher.find())
                {
                    if (matcher.group().length() > MIN_PHONE_NUMBER_LENGTH)
                    {
                        autoLinkItems.add(
                                new AutoLinkItem(matcher.start(), matcher.end(), matcher.group(), anAutoLinkMode));
                    }
                }
            }
            else
            {
                while (matcher.find())
                {
                    autoLinkItems.add(
                            new AutoLinkItem(matcher.start(), matcher.end(), matcher.group(), anAutoLinkMode));
                }
            }
        }

        return autoLinkItems;
    }

    private int getColorByMode(AutoLinkMode autoLinkMode)
    {
        switch (autoLinkMode)
        {
            case MODE_HASHTAG:
                return hashtagModeColor;
            case MODE_MENTION:
                return mentionModeColor;
            case MODE_URL:
                return urlModeColor;
            case MODE_PHONE:
                return phoneModeColor;
            case MODE_EMAIL:
                return emailModeColor;
            case MODE_CUSTOM:
                return customModeColor;
            default:
                return DEFAULT_COLOR;
        }
    }

    public void setMentionModeColor(@ColorInt int mentionModeColor)
    {
        this.mentionModeColor = mentionModeColor;
    }

    public void setHashtagModeColor(@ColorInt int hashtagModeColor)
    {
        this.hashtagModeColor = hashtagModeColor;
    }

    public void setUrlModeColor(@ColorInt int urlModeColor)
    {
        this.urlModeColor = urlModeColor;
    }

    public void setPhoneModeColor(@ColorInt int phoneModeColor)
    {
        this.phoneModeColor = phoneModeColor;
    }

    public void setEmailModeColor(@ColorInt int emailModeColor)
    {
        this.emailModeColor = emailModeColor;
    }

    public void setCustomModeColor(@ColorInt int customModeColor)
    {
        this.customModeColor = customModeColor;
    }

    public void setSelectedStateColor(@ColorInt int defaultSelectedColor)
    {
        this.defaultSelectedColor = defaultSelectedColor;
    }

    public void addAutoLinkMode(AutoLinkMode... autoLinkModes)
    {
        this.autoLinkModes = autoLinkModes;
    }

    public void setCustomRegex(String regex)
    {
        this.customRegex = regex;
    }

    public void setAutoLinkOnClickListener(AutoLinkOnClickListener autoLinkOnClickListener)
    {
        this.autoLinkOnClickListener = autoLinkOnClickListener;
    }

    public void enableUnderLine()
    {
        isUnderLineEnabled = true;
    }
}
