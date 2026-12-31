package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Looper;
import android.os.SystemClock;
import android.text.Layout;
import android.text.Spanned;
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.view.MotionEvent;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

import com.vanniktech.emoji.EmojiManager;
import com.vanniktech.emoji.google.GoogleEmojiProvider;
import com.zoffcc.applications.sorm.GroupMessage;

import org.junit.After;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ApplicationProvider;

import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static com.zoffcc.applications.trifa.GroupCaptionMentionsTest.block;
import static com.zoffcc.applications.trifa.MediaAlbumTest.ALBUM;
import static com.zoffcc.applications.trifa.MediaAlbumTest.item;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (GRP-38, DESIGN-group-contacts-private-mentions.md section 3, Showing): the caption of a photo, a video or an
 * album sent to a group draws the members its block names as its text draws them (GroupMentionHelper): bold, in the
 * ink of the bubble of its file, and a tap opens that member; the places of a search are marked as well. The rows are
 * bound as GroupMessagelistAdapter binds them (ChatCaptionHelper.apply_group_caption_state), the caption of an album as
 * MediaAlbumUi.drawAlbum draws it (drawCaption). The members are the stand-in of AirLiveOverride: personA and personB,
 * besides us. The unit tests have no resources of the app: the inks are those of the tokens (BubbleTokens), where ours
 * and theirs are one ink, so what the ink tells here is that the caption takes the ink of its bubble, not the colour
 * its view had before.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class GroupCaptionMentionsDrawnTest
{
    private static final String GROUP = "6d".repeat(32);
    private static final String SELF = "5E".repeat(32);
    private static final String PERSON_A = "A1".repeat(32);
    private static final String PERSON_B = "B2".repeat(32);
    private static final String PERSON_C = "C3".repeat(32);
    private static final long T0 = 1_795_000_000_000L; // 2026-11-18, milliseconds
    /** A colour the view of a caption has before it is bound: the one it starts with, or that of a row it drew. */
    private static final int BEFORE = 0xFFD0021B;
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    @Rule
    public final Screens screens = new Screens();

    private AirLiveOverride.Source sourceBefore;
    private String queryBefore;
    private long nextId = 1;

    @BeforeClass
    public static void installTheSet()
    {
        // The view of a caption draws its emoji from the set the app installs (MainActivity).
        EmojiManager.install(new GoogleEmojiProvider());
    }

    @Before
    public void theMembersOfTheGroup()
    {
        sourceBefore = AirLiveOverride.source;
        queryBefore = MessageListFragment.search_messages_text;
        MessageListFragment.search_messages_text = null;
        AirLiveOverride.source = new AirLiveOverride.Source()
        {
            @Override
            public boolean ownsFriend(final String publicKey)
            {
                return false;
            }

            @Override
            public boolean ownsGroup(final String groupId)
            {
                return GROUP.equalsIgnoreCase(groupId);
            }

            @Override
            public boolean groupConnected(final String groupId)
            {
                return true;
            }

            @Override
            public int groupSelfRole(final String groupId)
            {
                return AirGroupModel.ROLE_USER;
            }

            @Override
            public String groupSelfPublicKey(final String groupId)
            {
                return null;
            }

            @Override
            public List<HelperGroup.GroupMemberDisplay> groupMembers(final String groupId)
            {
                return Arrays.asList(member(PERSON_A, "personA"), member(PERSON_B, "personB"));
            }

            @Override
            public long[] groupCounts(final String groupId)
            {
                return new long[]{3, 0};
            }
        };
    }

    @After
    public void putItBack()
    {
        AirLiveOverride.source = sourceBefore;
        MessageListFragment.search_messages_text = queryBefore;
    }

    // ---- the caption of a photo ----

    /**
     * The block names personA: under our photo "@personA" is bold, in the ink of the bubble, whatever colour the view
     * had before; "@personB", a member the block does not name, stays words, as in the text (NAMES.md section 4).
     */
    @Test
    public void a_member_the_caption_of_a_photo_names_is_drawn_bold_in_the_ink_of_its_bubble()
    {
        final CaptionHolder holder = new CaptionHolder(tokens());
        bindUnderThePhoto(holder, ourPhoto(), ourCaption(block(PERSON_A, "personA") + "@personA and @personB, look"));
        assertEquals("@personA and @personB, look", holder.caption.getText().toString());
        assertEquals("the mention of personA under the photo", "bold " + ink(AirBubbleFill.OWN),
                     look(holder.caption, "@personA"));
        assertEquals("personB, whom its block does not name, stays words", "", look(holder.caption, "@personB"));
    }

    /** A tap on "@personA" in the caption opens the page of that member in the group, as in the text. */
    @Test
    public void a_tap_on_a_member_the_caption_of_a_photo_names_opens_that_member()
    {
        final Activity activity = screens.build(Activity.class).setup().get();
        final CaptionHolder holder = new CaptionHolder(BubbleTokens.context(activity, 1f));
        activity.setContentView(holder.itemView);
        final String words = "look, @personA";
        bindUnderThePhoto(holder, ourPhoto(), ourCaption(block(PERSON_A, "personA") + words));
        shadowOf(Looper.getMainLooper()).idle();

        tap(holder.caption, words.indexOf("personA"));
        final Intent opened = shadowOf(activity).getNextStartedActivity();
        assertNotNull("a tap on @personA opened nothing", opened);
        assertEquals(GroupPeerInfoActivity.class.getName(), opened.getComponent().getClassName());
        assertEquals(PERSON_A, opened.getStringExtra("peer_pubkey"));
        assertEquals(GROUP, opened.getStringExtra("group_id"));
    }

    /**
     * A search marks its query in the caption (MSG-13) and the mention stays drawn. The query of a person's chat stands
     * for the group's here: ChatSearchMarks.queryOf reads the group's under a GroupMessageListActivity alone.
     */
    @Test
    public void a_search_marks_its_query_in_a_caption_and_keeps_its_mentions_drawn()
    {
        MessageListFragment.search_messages_text = "sea";
        final CaptionHolder holder = new CaptionHolder(tokens());
        bindUnderThePhoto(holder, ourPhoto(), ourCaption(block(PERSON_A, "personA") + "@personA by the sea"));
        assertEquals("the mention of personA beside the places of the query", "bold " + ink(AirBubbleFill.OWN),
                     look(holder.caption, "@personA"));
        assertEquals("the place of the query", "bold " + token("kq_ink") + " on " + token("kq_selected"),
                     look(holder.caption, "sea"));
    }

    /** NAMES.md section 4: the block names personA by a handle that is not the one we derive from their name. */
    @Test
    public void a_handle_the_block_gives_that_is_not_the_members_stays_words()
    {
        final CaptionHolder holder = new CaptionHolder(tokens());
        bindUnderThePhoto(holder, ourPhoto(), ourCaption(block(PERSON_A, "personAx") + "@personAx look"));
        assertEquals("@personAx look", holder.caption.getText().toString());
        assertEquals("", look(holder.caption, "@personAx"));
    }

    // ---- the caption of an album ----

    /** Under the grid of an album of theirs the mention is drawn as under a photo, in the ink of their bubble. */
    @Test
    public void a_member_the_caption_of_an_album_names_is_drawn_as_under_a_photo()
    {
        final Context views = tokens();
        final MediaAlbumUi.Album album = albumOf(views, theirItem(0, false), theirItem(1, false),
                                                 theirText(block(PERSON_A, "personA") + "@personA by the sea"));
        final CaptionHolder holder = new CaptionHolder(views);
        MediaAlbumUi.drawCaption(views, holder.itemView, album);
        assertEquals("@personA by the sea", holder.caption.getText().toString());
        assertEquals("the mention of personA under the album", "bold " + ink(AirBubbleFill.OTHER),
                     look(holder.caption, "@personA"));
        // The album draws its caption after its entry inked it: code in it lies on the plate of their bubble, not on
        // that of a message that mentions you, which is the colour of their bubble itself.
        assertEquals("the plate of code under the album", token(BubbleTokens.colorName(AirBubbleFill.OTHER.plate)),
                     hex(holder.caption.formatPlate()));
    }

    /**
     * The caption of a forwarded album is its line (DESIGN-forward-multi.md 5.1): the words under "Forwarded from",
     * drawn as words, as those of a forwarded photo are (ForwardLineUi.bindFile).
     */
    @Test
    public void the_caption_of_a_forwarded_album_stays_words_as_that_of_a_forwarded_photo()
    {
        final Context views = tokens();
        final String line = AirForward.MARK + "Forwarded from personC\n@personA by the sea";
        final MediaAlbumUi.Album album = albumOf(views, theirItem(0, true), theirItem(1, true), theirText(line));
        assertTrue(album.forwarded());
        final CaptionHolder holder = new CaptionHolder(views);
        MediaAlbumUi.drawCaption(views, holder.itemView, album);
        assertEquals("@personA by the sea", holder.caption.getText().toString());
        assertEquals("@personA under a forwarded album", "", look(holder.caption, "@personA"));
    }

    // ---- one way of drawing them ----

    /** The text of a group and the caption of its file draw their words and mentions by one method, with no copy. */
    @Test
    public void the_caption_and_the_text_of_a_group_draw_their_mentions_by_one_method()
    {
        final String helper = read(JAVA + "GroupMentionHelper.java");
        assertTrue("bindMessageText draws its words by showWords",
                   bare(body(helper, "static void bindMessageText(")).contains(
                           "showWords(textView,body,parsed.mentions,groupIdentifier,searchHighlight,linkListener);"));
        assertEquals("one place sets the spans of the mentions", 2,
                     bare(helper).split("applyMentionSpans\\(", -1).length - 1);
        final String caption = bare(read(JAVA + "ChatCaptionHelper.java"));
        assertTrue(caption.contains("GroupMentionHelper.showWords(tv,caption,"));
        assertFalse(caption.contains("applyMentionSpans"));
        assertFalse(caption.contains("setMentionModeColor"));
    }

    // ---- the rows ----

    private GroupMessage row(final int type, final boolean ours, final long at, final String text)
    {
        final GroupMessage m = new GroupMessage();
        m.id = nextId++;
        m.TRIFA_MESSAGE_TYPE = type;
        m.direction = ours ? 1 : 0;
        m.group_identifier = GROUP;
        m.tox_group_peer_pubkey = ours ? SELF : PERSON_C;
        m.sent_timestamp = at;
        m.rcvd_timestamp = at;
        m.text = text;
        return m;
    }

    private GroupMessage ourPhoto()
    {
        return row(TRIFA_MSG_FILE.value, true, T0, "photo.jpg");
    }

    private GroupMessage ourCaption(final String text)
    {
        return row(TRIFA_MSG_TYPE_TEXT.value, true, T0 + 2_000L, text);
    }

    /** Item {@code index} of an album of two photos of theirs with a caption, forwarded or not. */
    private GroupMessage theirItem(final int index, final boolean forwarded)
    {
        final GroupMessage m = row(TRIFA_MSG_FILE.value, false, T0 + index * 400L, "photo" + index + ".jpg");
        final String tag = item(ALBUM, index, 2, 0, true);
        m.msg_id_hash = forwarded ? ForwardLine.forwardedAlbum(tag) : tag;
        return m;
    }

    private GroupMessage theirText(final String text)
    {
        return row(TRIFA_MSG_TYPE_TEXT.value, false, T0 + 2_000L, text);
    }

    private static HelperGroup.GroupMemberDisplay member(final String key, final String name)
    {
        final HelperGroup.GroupMemberDisplay member = new HelperGroup.GroupMemberDisplay();
        member.pubkey = key;
        member.name = name;
        return member;
    }

    // ---- binding them ----

    /** The views of the rows made with the tokens, which give their colours. */
    private static Context tokens()
    {
        return BubbleTokens.context(ApplicationProvider.getApplicationContext(), 1f);
    }

    /** The row of {@code photo} bound into {@code holder} as GroupMessagelistAdapter binds it, the caption first. */
    private static void bindUnderThePhoto(final CaptionHolder holder, final GroupMessage photo,
                                          final GroupMessage caption)
    {
        final Context context = holder.itemView.getContext();
        final List<GroupMessage> rows = new ArrayList<>(Arrays.asList(photo, caption));
        ChatCaptionHelper.apply_group_caption_state(context, rows, 0, holder,
                                                    new GroupMessagelistAdapter(context, rows).album_index);
    }

    /** The album the chat makes of {@code rows}, as its adapter holds them; its first item is the first row. */
    private static MediaAlbumUi.Album albumOf(final Context context, final GroupMessage... rows)
    {
        final MediaAlbumUi.Album album = new GroupMessagelistAdapter(context, new ArrayList<>(Arrays.asList(rows)))
                .album_index.albumOf(rows[0].id);
        assertNotNull("the photos make an album", album);
        return album;
    }

    /** A tap on the character at {@code offset} of {@code view}, where it lays it out. */
    private static void tap(final TextView view, final int offset)
    {
        final Layout layout = view.getLayout();
        assertNotNull("the caption is laid out", layout);
        final int line = layout.getLineForOffset(offset);
        final float x = (layout.getPrimaryHorizontal(offset) + layout.getPrimaryHorizontal(offset + 1)) / 2f
                        + view.getTotalPaddingLeft();
        final float y = (layout.getLineTop(line) + layout.getLineBottom(line)) / 2f + view.getTotalPaddingTop();
        for (final int action : new int[]{MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP})
        {
            final long now = SystemClock.uptimeMillis();
            final MotionEvent event = MotionEvent.obtain(now, now, action, x, y, 0);
            view.dispatchTouchEvent(event);
            event.recycle();
        }
    }

    // ---- how the words are drawn ----

    /**
     * How {@code part} of the words of {@code view} is drawn: "bold" where a bold span holds all of it, then the colour
     * of each span of a colour over all of it, then "on" and the colour of each ground; "" for words drawn as words.
     */
    private static String look(final TextView view, final String part)
    {
        final CharSequence words = view.getText();
        final int start = words.toString().indexOf(part);
        assertTrue("\"" + part + "\" in \"" + words + "\"", start >= 0);
        final int end = start + part.length();
        final List<String> look = new ArrayList<>();
        if (words instanceof Spanned)
        {
            final Spanned spanned = (Spanned) words;
            for (final StyleSpan span : spanned.getSpans(start, end, StyleSpan.class))
            {
                if (covers(spanned, span, start, end) && (span.getStyle() == Typeface.BOLD))
                {
                    look.add("bold");
                }
            }
            for (final ForegroundColorSpan span : spanned.getSpans(start, end, ForegroundColorSpan.class))
            {
                if (covers(spanned, span, start, end))
                {
                    look.add(hex(span.getForegroundColor()));
                }
            }
            for (final BackgroundColorSpan span : spanned.getSpans(start, end, BackgroundColorSpan.class))
            {
                if (covers(spanned, span, start, end))
                {
                    look.add("on " + hex(span.getBackgroundColor()));
                }
            }
        }
        return String.join(" ", look);
    }

    private static boolean covers(final Spanned words, final Object span, final int start, final int end)
    {
        return (words.getSpanStart(span) <= start) && (words.getSpanEnd(span) >= end);
    }

    /** The ink of the words of a bubble of {@code fill}, as AirTranscript.inkWords gives it. */
    private static String ink(final AirBubbleFill fill)
    {
        return token(BubbleTokens.colorName(fill.ink));
    }

    private static String token(final String colour)
    {
        return hex(BubbleTokens.color(colour, false));
    }

    private static String hex(final int colour)
    {
        return String.format("#%08X", colour);
    }

    /** A row with the view of a caption as the layouts of a file have it (TextAfterAlbumTest, AirMessageLinksTest). */
    private static final class CaptionHolder extends RecyclerView.ViewHolder
    {
        final AirEntryTextView caption;

        CaptionHolder(final Context context)
        {
            super(new FrameLayout(context));
            itemView.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                                   ViewGroup.LayoutParams.WRAP_CONTENT));
            caption = new AirEntryTextView(context);
            caption.setId(R.id.ft_caption_text);
            caption.setTextColor(BEFORE);
            ((FrameLayout) itemView).addView(caption);
        }
    }
}
