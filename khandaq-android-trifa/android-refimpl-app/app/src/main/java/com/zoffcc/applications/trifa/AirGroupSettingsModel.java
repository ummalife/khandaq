package com.zoffcc.applications.trifa;

import androidx.annotation.Nullable;
import androidx.annotation.StringRes;

import org.khandaq.messenger.R;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * KHANDAQ (redesign, stage 5): the rules of the group settings (GroupInfoActivity), as GroupInfoController
 * and AirGroupSettingsText on iOS. Plain functions, so they are tested without a group or a device.
 */
final class AirGroupSettingsModel
{
    /** NGC keeps the member limit in 16 bits. */
    static final int PEER_LIMIT_MAX = 65535;
    /** The most characters a typed limit may have, leading zeros included, as on iOS. */
    static final int PEER_LIMIT_MAX_CHARS = 6;
    /** The topic lock as toxcore and the JNI give it: on is 0, off is 1; anything else is not known. */
    static final int TOPIC_LOCK_ENABLED = ToxVars.Tox_Group_Topic_Lock.TOX_GROUP_TOPIC_LOCK_ENABLED.value;
    static final int TOPIC_LOCK_DISABLED = ToxVars.Tox_Group_Topic_Lock.TOX_GROUP_TOPIC_LOCK_DISABLED.value;

    /**
     * KHANDAQ (inbox #13, 27.11): the words the settings and the dossier of a group say its topic in. Since #46 the
     * topic, while there is one, is the title a group shows in the chat list and at its top: the name of the group
     * that can change, as toxcore has no call for the one it was created with. Called "Topic", it read as a second
     * name, so a group's settings call it the group's name (GROUP_NAME_WORDS) and never say "topic". Khandaq
     * Community goes by its own name whatever its topic says (KhandaqCommunity.displayName): its topic keeps the
     * words it had (COMMUNITY_TOPIC_WORDS).
     */
    static final class TopicWords
    {
        /** The row, the title of its page and the hint of its field. */
        @StringRes
        final int title;
        /** What it does: under the row while it may change here, and under its field. */
        @StringRes
        final int note;
        /** Under the row while the lock is on and your role does not change it. */
        @StringRes
        final int locked;
        /** Under the row of an observer while the lock is off. */
        @StringRes
        final int notObservers;
        /** The refusal of an empty value. */
        @StringRes
        final int empty;
        /** The founder's switch of the lock. */
        @StringRes
        final int lock;
        /** The line under Group settings in the dossier. */
        @StringRes
        final int settingsDetail;
        /** The row shows the name the group goes by (topicRowValue), not its topic. */
        final boolean namesTheGroup;

        private TopicWords(@StringRes final int title, @StringRes final int note, @StringRes final int locked,
                           @StringRes final int notObservers, @StringRes final int empty, @StringRes final int lock,
                           @StringRes final int settingsDetail, final boolean namesTheGroup)
        {
            this.title = title;
            this.note = note;
            this.locked = locked;
            this.notObservers = notObservers;
            this.empty = empty;
            this.lock = lock;
            this.settingsDetail = settingsDetail;
            this.namesTheGroup = namesTheGroup;
        }
    }

    static final TopicWords GROUP_NAME_WORDS = new TopicWords(R.string.air_gs_group_name,
                                                              R.string.air_gs_group_name_note,
                                                              R.string.air_gs_group_name_locked,
                                                              R.string.air_gs_group_name_not_observers,
                                                              R.string.air_gs_group_name_empty,
                                                              R.string.air_gs_group_name_lock,
                                                              R.string.air_group_settings_detail_name, true);
    static final TopicWords COMMUNITY_TOPIC_WORDS = new TopicWords(R.string.air_gs_topic, R.string.air_gs_topic_note,
                                                                   R.string.air_gs_topic_locked,
                                                                   R.string.air_gs_topic_not_observers,
                                                                   R.string.air_gs_topic_empty,
                                                                   R.string.air_gs_topic_lock,
                                                                   R.string.air_group_settings_detail, false);

    private AirGroupSettingsModel()
    {
    }

    /** KHANDAQ (inbox #13, 27.11): the words of the group with this chat id, in either case. */
    static TopicWords topicWords(@Nullable final String groupId)
    {
        return KhandaqCommunity.isCommunity(groupId) ? COMMUNITY_TOPIC_WORDS : GROUP_NAME_WORDS;
    }

    /**
     * What stands under the row of the topic: what it does while it may change here, or while the device is not in
     * the group; else who changes it: the founder and the moderators while the lock is on, everyone but observers
     * while it is off.
     */
    @StringRes
    static int topicNote(final TopicWords words, final boolean changesHere, final int topicLock)
    {
        if (changesHere)
        {
            return words.note;
        }
        // An observer never changes it; while the topic is not locked everyone else may.
        return topicLock == TOPIC_LOCK_ENABLED ? words.locked : words.notObservers;
    }

    /**
     * KHANDAQ (inbox #13, 27.11): the name a group goes by now, as the chat list and the top of the group show it
     * (HelperGroup.get_effective_group_title): its topic while there is one, else the name it was created with; ""
     * when it has neither.
     */
    static String currentName(@Nullable final String topic, @Nullable final String createdName)
    {
        if (hasText(topic))
        {
            return topic;
        }
        return hasText(createdName) ? createdName : "";
    }

    /**
     * KHANDAQ (inbox #13, 27.11): what the row of the topic shows. For a group the name it goes by now
     * (currentName), else the start of its ID, as the list names a group with neither (HelperGroup.group_list_title);
     * never "No topic". For Khandaq Community its topic, or {@code noTopic} while it has none, as before.
     */
    static String topicRowValue(final TopicWords words, @Nullable final String topic,
                                @Nullable final String createdName, @Nullable final String groupId,
                                final String noTopic)
    {
        if (!words.namesTheGroup)
        {
            // KHANDAQ (docs/NAMES.md §8): a topic is shown display-safe.
            final String shown = NameRules.sanitizeDisplayText(topic);
            return shown.isEmpty() ? noTopic : shown;
        }
        return HelperGroup.group_list_title(currentName(topic, createdName), null, groupId);
    }

    /**
     * KHANDAQ (inbox #13, 27.11): what the field of the topic starts with. For a group the name it goes by now
     * (currentName): a group with neither a topic nor a name starts empty, with the hint, not with the start of its
     * ID. For Khandaq Community its topic, as before.
     */
    static String topicFieldValue(final TopicWords words, @Nullable final String topic,
                                  @Nullable final String createdName)
    {
        if (!words.namesTheGroup)
        {
            return topic == null ? "" : topic;
        }
        return currentName(topic, createdName);
    }

    /**
     * Whether your role may change the topic, as toxcore decides it (gc_set_topic): an observer never;
     * while the topic lock is on, the founder and the moderators only; while it is off, everyone else. An
     * unknown role or lock leaves the attempt to toxcore, as the old screen did for everyone.
     */
    static boolean canEditTopic(final int selfRole, final int topicLock)
    {
        if (selfRole == AirGroupModel.ROLE_OBSERVER)
        {
            return false;
        }
        if (topicLock == TOPIC_LOCK_ENABLED && AirGroupModel.isKnownRole(selfRole))
        {
            return selfRole == AirGroupModel.ROLE_FOUNDER || selfRole == AirGroupModel.ROLE_MODERATOR;
        }
        return true;
    }

    /**
     * The member limit as typed: decimal digits of any script (an Arabic keyboard gives Arabic-Indic
     * ones), with spaces around them, from 1 to 65535. 0 for anything else: a sign, a separator, a letter,
     * too many characters or a number out of range.
     */
    static int peerLimit(@Nullable final String text)
    {
        if (text == null)
        {
            return 0;
        }
        final String trimmed = trimSpaces(text);
        final int length = trimmed.codePointCount(0, trimmed.length());
        if (length == 0 || length > PEER_LIMIT_MAX_CHARS)
        {
            return 0;
        }
        int value = 0;
        int i = 0;
        while (i < trimmed.length())
        {
            final int codePoint = trimmed.codePointAt(i);
            i += Character.charCount(codePoint);
            if (Character.getType(codePoint) != Character.DECIMAL_DIGIT_NUMBER)
            {
                return 0;
            }
            final int digit = Character.digit(codePoint, 10);
            if (digit < 0)
            {
                return 0;
            }
            value = value * 10 + digit;
        }
        return value >= 1 && value <= PEER_LIMIT_MAX ? value : 0;
    }

    /** No new member gets in while as many peers are in the group as its limit allows (toxcore: group full). */
    static boolean isFull(final long peersInGroup, final int limit)
    {
        return limit > 0 && peersInGroup >= limit;
    }

    /**
     * KHANDAQ (X-3, docs/GROUP-SETTINGS.md section 6): one row of the password or the member limit in a group's
     * settings, as the {@code view} cases of tools/groups/group_settings_v2_vectors.json say it.
     */
    static final class SettingsRow
    {
        static final String PASSWORD = "password";
        static final String LIMIT = "limit";
        static final String SET = "set";
        static final String NONE = "none";
        static final String REFUSED = "refused";

        final String row;
        /** Of the password: SET, NONE or REFUSED, null while it cannot be read; of the limit: null. */
        @Nullable
        final String value;
        /** Of the limit: its number, null while toxcore does not know it (0). */
        @Nullable
        final Integer limit;
        /** The founder's row opens its field. */
        final boolean opens;
        /** Its control is on: the founder's, while the group is connected (section 1, rule 3). */
        final boolean enabled;
        /** Rule 4: "Invalid group password." with Enter password. */
        final boolean enterPassword;

        SettingsRow(final String row, @Nullable final String value, @Nullable final Integer limit, final boolean opens,
                    final boolean enabled, final boolean enterPassword)
        {
            this.row = row;
            this.value = value;
            this.limit = limit;
            this.opens = opens;
            this.enabled = enabled;
            this.enterPassword = enterPassword;
        }
    }

    /** The rows of section 6 and the notes under them, {@link #NOTE_PASSWORD} then {@link #NOTE_FULL}. */
    static final class SettingsView
    {
        final List<SettingsRow> rows;
        final List<String> notes;

        SettingsView(final List<SettingsRow> rows, final List<String> notes)
        {
            this.rows = Collections.unmodifiableList(rows);
            this.notes = Collections.unmodifiableList(notes);
        }
    }

    static final String NOTE_PASSWORD = "passwordNote";
    static final String NOTE_FULL = "full";

    /**
     * KHANDAQ (X-3, docs/GROUP-SETTINGS.md section 6): what a member and the founder see of the password and the member
     * limit, right after Who can join: Group password, Set or None as toxcore holds it, or "Invalid group password."
     * for a member the group refused (rule 4); Member limit with its number, no number while toxcore does not know it
     * (0), and no row then for a member; the founder's rows open their fields and are off while the group is
     * disconnected. Under them the founder's note of the password, and to everyone, while the group is full, that it
     * is. {@code password}: whether toxcore holds one, null while it cannot be read ({@link #passwordShown}).
     */
    static SettingsView settingsView(final boolean founder, final boolean connected, @Nullable final Boolean password,
                                     final int peerLimit, final long peers, final boolean asksPassword)
    {
        final boolean enabled = founder && connected;
        final boolean refused = asksPassword && !founder;
        final String value = refused ? SettingsRow.REFUSED
                                     : (password == null ? null : (password ? SettingsRow.SET : SettingsRow.NONE));
        final List<SettingsRow> rows = new ArrayList<>();
        rows.add(new SettingsRow(SettingsRow.PASSWORD, value, null, founder, enabled, refused));
        if (founder || peerLimit > 0)
        {
            rows.add(new SettingsRow(SettingsRow.LIMIT, null, peerLimit > 0 ? peerLimit : null, founder, enabled,
                                     false));
        }
        final List<String> notes = new ArrayList<>();
        if (founder)
        {
            notes.add(NOTE_PASSWORD);
        }
        if (isFull(peers, peerLimit))
        {
            notes.add(NOTE_FULL);
        }
        return new SettingsView(rows, notes);
    }

    /**
     * KHANDAQ (GRP-05, docs/GROUP-SETTINGS.md section 6): whether toxcore holds a password, from the length
     * tox_group_get_password_size gave: true for one, false for none, null when toxcore could not say (a negative
     * answer, or none at all).
     */
    @Nullable
    static Boolean passwordHeld(@Nullable final Long size)
    {
        if (size == null || size < 0)
        {
            return null;
        }
        return size > 0;
    }

    /**
     * Set or None as the settings say it: what toxcore holds, to everyone; while toxcore cannot say, the founder's as
     * this device set it (GroupPasswordJoin.setHere), and a member's nothing.
     */
    @Nullable
    static Boolean passwordShown(@Nullable final Boolean held, final boolean founder, @Nullable final Boolean setHere)
    {
        if (held != null)
        {
            return held;
        }
        return founder ? setHere : null;
    }

    /**
     * The founder's password as its field shows it, from the bytes tox_group_get_password gave (UTF-8): "" for none or
     * when toxcore could not say. The bytes are wiped once read.
     */
    static String passwordText(@Nullable final byte[] bytes)
    {
        if (bytes == null)
        {
            return "";
        }
        final String text = new String(bytes, StandardCharsets.UTF_8);
        Arrays.fill(bytes, (byte) 0);
        return text;
    }

    /**
     * Who can write as one of the three choices, in the order the screen lists them: all members,
     * moderators and the founder, the founder only. -1 for a state toxcore did not give.
     */
    static int voiceChoice(final int voiceState)
    {
        if (voiceState == AirGroupModel.VOICE_ALL)
        {
            return 0;
        }
        if (voiceState == AirGroupModel.VOICE_MODERATOR)
        {
            return 1;
        }
        if (voiceState == AirGroupModel.VOICE_FOUNDER)
        {
            return 2;
        }
        return -1;
    }

    private static String trimSpaces(final String text)
    {
        int start = 0;
        int end = text.length();
        while (start < end && isSpace(text.charAt(start)))
        {
            start++;
        }
        while (end > start && isSpace(text.charAt(end - 1)))
        {
            end--;
        }
        return text.substring(start, end);
    }

    private static boolean isSpace(final char c)
    {
        return Character.isWhitespace(c) || Character.isSpaceChar(c);
    }

    /** Something other than spaces. */
    private static boolean hasText(@Nullable final String text)
    {
        return text != null && !trimSpaces(text).isEmpty();
    }
}
