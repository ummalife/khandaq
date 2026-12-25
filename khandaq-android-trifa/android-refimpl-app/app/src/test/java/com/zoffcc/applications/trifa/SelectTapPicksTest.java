package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.RelativeLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.Message;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static com.zoffcc.applications.trifa.BubbleRows.frames;
import static com.zoffcc.applications.trifa.BubbleRows.framesOnTheClock;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, C03 Select; design/DESIGN.md Select): in Select a tap on the message just above the one picked
 * picks it too, and reacts to nothing. Until 20.12.2026 a pill of the quick reactions stood over the message picked
 * (AirReactionBar), over the message above it, and took that tap: a reaction went on the message picked and Select
 * ended (an emulator with Android 16, in Saved Messages: twice of twice). Here a log of Saved Messages made in the
 * test, three notes of 100 px, the last one picked as the menu's Select leaves it, and the tap goes through the window
 * as a finger's does.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class SelectTapPicksTest
{
    private static final int ROW = 100;

    @Rule
    public final Screens screens = new Screens();

    private InMemoryOrma db;
    @Nullable
    private SelectTakesTheFieldTest.FakeMode mode;

    @Before
    public void setUp()
    {
        framesOnTheClock();
        db = new InMemoryOrma();
        TrifaToxService.orma = db;
        clearChoice();
    }

    @After
    public void tearDown()
    {
        if (mode != null)
        {
            mode.finish();
        }
        clearChoice();
        MessageListActivity.amode = null;
        MessageListActivity.amode_save_menu_item = null;
        MessageListActivity.amode_info_menu_item = null;
        TrifaToxService.orma = null;
    }

    @Test
    public void a_tap_on_the_message_above_the_one_picked_picks_it_and_reacts_to_nothing() throws Exception
    {
        final List<Message> notes = new ArrayList<>();
        for (final String words : new String[]{"Note one", "Note two", "Note three"})
        {
            final Message note = new Message();
            note.tox_friendpubkey = FavoritesChatHelper.CHAT_ID;
            note.direction = 1;
            note.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
            note.text = words;
            note.id = db.insertIntoMessage(note);
            notes.add(note);
        }
        final NotesChat chat = screens.build(NotesChat.class).setup().get();
        final Context words = words(chat);
        chat.show(words, notes);
        frames(5);

        // Select as the menu's Select leaves it: the note held down in the choice, then the bar at the top made and
        // prepared on it (start_selection).
        final long picked = notes.get(2).id;
        MainActivity.selected_messages.add(picked);
        MainActivity.selected_messages_text_only.add(picked);
        mode = new SelectTakesTheFieldTest.FakeMode(words, new ToolbarActionMode(words));
        MessageListActivity.amode = mode;
        assertTrue(mode.callback.onCreateActionMode(mode, mode.menu));
        MessageListActivity.amode_save_menu_item = mode.menu.findItem(R.id.action_save);
        MessageListActivity.amode_info_menu_item = mode.menu.findItem(R.id.action_info);
        mode.invalidate();
        frames(5);
        assertTrue("the note picked can take a reaction", HelperMessageReaction.canReactToCurrentSelection());

        tap(chat, rowOf(chat.list, "Note two"));
        frames(5);

        // A reaction runs on its executor; one would be there by the time a task queued after it ran.
        final CountDownLatch done = new CountDownLatch(1);
        HelperMessageReaction.reaction_executor.execute(done::countDown);
        assertTrue(done.await(5, TimeUnit.SECONDS));
        for (final Message note : notes)
        {
            final String reactions = db.selectFromMessage().idEq(note.id).toList().get(0).reactions;
            assertTrue("a reaction went on " + note.text + ": " + reactions, TextUtils.isEmpty(reactions));
        }
        assertFalse("Select ended", mode.finished);
        assertEquals("the note above was not picked", Arrays.asList(picked, notes.get(1).id),
                     new ArrayList<>(MainActivity.selected_messages));
    }

    private static void clearChoice()
    {
        MainActivity.selected_messages.clear();
        MainActivity.selected_messages_text_only.clear();
        MainActivity.selected_messages_incoming_file.clear();
    }

    /** The row of the log that shows {@code words}. */
    private static View rowOf(final RecyclerView list, final String words)
    {
        for (int i = 0; i < list.getChildCount(); i++)
        {
            final View row = list.getChildAt(i);
            if ((row instanceof TextView) && words.contentEquals(((TextView) row).getText()))
            {
                return row;
            }
        }
        throw new AssertionError("no row of " + words);
    }

    /** A finger's tap on the middle of {@code view}, given to the window: whatever stands over it there takes it. */
    private static void tap(final Activity screen, final View view)
    {
        final int[] at = new int[2];
        view.getLocationInWindow(at);
        final float x = at[0] + view.getWidth() / 2f;
        final float y = at[1] + view.getHeight() / 2f;
        final View window = screen.getWindow().getDecorView();
        final long down = SystemClock.uptimeMillis();
        final MotionEvent press = MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, x, y, 0);
        final MotionEvent lift = MotionEvent.obtain(down, down + 50, MotionEvent.ACTION_UP, x, y, 0);
        window.dispatchTouchEvent(press);
        window.dispatchTouchEvent(lift);
        press.recycle();
        lift.recycle();
    }

    /**
     * The app's sizes, colours, glyphs and words, which the unit tests do not have: the sizes of its dimens files,
     * grey, a plain ground and the number of the word.
     */
    private static Context words(final Context base)
    {
        final Resources real = base.getResources();
        final float density = real.getDisplayMetrics().density;
        final Resources resources = new Resources(real.getAssets(), real.getDisplayMetrics(), real.getConfiguration())
        {
            @Override
            public float getDimension(final int id)
            {
                final String name = BubbleTokens.name(R.dimen.class, id);
                return (name == null) ? super.getDimension(id) : BubbleTokens.dimension(name) * density;
            }

            @Override
            public int getDimensionPixelSize(final int id)
            {
                return ours(id) ? Math.round(getDimension(id)) : super.getDimensionPixelSize(id);
            }

            @Override
            public int getDimensionPixelOffset(final int id)
            {
                return ours(id) ? (int) getDimension(id) : super.getDimensionPixelOffset(id);
            }

            @Override
            public int getColor(final int id, @Nullable final Theme theme)
            {
                return ours(id) ? Color.GRAY : super.getColor(id, theme);
            }

            @Override
            public ColorStateList getColorStateList(final int id, @Nullable final Theme theme)
            {
                return ours(id) ? ColorStateList.valueOf(Color.GRAY) : super.getColorStateList(id, theme);
            }

            @Override
            public Drawable getDrawable(final int id, @Nullable final Theme theme)
            {
                return ours(id) ? new ColorDrawable(Color.GRAY) : super.getDrawable(id, theme);
            }

            @Override
            public CharSequence getText(final int id)
            {
                return ours(id) ? "#" + Integer.toHexString(id) : super.getText(id);
            }

            @Override
            public String getString(final int id)
            {
                return String.valueOf(getText(id));
            }

            @Override
            public String getString(final int id, final Object... formatArgs)
            {
                return String.valueOf(getText(id));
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

    private static boolean ours(final int id)
    {
        return (id >>> 24) == 0x7f;
    }

    /** A chat of Saved Messages for the test: its log alone, in the layout the chats keep it in. */
    public static class NotesChat extends Activity implements AirSelectBar.Host
    {
        RecyclerView list;

        void show(final Context words, final List<Message> notes)
        {
            final RelativeLayout log = new RelativeLayout(words);
            list = new RecyclerView(words);
            list.setId(R.id.msg_rv_list);
            list.setLayoutManager(new LinearLayoutManager(words));
            list.setAdapter(new Notes(words, notes));
            log.addView(list, new RelativeLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                              ViewGroup.LayoutParams.MATCH_PARENT));
            setContentView(log);
            assertNotNull(findViewById(R.id.msg_rv_list));
        }

        @Override
        public void selectTakesComposer(final boolean takes)
        {
        }

        @Override
        public void selectionChanged()
        {
        }
    }

    /** The chat's adapter with rows of plain words, each a tap that picks its note as a row of the chat does. */
    private static final class Notes extends MessagelistAdapter
    {
        private final List<Message> notes;

        Notes(final Context context, final List<Message> notes)
        {
            super(context, notes);
            this.notes = notes;
        }

        @Override
        public int getItemViewType(final int position)
        {
            return 0;
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull final ViewGroup parent, final int viewType)
        {
            final TextView row = new TextView(parent.getContext());
            row.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ROW));
            return new RecyclerView.ViewHolder(row)
            {
            };
        }

        @Override
        public void onBindViewHolder(@NonNull final RecyclerView.ViewHolder holder, final int position)
        {
            final Message note = notes.get(position);
            ((TextView) holder.itemView).setText(note.text);
            holder.itemView.setOnClickListener(v -> MessageListActivity.onClick_message_helper(v, false, note));
        }

        @Override
        @SuppressWarnings("rawtypes")
        public void onBindViewHolder(@NonNull final RecyclerView.ViewHolder holder, final int position,
                                     @NonNull final List payloads)
        {
            onBindViewHolder(holder, position);
        }
    }
}
