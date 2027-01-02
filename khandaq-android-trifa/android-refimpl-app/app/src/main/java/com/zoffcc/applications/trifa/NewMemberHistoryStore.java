package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * KHANDAQ (inbox #137): what a device keeps for the history of new members (docs/DESIGN-history-new-members.md), in
 * preferences of its own: the setting it holds for a group (section 1), the founder's own choice, when it joined a
 * group and whether its attempt still waits (section 3), the serves it made (rule 22), and the rows it keeps as
 * previews (rule 31). Groups are keyed by their chat id in lower case, members by their key in upper case.
 */
final class NewMemberHistoryStore
{
    static final String PREFS_NAME = "new_member_history";

    private static final String HELD = "held:";
    private static final String OWN = "own:";
    private static final String JOINED = "joined:";
    private static final String ATTEMPT = "attempt:";
    private static final String SERVES = "serves";
    private static final String SERVED = "served:";
    private static final String PREVIEW = "preview:";
    private static final long DAY_MS = 86_400_000L;
    private static final long HOUR_MS = 3_600_000L;

    private NewMemberHistoryStore()
    {
    }

    static SharedPreferences prefs(final Context context)
    {
        return context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    /** KHANDAQ (docs/KEEP-HISTORY.md, H1b): whether a key of this file is one this store writes. */
    static boolean isStoreKey(final String key)
    {
        return SERVES.equals(key) || key.startsWith(HELD) || key.startsWith(OWN) || key.startsWith(JOINED)
               || key.startsWith(ATTEMPT) || key.startsWith(SERVED) || key.startsWith(PREVIEW);
    }

    private static String group(final String groupId)
    {
        return groupId == null ? "" : groupId.toLowerCase(Locale.ROOT);
    }

    private static String member(final String key)
    {
        return key == null ? "" : key.toUpperCase(Locale.ROOT);
    }

    // ---- the setting ----

    /** The setting this device holds for the group: Visible for Khandaq Community, else what the founder said. */
    static int held(final SharedPreferences prefs, final String groupId)
    {
        if (NewMemberHistory.isCommunity(groupId))
        {
            return NewMemberHistory.SETTING_VISIBLE;
        }
        return prefs.getInt(HELD + group(groupId), NewMemberHistory.SETTING_UNKNOWN);
    }

    static void hold(final SharedPreferences prefs, final String groupId, final int value)
    {
        if (value != NewMemberHistory.SETTING_VISIBLE && value != NewMemberHistory.SETTING_HIDDEN)
        {
            return;
        }
        prefs.edit().putInt(HELD + group(groupId), value).apply();
    }

    /** The founder's own choice on this device, or SETTING_UNKNOWN when it never chose (rule 6). */
    static int own(final SharedPreferences prefs, final String groupId)
    {
        return prefs.getInt(OWN + group(groupId), NewMemberHistory.SETTING_UNKNOWN);
    }

    static void choose(final SharedPreferences prefs, final String groupId, final boolean visible)
    {
        final int value = visible ? NewMemberHistory.SETTING_VISIBLE : NewMemberHistory.SETTING_HIDDEN;
        prefs.edit().putInt(OWN + group(groupId), value).putInt(HELD + group(groupId), value).apply();
    }

    // ---- the join and the attempt ----

    /** This device joined the group now: its record starts here, and a new member's attempt waits (rule 8). */
    static void joined(final SharedPreferences prefs, final String groupId, final long nowMs,
                       final boolean newMember)
    {
        final SharedPreferences.Editor edit = prefs.edit().putLong(JOINED + group(groupId), nowMs / 1000L);
        if (newMember)
        {
            edit.putLong(ATTEMPT + group(groupId), nowMs);
        }
        else
        {
            edit.remove(ATTEMPT + group(groupId));
        }
        edit.apply();
    }

    /** When this device joined the group, in Unix seconds; 0 when it does not know. */
    static long joinedAt(final SharedPreferences prefs, final String groupId)
    {
        return prefs.getLong(JOINED + group(groupId), 0L);
    }

    /** When the attempt of a new member began, or 0 when there is none (rule 20). */
    static long attemptSince(final SharedPreferences prefs, final String groupId)
    {
        return prefs.getLong(ATTEMPT + group(groupId), 0L);
    }

    static void attemptOver(final SharedPreferences prefs, final String groupId)
    {
        prefs.edit().remove(ATTEMPT + group(groupId)).apply();
    }

    /** The groups whose attempt still waits. */
    static List<String> attempts(final SharedPreferences prefs)
    {
        final List<String> groups = new ArrayList<>();
        for (final Map.Entry<String, ?> entry : prefs.getAll().entrySet())
        {
            if (entry.getKey().startsWith(ATTEMPT))
            {
                groups.add(entry.getKey().substring(ATTEMPT.length()));
            }
        }
        return groups;
    }

    /** The device left the group: the setting, the join and the attempt go; a later join is new again. */
    static void forget(final SharedPreferences prefs, final String groupId)
    {
        final String g = group(groupId);
        final SharedPreferences.Editor edit = prefs.edit().remove(HELD + g).remove(OWN + g).remove(JOINED + g)
                .remove(ATTEMPT + g);
        for (final String key : prefs.getAll().keySet())
        {
            if (key.startsWith(SERVED + g + ":") || key.startsWith(PREVIEW + g + ":"))
            {
                edit.remove(key);
            }
        }
        edit.apply();
    }

    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, H1c): the groups this store keeps anything of, by their ids as kept (small
     * letters), for an import over the profile (ImportLeftovers).
     */
    static Set<String> groups(final SharedPreferences prefs)
    {
        final Set<String> groups = new HashSet<>();
        for (final String key : prefs.getAll().keySet())
        {
            for (final String start : new String[]{HELD, OWN, JOINED, ATTEMPT})
            {
                if (key.startsWith(start) && (key.length() > start.length()))
                {
                    groups.add(key.substring(start.length()));
                }
            }
            for (final String start : new String[]{SERVED, PREVIEW})
            {
                final int end = key.startsWith(start) ? key.indexOf(':', start.length()) : -1;
                if (end > start.length())
                {
                    groups.add(key.substring(start.length(), end));
                }
            }
        }
        return groups;
    }

    /** KHANDAQ (H1c): an import over the profile with another own key: all this store keeps goes. */
    static void forgetAll(final SharedPreferences prefs)
    {
        final SharedPreferences.Editor edit = prefs.edit();
        for (final String key : prefs.getAll().keySet())
        {
            if (isStoreKey(key))
            {
                edit.remove(key);
            }
        }
        edit.apply();
    }

    // ---- the serves (rule 22) ----

    /** The times of this device's serves within the last day, oldest first. */
    static List<Long> serves(final SharedPreferences prefs, final long nowMs)
    {
        final List<Long> times = new ArrayList<>();
        final String text = prefs.getString(SERVES, "");
        if (text == null || text.isEmpty())
        {
            return times;
        }
        for (final String part : text.split(","))
        {
            try
            {
                final long time = Long.parseLong(part);
                if (nowMs - time < DAY_MS && time <= nowMs + HOUR_MS)
                {
                    times.add(time);
                }
            }
            catch (NumberFormatException ignored)
            {
                // A damaged entry counts as no serve.
            }
        }
        return times;
    }

    static int servesWithin(final SharedPreferences prefs, final long nowMs, final long windowMs)
    {
        int count = 0;
        for (final long time : serves(prefs, nowMs))
        {
            if (nowMs - time < windowMs)
            {
                count++;
            }
        }
        return count;
    }

    static int servesLastHour(final SharedPreferences prefs, final long nowMs)
    {
        return servesWithin(prefs, nowMs, HOUR_MS);
    }

    static int servesLastDay(final SharedPreferences prefs, final long nowMs)
    {
        return servesWithin(prefs, nowMs, DAY_MS);
    }

    /** Whether this device served that member of that group within the last day. */
    static boolean servedToday(final SharedPreferences prefs, final String groupId, final String asker,
                               final long nowMs)
    {
        final long time = prefs.getLong(SERVED + group(groupId) + ":" + member(asker), 0L);
        return time > 0L && nowMs - time < DAY_MS && time <= nowMs + HOUR_MS;
    }

    static void served(final SharedPreferences prefs, final String groupId, final String asker, final long nowMs)
    {
        final StringBuilder text = new StringBuilder();
        for (final long time : serves(prefs, nowMs))
        {
            text.append(time).append(',');
        }
        text.append(nowMs);
        prefs.edit().putString(SERVES, text.toString()).putLong(SERVED + group(groupId) + ":" + member(asker), nowMs)
                .apply();
    }

    // ---- previews (rule 31) ----

    static boolean isPreview(final SharedPreferences prefs, final String groupId, final String msgIdHash)
    {
        return msgIdHash != null && prefs.getBoolean(PREVIEW + group(groupId) + ":" + member(msgIdHash), false);
    }

    static void markPreview(final SharedPreferences prefs, final String groupId, final String msgIdHash,
                            final boolean preview)
    {
        if (msgIdHash == null)
        {
            return;
        }
        final String key = PREVIEW + group(groupId) + ":" + member(msgIdHash);
        if (preview)
        {
            prefs.edit().putBoolean(key, true).apply();
        }
        else
        {
            prefs.edit().remove(key).apply();
        }
    }
}
