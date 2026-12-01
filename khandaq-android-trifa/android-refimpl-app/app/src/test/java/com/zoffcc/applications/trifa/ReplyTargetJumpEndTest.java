package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.Resources;
import android.graphics.Color;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (owner, 29.11): the end of a chat, where its down button goes away and the way back to the replies is done
 * (ReplyReturn), is where its last message shows. The chats counted the first message shown plus the rows laid out,
 * and a list gliding to a message lays out a screen of rows ahead of it on the way (LinearLayoutManager's extra space
 * for a smooth scroll), which stay laid out past the screen once it stops: a glide that stopped a few rows short of
 * the end, as the down button's back to a reply near it, counted as the end. The chat forgot the rest of the way and
 * hid its button, and the next message that came took the list away to the end.
 * <p>
 * The list here is on a window, so that it glides as on a phone: a row per message, laid out from the end.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ReplyTargetJumpEndTest
{
    private static final int WIDTH = 400;
    private static final int HEIGHT = 800;
    private static final int ROW = 100;
    private static final int ROWS = 60;
    /** The chat of the glide below: its end eight rows past the reply gone back to. */
    private static final int SHORT = 46;

    private RecyclerView list;
    private LinearLayoutManager layout;

    /** A chat of {@code rows} messages on a window, opened at its end. */
    private void chat(final int rows)
    {
        chat(rows, 0);
    }

    /** As above, its last {@code folded} rows folded into the one before them (an album's other rows): no height. */
    private void chat(final int rows, final int folded)
    {
        final Activity screen = Robolectric.buildActivity(Activity.class).setup().get();
        list = new RecyclerView(screen);
        layout = new LinearLayoutManager(screen);
        layout.setStackFromEnd(true);
        list.setLayoutManager(layout);
        list.setAdapter(new Rows(grey(screen), rows, folded));
        final FrameLayout root = new FrameLayout(screen);
        root.addView(list, new FrameLayout.LayoutParams(WIDTH, HEIGHT));
        screen.setContentView(root);
        frames(5);
    }

    /** What the chats counted as their end before: the first message shown plus the rows laid out. */
    private boolean countedAsTheEnd()
    {
        return layout.findFirstVisibleItemPosition() + layout.getChildCount() >= layout.getItemCount();
    }

    @Test
    public void at_rest_the_end_is_where_it_was()
    {
        chat(ROWS);
        assertTrue(ReplyTargetJump.showsTheEnd(layout));
        assertTrue(countedAsTheEnd());
        // the last message just off the screen
        list.scrollBy(0, -(ROW + ROW / 2));
        frames(2);
        assertFalse(ReplyTargetJump.showsTheEnd(layout));
        assertFalse(countedAsTheEnd());
        // a screen up
        list.scrollBy(0, -HEIGHT);
        frames(2);
        assertFalse(ReplyTargetJump.showsTheEnd(layout));
        assertFalse(countedAsTheEnd());

        // a chat of fewer messages than a screen shows its end
        chat(3);
        assertTrue(ReplyTargetJump.showsTheEnd(layout));
        assertTrue(countedAsTheEnd());

        // and an empty one, as before, does not
        chat(0);
        assertFalse(ReplyTargetJump.showsTheEnd(layout));
        assertFalse(countedAsTheEnd());
    }

    @Test
    public void a_glide_that_stops_a_few_rows_short_of_the_end_is_not_at_the_end()
    {
        // a screen up from the end: rows 30 to 37 show
        chat(SHORT);
        list.scrollBy(0, -HEIGHT);
        frames(2);
        assertEquals(SHORT - 16, layout.findFirstVisibleItemPosition());
        assertEquals(SHORT - 9, layout.findLastVisibleItemPosition());

        final List<Boolean> counted = new ArrayList<>();
        final List<Boolean> shown = new ArrayList<>();
        list.addOnScrollListener(new RecyclerView.OnScrollListener()
        {
            @Override
            public void onScrolled(@NonNull final RecyclerView view, final int dx, final int dy)
            {
                counted.add(countedAsTheEnd());
                shown.add(ReplyTargetJump.showsTheEnd(layout));
            }
        });

        // the reply gone back to is the row under the screen, eight rows from the end: it comes to the middle
        ReplyTargetJump.show(list, SHORT - 8);
        frames(120);

        assertFalse("the list glided", shown.isEmpty());
        final View reply = layout.findViewByPosition(SHORT - 8);
        assertTrue("in the middle", Math.abs((reply.getTop() + reply.getBottom()) / 2 - HEIGHT / 2) <= 1);
        assertTrue("the last messages are under the screen", layout.findLastVisibleItemPosition() < SHORT - 1);
        assertFalse("so the list is not at its end", ReplyTargetJump.showsTheEnd(layout));
        assertFalse(shown.get(shown.size() - 1));
        // what the chats counted: the rows laid out under the screen on the way made it the end
        assertEquals("laid out to the last row", SHORT - 1,
                     layout.getPosition(layout.getChildAt(layout.getChildCount() - 1)));
        assertTrue(counted.get(counted.size() - 1));

        // and once at the end, the end it is
        list.scrollToPosition(SHORT - 1);
        frames(5);
        assertTrue(ReplyTargetJump.showsTheEnd(layout));
    }

    @Test
    public void an_album_sent_last_is_the_end_of_its_chat()
    {
        // KHANDAQ (owner task 4, QA 01.12): an album of five with its caption: four rows and the caption folded into
        // its first, with no height, on the bottom edge of the list.
        chat(ROWS, 5);
        assertEquals("the album shows", ROWS - 6, layout.findLastVisibleItemPosition());
        assertTrue(ReplyTargetJump.showsTheEnd(layout));
        // a new message after it: the end as before
        chat(ROWS + 1, 0);
        assertTrue(ReplyTargetJump.showsTheEnd(layout));
        // the album just under the screen is not the end
        chat(ROWS, 5);
        list.scrollBy(0, -(ROW + ROW / 2));
        frames(2);
        assertFalse(ReplyTargetJump.showsTheEnd(layout));
        // and a chat that is one album only shows its end
        chat(6, 5);
        assertTrue(ReplyTargetJump.showsTheEnd(layout));

        // Back from the album's preview, the rows written meanwhile are ours only: the chat follows them to its end
        // (MessageListFragment), where rows of the other person would bring the down button.
        final List<com.zoffcc.applications.sorm.Message> rows = new ArrayList<>();
        for (final int direction : new int[]{0, 1, 0, 1, 1, 1})
        {
            final com.zoffcc.applications.sorm.Message m = new com.zoffcc.applications.sorm.Message();
            m.direction = direction;
            rows.add(m);
        }
        assertEquals(2, MessageListFragment.incoming_rows(rows));
        assertEquals(0, MessageListFragment.incoming_rows(null));
        final String fragment = source("MessageListFragment.java").replaceAll("\\s+", "");
        final int before = fragment.indexOf("finalintincoming_old=incoming_rows(data_values);");
        final int load = fragment.indexOf("adapter.add_list_clear(ml);", before);
        final int follow = fragment.indexOf("&&is_at_bottom&&(incoming_rows(data_values)==incoming_old)"
                                            + "&&(listingsView!=null)){", load);
        final int end = fragment.indexOf("listingsView.scrollToPosition(adapter.getItemCount()-1);}"
                                         + "elseif(from_resume_fragment", follow);
        assertTrue((before > 0) && (load > before) && (follow > load) && (end > follow));
    }

    @Test
    public void both_chats_take_their_end_from_the_last_message_shown()
    {
        for (final String fragment : new String[]{"MessageListFragment.java", "GroupMessageListFragment.java"})
        {
            final String code = AntispamOnRequestTest.code(source(fragment)).replaceAll("\\s+", " ");
            final int scrolled = code.indexOf("public void onScrolled(RecyclerView recyclerView, int dx, int dy)");
            assertTrue(fragment, scrolled >= 0);
            final int end = code.indexOf("if (ReplyTargetJump.showsTheEnd(linearLayoutManager)) {", scrolled);
            assertTrue(fragment, end > scrolled);
            assertFalse(fragment, code.contains("pastVisibleItems + visibleItemCount >= totalItemCount"));
        }
    }

    /** As many frames of the screen as asked, 16 ms each. */
    private static void frames(final int count)
    {
        for (int i = 0; i < count; i++)
        {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16));
        }
    }

    /** The glow on the message that comes is in a colour of the app's, which the unit tests do not have: grey. */
    private static Context grey(final Context base)
    {
        final Resources real = base.getResources();
        final Resources resources = new Resources(real.getAssets(), real.getDisplayMetrics(), real.getConfiguration())
        {
            @Override
            public int getColor(final int id, @Nullable final Theme theme)
            {
                return ((id >>> 24) == 0x7f) ? Color.GRAY : super.getColor(id, theme);
            }
        };
        return new ContextWrapper(base)
        {
            @Override
            public Resources getResources()
            {
                return resources;
            }
        };
    }

    private static final class Rows extends RecyclerView.Adapter<RecyclerView.ViewHolder>
    {
        private final Context context;
        private final int count;
        private final int folded;

        Rows(final Context context, final int count, final int folded)
        {
            this.context = context;
            this.count = count;
            this.folded = folded;
        }

        @Override
        public int getItemViewType(final int position)
        {
            return (position >= count - folded) ? 1 : 0;
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull final ViewGroup parent, final int viewType)
        {
            final View row = new View(context);
            // a folded row as ChatCaptionHelper.collapse_row leaves it: no height, gone
            row.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                              (viewType == 1) ? 0 : ROW));
            row.setVisibility((viewType == 1) ? View.GONE : View.VISIBLE);
            return new RecyclerView.ViewHolder(row)
            {
            };
        }

        @Override
        public void onBindViewHolder(@NonNull final RecyclerView.ViewHolder holder, final int position)
        {
        }

        @Override
        public int getItemCount()
        {
            return count;
        }
    }

    private static String source(final String name)
    {
        final String path = "src/main/java/com/zoffcc/applications/trifa/" + name;
        try
        {
            File file = new File(path);
            if (!file.exists())
            {
                file = new File("app/" + path);
            }
            return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
        }
        catch (Exception e)
        {
            throw new AssertionError(path, e);
        }
    }
}
