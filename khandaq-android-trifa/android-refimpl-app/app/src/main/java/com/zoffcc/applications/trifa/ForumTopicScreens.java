package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Looper;
import android.text.TextUtils;
import android.util.Log;

import com.zoffcc.applications.sorm.GroupDB;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.OrmaDatabase;

import java.text.BreakIterator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import androidx.annotation.Nullable;
import androidx.annotation.WorkerThread;

import org.khandaq.messenger.R;

/**
 * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md §5 and 12.15): the screens of a group with topics, on Android. A group
 * that has topics here opens on its list of them (ForumTopicListActivity), unless Show as messages is on for it on
 * this device: then it opens as its feed, every message with the title of its topic over it. General and each topic
 * are a conversation of their own (ForumTopicPlace), which GroupMessageListActivity shows with the list under it.
 * <p>
 * The topics held for a group (ForumTopicBook) are read here once and kept, for what the main thread draws, until what
 * is held for the group changes ({@link #heldChanged}). Every read of the database here is off the main thread, on
 * {@link #READS} or the caller's worker.
 */
final class ForumTopicScreens
{
    private static final String TAG = "trifa.ForumTopicScreens";

    /** The extra of a place's intent that carries the title its opener showed, until the screen reads its own. */
    static final String EXTRA_TITLE = "forum_topic_title";
    /**
     * The extra of a place's intent that carries the message its log loaded first brings up (GroupMessage.id), as the
     * gallery's message is in the conversation (MED-29): the place opened from the gallery of the dossier alone.
     */
    static final String EXTRA_LANDING = "forum_topic_landing";
    /** Where Show as messages is kept for a group on this device, beside the pins of its chats. */
    static final String FEED_KEY_PREFIX = "forum_feed:";
    /** What stands between a topic's title and the author of its last message in the row of the group (§5). */
    static final String TOPIC_AND_AUTHOR = " \u203A ";
    /** The glyph of General's tile, in the group's tone. */
    static final String GENERAL_GLYPH = "#";
    /** How many of the newest rows of a place its row reads first, and then, when all of those are hidden. */
    static final int NEWEST_READ = 20;
    static final int HIDDEN_RUN_READ = 1000;

    /**
     * The time of the latest message of each topic of a group as the chat shows it, the later of its times of sending
     * and receiving (12.9, rule 35), from the rows of the topics alone: index_forum_topic_on_GroupMessage holds both
     * times, so the table is not read (ForumTopicMigrationTest).
     */
    static final String LATEST_SQL = "SELECT `forum_topic`, max(`sent_timestamp`), max(`rcvd_timestamp`) FROM "
                                     + "`GroupMessage` WHERE `group_identifier` = ? AND `forum_topic` IS NOT NULL "
                                     + "GROUP BY `forum_topic`";
    /**
     * The unread rows of a group by the place they stand in: their ids found as the chat list counts the group's
     * (index_unread_on_GroupMessage on both its columns, the term of GroupMessage.is_newUnread written out), then
     * their places by those ids. One statement with GROUP BY over those terms had the SQLite of Android take the first
     * column of the index alone after ANALYZE, where the unread stood in two groups: every unread row of every group,
     * for each read of the list (ForumTopicScreenReadsTest).
     */
    static final String UNREAD_SQL = "SELECT `forum_topic`, count(*) FROM `GroupMessage` WHERE `id` IN (SELECT `id` "
                                     + "FROM `GroupMessage` WHERE `group_identifier` = ? AND is_new + 0 = 1) "
                                     + "GROUP BY `forum_topic`";
    /** The place a row stands in, by its id (the primary key). */
    static final String PLACE_OF_ROW_SQL = "SELECT `forum_topic` FROM `GroupMessage` WHERE `id` = ?";

    /** The reads of the screens of topics, one after the other, off the main thread. */
    static final ExecutorService READS = Executors.newSingleThreadExecutor(runnable -> {
        final Thread thread = new Thread(runnable, "kq-forum-topics");
        thread.setDaemon(true);
        return thread;
    });

    /** The topics held, by the group's id in lower case, as read last; a group's goes when what it holds changes. */
    private static final Map<String, Map<String, ForumTopicListRules.Topic>> HELD = new ConcurrentHashMap<>();
    /** KHANDAQ (rule 66): this device's own mutes of the topics, by the group's id in lower case, kept as HELD is. */
    private static final Map<String, Map<String, Long>> MUTES = new ConcurrentHashMap<>();
    /** Each change of what is held: a read that a change overtook is not kept (it may hold what was before). */
    private static final java.util.concurrent.atomic.AtomicLong CHANGES = new java.util.concurrent.atomic.AtomicLong();
    /** A change and the keeping of a read, one at a time: a read kept as a change comes is gone with it. */
    private static final Object KEEPING = new Object();

    private ForumTopicScreens()
    {
    }

    // ---- where a group opens ----

    /**
     * Whether the group opens on its list of topics: it has topics here, Show as messages is off for it, and no text
     * is shared to it (a shared text opens General, decision 6).
     */
    static boolean opensOnList(final Context context, @Nullable final String groupId, @Nullable final String shared)
    {
        return TextUtils.isEmpty(shared) && (groupId != null) && ForumTopicPlaces.knowsTopicsOf(groupId)
               && !showsAsMessages(context, groupId);
    }

    /**
     * The place a group opens on with a text shared to it (decision 6): General of a group with topics, where it goes;
     * none (the group as before, or its feed) without a text or topics.
     */
    @Nullable
    static String sharedPlace(@Nullable final String groupId, @Nullable final String shared)
    {
        return (!TextUtils.isEmpty(shared) && ForumTopicPlaces.knowsTopicsOf(groupId)) ? ForumTopicRules.GENERAL : null;
    }

    /**
     * KHANDAQ (GRP-16, docs/DESIGN-forward-multi.md section 7): as above, with {@code place} chosen for the group in
     * the picker of the share: that place in a group with topics; without one, as above.
     */
    @Nullable
    static String sharedPlace(@Nullable final String groupId, @Nullable final String shared,
                              @Nullable final ForumTopicPlace place)
    {
        if ((place != null) && ForumTopicPlaces.knowsTopicsOf(groupId))
        {
            return place.extra();
        }
        return sharedPlace(groupId, shared);
    }

    static void openList(final Context context, final String groupId)
    {
        context.startActivity(listIntent(context, groupId));
    }

    static Intent listIntent(final Context context, final String groupId)
    {
        final Intent intent = new Intent(context, ForumTopicListActivity.class);
        intent.putExtra(ForumTopicListActivity.EXTRA_GROUP, groupId);
        if (!(context instanceof android.app.Activity))
        {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        }
        return intent;
    }

    /** The conversation of {@code place} of the group, with the title its opener shows for it (null for none). */
    static Intent placeIntent(final Context context, final String groupId, final ForumTopicPlace place,
                              @Nullable final String title)
    {
        final Intent intent = new Intent(context, GroupMessageListActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        intent.putExtra("group_id", groupId);
        intent.putExtra(ForumTopicPlace.EXTRA, place.extra());
        if (title != null)
        {
            intent.putExtra(EXTRA_TITLE, title);
        }
        return intent;
    }

    /**
     * A place of the group opened from outside its list (a message found in the list of chats): the list under it, so
     * that back leads to the list as from a row of it; with Show as messages on, the feed alone, where it stands too.
     * {@code landing}: the message its log loaded first brings up, {@link ChatGalleryReturn#NONE} for none.
     */
    static void openPlace(final Context context, final String groupId, final ForumTopicPlace place,
                          @Nullable final String title, final long landing)
    {
        if (showsAsMessages(context, groupId))
        {
            context.startActivity(landed(placeIntent(context, groupId, ForumTopicPlace.FEED, null), landing));
            return;
        }
        final Intent list = listIntent(context, groupId);
        final Intent opened = landed(placeIntent(context, groupId, place, title), landing);
        if (!(context instanceof android.app.Activity))
        {
            opened.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        }
        context.startActivities(new Intent[]{list, opened});
    }

    /** A place of the group opened from outside its list, at no message ({@link #openPlace}). */
    static void openPlace(final Context context, final String groupId, final ForumTopicPlace place,
                          @Nullable final String title)
    {
        openPlace(context, groupId, place, title, ChatGalleryReturn.NONE);
    }

    private static Intent landed(final Intent intent, final long landing)
    {
        if (landing != ChatGalleryReturn.NONE)
        {
            intent.putExtra(EXTRA_LANDING, landing);
        }
        return intent;
    }

    /**
     * KHANDAQ (12.15; MED-29): the message {@code id} that the gallery of the group's dossier went to (the dossier
     * alone, AirGroupDossierActivity.openAlone), opened in the place it stands in, at the message, the list of the
     * topics under it ({@link #openPlace}); then {@code then}, on the main thread. Its place and its title are read
     * off the main thread.
     */
    static void openMessage(final Activity activity, final String groupId, final long id, final Runnable then)
    {
        READS.execute(() -> {
            final ForumTopicPlace place = placeOfRow(id);
            held(groupId);
            final String title = titleIfRead(activity, groupId, place);
            activity.runOnUiThread(() -> {
                if (activity.isDestroyed())
                {
                    return;
                }
                openPlace(activity, groupId, place, title, id);
                then.run();
            });
        });
    }

    /**
     * KHANDAQ (MED-29; 12.15 rule 51): the message {@code id} the gallery of the group went to from {@code shown},
     * General or a topic on {@code screen}, whose log does not hold it: the place of the group it stands in opens at it
     * on this screen, in place of the one shown (singleTop: GroupMessageListActivity.onNewIntent), the list of topics
     * under it as before; {@code notHere}, on the main thread, for a message of the place shown or one not on this
     * device. Its place and that place's title are read off the main thread; nothing once the screen goes.
     */
    static void openGalleryMessage(final Activity screen, final String groupId, final ForumTopicPlace shown,
                                   final long id, final Runnable notHere)
    {
        READS.execute(() -> {
            final ForumTopicPlace there = elsewhere(shown, placeOfRowIfHere(id));
            if (there != null)
            {
                held(groupId);
            }
            final String title = (there == null) ? null : titleIfRead(screen, groupId, there);
            screen.runOnUiThread(() -> {
                if (screen.isFinishing() || screen.isDestroyed())
                {
                    return;
                }
                if (there == null)
                {
                    notHere.run();
                    return;
                }
                screen.startActivity(landed(placeIntent(screen, groupId, there, title), id));
            });
        });
    }

    /**
     * The place of the group a message that stands in {@code stands} opens in from a screen of {@code shown}; null
     * where the screen's own log is its place (the group as before and its feed show every row, General and a topic
     * their own), and for a message not here ({@code stands} null).
     */
    @Nullable
    static ForumTopicPlace elsewhere(final ForumTopicPlace shown, @Nullable final ForumTopicPlace stands)
    {
        return ((stands == null) || shown.showsEveryRow() || stands.equals(shown)) ? null : stands;
    }

    /** The place the row {@code id} stands in, as it keeps it; General for a row not here. Off the main thread. */
    static ForumTopicPlace placeOfRow(final long id)
    {
        final ForumTopicPlace place = placeOfRowIfHere(id);
        return (place == null) ? ForumTopicPlace.GENERAL : place;
    }

    /** The place the row {@code id} stands in, as it keeps it; null for a row not here. Off the main thread. */
    @Nullable
    static ForumTopicPlace placeOfRowIfHere(final long id)
    {
        for (final Object[] row : OrmaDatabase.run_query_rows_with_args(PLACE_OF_ROW_SQL, 1, id))
        {
            return ForumTopicPlace.ofTopic((row[0] instanceof String) ? (String) row[0] : null);
        }
        return null;
    }

    /**
     * A message found in the list of chats opens the place it stands in, in a group with topics; false for any other,
     * which opens as before.
     */
    static boolean openMessageHit(@Nullable final Context context, final AirModel.MessageHit hit)
    {
        if ((context == null) || !hit.chatId.startsWith(AirRepository.GROUP_PREFIX))
        {
            return false;
        }
        final String groupId = hit.chatId.substring(AirRepository.GROUP_PREFIX.length());
        if (!ForumTopicPlaces.knowsTopicsOf(groupId))
        {
            return false;
        }
        final ForumTopicPlace place = ForumTopicPlace.ofTopic(hit.topic);
        openPlace(context, groupId, place, titleIfRead(context, groupId, place));
        return true;
    }

    // ---- Show as messages (decision 2: for the group, on this device) ----

    static boolean showsAsMessages(final Context context, @Nullable final String groupId)
    {
        final String key = key(groupId);
        if (key == null)
        {
            return false;
        }
        try
        {
            return MessagePins.prefs(context).getBoolean(FEED_KEY_PREFIX + key, false);
        }
        catch (ClassCastException e)
        {
            return false;
        }
    }

    static void setShowsAsMessages(final Context context, @Nullable final String groupId, final boolean on)
    {
        final String key = key(groupId);
        if (key == null)
        {
            return;
        }
        final SharedPreferences prefs = MessagePins.prefs(context);
        if (on)
        {
            prefs.edit().putBoolean(FEED_KEY_PREFIX + key, true).apply();
        }
        else if (prefs.contains(FEED_KEY_PREFIX + key))
        {
            prefs.edit().remove(FEED_KEY_PREFIX + key).apply();
        }
    }

    /** The group went (left, deleted, rule 21): what this device kept of it for its screens goes with it. */
    static void groupGone(@Nullable final String groupId)
    {
        final Context context = MainActivity.context_s;
        if (context != null)
        {
            groupGone(MessagePins.prefs(context), groupId);
        }
    }

    static void groupGone(final SharedPreferences prefs, @Nullable final String groupId)
    {
        final String key = key(groupId);
        if ((key != null) && prefs.contains(FEED_KEY_PREFIX + key))
        {
            prefs.edit().remove(FEED_KEY_PREFIX + key).apply();
        }
    }

    // ---- the topics held, as the screens show them ----

    /** The topics held for the group, read once and kept; off the main thread the first time. */
    static Map<String, ForumTopicListRules.Topic> held(@Nullable final String groupId)
    {
        final String key = key(groupId);
        if (key == null)
        {
            return Collections.emptyMap();
        }
        final Map<String, ForumTopicListRules.Topic> kept = HELD.get(key);
        if (kept != null)
        {
            return kept;
        }
        final long before = CHANGES.get();
        final Map<String, ForumTopicListRules.Topic> read =
                Collections.unmodifiableMap(new HashMap<>(ForumTopicBook.held(key)));
        synchronized (KEEPING)
        {
            if (CHANGES.get() == before)
            {
                HELD.put(key, read);
            }
        }
        return read;
    }

    /** What {@link #held} kept for the group, without reading it; null until it is read. Any thread. */
    @Nullable
    static Map<String, ForumTopicListRules.Topic> heldIfRead(@Nullable final String groupId)
    {
        final String key = key(groupId);
        return (key == null) ? null : HELD.get(key);
    }

    /**
     * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.15, rule 66): this device's own mutes of the topics of the group,
     * each one's end by the topic, held or not, read once and kept as {@link #held} is; off the main thread the first
     * time. A mute that ended stays until it changes: ChatMute says whether it holds.
     */
    static Map<String, Long> mutes(@Nullable final String groupId)
    {
        final String key = key(groupId);
        if (key == null)
        {
            return Collections.emptyMap();
        }
        final Map<String, Long> kept = MUTES.get(key);
        if (kept != null)
        {
            return kept;
        }
        final long before = CHANGES.get();
        final Map<String, Long> read = Collections.unmodifiableMap(new HashMap<>(ForumTopicBook.mutes(key)));
        synchronized (KEEPING)
        {
            if (CHANGES.get() == before)
            {
                MUTES.put(key, read);
            }
        }
        return read;
    }

    /**
     * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md §5, rules 53 and 60): whether the topic {@code topicId} of the group
     * takes nothing of ours: it is held closed, and the role toxcore gives us now manages none (12.1); a founder and a
     * moderator still write in it. General, a topic not held or held open, and a role toxcore does not say yet take
     * what we write, as a group does. From memory on the main thread (nothing while the topics are not read; the screen
     * of the group reads them, ForumTopicScreens.READS), read off it; the role is asked only of a topic closed. A
     * send whose place was chosen before reads it with {@link #readClosedToUs}.
     */
    static boolean closedToUs(@Nullable final String groupId, @Nullable final String topicId)
    {
        if (!ForumTopicRules.isTopicId(topicId))
        {
            return false;
        }
        final Map<String, ForumTopicListRules.Topic> read = onMainThread() ? heldIfRead(groupId) : held(groupId);
        return closedTo((read == null) ? null : read.get(topicId), () -> AirGroupPanel.selfRole(groupId));
    }

    /** {@link #closedToUs} of a topic held as {@code held}, with our role as {@code selfRole} says it. Pure. */
    static boolean closedTo(@Nullable final ForumTopicListRules.Topic held,
                            final java.util.function.IntSupplier selfRole)
    {
        if ((held == null) || !held.closed)
        {
            return false;
        }
        final int role = selfRole.getAsInt();
        return AirGroupModel.isKnownRole(role) && !GroupPhotoRules.isManager(role);
    }

    /**
     * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md section 5, rules 53 and 60): {@link #closedToUs} as a send whose
     * place was chosen before reads it just before it goes, off the main thread: from what is held now ({@link #held},
     * the read of the screen of a topic), whatever the main thread kept, with our role asked as closedToUs asks it. The
     * main thread holds nothing of a group whose topics changed while its screen was closed. A read that fails counts
     * as closed: what could not be read is never taken as open.
     */
    @WorkerThread
    static boolean readClosedToUs(@Nullable final String groupId, @Nullable final String topicId)
    {
        if (!ForumTopicRules.isTopicId(topicId))
        {
            return false;
        }
        try
        {
            return closedTo(held(groupId).get(topicId), () -> AirGroupPanel.selfRole(groupId));
        }
        catch (Throwable e)
        {
            Log.i(TAG, "readClosedToUs:EE:" + e.getClass().getSimpleName());
            return true;
        }
    }

    /**
     * What is held for the group changed, or a mute of its topics (ForumTopicBook), or for every group with null: it is
     * read again when next asked; the list of chats, the list of topics that hears it (AirRepository.chatWatcher) and
     * the header of a topic on screen read theirs again.
     */
    static void heldChanged(@Nullable final String groupId)
    {
        final String key = key(groupId);
        synchronized (KEEPING)
        {
            CHANGES.incrementAndGet();
            if (key == null)
            {
                HELD.clear();
                MUTES.clear();
            }
            else
            {
                HELD.remove(key);
                MUTES.remove(key);
            }
        }
        try
        {
            AirRepository.requestRefresh();
            final GroupMessageListActivity screen = MainActivity.group_message_list_activity;
            if (screen != null)
            {
                screen.topics_changed(key);
            }
        }
        catch (Throwable e)
        {
            Log.i(TAG, "heldChanged:EE:" + e.getClass().getSimpleName());
        }
    }

    /** A group's id as the rows keep it, in lower case; null for one that is none (GroupPhotoBook.id). */
    @Nullable
    static String key(@Nullable final String groupId)
    {
        return GroupPhotoBook.id((groupId == null) ? null : groupId.trim());
    }

    /** The place a row's topic names, as the counts by place key it: its topic's id, General's for none. */
    static String placeKey(@Nullable final String rowTopic)
    {
        return ForumTopicRules.isTopicId(rowTopic) ? rowTopic : ForumTopicRules.GENERAL;
    }

    /**
     * A topic's title as the screens show it (rule 34): display-safe as a group's name (docs/NAMES.md §8); Unnamed
     * topic for a topic not held, one held with no name and a name that comes out empty.
     */
    static String title(final Context context, @Nullable final ForumTopicListRules.Topic topic)
    {
        final String held = (topic == null) ? null : topic.titleText();
        final String shown = (held == null) ? "" : HelperGroup.group_display_text(held);
        return shown.isEmpty() ? context.getString(R.string.forum_topic_unnamed) : shown;
    }

    /**
     * The title of a place as a screen shows it: General's word, a topic's title; null for the group and its feed, and
     * for a topic while the group's topics are not read yet. Memory only.
     */
    @Nullable
    static String titleIfRead(final Context context, @Nullable final String groupId, final ForumTopicPlace place)
    {
        if (place.kind == ForumTopicPlace.Kind.GENERAL)
        {
            return context.getString(R.string.forum_topic_general);
        }
        if (place.kind != ForumTopicPlace.Kind.TOPIC)
        {
            return null;
        }
        final Map<String, ForumTopicListRules.Topic> read = heldIfRead(groupId);
        return (read == null) ? null : title(context, read.get(place.topic));
    }

    /**
     * The title of the topic a row stands in, from memory on the main thread (null while the topics are not read) and
     * read off it; null for a row of General.
     */
    @Nullable
    static String titleOfRow(final Context context, final GroupMessage m)
    {
        if (!ForumTopicRules.isTopicId(m.forum_topic))
        {
            return null;
        }
        final Map<String, ForumTopicListRules.Topic> read = onMainThread() ? heldIfRead(m.group_identifier)
                                                                          : held(m.group_identifier);
        return (read == null) ? null : title(context, read.get(m.forum_topic));
    }

    /**
     * The glyph of a topic's tile (§5): its icon, an emoji, unless this device hides that emoji (KhandaqEmojiShown);
     * else the first letter of the title it shows.
     */
    static String glyph(@Nullable final ForumTopicListRules.Topic topic, final String shownTitle)
    {
        final String icon = (topic == null) ? "" : topic.iconText();
        if (!icon.isEmpty() && KhandaqEmojiShown.offered(icon))
        {
            return icon;
        }
        return firstLetter(shownTitle);
    }

    /** The first character of {@code text} as a reader sees one, in capitals; "" for none. */
    static String firstLetter(@Nullable final String text)
    {
        final String trimmed = (text == null) ? "" : text.trim();
        if (trimmed.isEmpty())
        {
            return "";
        }
        final BreakIterator characters = BreakIterator.getCharacterInstance(Locale.ROOT);
        characters.setText(trimmed);
        final int end = characters.next();
        return trimmed.substring(0, (end == BreakIterator.DONE) ? trimmed.length() : end).toUpperCase(Locale.ROOT);
    }

    // ---- a row that comes, and the row of the group ----

    /**
     * A row of the group is stored while General or a topic of it is on screen: it is read as it comes when it stands
     * there (HelperGroup.insert_into_group_message_db, once its place is known), and stays unread when it stands in
     * another place. Where every row of the group shows, the place of the row decides nothing: the screen took it as
     * read as it came (GroupMessageListActivity.shows_every_row_of).
     */
    static void readOnScreen(@Nullable final GroupMessage m)
    {
        final GroupMessageListActivity screen = MainActivity.group_message_list_activity;
        if ((m != null) && (screen != null)
            && readAsItComes(m, screen.get_current_place(), screen.get_current_group_id()))
        {
            m.is_new = false;
        }
    }

    /**
     * Whether a new row of a group is read as it comes while {@code place} of the group {@code shown} is on screen:
     * the place is General or a topic, of the row's group, and the row stands there. A screen paused shows "-1".
     */
    static boolean readAsItComes(final GroupMessage m, final ForumTopicPlace place, @Nullable final String shown)
    {
        return m.is_new && (m.group_identifier != null) && !place.showsEveryRow() && place.shows(m.forum_topic)
               && m.group_identifier.equalsIgnoreCase(shown);
    }

    /**
     * The author part of the row of a group in the list of chats (§5, decision 4): the topic its last message stands
     * in, then its author ("Topic › Author"); the topic alone for a message with no author shown, the author alone in
     * General. KHANDAQ (rule 42, 12.15): the author alone too in a group this device knows no topics of, a group left
     * here included. Off the main thread (AirRepository).
     */
    static String previewAuthor(final Context context, final String groupId, final GroupMessage last,
                                final String author)
    {
        if (!ForumTopicRules.isTopicId(last.forum_topic) || !ForumTopicPlaces.knowsTopicsOf(groupId))
        {
            return author;
        }
        final String topic = NameRules.isolate(title(context, held(groupId).get(last.forum_topic)));
        return TextUtils.isEmpty(author) ? topic : topic + TOPIC_AND_AUTHOR + NameRules.isolate(author);
    }

    // ---- an event taken (12.3, §7) ----

    /**
     * The service line of an event taken, in the words of this device's language (§7): the line of its op with the
     * title it sets, or for a close and an open the title held now, as rule 34 shows it. Null for a row that is no
     * event, and without a context.
     */
    @Nullable
    static String eventLine(@Nullable final Context context, final GroupMessage m)
    {
        final ForumTopicRules.EventRead read = ForumTopicRules.readEvent(m.text);
        if ((context == null) || (read.event == null))
        {
            return null;
        }
        final ForumTopicRules.Event event = read.event;
        final String title;
        if (event.title != null)
        {
            final String shown = HelperGroup.group_display_text(event.title);
            title = shown.isEmpty() ? context.getString(R.string.forum_topic_unnamed) : shown;
        }
        else
        {
            final Map<String, ForumTopicListRules.Topic> heldNow = onMainThread() ? heldIfRead(m.group_identifier)
                                                                                  : held(m.group_identifier);
            title = title(context, (heldNow == null) ? null : heldNow.get(event.topic));
        }
        return context.getString(eventWords(event.op), title);
    }

    static int eventWords(final String op)
    {
        switch (op)
        {
            case ForumTopicRules.OP_EDIT:
                return R.string.forum_topic_event_edit;
            case ForumTopicRules.OP_CLOSE:
                return R.string.forum_topic_event_close;
            case ForumTopicRules.OP_OPEN:
                return R.string.forum_topic_event_open;
            case ForumTopicRules.OP_NEW:
            default:
                return R.string.forum_topic_event_new;
        }
    }

    // ---- the list of topics (12.9, rule 35) ----

    /** What a row of the list of topics shows besides the chat list's row: its glyph, its tone, a lock. */
    static final class Tile
    {
        final String glyph;
        final int tone;
        final boolean closed;

        Tile(final String glyph, final int tone, final boolean closed)
        {
            this.glyph = glyph;
            this.tone = tone;
            this.closed = closed;
        }

        /** What the row draws of its own, as its entry compares it (AirModel.Entry.decor): a change draws it again. */
        String key()
        {
            return glyph + '|' + tone + '|' + closed;
        }
    }

    /** The rows of the list of a group's topics, read off the main thread: General first, then its topics. */
    static final class ListRead
    {
        static final ListRead EMPTY = new ListRead(Collections.<AirModel.Entry>emptyList(),
                                                   Collections.<String, Tile>emptyMap(), "", 0L);

        final List<AirModel.Entry> entries;
        final Map<String, Tile> tiles;
        /** The group's name, as the list of chats shows it. */
        final String groupTitle;
        /** KHANDAQ (rule 67): when a mute a row shows ends by itself, in ms; 0 for none, a mute for good ends never. */
        final long nextMuteEndMs;

        ListRead(final List<AirModel.Entry> entries, final Map<String, Tile> tiles, final String groupTitle,
                 final long nextMuteEndMs)
        {
            this.entries = Collections.unmodifiableList(entries);
            this.tiles = Collections.unmodifiableMap(tiles);
            this.groupTitle = groupTitle;
            this.nextMuteEndMs = nextMuteEndMs;
        }
    }

    /** The id of the row of a place in the list of topics: the place's own key, as the list of chats writes it. */
    static String entryId(final String groupId, final String placeKey)
    {
        return AirRepository.GROUP_PREFIX + groupId + ForumTopicPlace.SEPARATOR + placeKey;
    }

    /** The place of a row of the list of topics, by its id; null for an id of no row of it. */
    @Nullable
    static ForumTopicPlace placeOfEntry(final String entryId)
    {
        final int at = entryId.lastIndexOf(ForumTopicPlace.SEPARATOR);
        if (!entryId.startsWith(AirRepository.GROUP_PREFIX) || (at < 0))
        {
            return null;
        }
        final String key = entryId.substring(at + 1);
        if (ForumTopicRules.GENERAL.equals(key))
        {
            return ForumTopicPlace.GENERAL;
        }
        return ForumTopicRules.isTopicId(key) ? ForumTopicPlace.ofTopic(key) : null;
    }

    /**
     * The rows of the list of the topics of the group (rule 35): General, then the topics held by their latest
     * message here, then the ids of messages here no topic held names; each with the newest message shown in it, its
     * time, its unread, the marks of task 19 B and its draft (decision 5). Off the main thread.
     */
    static ListRead readList(final Context context, final String groupId, final String groupTitle)
    {
        final String g = key(groupId);
        if ((g == null) || (TrifaToxService.orma == null))
        {
            return ListRead.EMPTY;
        }
        final Map<String, ForumTopicListRules.Topic> topics = held(g);
        final Map<String, Long> openedAt = new HashMap<>();
        for (final Map.Entry<String, ForumTopicListRules.Topic> topic : topics.entrySet())
        {
            openedAt.put(topic.getKey(), topic.getValue().openedAt);
        }
        final List<String> order = ForumTopicListRules.rows(openedAt, latestOfTopics(g));
        final Map<String, Integer> unread = unreadByPlace(g);
        final Set<String> hidden = GroupHiddenMembers.keysIn(g);
        final ChatBadgeBook book = ChatBadgeBook.get();
        // KHANDAQ (12.15, rule 67): the mute of the group on every row, as on its row in the list of chats, and a
        // topic's own on its row; General has none of its own. A mute for a time ends by itself: the list says when.
        final long nowS = ChatMute.nowSec();
        final long groupUntil = groupMutedUntil(g);
        final boolean groupMuted = ChatMute.isMuted(groupUntil, nowS);
        final Map<String, Long> mutes = mutes(g);
        final List<Long> mutesShown = new ArrayList<>();
        mutesShown.add(groupUntil);
        final List<AirModel.Entry> entries = new ArrayList<>(order.size());
        final Map<String, Tile> tiles = new HashMap<>();
        for (final String id : order)
        {
            final boolean general = ForumTopicRules.GENERAL.equals(id);
            final ForumTopicPlace place = general ? ForumTopicPlace.GENERAL : ForumTopicPlace.ofTopic(id);
            final ForumTopicListRules.Topic topic = general ? null : topics.get(id);
            final String title = general ? context.getString(R.string.forum_topic_general) : title(context, topic);
            // KHANDAQ (inbox #256): the rows its newest was read from, for its line (placeLog).
            final List<GroupMessage> firstRead = new ArrayList<>();
            final GroupMessage last = general ? newestOfGeneral(g, hidden, firstRead)
                                              : newestOfTopic(g, id, hidden, firstRead);
            final long activity = (last == null) ? 0L : ChatListUiHelper.normalize_message_timestamp_ms(
                    GroupMessageLayoutHelper.effectiveSortTimestampMs(last));
            // KHANDAQ (task 54, docs/CHATLIST-LINE.md rule 6): a draft with no words is none, as an empty one.
            final String draft = ChatDraftHelper.shown_draft(ChatDraftHelper.load_group_draft(place.chatId(g)));
            String preview = "";
            AirModel.PreviewStyle style = AirModel.PreviewStyle.MESSAGE;
            ChatListUiHelper.Preview parts = ChatListUiHelper.Preview.EMPTY;
            if (!TextUtils.isEmpty(draft))
            {
                preview = ChatDraftHelper.format_draft_preview(context, draft);
                style = AirModel.PreviewStyle.DRAFT;
            }
            else if (last != null)
            {
                // KHANDAQ (inbox #256, docs/CHATLIST-LINE.md section 5): a photo, a video or an album with the
                // words of its caption, among the messages the place shows around its last (ChatListMediaLine).
                parts = ChatListMediaLine.group(context, placeLog(g, general ? null : id, hidden, last, firstRead),
                                                last).preview;
                preview = parts.text;
            }
            else
            {
                // KHANDAQ (task 54, docs/CHATLIST-LINE.md rule 7): a place with no message to show says so, as a hint.
                preview = context.getString(R.string.air_hint_no_messages);
                style = AirModel.PreviewStyle.HINT;
            }
            final int tone = AirModel.Tone.index(general ? g : id);
            final Long own = general ? null : mutes.get(id);
            if (own != null)
            {
                mutesShown.add(own);
            }
            final boolean muted = groupMuted || ((own != null) && ChatMute.isMuted(own, nowS));
            final Integer count = unread.get(id);
            final String entryId = entryId(g, id);
            final Tile tile = new Tile(general ? GENERAL_GLYPH : glyph(topic, title), tone,
                                       (topic != null) && topic.closed);
            entries.add(new AirModel.Entry(entryId, AirModel.EntryKind.GROUP, title, AirModel.Reach.OWN_NODE, preview,
                                           style, AirRepository.groupDelivery(last),
                                           activity > 0L ? ChatListUiHelper.format_chat_list_time(
                                                   context, AirRepository.shownMs(last)) : "",
                                           activity, 0, (count == null) ? 0 : count, false, null, tone)
                                .withPreview(parts.author, parts.media, parts.kind)
                                .withBadges((book == null) ? ChatBadges.Summary.NONE
                                                           : book.summary(ChatBadgeBook.groupChat(place.viewId(g))))
                                .withMuted(muted).withDecor(tile.key()));
            tiles.put(entryId, tile);
        }
        return new ListRead(entries, tiles, groupTitle, ChatMute.nextChange(nowS, mutesShown) * 1000L);
    }

    /** The muted_until of the group's row, 0 for none. Off the main thread. */
    static long groupMutedUntil(final String groupId)
    {
        try
        {
            final List<GroupDB> rows = TrifaToxService.orma.selectFromGroupDB().group_identifierEq(groupId).toList();
            return ((rows == null) || rows.isEmpty()) ? 0L : rows.get(0).muted_until;
        }
        catch (Throwable e)
        {
            Log.i(TAG, "groupMutedUntil:EE:" + e.getClass().getSimpleName());
            return 0L;
        }
    }

    /** The time of the latest message here of each topic of the group, in ms, as the chat shows it. Off main. */
    static Map<String, Long> latestOfTopics(final String groupId)
    {
        final Map<String, Long> latest = new HashMap<>();
        final String key = key(groupId);
        if (key == null)
        {
            return latest;
        }
        for (final Object[] row : OrmaDatabase.run_query_rows_with_args(LATEST_SQL, 3, key))
        {
            if ((row[0] instanceof String) && ForumTopicRules.isTopicId((String) row[0]))
            {
                latest.put((String) row[0], ChatListUiHelper.normalize_message_timestamp_ms(
                        Math.max(0L, Math.max(number(row[1]), number(row[2])))));
            }
        }
        return latest;
    }

    /**
     * The unread of each place of the group (ForumTopicRules.GENERAL, a topic's id), counted as the chat list counts a
     * group's: an album and its caption once, a file and its line once (MediaAlbumUi, ForwardLineUi). Off main.
     */
    static Map<String, Integer> unreadByPlace(final String groupId)
    {
        final Map<String, Integer> raw = new HashMap<>();
        final String key = key(groupId);
        if (key == null)
        {
            return raw;
        }
        for (final Object[] row : OrmaDatabase.run_query_rows_with_args(UNREAD_SQL, 2, key))
        {
            final String place = placeKey((row[0] instanceof String) ? (String) row[0] : null);
            raw.merge(place, (int) Math.max(0L, number(row[1])), Integer::sum);
        }
        if (raw.isEmpty())
        {
            return raw;
        }
        // KHANDAQ (task 31, 12.15): without the unread messages past their auto-delete end, as the group's
        // (AutoDeleteGroup.unread): the unread of its places add up to its own.
        for (final Map.Entry<String, Integer> ended : AutoDeleteGroup.endedUnreadByPlace(key).entrySet())
        {
            raw.computeIfPresent(placeKey(ended.getKey()), (place, n) -> Math.max(0, n - ended.getValue()));
        }
        return ForwardLineUi.countedGroupUnreadByPlace(key, MediaAlbumUi.countedGroupUnreadByPlace(key, raw));
    }

    /**
     * The newest message General shows: the group's newest shown (ChatListUiHelper, kept) when it stands in General;
     * else the newest of General's own rows, from the group's newest on (index_newest_on_GroupMessage).
     */
    @Nullable
    static GroupMessage newestOfGeneral(final String groupId, final Set<String> hidden)
    {
        return newestOfGeneral(groupId, hidden, null);
    }

    /**
     * As above. KHANDAQ (inbox #256): {@code firstRead}, when given, gets the rows General's own first read took;
     * none when its newest is the group's (placeLog).
     */
    @Nullable
    static GroupMessage newestOfGeneral(final String groupId, final Set<String> hidden,
                                        @Nullable final List<GroupMessage> firstRead)
    {
        final GroupMessage newest = ChatListUiHelper.group_last_message(groupId);
        if ((newest != null) && !ForumTopicRules.isTopicId(newest.forum_topic))
        {
            return newest;
        }
        try
        {
            final List<GroupMessage> read = TrifaToxService.orma.selectFromGroupMessage().
                    group_identifierNewestEq(groupId).forum_topicIsNull().
                    orderByRcvd_timestampDesc().limit(NEWEST_READ).toList();
            if (firstRead != null)
            {
                firstRead.addAll(read);
            }
            GroupMessage shown = newestShown(read, hidden);
            if ((shown == null) && (read.size() == NEWEST_READ))
            {
                shown = newestShown(TrifaToxService.orma.selectFromGroupMessage().
                        group_identifierNewestEq(groupId).forum_topicIsNull().
                        orderByRcvd_timestampDesc().limit(HIDDEN_RUN_READ).toList(), hidden);
            }
            return shown;
        }
        catch (Exception e)
        {
            Log.i(TAG, "newestOfGeneral:EE:" + e.getMessage());
            return null;
        }
    }

    /**
     * KHANDAQ (inbox #256, docs/CHATLIST-LINE.md section 5): the newest messages a place shows, General's
     * ({@code topic} null) or a topic's, among which the line of its last, {@code last}, finds the album or the
     * caption of a picture (ChatListMediaLine), with no read of their own: {@code firstRead}, the rows
     * newestOfGeneral or newestOfTopic read it from, or General's among those the group's newest was read with
     * (ChatListUiHelper.group_last_log). Past a first read that was full, when the last is an item of an album, the
     * newest ChatListMediaLine.LOOK of the place. Without those of members hidden here, past their end, or other
     * parts of a whole; empty when they cannot be read.
     */
    static List<GroupMessage> placeLog(final String groupId, @Nullable final String topic, final Set<String> hidden,
                                       final GroupMessage last, final List<GroupMessage> firstRead)
    {
        try
        {
            if ((topic == null) && firstRead.isEmpty())
            {
                return ForumTopicPlace.GENERAL.shownOf(ChatListUiHelper.group_last_log(groupId));
            }
            final List<GroupMessage> near = GroupWholeShown.shown(
                    AutoDeleteGroup.shown(GroupHiddenMembers.shown(firstRead, hidden)));
            if ((firstRead.size() < NEWEST_READ) || !ChatListMediaLine.mayBeAnAlbumItem(last))
            {
                return (near == null) ? Collections.emptyList() : near;
            }
            final List<GroupMessage> read = (topic == null)
                    ? TrifaToxService.orma.selectFromGroupMessage().group_identifierNewestEq(groupId)
                            .forum_topicIsNull().orderByRcvd_timestampDesc().limit(ChatListMediaLine.LOOK).toList()
                    : TrifaToxService.orma.selectFromGroupMessage().group_identifierEq(groupId)
                            .forum_topicEq(topic).orderBySent_timestampDesc().limit(ChatListMediaLine.LOOK).toList();
            final List<GroupMessage> shown = GroupWholeShown.shown(
                    AutoDeleteGroup.shown(GroupHiddenMembers.shown(read, hidden)));
            return (shown == null) ? Collections.emptyList() : shown;
        }
        catch (Exception e)
        {
            Log.i(TAG, "placeLog:EE:" + e.getMessage());
            return Collections.emptyList();
        }
    }

    /** The newest message a topic shows, from its newest rows on (index_forum_topic_on_GroupMessage). */
    @Nullable
    static GroupMessage newestOfTopic(final String groupId, final String topic, final Set<String> hidden)
    {
        return newestOfTopic(groupId, topic, hidden, null);
    }

    /**
     * As above. KHANDAQ (inbox #256): {@code firstRead}, when given, gets the rows its first read took (placeLog).
     */
    @Nullable
    static GroupMessage newestOfTopic(final String groupId, final String topic, final Set<String> hidden,
                                      @Nullable final List<GroupMessage> firstRead)
    {
        try
        {
            final List<GroupMessage> read = TrifaToxService.orma.selectFromGroupMessage().
                    group_identifierEq(groupId).forum_topicEq(topic).
                    orderBySent_timestampDesc().limit(NEWEST_READ).toList();
            if (firstRead != null)
            {
                firstRead.addAll(read);
            }
            GroupMessage shown = newestShown(read, hidden);
            if ((shown == null) && (read.size() == NEWEST_READ))
            {
                shown = newestShown(TrifaToxService.orma.selectFromGroupMessage().
                        group_identifierEq(groupId).forum_topicEq(topic).
                        orderBySent_timestampDesc().limit(HIDDEN_RUN_READ).toList(), hidden);
            }
            return shown;
        }
        catch (Exception e)
        {
            Log.i(TAG, "newestOfTopic:EE:" + e.getMessage());
            return null;
        }
    }

    /** Of rows read, the one the chat shows latest, as the list of chats takes a group's (ChatListUiHelper). */
    @Nullable
    static GroupMessage newestShown(@Nullable final List<GroupMessage> read, final Set<String> hidden)
    {
        // KHANDAQ (task 50, docs/LONG-TEXTS.md 7.4): a whole stands at its first, with its words.
        final List<GroupMessage> shown = GroupWholeShown.shown(
                AutoDeleteGroup.shown(GroupHiddenMembers.shown(read, hidden)));
        GroupMessage latest = null;
        long latestTs = Long.MIN_VALUE;
        if (shown == null)
        {
            return null;
        }
        for (final GroupMessage candidate : shown)
        {
            final long ts = GroupMessageLayoutHelper.effectiveSortTimestampMs(candidate);
            if ((latest == null) || (ts >= latestTs))
            {
                latest = candidate;
                latestTs = ts;
            }
        }
        return latest;
    }

    private static long number(@Nullable final Object value)
    {
        return (value instanceof Number) ? ((Number) value).longValue() : 0L;
    }

    private static boolean onMainThread()
    {
        try
        {
            return Looper.myLooper() == Looper.getMainLooper();
        }
        catch (Throwable e)
        {
            return false;
        }
    }
}
