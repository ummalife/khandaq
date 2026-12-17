package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Intent;
import android.os.Handler;
import android.util.Log;

import androidx.annotation.Nullable;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.BooleanSupplier;

import org.khandaq.messenger.R;

/**
 * KHANDAQ (redesign v2, W4): Invite to a group, from its Members and its settings alike (it was the dossier's alone):
 * the picker of the contacts who are not in the group yet, or, with nobody to offer, why, said where the person tapped
 * (E21); the contact picked is invited on a worker, and what stopped it is said there too.
 */
final class GroupInvite
{
    private static final String TAG = "trifa.GroupInvite";

    /** Where the words of an invitation go: a rule in the second ink, a failure in red. */
    interface Say
    {
        void say(CharSequence text, boolean failed);
    }

    private GroupInvite()
    {
    }

    /**
     * Opens the picker over {@code activity} for the group's {@code members} (their keys), or says why there is nobody
     * to offer. The friends are read on {@code worker}; nothing shows once {@code alive} says the screen went.
     */
    static void start(final Activity activity, final String groupId, final Collection<AirGroupModel.Member> members,
                      final Handler worker, final Handler main, final BooleanSupplier alive, final Say say)
    {
        final Set<String> keys = new HashSet<>();
        for (final AirGroupModel.Member member : members)
        {
            keys.add(member.publicKey);
        }
        // The picker lists the contacts who are not in the group yet; with none it has nothing to offer,
        // and that is said here, at the button, instead of in a toast from an empty picker.
        worker.post(() -> {
            final boolean anyone = anyoneToInvite(keys);
            main.post(() -> {
                if (!alive.getAsBoolean())
                {
                    return;
                }
                if (!anyone)
                {
                    say.say(activity.getString(R.string.group_invite_no_friends_available), false);
                    return;
                }
                final Intent intent = new Intent(activity, FriendSelectSingleActivity.class);
                intent.putExtra("group_id", groupId);
                intent.putExtra("offline", 1);
                activity.startActivityForResult(intent, MainActivity.SelectFriendSingleActivity_ID);
            });
        });
    }

    /**
     * The picker's answer: true when it was one ({@code requestCode}), whatever it held; a contact picked is invited
     * on {@code worker}, what stopped it said through {@code say}, and {@code then} runs on {@code main} after.
     */
    static boolean picked(final int requestCode, final int resultCode, @Nullable final Intent data, final String groupId,
                          final Handler worker, final Handler main, final Say say, final Runnable then)
    {
        if (requestCode != MainActivity.SelectFriendSingleActivity_ID)
        {
            return false;
        }
        if (resultCode != Activity.RESULT_OK || data == null || data.getData() == null)
        {
            return true;
        }
        // "0:" and the key: a contact. The picker lists groups too only when asked to, which it is not here.
        final String picked = data.getData().toString();
        if (!picked.startsWith("0:"))
        {
            return true;
        }
        final String key = picked.substring(2);
        if (key.length() != ToxVars.TOX_PUBLIC_KEY_SIZE * 2)
        {
            return true;
        }
        worker.post(() -> {
            HelperGroup.invite_friend_to_group(groupId, key, text -> main.post(() -> say.say(text, true)));
            main.post(then);
        });
        return true;
    }

    /** True when a contact outside the group is there to invite: the picker's own list, read the same way. */
    private static boolean anyoneToInvite(final Set<String> memberKeys)
    {
        try
        {
            final List<com.zoffcc.applications.sorm.FriendList> friends = TrifaToxService.orma.selectFromFriendList()
                    .is_relayNotEq(true).toList();
            if (friends == null)
            {
                return false;
            }
            for (final com.zoffcc.applications.sorm.FriendList friend : friends)
            {
                final String key = friend.tox_public_key_string;
                if (key != null && !memberKeys.contains(key.toUpperCase(Locale.ROOT))
                    && !FavoritesChatHelper.isFavoritesChat(key))
                {
                    return true;
                }
            }
        }
        catch (Throwable e)
        {
            Log.i(TAG, "invite:friends:EE:" + e.getMessage());
            // Unknown: let the picker decide, as before.
            return true;
        }
        return false;
    }
}
