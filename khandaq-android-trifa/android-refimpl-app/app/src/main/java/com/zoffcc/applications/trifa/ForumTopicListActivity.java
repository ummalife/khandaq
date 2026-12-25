package com.zoffcc.applications.trifa;

import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.Log;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.ImageView;

import com.zoffcc.applications.sorm.GroupDB;

import org.khandaq.messenger.R;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

/**
 * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md §5, 12.9 and 12.15; T4): the list of the topics of a group, which a
 * group with topics opens on. General first, then its topics by their latest message here (rule 35); each row as a
 * chat's in the list of chats, with the glyph of its topic in the tone of its id on the sunken ground, the lock of a
 * closed topic, its unread, the marks of task 19 B and its draft. A tap opens the topic, or General, as a conversation
 * of its own over this list; Show as messages (its menu) shows the group as one feed from now on, for this group on
 * this device.
 * <p>
 * The rows are read on a worker (ForumTopicScreens.readList) as the screen starts and when a change is told
 * (AirRepository.chatWatcher): one read at a time, changes told together make one read, and one read at most comes in
 * ChatGalleryPace.GAP_MS. Nothing changes, nothing is read.
 */
public final class ForumTopicListActivity extends AirScreenActivity
{
    private static final String TAG = "trifa.ForumTopicList";

    /** The extra of the intent that opens the list: the group's id. */
    static final String EXTRA_GROUP = "forum_topic_group";

    /** The lists of topics open, on the main thread: a Leave or a Delete closes its group's ({@link #closeFor}). */
    private static final List<WeakReference<ForumTopicListActivity>> OPEN = new ArrayList<>();

    private final Handler main = new Handler(Looper.getMainLooper());
    @Nullable
    private String groupId = null;
    @Nullable
    private AirAdapter adapter = null;
    /** What the rows show now, their tiles by the id of their row. */
    private ForumTopicScreens.ListRead shown = ForumTopicScreens.ListRead.EMPTY;

    private final ChatGalleryPace pace = new ChatGalleryPace(new ChatGalleryPace.Timer()
    {
        @Override
        public void post(final Runnable step, final long delayMs)
        {
            main.postDelayed(step, delayMs);
        }

        @Override
        public void cancel(final Runnable step)
        {
            main.removeCallbacks(step);
        }
    }, new ChatGalleryPace.Reads()
    {
        @Override
        public void readAll()
        {
            read();
        }

        @Override
        public void readProgress()
        {
            // The list has nothing under way of its own.
        }
    }, System::currentTimeMillis);
    /** A change told on any thread, posted once to the main thread until it is taken. */
    private final AtomicBoolean changePosted = new AtomicBoolean(false);
    private final Runnable takeChange = () -> {
        changePosted.set(false);
        pace.changed();
    };
    /** What the screen in front hears (AirRepository): any message, receipt, mark or topic that changed. */
    private final Runnable chatWatcher = () -> {
        if (changePosted.compareAndSet(false, true))
        {
            main.post(takeChange);
        }
    };

    @Override
    protected int screenTitle()
    {
        return R.string.forum_topic_topics;
    }

    @Override
    protected int screenLayout()
    {
        return R.layout.air_forum_topic_list;
    }

    @Override
    protected void onCreate(@Nullable final Bundle savedInstanceState)
    {
        super.onCreate(savedInstanceState);
        groupId = ForumTopicScreens.key(getIntent().getStringExtra(EXTRA_GROUP));
        if (groupId == null)
        {
            finish();
            return;
        }
        OPEN.add(new WeakReference<>(this));
        final RecyclerView list = findViewById(R.id.air_forum_topic_list);
        list.setLayoutManager(new LinearLayoutManager(this));
        adapter = new AirAdapter(new AirAdapter.Listener()
        {
            @Override
            public void onOpen(final AirModel.Entry entry)
            {
                open(entry);
            }

            @Override
            public boolean onMenu(final View anchor, final AirModel.Entry entry)
            {
                // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rules 54, 55 and 66): Rename topic, and Close topic or
                // Reopen topic, while we manage the topics of the group; Mute notifications of the topic for every
                // member.
                return ForumTopicManage.rowMenu(ForumTopicListActivity.this, anchor, groupId,
                                                ForumTopicScreens.placeOfEntry(entry.id));
            }

            @Override
            public void onOpenMessage(final AirModel.MessageHit hit)
            {
            }

            @Override
            public void onAccept(final View control, final AirModel.Request request)
            {
            }

            @Override
            public void onDecline(final View control, final AirModel.Request request)
            {
            }
        });
        adapter.setRowDecor(this::decorate);
        list.setAdapter(adapter);
    }

    @Override
    protected void onStart()
    {
        super.onStart();
        if (adapter == null)
        {
            return;
        }
        AirRepository.chatWatcher = chatWatcher;
        // What changed while the list was away was told to nobody: it reads now.
        pace.start();
    }

    @Override
    protected void onStop()
    {
        pace.stop();
        if (AirRepository.chatWatcher == chatWatcher)
        {
            AirRepository.chatWatcher = null;
        }
        super.onStop();
    }

    @Override
    protected void onDestroy()
    {
        for (final Iterator<WeakReference<ForumTopicListActivity>> open = OPEN.iterator(); open.hasNext(); )
        {
            final ForumTopicListActivity list = open.next().get();
            if ((list == null) || (list == this))
            {
                open.remove();
            }
        }
        super.onDestroy();
    }

    /**
     * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.15): the group {@code groupId} was left or deleted here
     * (AirGroupDossierActivity): its list of topics closes too, whatever stands over it, so that the list of chats
     * comes back as before the topics, and no list of a group left stays behind with its topics gone. Main thread.
     */
    static void closeFor(@Nullable final String groupId)
    {
        final String key = ForumTopicScreens.key(groupId);
        if (key == null)
        {
            return;
        }
        for (final WeakReference<ForumTopicListActivity> open : new ArrayList<>(OPEN))
        {
            final ForumTopicListActivity list = open.get();
            if ((list != null) && key.equals(list.groupId) && !list.isFinishing())
            {
                list.finish();
            }
        }
    }

    @Override
    public boolean onCreateOptionsMenu(final Menu menu)
    {
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rules 54 and 55): New topic, while we manage the topics of the
        // group (onPrepareOptionsMenu).
        menu.add(Menu.NONE, R.id.forum_topic_new, Menu.NONE, R.string.forum_topic_new);
        // Decision 2: kept for the group on this device; the feed takes the place of the list.
        menu.add(Menu.NONE, R.id.forum_topic_show_as_messages, Menu.NONE, R.string.forum_topic_show_as_messages)
            .setCheckable(true).setChecked(false);
        return super.onCreateOptionsMenu(menu);
    }

    /**
     * KHANDAQ (rules 19 and 55): New topic only while we are online in the group, its founder or a moderator, and
     * fewer than 100 topics are held here (from memory: the list reads them first).
     */
    @Override
    public boolean onPrepareOptionsMenu(final Menu menu)
    {
        final MenuItem newTopic = menu.findItem(R.id.forum_topic_new);
        if (newTopic != null)
        {
            final Map<String, ForumTopicListRules.Topic> held = ForumTopicScreens.heldIfRead(groupId);
            newTopic.setVisible(ForumTopicManage.weManage(groupId) && (held != null)
                                && ForumTopicManage.opensMore(held.size()));
        }
        return super.onPrepareOptionsMenu(menu);
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull final MenuItem item)
    {
        if ((item.getItemId() == R.id.forum_topic_new) && (groupId != null))
        {
            ForumTopicManage.askNew(this, groupId);
            return true;
        }
        if ((item.getItemId() == R.id.forum_topic_show_as_messages) && (groupId != null))
        {
            ForumTopicScreens.setShowsAsMessages(this, groupId, true);
            startActivity(ForumTopicScreens.placeIntent(this, groupId, ForumTopicPlace.FEED, null));
            finish();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    /** A row's place opens over the list, with the title the row shows until its screen reads its own. */
    private void open(final AirModel.Entry entry)
    {
        final ForumTopicPlace place = ForumTopicScreens.placeOfEntry(entry.id);
        if ((place == null) || (groupId == null))
        {
            return;
        }
        startActivity(ForumTopicScreens.placeIntent(this, groupId, place, entry.title));
    }

    /** The rows read on the worker; the answer goes to the screen and to the pace. */
    private void read()
    {
        final String group = groupId;
        if (group == null)
        {
            pace.allFailed();
            return;
        }
        final Context context = this;
        ForumTopicScreens.READS.execute(() -> {
            ForumTopicScreens.ListRead read;
            try
            {
                read = ForumTopicScreens.readList(context, group, groupTitle(group));
            }
            catch (Throwable e)
            {
                Log.i(TAG, "read:EE:" + e.getClass().getSimpleName());
                read = null;
            }
            final ForumTopicScreens.ListRead answer = read;
            main.post(() -> {
                if (answer == null)
                {
                    pace.allFailed();
                    return;
                }
                if (!isDestroyed())
                {
                    show(answer);
                }
                // KHANDAQ (rule 67): read again as a mute that a row shows ends by itself.
                pace.allRead(false, answer.nextMuteEndMs);
            });
        });
    }

    /** The group's name as the list of chats shows it (AirRepository.groupEntry). Off the main thread. */
    static String groupTitle(final String groupId)
    {
        final String title = HelperGroup.get_effective_group_title(HelperGroup.tox_group_by_groupid__wrapper(groupId),
                                                                   groupId);
        if (!TextUtils.isEmpty(title))
        {
            return title;
        }
        String stored = null;
        try
        {
            final List<GroupDB> rows = TrifaToxService.orma.selectFromGroupDB().group_identifierEq(groupId).toList();
            stored = ((rows == null) || rows.isEmpty()) ? null : rows.get(0).name;
        }
        catch (Throwable e)
        {
            Log.i(TAG, "groupTitle:EE:" + e.getClass().getSimpleName());
        }
        return HelperGroup.group_list_title(null, stored, groupId);
    }

    /** Main thread. */
    private void show(final ForumTopicScreens.ListRead read)
    {
        shown = read;
        // KHANDAQ (rule 19): New topic follows the topics held as they are read.
        invalidateOptionsMenu();
        setBarSubtitle(TextUtils.isEmpty(read.groupTitle) ? null : read.groupTitle);
        final AirAdapter rows = adapter;
        if (rows == null)
        {
            return;
        }
        final List<AirModel.Item> items = new ArrayList<>(read.entries.size());
        final Map<String, AirModel.Entry> byId = new HashMap<>();
        for (final AirModel.Entry entry : read.entries)
        {
            items.add(AirModel.Item.of(entry));
            byId.put(entry.id, entry);
        }
        final AirModel.Snapshot snapshot = new AirModel.Snapshot(
                Collections.singletonList(new AirModel.Section(AirModel.SectionKind.PINNED, items)),
                new AirModel.Counts(0, 0), null);
        rows.setContext(Collections.<String, ChatBubbleUiHelper.AvatarMeta>emptyMap(), byId);
        rows.submitList(snapshot.rows);
    }

    /**
     * What a row of the list draws of its own once it is bound as a chat's: the glyph of its topic for a tile, the
     * lock of a closed topic after its preview, and that it is closed in what TalkBack hears.
     */
    private void decorate(final View row, final AirTileView tile, final ImageView after, final AirModel.Entry entry)
    {
        final ForumTopicScreens.Tile own = shown.tiles.get(entry.id);
        if (own == null)
        {
            after.setImageResource(R.drawable.kq_ic_bell_off);
            return;
        }
        tile.bind(AirTileView.Kind.TOPIC, own.glyph, own.tone);
        if (own.closed)
        {
            after.setImageResource(R.drawable.kq_ic_lock);
            after.setVisibility(View.VISIBLE);
            final CharSequence said = row.getContentDescription();
            final String closed = getString(R.string.forum_topic_closed);
            row.setContentDescription(TextUtils.isEmpty(said) ? closed
                                                              : said + SpokenJoin.of(this).sentences + closed);
        }
        else
        {
            after.setImageResource(R.drawable.kq_ic_bell_off);
            after.setVisibility(entry.muted ? View.VISIBLE : View.GONE);
        }
    }
}
