package com.zoffcc.applications.trifa;

import android.app.NotificationManager;
import android.content.Context;
import android.media.Ringtone;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.widget.LinearLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.preference.PreferenceManager;

import org.khandaq.messenger.R;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;

/**
 * KHANDAQ (sounds v2, 30.11): Settings > Sounds > Sound set (docs/SOUNDS.md, rule 9). The sets in their order, the
 * chosen one marked; a sound set in the phone's settings for the message channel stands first, marked, until a set is
 * picked over it. Tapping a set picks it and plays its notification once; tapping the chosen set plays it again.
 * Leaving the screen stops a preview that still plays. The preview plays as the notification would, with
 * USAGE_NOTIFICATION, also when "Sounds in chat" is off: the person asked for it.
 * <p>
 * KHANDAQ (accessibility A-20, 22.12.2026; docs/PARITY-settings.md, Appearance, "Where the focus stays"): a pick draws
 * the rows again; the focus stays on the set picked (AirFocusKeep), also as the phone's sound leaves the list.
 */
public final class AirSoundSetActivity extends AirScreenActivity
{
    private static final String TAG = "trifa.SoundSetScreen";
    /** KHANDAQ (accessibility A-20): the keys of the rows (AirFocusKeep): the phone's sound, a set's (setKey). */
    private static final String KEY_PHONE = "sound:phone";

    @Nullable
    private Ringtone preview = null;

    @Override
    protected int screenTitle()
    {
        return R.string.air_sound_set;
    }

    @Override
    protected void onCreate(@Nullable final Bundle savedInstanceState)
    {
        super.onCreate(savedInstanceState);
        build();
    }

    @Override
    protected void onPause()
    {
        stopPreview();
        super.onPause();
    }

    /** The name of a set in the person's language. */
    @StringRes
    static int nameOf(final String set)
    {
        switch (SoundSet.of(set))
        {
            case SoundSet.CLICKS:
                return R.string.air_sound_set_clicks;
            case SoundSet.WOOD:
                return R.string.air_sound_set_wood;
            case SoundSet.PAPER:
                return R.string.air_sound_set_paper;
            case SoundSet.BUBBLES:
                return R.string.air_sound_set_bubbles;
            default:
                return R.string.air_sound_set_drops;
        }
    }

    /** The variants of the message channel the vibration setting posts with now. */
    static EnumSet<SoundPolicy.Variant> variantsNow()
    {
        return KhandaqVibration.variants(KhandaqVibration.setting);
    }

    /** What the Sound set row of Settings says: the sound set in the phone's settings, or the chosen set. */
    static CharSequence summary(final Context context)
    {
        final SoundChannels.PhoneSound phone = phoneSound(context);
        if (phone != null)
        {
            return context.getString(R.string.air_sound_set_phone, soundTitle(context, phone.sound));
        }
        return context.getString(nameOf(SoundSet.chosen));
    }

    @Nullable
    private static SoundChannels.PhoneSound phoneSound(final Context context)
    {
        final NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null)
        {
            return null;
        }
        return SoundChannels.phoneSound(context, nm, SoundSet.chosen,
                                        SoundPolicy.Variant.of(KhandaqVibration.vibratesNow(context)));
    }

    /** The name the phone gives a sound; Silent for none. */
    private static String soundTitle(final Context context, @Nullable final Uri sound)
    {
        if (sound != null)
        {
            try
            {
                final Ringtone ringtone = RingtoneManager.getRingtone(context, sound);
                if (ringtone != null)
                {
                    final String title = ringtone.getTitle(context);
                    if ((title != null) && !title.trim().isEmpty())
                    {
                        return title;
                    }
                }
            }
            catch (Exception e)
            {
                Log.i(TAG, "soundTitle:EE:" + e.getMessage());
            }
        }
        return context.getString(R.string.pref_ringtone_silent);
    }

    /**
     * The rows drawn again. KHANDAQ (accessibility A-20): the focus stays on the row that holds it, or comes to the
     * first of the rows with {@code otherwise} that can hold it.
     */
    private void build(@Nullable final String... otherwise)
    {
        final View screen = findViewById(R.id.air_screen_root);
        final String[] focus = AirFocusKeep.keys(AirFocusKeep.keyNow(screen), otherwise);
        column.removeAllViews();
        final SoundChannels.PhoneSound phone = phoneSound(this);
        final List<LinearLayout> rows = new ArrayList<>();
        if (phone != null)
        {
            final LinearLayout row = AirScreenKit.choiceRow(this, getString(R.string.air_sound_set_phone,
                                                                            soundTitle(this, phone.sound)), null);
            AirScreenKit.applyChoice(row, true);
            row.setOnClickListener(v -> play(phone.sound));
            rows.add(AirFocusKeep.mark(row, KEY_PHONE));
        }
        for (final String set : SoundSet.ALL)
        {
            final LinearLayout row = AirScreenKit.choiceRow(this, getString(nameOf(set)), null);
            AirScreenKit.applyChoice(row, (phone == null) && set.equals(SoundSet.chosen));
            row.setOnClickListener(v -> pick(set, phone != null));
            rows.add(AirFocusKeep.mark(row, setKey(set)));
        }
        AirScreenKit.addSection(column, null, getString(R.string.air_sound_set_note),
                                AirScreenKit.plateOf(this, rows.toArray(new LinearLayout[0])));
        AirFocusKeep.restore(screen, focus);
    }

    /** KHANDAQ (accessibility A-20): the key of a set's row. */
    @NonNull
    static String setKey(@NonNull final String set)
    {
        return "sound:" + set;
    }

    /**
     * A set tapped: another set, or any set over a sound set in the phone's settings, becomes the choice, and the
     * channels follow it (SoundChannels.setChanged); then its notification plays.
     */
    private void pick(final String set, final boolean overPhoneSound)
    {
        if (overPhoneSound || !set.equals(SoundSet.chosen))
        {
            SoundSet.choose(PreferenceManager.getDefaultSharedPreferences(this), set);
            final NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null)
            {
                try
                {
                    SoundChannels.setChanged(this, nm, set, variantsNow());
                }
                catch (Exception e)
                {
                    Log.i(TAG, "pick:EE:" + e.getMessage());
                }
            }
            build(setKey(set));
        }
        play(SoundChannels.setSoundUri(this, set));
    }

    /** Plays a notification sound once, as the notification would; the one before stops first. */
    private void play(@Nullable final Uri sound)
    {
        stopPreview();
        if (sound == null)
        {
            return;
        }
        try
        {
            final Ringtone ringtone = RingtoneManager.getRingtone(this, sound);
            if (ringtone != null)
            {
                ringtone.setAudioAttributes(HelperMsgNotification.notification_sound_attributes());
                ringtone.play();
                preview = ringtone;
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "play:EE:" + e.getMessage());
        }
    }

    private void stopPreview()
    {
        final Ringtone playing = preview;
        preview = null;
        if (playing != null)
        {
            try
            {
                playing.stop();
            }
            catch (Exception e)
            {
                Log.i(TAG, "stopPreview:EE:" + e.getMessage());
            }
        }
    }
}
