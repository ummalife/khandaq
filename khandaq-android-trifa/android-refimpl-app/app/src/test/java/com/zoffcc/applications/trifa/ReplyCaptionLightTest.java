package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.Message;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.util.ArrayList;
import java.util.List;

import static com.zoffcc.applications.trifa.BubbleRows.bubble;
import static com.zoffcc.applications.trifa.BubbleRows.frames;
import static com.zoffcc.applications.trifa.BubbleRows.framesOnTheClock;
import static com.zoffcc.applications.trifa.ReplyCaptionTest.ME;
import static com.zoffcc.applications.trifa.ReplyCaptionTest.SEA;
import static com.zoffcc.applications.trifa.ReplyCaptionTest.directFile;
import static com.zoffcc.applications.trifa.ReplyCaptionTest.directText;
import static com.zoffcc.applications.trifa.ReplyCaptionTest.head;
import static com.zoffcc.applications.trifa.ReplyCaptionTest.words;
import static org.junit.Assert.assertEquals;

/**
 * KHANDAQ (01.12.2026, inbox #109): a tap on the quote of a photo with a caption lights the bubble that shows the
 * photo, frame by frame on Robolectric's clock (BubbleRows.framesOnTheClock), as the other tests of the light run
 * (ReplyTargetLightTest). ReplyCaptionTest has the rest: its runner reads the wall clock, System.nanoTime too, and the
 * frames of a screen on a paused clock never come there.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class ReplyCaptionLightTest
{
    private static final int WIDTH = 400;
    private static final int HEIGHT = 800;
    private static final int ROW = 100;
    /** The light of a message in frames of 16 ms. */
    private static final int LIGHT = (int) (ReplyTargetJump.FLASH_MS / 16);

    @Rule
    public final Screens screens = new Screens();

    private Context context;
    private String savedToxId;

    @Before
    public void setUp()
    {
        context = words(RuntimeEnvironment.getApplication());
        TrifaToxService.orma = new InMemoryOrma();
        savedToxId = TRIFAGlobals.global_my_toxid;
        TRIFAGlobals.global_my_toxid = ME + "000000000000";
    }

    @After
    public void tearDown()
    {
        TrifaToxService.orma = null;
        TRIFAGlobals.global_my_toxid = savedToxId;
    }

    @Test
    public void the_tap_lights_the_bubble_that_shows_the_message()
    {
        // Forty texts with a photo and its caption among them, as one entry.
        final List<Message> log = new ArrayList<>();
        for (int i = 0; i < 40; i++)
        {
            log.add((i == 20) ? directFile(100 + i, "me", i * 60_000L, "photo.jpg")
                              : directText(100 + i, "me", (i == 21) ? (20 * 60_000L + 300) : (i * 60_000L),
                                           (i == 21) ? SEA : ("message " + i)));
        }
        framesOnTheClock();
        final Activity screen = screens.build(Activity.class).setup().get();
        final Context tokens = BubbleTokens.context(screen, 1f);
        final Context strings = context;
        final MessagelistAdapter adapter = new MessagelistAdapter(strings, log)
        {
            @Override
            public int getItemViewType(final int position)
            {
                return ChatCaptionHelper.is_merged_caption(strings, log, position, album_index)
                       ? 1 : 0;
            }

            @NonNull
            @Override
            public RecyclerView.ViewHolder onCreateViewHolder(@NonNull final ViewGroup parent, final int viewType)
            {
                // A folded row as ChatCaptionHelper.collapse_row leaves it: no height, gone.
                final View row = BubbleRows.row(tokens, (viewType == 1) ? 0 : ROW);
                row.setVisibility((viewType == 1) ? View.GONE : View.VISIBLE);
                return new RecyclerView.ViewHolder(row)
                {
                };
            }

            @Override
            public void onBindViewHolder(@NonNull final RecyclerView.ViewHolder holder, final int position)
            {
                bubble(holder.itemView).bindMessage(position + 1L);
            }
        };
        assertEquals(1, adapter.getItemViewType(21));
        final RecyclerView list = new RecyclerView(screen);
        list.setLayoutManager(new LinearLayoutManager(screen));
        list.setAdapter(adapter);
        final FrameLayout root = new FrameLayout(screen);
        root.addView(list, new FrameLayout.LayoutParams(WIDTH, HEIGHT));
        screen.setContentView(root);
        frames(5);

        // By the caption's words, by the label, and by the head of the caption itself: the photo, in the middle, alone.
        final long photoMs = 20 * 60_000L;
        final MessageReplyHelper.ReplyMeta[] heads = {head(0, photoMs, "me", SEA), head(0, photoMs, "me", "Photo"),
                                                      head(121, photoMs + 300, "me", SEA)};
        for (final MessageReplyHelper.ReplyMeta head : heads)
        {
            list.scrollToPosition(0);
            frames(2 * LIGHT);
            ReplyTargetJump.show(list, adapter.findPositionForReply(head));
            for (int i = 0; (i < 200) && (lit(list, 20) == 0f); i++)
            {
                frames(1);
            }
            frames(LIGHT / 2);
            assertEquals(head.previewText, 1f, lit(list, 20), 0f);
            assertEquals(head.previewText, 0f, lit(list, 19), 0f);
            assertEquals(head.previewText, 0f, lit(list, 22), 0f);
            final View row = list.findViewHolderForAdapterPosition(20).itemView;
            assertEquals(head.previewText, HEIGHT / 2, (row.getTop() + row.getBottom()) / 2, 1);
        }
    }

    private static float lit(final RecyclerView list, final int position)
    {
        final RecyclerView.ViewHolder row = list.findViewHolderForAdapterPosition(position);
        return (row == null) ? 0f : bubble(row.itemView).ground().selected();
    }
}
