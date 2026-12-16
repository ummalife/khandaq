package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Intent;
import android.text.TextUtils;
import android.util.Log;

import androidx.annotation.Nullable;
import androidx.annotation.StringRes;

import org.khandaq.messenger.R;

/**
 * KHANDAQ (redesign v2, C06; docs/GROUP-PHOTO.md rules 34 and 35): what the group's screens show of its photo, from
 * GroupPhotos: the tile of the dossier's head, the viewer a tap on it opens, and the words of a change that did not go.
 */
final class AirGroupPhoto
{
    private static final String TAG = "trifa.AirGroupPhoto";
    /** The suffix of the plain copy the viewer shows (ChatMediaHelper.resolveVfsToCachedPath). */
    private static final String VIEW_SUFFIX = "_gphoto";

    private AirGroupPhoto()
    {
    }

    /** What tells one photo from another, for a screen that loads it only when it changed; "" for none. */
    static String identity(@Nullable final ChatBubbleUiHelper.AvatarMeta photo)
    {
        return ChatBubbleUiHelper.AvatarMeta.identity(photo);
    }

    /**
     * The group's tile: Khandaq Community's logo, else its photo over its initials, else its initials on its tone.
     * {@code photo} was read off the main thread (GroupPhotos.photo); on the main thread.
     */
    static void showOnTile(final Activity activity, final AirTileView tile, final String groupId, final String title,
                           @Nullable final ChatBubbleUiHelper.AvatarMeta photo)
    {
        tile.bind(AirTileView.Kind.GROUP, title, AirModel.Tone.index(groupId));
        if (KhandaqCommunity.isCommunity(groupId))
        {
            tile.showCommunityLogo();
            return;
        }
        final boolean shown = photo != null && photo.loadable;
        tile.showPhoto(shown);
        try
        {
            ChatBubbleUiHelper.load_peer_photo(activity, shown ? photo : null, tile.photoView());
        }
        catch (Throwable e)
        {
            // Glide refuses a screen that is going away: the initials stay.
            Log.i(TAG, "tile:EE:" + e.getClass().getSimpleName());
            tile.showPhoto(false);
        }
    }

    /**
     * Opens the photo whole in the app's viewer (rule 35), named by the group and dated by its change. The photo is
     * in the encrypted store: its plain copy for the viewer is made off the main thread, as a chat's photo is
     * (ChatMediaHelper.openMessageMedia). Nothing happens for no photo.
     */
    static void open(final Activity activity, final String title, @Nullable final ChatBubbleUiHelper.AvatarMeta photo)
    {
        if (photo == null || !photo.loadable || TextUtils.isEmpty(photo.path) || TextUtils.isEmpty(photo.filename))
        {
            return;
        }
        final String stored = photo.path + "/" + photo.filename;
        final long setAtMs = photo.updateTs > 0L ? photo.updateTs * 1000L : 0L;
        new Thread(() -> {
            String plain = null;
            try
            {
                plain = ChatMediaHelper.resolveVfsToCachedPath(stored, VIEW_SUFFIX);
            }
            catch (Exception e)
            {
                Log.i(TAG, "open:EE:" + e.getMessage());
            }
            final String shown = plain;
            activity.runOnUiThread(() -> {
                if (activity.isFinishing() || activity.isDestroyed())
                {
                    return;
                }
                if (shown == null)
                {
                    AirComposerNotice.say(activity.getString(R.string.chat_opening_file_failed), true);
                    return;
                }
                final Intent intent = new Intent(activity, ImageviewerActivity_SD.class);
                ChatMediaHelper.putMediaMeta(intent, title, setAtMs);
                intent.putExtra("image_filename", shown);
                intent.putExtra("image_cache_key", shown);
                activity.startActivity(intent);
            });
        }, "group-photo-view").start();
    }

    /**
     * The words of a change that did not go (GroupPhotos.Result), 0 for DONE. {@code role} is our role in the group
     * now (toxcore's, -1 when it does not say): a NOT_ALLOWED says what that role does, as the dossier says it.
     */
    @StringRes
    static int failure(final GroupPhotos.Result result, final int role)
    {
        switch (result)
        {
            case DONE:
                return 0;
            case TOO_SMALL:
                return R.string.air_group_photo_too_small;
            case UNUSABLE:
                return R.string.air_group_photo_unusable;
            case NOT_ALLOWED:
                if (role == AirGroupModel.ROLE_OBSERVER)
                {
                    return R.string.air_group_you_observer;
                }
                if (role == AirGroupModel.ROLE_USER)
                {
                    return R.string.air_group_you_user;
                }
                return R.string.air_group_setting_not_saved;
            case NOT_CONNECTED:
            case FAILED:
            default:
                return R.string.air_group_setting_not_saved;
        }
    }
}
