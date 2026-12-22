package com.zoffcc.applications.trifa;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.ShapeDrawable;
import android.graphics.drawable.shapes.OvalShape;
import android.util.TypedValue;
import android.text.Editable;
import android.text.NoCopySpan;
import android.text.Spannable;
import android.text.Spanned;
import android.text.TextWatcher;
import android.text.style.DynamicDrawableSpan;
import android.view.InputDevice;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import android.view.View;
import android.widget.ImageButton;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.appcompat.widget.AppCompatEditText;

import org.khandaq.messenger.R;

/**
 * Telegram-style chat input: attach | field | emoji | mic/send (animated).
 */
final class ChatInputBarHelper
{
    /** Attach / emoji / send icons in the chat input bar (matches mic ~24dp). */
    static final int CHAT_INPUT_ICON_DP = 26;

    private static final int TAG_MIC_SEND_MODE = R.id.khandaq_mic_send_mode;
    private static final long MIC_SEND_ANIM_MS = 180L;

    private ChatInputBarHelper()
    {
    }

    /**
     * Send button glyph: a white paper plane on a brand-green circle.
     *
     * KHANDAQ (18.08): iOS draws "paperplane.circle.fill" in #029B7D (Figma). Android used a bare
     * Material send arrow tinted grey, so the same button looked different on the two platforms.
     * Building it as a LayerDrawable keeps the circle tied to the icon, so swapping mic <-> send
     * does not leave a green circle behind the microphone.
     */
    static Drawable makeCircularSendIcon(final Context context)
    {
        final int sizePx = dpToPx(context, CHAT_INPUT_ICON_DP);
        final ShapeDrawable circle = new ShapeDrawable(new OvalShape());
        circle.getPaint().setColor(context.getResources().getColor(R.color.khandaq_teal));
        circle.setIntrinsicWidth(sizePx);
        circle.setIntrinsicHeight(sizePx);

        final Drawable glyph = new com.mikepenz.iconics.IconicsDrawable(context).
                icon(com.mikepenz.google_material_typeface_library.GoogleMaterial.Icon.gmd_send).
                color(Color.WHITE).
                sizeDp(CHAT_INPUT_ICON_DP - 12);

        final LayerDrawable layered = new LayerDrawable(new Drawable[]{circle, glyph});
        final int inset = dpToPx(context, 6);
        layered.setLayerInset(1, inset, inset, inset, inset);
        return layered;
    }

    private static int dpToPx(final Context context, final int dp)
    {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, dp,
                                               context.getResources().getDisplayMetrics());
    }

    // The chat activities open with SOFT_INPUT_STATE_HIDDEN while the input field is
    // pre-focused, so a tap does not change focus and some IMEs (Yandex keyboard on
    // Android 16) never show up. Ask the IME explicitly on every tap.
    static void ensureImeOpensOnTap(final TextView inputField)
    {
        if (inputField == null)
        {
            return;
        }

        // KHANDAQ (paste fix): use a NON-consuming touch listener instead of an OnClickListener.
        // setOnClickListener makes the field clickable and swallows the tap as a click, so the
        // framework's insertion/paste floating toolbar never appears (tap-to-paste was dead).
        // A touch listener that returns false still lets the Editor show the caret + Paste bubble,
        // while we opportunistically ask the IME to open (Yandex-on-A16 workaround preserved).
        inputField.setOnTouchListener(new View.OnTouchListener()
        {
            @Override
            public boolean onTouch(View v, android.view.MotionEvent event)
            {
                if (event.getActionMasked() == android.view.MotionEvent.ACTION_UP)
                {
                    try
                    {
                        final android.view.inputmethod.InputMethodManager imm =
                                (android.view.inputmethod.InputMethodManager) v.getContext().
                                        getSystemService(android.content.Context.INPUT_METHOD_SERVICE);
                        if (imm != null)
                        {
                            imm.showSoftInput(v, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
                        }
                    }
                    catch (Exception ignored)
                    {
                    }
                }
                return false; // never consume — let the Editor handle selection/caret/paste
            }
        });
    }

    /**
     * The longest text with which the input field keeps EmojiCompat on and the pictures of the emoji set
     * (keepEmojiCompatToShortTexts).
     */
    static final int EMOJI_COMPAT_UP_TO = 1024;

    /**
     * KHANDAQ (inbox #31, 28.11): the mark of an input field's text that is longer than EMOJI_COMPAT_UP_TO. Such a
     * text holds none of the set's pictures: KhandaqGoogleEmojiProvider puts none on it. A picture is a span that
     * changes the layout (DynamicDrawableSpan), and the field's layout (DynamicLayout) lays out the paragraph of
     * each such span again, twice, whenever an edit moves it: one char typed before 1500 pictures in one paragraph
     * of 9000 chars kept the main thread for 155 s, and deleting all of that draft for 29 s. Without them an edit
     * lays out its own paragraph only; the system font draws the emoji until the text is short again.
     */
    private static final class LongText implements NoCopySpan
    {
        private static final LongText MARK = new LongText();

        private LongText()
        {
        }
    }

    /** Whether {@code text} is the long text of an input field, which is to hold none of the set's pictures. */
    static boolean isLongFieldText(final Spanned text)
    {
        return text != null && text.getSpanStart(LongText.MARK) >= 0;
    }

    /** Marks the text of an input field as long (LongText) and takes the set's pictures off it, or unmarks it. */
    private static void markLongText(final Spannable text)
    {
        if (text == null)
        {
            return;
        }
        final boolean isLong = text.length() > EMOJI_COMPAT_UP_TO;
        if (isLong == isLongFieldText(text))
        {
            return;
        }
        if (!isLong)
        {
            // EmojiEditText puts the pictures back on the whole text, short now, right after this.
            text.removeSpan(LongText.MARK);
            return;
        }
        text.setSpan(LongText.MARK, 0, 0, Spanned.SPAN_INCLUSIVE_INCLUSIVE);
        for (final DynamicDrawableSpan span : text.getSpans(0, text.length(), DynamicDrawableSpan.class))
        {
            if (KhandaqGoogleEmojiProvider.isSetPicture(span))
            {
                text.removeSpan(span);
            }
        }
    }

    /**
     * KHANDAQ (inbox #20, 27.11): EmojiCompat (androidx.emoji2, which AppCompatEditText turns on) is off in the
     * input field while it holds a long text. For each typed char it looks for emoji where the text changed and
     * then tells the field's layout that all of the text changed (SpannableBuilder.endBatchEdit), so the layout
     * laid all of it out again: with a long draft, every key took that long on the main thread. It goes off before
     * a long text comes in and on again once the text is short. Only an emoji that the system font does not have
     * waits for a short text.
     * <p>
     * KHANDAQ (inbox #31, 28.11): the set's pictures are off with it (LongText).
     */
    static void keepEmojiCompatToShortTexts(final AppCompatEditText inputField)
    {
        if (inputField == null)
        {
            return;
        }
        if (inputField.length() > EMOJI_COMPAT_UP_TO)
        {
            inputField.setEmojiCompatEnabled(false);
        }
        markLongText(inputField.getText());
        inputField.addTextChangedListener(new TextWatcher()
        {
            @Override
            public void beforeTextChanged(final CharSequence text, final int start, final int count, final int after)
            {
                // Before the change: EmojiCompat's own watcher is the field's first, and it looks at the change.
                if (text.length() - count + after > EMOJI_COMPAT_UP_TO && inputField.isEmojiCompatEnabled())
                {
                    inputField.setEmojiCompatEnabled(false);
                }
            }

            @Override
            public void onTextChanged(final CharSequence text, final int start, final int before, final int count)
            {
                // Before EmojiEditText puts the set's pictures on the change: the field's watchers hear of a change
                // first, and then the field itself (TextView.handleTextChanged).
                if (text instanceof Spannable)
                {
                    markLongText((Spannable) text);
                }
            }

            @Override
            public void afterTextChanged(final Editable text)
            {
                // On again, it looks for the emoji of the whole text, short now.
                if (text.length() <= EMOJI_COMPAT_UP_TO && !inputField.isEmojiCompatEnabled())
                {
                    turnEmojiCompatOn(inputField);
                }
            }
        });
    }

    private static void turnEmojiCompatOn(final AppCompatEditText inputField)
    {
        try
        {
            inputField.setEmojiCompatEnabled(true);
        }
        catch (IllegalStateException notSetUp)
        {
            // AppCompat asks EmojiCompat for its state when it turns it on, and that throws where EmojiCompat is not
            // set up. EmojiCompatInitializer sets it up as the app starts; where it has not, the field is on
            // already and EmojiCompat's watcher leaves the text alone, as it does with EmojiCompat off.
        }
    }

    /**
     * Whether an Enter key event should send the message instead of reaching the input field.
     *
     * KHANDAQ (QA 02.10): the chat activities treated every Enter as "send", so on Samsung Keyboard
     * (which delivers its Enter key as a KEYCODE_ENTER event rather than committing a line break)
     * a message could not be split into lines at all. The field is multi-line, so the soft keyboard
     * shows a newline key and that is what it must do. Enter still sends from a physical keyboard,
     * and an explicit IME action ("Send" key, FLAG_EDITOR_ACTION) still sends; Shift+Enter is a
     * line break everywhere.
     */
    static boolean isSendKeyEvent(final KeyEvent event)
    {
        if (event == null || event.getAction() != KeyEvent.ACTION_DOWN)
        {
            return false;
        }

        final InputDevice device = event.getDevice();
        final boolean physicalKeyboard = device != null && !device.isVirtual()
                                         && device.getKeyboardType() == InputDevice.KEYBOARD_TYPE_ALPHABETIC;
        return isSendKey(event.getKeyCode(), event.isShiftPressed(), event.getFlags(), event.getDeviceId(),
                         physicalKeyboard);
    }

    /**
     * Whether a key event sends the message: a send key ({@link #isSendKeyEvent}) while the chat's input field has the
     * focus. {@code field} is the field whose text the chat sends.
     *
     * KHANDAQ (accessibility A-09, WCAG 2.1.1, 22.12.2026): the chats of a person, of a group and of an old conference
     * sent on every Enter of a hardware keyboard, whatever had the focus, so no other control of the chat could be
     * pressed from a keyboard. Enter on any other view (the microphone, Attach, the header, a bubble, Retry, Read
     * more) is that view's now, and presses it.
     */
    static boolean sendsFromField(final KeyEvent event, @Nullable final View focused, @Nullable final View field)
    {
        return (field != null) && (focused == field) && isSendKeyEvent(event);
    }

    /** The decision behind {@link #isSendKeyEvent}, on plain values so it can be unit tested. */
    static boolean isSendKey(final int keyCode, final boolean shiftPressed, final int flags, final int deviceId,
                             final boolean physicalKeyboard)
    {
        if (keyCode != KeyEvent.KEYCODE_ENTER && keyCode != KeyEvent.KEYCODE_NUMPAD_ENTER)
        {
            return false;
        }

        if (shiftPressed)
        {
            return false;
        }

        if ((flags & KeyEvent.FLAG_EDITOR_ACTION) != 0)
        {
            return true;
        }

        if ((flags & KeyEvent.FLAG_SOFT_KEYBOARD) != 0 || deviceId == KeyCharacterMap.VIRTUAL_KEYBOARD)
        {
            return false;
        }

        return physicalKeyboard;
    }

    static void setupAttachButton(final ImageButton attachButton,
                                  final Drawable attachIcon,
                                  final View.OnClickListener attachClickListener)
    {
        if (attachButton == null)
        {
            return;
        }

        attachButton.setImageDrawable(attachIcon);
        attachButton.setOnClickListener(attachClickListener);
    }

    static void bindMicSendTextWatcher(final TextView inputField,
                                       final ImageButton micSendButton,
                                       final Drawable micIcon,
                                       final Drawable sendIcon)
    {
        if (inputField == null || micSendButton == null)
        {
            return;
        }

        final TextWatcher watcher = new TextWatcher()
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
                updateMicSendIcon(micSendButton, micIcon, sendIcon, showsSend(s));
                // KHANDAQ (01.12.2026, inbox #104): typed on a keyboard on the screen, which is no touch of the chat's.
                AirUnreadMark.personAtWork();
            }
        };

        inputField.addTextChangedListener(watcher);
        updateMicSendIcon(micSendButton, micIcon, sendIcon, showsSend(inputField.getText()));
    }

    /**
     * KHANDAQ (task 24): the button sends (or saves) what the field holds; an edit of a caption is saved empty too, and
     * the caption then goes, so the button saves it rather than record a voice note.
     */
    static boolean showsSend(@Nullable final CharSequence fieldText)
    {
        return HelperGeneric.has_sendable_chat_text(fieldText) || ChatReplyPreviewController.isCaptionEditActive();
    }

    static boolean isSendMode(final ImageButton micSendButton)
    {
        return Boolean.TRUE.equals(micSendButton.getTag(TAG_MIC_SEND_MODE));
    }

    static void resetMicSendIcon(final ImageButton micSendButton, final Drawable micIcon)
    {
        if (micSendButton == null)
        {
            return;
        }

        micSendButton.animate().cancel();
        micSendButton.setScaleX(1f);
        micSendButton.setScaleY(1f);
        micSendButton.setAlpha(1f);
        micSendButton.setTag(TAG_MIC_SEND_MODE, Boolean.FALSE);
        applyIconTint(micSendButton, false);
        applyPlate(micSendButton, false);
        // KHANDAQ (task 26): the microphone or the camera, as the button was switched (CircleButton).
        CircleButton.show(micSendButton, micIcon);
        micSendButton.setColorFilter(null);
    }

    /// Send mode paints itself; mic mode keeps the input-bar icon tint.
    private static void applyIconTint(final ImageButton button, final boolean sendMode)
    {
        if (button == null)
        {
            return;
        }

        if (sendMode)
        {
            androidx.core.widget.ImageViewCompat.setImageTintList(button, null);
        }
        else
        {
            // KHANDAQ (redesign, stage 2): the one-to-one chat puts its design-system tint on the button.
            final Object airTint = button.getTag(R.id.air_mic_tint);
            androidx.core.widget.ImageViewCompat.setImageTintList(button,
                    airTint instanceof android.content.res.ColorStateList
                    ? (android.content.res.ColorStateList) airTint
                    : android.content.res.ColorStateList.valueOf(
                            button.getResources().getColor(R.color.tg_chat_input_icon)));
        }
    }

    /// KHANDAQ (task 42, compact composer): the tint and the plate of the button as it stands now (isSendMode).
    static void applyLook(final ImageButton button)
    {
        if (button != null)
        {
            final boolean sendMode = isSendMode(button);
            applyIconTint(button, sendMode);
            applyPlate(button, sendMode);
        }
    }

    /// KHANDAQ (task 42, compact composer): in the design's composer (R.id.air_mic_plate) the microphone is a bare
    /// glyph and Send stands on the round plate of the action colour; the plate turns with the glyph.
    private static void applyPlate(final ImageButton button, final boolean sendMode)
    {
        if (Boolean.TRUE.equals(button.getTag(R.id.air_mic_plate)))
        {
            button.setBackgroundResource(sendMode ? AirChatPanel.SEND_PLATE : AirChatPanel.MIC_PLATE);
            // A new plate starts in the item its list picks for no state (Send's: the disabled one, kqSunken) and
            // fades out of it into the button's state. View.setBackground gives it the state before it becomes its
            // callback, so that fade schedules no frame, and the disabled item stayed drawn over the action colour,
            // under the on-accent glyph (window 42c, 22.12.2026). Attaching a button jumps the plates it has; this
            // one turns on a button already on the screen.
            final Drawable plate = button.getBackground();
            if (plate != null)
            {
                plate.jumpToCurrentState();
            }
        }
    }

    static void updateMicSendIcon(final ImageButton button,
                                  final Drawable micDrawable,
                                  final Drawable sendDrawable,
                                  final boolean showSend)
    {
        if (button == null)
        {
            return;
        }

        final boolean currentSend = Boolean.TRUE.equals(button.getTag(TAG_MIC_SEND_MODE));
        if (currentSend == showSend)
        {
            return;
        }

        button.setTag(TAG_MIC_SEND_MODE, showSend);
        // KHANDAQ (redesign, E13): TalkBack hears what a tap does now, in groups as in a conversation.
        // KHANDAQ (task 26): while it records, what it records (CircleButton).
        button.setContentDescription(button.getContext().getString(
                showSend ? R.string.air_compose_send : CircleButton.label(button.getContext())));
        CircleButton.offerSwitch(button, micDrawable);
        button.animate().cancel();

        // KHANDAQ (redesign, stage 2): with animations removed in the system settings the icon just swaps.
        if (AirUi.reducedMotion())
        {
            button.setScaleX(1f);
            button.setScaleY(1f);
            button.setAlpha(1f);
            applyIconTint(button, showSend);
            applyPlate(button, showSend);
            button.setImageDrawable(showSend ? sendDrawable : CircleButton.glyph(button.getContext(), micDrawable));
            return;
        }

        button.animate()
                .scaleX(0.35f)
                .scaleY(0.35f)
                .alpha(0f)
                .setDuration(MIC_SEND_ANIM_MS / 2)
                .withEndAction(() -> {
                    // The XML puts app:tint on this button for the grey microphone. The send icon
                    // brings its own colours (white plane on a green circle), and leaving the tint on
                    // flattened it into a plain grey disc — clear it in send mode, restore for the mic.
                    applyIconTint(button, showSend);
                    applyPlate(button, showSend);
                    button.setImageDrawable(showSend ? sendDrawable
                                                     : CircleButton.glyph(button.getContext(), micDrawable));
                    button.animate()
                            .scaleX(1f)
                            .scaleY(1f)
                            .alpha(1f)
                            .setDuration(MIC_SEND_ANIM_MS / 2)
                            .start();
                })
                .start();
    }
}
