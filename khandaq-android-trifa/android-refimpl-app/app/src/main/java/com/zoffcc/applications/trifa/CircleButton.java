package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.drawable.Drawable;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.widget.ImageButton;

import androidx.core.content.ContextCompat;
import androidx.core.view.ViewCompat;

import org.khandaq.messenger.R;

import java.util.Objects;

/**
 * KHANDAQ (task 26): the microphone at the end of the field as a two-way button (docs/VIDEO-MESSAGES.md section 1): a
 * short tap switches it between the microphone and the camera, with a light haptic tick, and the choice stays on this
 * device until it is switched again. The button records what it shows (AirVoiceHold). Its label says what it records,
 * and the screen reader gets a custom action that switches it.
 */
final class CircleButton
{
    private static final String PREFS = "khandaq_circles";
    private static final String KEY_CAMERA = "button_camera";

    private CircleButton()
    {
    }

    private static SharedPreferences prefs(final Context context)
    {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** Whether the button shows the camera: a hold records a circle. */
    static boolean isCamera(final Context context)
    {
        return (context != null) && prefs(context).getBoolean(KEY_CAMERA, false);
    }

    static void setCamera(final Context context, final boolean camera)
    {
        prefs(context).edit().putBoolean(KEY_CAMERA, camera).apply();
    }

    /** The glyph of the button while it records: the microphone, or the camera's {@code video}. */
    static Drawable glyph(final Context context, final Drawable mic)
    {
        if (!isCamera(context))
        {
            return mic;
        }
        return Objects.requireNonNull(ContextCompat.getDrawable(context, R.drawable.kq_ic_video)).mutate();
    }

    /** What the button says while it records: "Record a video message" or "Record a voice message". */
    static int label(final Context context)
    {
        return isCamera(context) ? R.string.circle_record_video : R.string.circle_record_voice;
    }

    /** The custom action that switches it, in the words of what it switches to. */
    static int switchLabel(final Context context)
    {
        return isCamera(context) ? R.string.circle_switch_to_voice : R.string.circle_switch_to_video;
    }

    /**
     * Switches the button and draws it again: the tap of section 1, or the screen reader's action. {@code mic} is the
     * microphone the conversation draws.
     */
    static void toggle(final ImageButton button, final Drawable mic)
    {
        final Context context = button.getContext();
        setCamera(context, !isCamera(context));
        button.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
        show(button, mic);
    }

    /** The glyph, the label and the screen reader's action of a button that records now (not one that sends). */
    static void show(final ImageButton button, final Drawable mic)
    {
        if (ChatInputBarHelper.isSendMode(button))
        {
            return;
        }
        final Context context = button.getContext();
        button.setImageDrawable(glyph(context, mic));
        button.setContentDescription(context.getString(label(context)));
        offerSwitch(button, mic);
    }

    /** The screen reader's way to switch it (a tap that switches is no gesture of TalkBack's). */
    static void offerSwitch(final ImageButton button, final Drawable mic)
    {
        final Object before = button.getTag(R.id.circle_switch_action);
        if (before instanceof Integer)
        {
            ViewCompat.removeAccessibilityAction(button, (Integer) before);
            button.setTag(R.id.circle_switch_action, null);
        }
        if (ChatInputBarHelper.isSendMode(button))
        {
            return;
        }
        final int id = ViewCompat.addAccessibilityAction(
                button, button.getContext().getString(switchLabel(button.getContext())),
                (view, arguments) -> {
                    toggle(button, mic);
                    return true;
                });
        button.setTag(R.id.circle_switch_action, id);
    }
}
