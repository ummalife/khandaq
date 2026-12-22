package com.zoffcc.applications.trifa;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.widget.ImageButton;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.core.graphics.ColorUtils;
import androidx.core.view.ViewCompat;

import org.khandaq.messenger.R;

import java.util.Map;

/**
 * KHANDAQ (redesign v2, C07): the look of a group's live video in the panel over its chat
 * (activity_group_message_list.xml, ngc_video_view_container), the kit's group call in its frame {@code single}: one
 * member's video shown at a time and yours beside it, each a tile of call-tile with corners 18 and its name at its
 * bottom start over a shade; the controls are the call's circles with the kit's glyphs, the switches lit
 * (call-control-on) as on a call, each with its name and state to TalkBack. What each control does stays in
 * GroupMessageListActivity.
 */
final class AirGroupVideoPanel
{
    /** The shade under a tile's name: call-ground at this much (the kit's #0b151fdf), clear at the top. */
    static final float NAME_SHADE_ALPHA = 0.87f;
    private static final int OPAQUE = 255;

    private AirGroupVideoPanel()
    {
    }

    /** The two tiles clipped to their corners (their ground's outline) and the shade under their names. */
    static void styleTiles(@Nullable final View theirTile, @Nullable final View ownTile,
                           @Nullable final TextView theirName, @Nullable final TextView ownName)
    {
        for (final View tile : new View[]{theirTile, ownTile})
        {
            if (tile != null)
            {
                tile.setClipToOutline(true);
            }
        }
        for (final TextView name : new TextView[]{theirName, ownName})
        {
            if (name != null)
            {
                name.setBackground(nameShade(name.getContext()));
            }
        }
    }

    /** Call-ground from clear at the top to {@link #NAME_SHADE_ALPHA} by the middle of the name's band. */
    static Drawable nameShade(final Context context)
    {
        final int ground = AirUi.color(context, R.color.kq_call_ground);
        final int shade = ColorUtils.setAlphaComponent(ground, Math.round(OPAQUE * NAME_SHADE_ALPHA));
        return new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                                    new int[]{ColorUtils.setAlphaComponent(ground, 0), shade, shade});
    }

    /**
     * Microphone: its glyph, lit while it is off (muted), and the word TalkBack says of its state, as on a call
     * (CallingActivity.show_mic_switch).
     */
    static void showMic(final ImageButton button, final boolean muted)
    {
        button.setImageResource(muted ? R.drawable.air_call_ic_mic_off : R.drawable.kq_ic_mic);
        button.setActivated(muted);
        say(button, muted ? R.string.air_call_mic_off : R.string.air_call_mic_on);
    }

    /** Camera: its glyph, lit while it is on, and its state to TalkBack, as on a call (show_camera_switch). */
    static void showCamera(final ImageButton button, final boolean on)
    {
        button.setImageResource(on ? R.drawable.kq_ic_video : R.drawable.air_call_ic_video_off);
        button.setActivated(on);
        say(button, on ? R.string.air_call_camera_on : R.string.air_call_camera_off);
    }

    /** Speaker: lit while the group's sound comes from the loudspeaker, "on" or "off" to TalkBack, as on a call. */
    static void showSpeaker(@Nullable final ImageButton button, final boolean on)
    {
        if (button == null)
        {
            return;
        }
        button.setActivated(on);
        say(button, on ? R.string.air_call_speaker_on : R.string.air_call_speaker_off);
    }

    /** Quality: lit while your video goes at the higher bitrate, "high" or "low" to TalkBack. */
    static void showQuality(final ImageButton button, final boolean high)
    {
        button.setActivated(high);
        say(button, high ? R.string.air_group_video_quality_high : R.string.air_group_video_quality_low);
    }

    /** The state TalkBack says after a control's name. */
    private static void say(final View button, @StringRes final int state)
    {
        ViewCompat.setStateDescription(button, button.getContext().getString(state));
    }

    /** Next shows with two senders or more: with one, theirs is shown already. */
    static boolean nextShown(final int senders)
    {
        return senders >= 2;
    }

    /**
     * The key of the member whose video the sender's tile shows, for their name: the one the panel shows, else (while
     * it shows nobody yet, "-1", or a key toxcore could not give, "-1" too) the one who sent last; null while no sender
     * has a key. The name was looked up for "-1" itself, and the tile read "Member #-1" (W6, 17.12.2026).
     */
    @Nullable
    static String shownSenderKey(@Nullable final String showing, @Nullable final Map<String, Long> senders)
    {
        if (isMemberKey(showing))
        {
            return showing;
        }
        String last = null;
        long lastAt = Long.MIN_VALUE;
        if (senders != null)
        {
            for (final Map.Entry<String, Long> sender : senders.entrySet())
            {
                final Long at = sender.getValue();
                if (isMemberKey(sender.getKey()) && (at != null) && (at > lastAt))
                {
                    last = sender.getKey();
                    lastAt = at;
                }
            }
        }
        return last;
    }

    /** How many members send video whose key is known: "-1" is no member. */
    static int knownSenders(@Nullable final Map<String, Long> senders)
    {
        int known = 0;
        if (senders != null)
        {
            for (final String key : senders.keySet())
            {
                if (isMemberKey(key))
                {
                    known++;
                }
            }
        }
        return known;
    }

    /** A member's public key: 64 hex digits. */
    static boolean isMemberKey(@Nullable final String key)
    {
        return (key != null) && (key.length() == ToxVars.TOX_PUBLIC_KEY_SIZE * 2) && key.matches("[0-9A-Fa-f]+");
    }

    /** The name under the sender's tile: the one shown while anyone sends, none while nobody does. */
    static String senderName(final int senders, @Nullable final String name)
    {
        return ((senders <= 0) || (name == null)) ? "" : name.trim();
    }

    /**
     * KHANDAQ (GRP-25, docs/GROUP-PHOTO.md rule 34): the group's face, on the sender's tile while nobody sends and at
     * the call's end, is the tile of its row in the chat list ({@code group}): its photo over its initials, Khandaq
     * Community's logo, or its initials. While the list has no row for it, no initials, on the tone that row has (the
     * group id's, AirRepository.groupEntry).
     */
    static void showGroupFace(final AirTileView face, @Nullable final AirModel.Entry group, final String groupId,
                              final Map<String, ChatBubbleUiHelper.AvatarMeta> photos)
    {
        if (group != null)
        {
            AirAdapter.bindTile(face, group, photos);
            return;
        }
        ChatBubbleUiHelper.show_member_photo(face, null);
        face.bind(AirTileView.Kind.GROUP, "", AirModel.Tone.index(groupId));
    }

    /**
     * KHANDAQ (GRP-25, docs/GROUP-PHOTO.md rule 34, Q7): the photo of the header's read (AirGroupPanel.Snapshot.photo,
     * read off the main thread) on a group's face that showGroupFace drew: a photo set, changed or removed while the
     * call goes on shows there at once, its initials for none. Khandaq Community keeps its logo.
     */
    static void showGroupPhoto(@Nullable final AirTileView face, final String groupId,
                               @Nullable final ChatBubbleUiHelper.AvatarMeta photo)
    {
        if ((face == null) || KhandaqCommunity.isCommunity(groupId))
        {
            return;
        }
        ChatBubbleUiHelper.show_member_photo(face, photo);
    }
}
