package com.zoffcc.applications.trifa;

import android.app.Application;
import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.vanniktech.emoji.EmojiManager;
import com.vanniktech.emoji.google.GoogleEmojiProvider;
import com.zoffcc.applications.sorm.GroupMessage;

import org.junit.After;
import org.junit.Before;
import org.junit.BeforeClass;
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
import static com.zoffcc.applications.trifa.MediaAlbumTest.ALBUM;
import static com.zoffcc.applications.trifa.MediaAlbumTest.item;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4, Not sent): under the words of a caption of ours that did not go
 * with its photo, its video or its album, the entry shows the mark of a message that did not go and the word of one
 * (air_delivery_failed), and TalkBack says the words and that word as one, before the state of the file; the file
 * keeps its own mark, and nothing offers Send again. A caption in the fields of its file's BEGIN, one that went as
 * texts, a member's and a row that names another file have no such mark, and with the switch off
 * (GroupCaptionFields.sendOn) none has. The rows are bound as GroupMessagelistAdapter binds them
 * (ChatCaptionHelper.apply_group_caption_state), the caption of an album as MediaAlbumUi.drawAlbum draws it
 * (drawCaption). The unit tests have no resources of the app: the word comes from the app's strings
 * (GroupRelayedHistoryTest.AppStrings), and the sentences of the entries are read in their sources.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class GroupCaptionNotSentMarkTest
{
    private static final String GROUP = "7e".repeat(32);
    private static final String SELF = "6A".repeat(32);
    private static final String MEMBER = "D4".repeat(32);
    private static final long T0 = 1_795_000_000_000L; // 2026-11-18, milliseconds
    private static final String TAIL_HASH = "5b".repeat(32);
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    private boolean sendWas;
    private long nextId = 1;

    @BeforeClass
    public static void installTheSet()
    {
        // The view of a caption draws its emoji from the set the app installs (MainActivity).
        EmojiManager.install(new GoogleEmojiProvider());
    }

    @Before
    public void theSwitchOn()
    {
        sendWas = GroupCaptionFields.sendOn;
        GroupCaptionFields.sendOn = true;
    }

    @After
    public void putItBack()
    {
        GroupCaptionFields.sendOn = sendWas;
    }

    // ---- the mark ----

    /** Our photo whose caption did not go with it: under the words of the caption, the mark of one not sent. */
    @Test
    public void under_a_caption_of_ours_that_did_not_go_with_its_photo_stands_the_mark_of_one_not_sent()
    {
        final Holder holder = new Holder(context());
        final GroupMessage photo = ourPhoto("");
        bind(holder, photo, captionOf(photo, "At the river"));
        assertEquals("At the river", holder.caption.getText().toString());
        assertEquals(View.VISIBLE, holder.caption.getVisibility());
        assertEquals("the mark under the caption", View.VISIBLE, holder.mark.getVisibility());
    }

    /**
     * No mark under a caption in the fields of its file's BEGIN, one of a file of ours from before the way (as texts),
     * a member's, or a row of ours that names another file.
     */
    @Test
    public void a_caption_in_the_fields_one_as_texts_a_members_and_one_of_another_file_have_no_mark()
    {
        final Holder holder = new Holder(context());
        final GroupMessage inFields = ourPhoto(TAIL_HASH);
        bind(holder, inFields, captionOf(inFields, "In the fields"));
        assertEquals(View.VISIBLE, holder.caption.getVisibility());
        assertEquals("in the fields", View.GONE, holder.mark.getVisibility());

        final GroupMessage before = ourPhoto(null);
        final GroupMessage asText = row(TRIFA_MSG_TYPE_TEXT.value, true, T0 + 2_000L, "As a text");
        asText.message_id_tox = "0a0b0c0d";
        bind(holder, before, asText);
        assertEquals(View.VISIBLE, holder.caption.getVisibility());
        assertEquals("as texts", View.GONE, holder.mark.getVisibility());

        final GroupMessage theirs = row(TRIFA_MSG_FILE.value, false, T0, "photo.jpg");
        theirs.begin_caption = "";
        bind(holder, theirs, captionOf(theirs, "Their words"));
        assertEquals(View.VISIBLE, holder.caption.getVisibility());
        assertEquals("a member's", View.GONE, holder.mark.getVisibility());

        final GroupMessage other = ourPhoto("");
        final GroupMessage named = captionOf(ourPhoto(""), "Of another file");
        bind(holder, other, named);
        assertEquals(View.VISIBLE, holder.caption.getVisibility());
        assertEquals("of another file", View.GONE, holder.mark.getVisibility());
    }

    /** The view of an entry is drawn again for another row: the mark goes with the caption it was of. */
    @Test
    public void an_entry_drawn_again_for_another_row_drops_the_mark()
    {
        final Holder holder = new Holder(context());
        final GroupMessage notGone = ourPhoto("");
        bind(holder, notGone, captionOf(notGone, "At the river"));
        assertEquals("shown first", View.VISIBLE, holder.mark.getVisibility());

        final GroupMessage inFields = ourPhoto(TAIL_HASH);
        bind(holder, inFields, captionOf(inFields, "In the fields"));
        assertEquals("another caption", View.GONE, holder.mark.getVisibility());

        bind(holder, notGone, captionOf(notGone, "At the river"));
        assertEquals(View.VISIBLE, holder.mark.getVisibility());
        bindAlone(holder, ourPhoto(""));
        assertEquals(View.GONE, holder.caption.getVisibility());
        assertEquals("no caption", View.GONE, holder.mark.getVisibility());

        bind(holder, notGone, captionOf(notGone, "At the river"));
        assertEquals(View.VISIBLE, holder.mark.getVisibility());
        // The line of a forwarded file shows its words where a caption stands (ForwardLineUi.bindFile).
        ChatCaptionHelper.show_caption(holder.itemView, "A line of a forward", false);
        assertEquals(View.VISIBLE, holder.caption.getVisibility());
        assertEquals("the words of a forward", View.GONE, holder.mark.getVisibility());
    }

    /** TalkBack says the words of a caption that did not go and "not sent" as one; of any other caption, nothing. */
    @Test
    public void talkback_says_the_words_of_a_caption_that_did_not_go_and_not_sent_as_one()
    {
        final Holder holder = new Holder(context());
        final GroupMessage notGone = ourPhoto("");
        bind(holder, notGone, captionOf(notGone, "At the river"));
        final Context strings = new GroupRelayedHistoryTest.AppStrings(context());
        assertEquals("one element", "At the river, not sent",
                     ChatCaptionHelper.spokenNotSent(strings, holder.caption, SpokenJoin.ENGLISH));

        final GroupMessage inFields = ourPhoto(TAIL_HASH);
        bind(holder, inFields, captionOf(inFields, "In the fields"));
        assertNull(ChatCaptionHelper.spokenNotSent(strings, holder.caption, SpokenJoin.ENGLISH));
    }

    /** Under an album of ours whose caption did not go with it the mark stands as under a photo. */
    @Test
    public void under_an_album_of_ours_whose_caption_did_not_go_stands_the_mark()
    {
        final Context views = context();
        final GroupMessage first = ourItem(0, "");
        final MediaAlbumUi.Album album = albumOf(views, first, ourItem(1, ""), captionOf(first, "By the sea"));
        assertTrue("its caption did not go", album.captionNotSent());
        final Holder holder = new Holder(views);
        MediaAlbumUi.drawCaption(views, holder.itemView, album);
        assertEquals("By the sea", holder.caption.getText().toString());
        assertEquals("the mark under the album's caption", View.VISIBLE, holder.mark.getVisibility());

        final GroupMessage sent = ourItem(0, TAIL_HASH);
        final MediaAlbumUi.Album inFields = albumOf(views, sent, ourItem(1, TAIL_HASH), captionOf(sent, "Sent"));
        assertFalse(inFields.captionNotSent());
        MediaAlbumUi.drawCaption(views, holder.itemView, inFields);
        assertEquals(View.GONE, holder.mark.getVisibility());
    }

    /** The switch off: no caption has the mark, and TalkBack says the caption as it does today. */
    @Test
    public void with_the_switch_off_no_caption_has_the_mark()
    {
        GroupCaptionFields.sendOn = false;
        final Holder holder = new Holder(context());
        final GroupMessage notGone = ourPhoto("");
        bind(holder, notGone, captionOf(notGone, "At the river"));
        assertEquals(View.VISIBLE, holder.caption.getVisibility());
        assertEquals(View.GONE, holder.mark.getVisibility());
        assertNull(ChatCaptionHelper.spokenNotSent(new GroupRelayedHistoryTest.AppStrings(context()), holder.caption,
                                                   SpokenJoin.ENGLISH));
        final GroupMessage first = ourItem(0, "");
        assertFalse(albumOf(context(), first, ourItem(1, ""), captionOf(first, "By the sea")).captionNotSent());
        assertFalse(GroupBeginCaption.notSentWith(notGone, captionOf(notGone, "At the river")));
    }

    // ---- where the entries say it ----

    /**
     * The sentence of a file's entry says the caption that did not go with it as one element, before the state of the
     * file, in place of its words at the end; that of an album says it in place of its caption. The entry and the
     * album show the mark after the caption is bound, and the meta follows its line.
     */
    @Test
    public void the_entries_say_and_show_a_caption_that_did_not_go()
    {
        final String describe = bare(body(read(JAVA + "AirFileEntry.java"),
                                          "private static void describe(final Context context, final Views v, "
                                          + "final Entry e)"));
        final String said = "finalStringcaptionNotSent=ChatCaptionHelper.spokenNotSent(context,v.caption,join);"
                            + "append(sentence,captionNotSent,join);";
        assertTrue("TalkBack says the caption that did not go before the state of its file",
                   describe.contains(said + "append(sentence,e.note,join);append(sentence,spokenState(context,"
                                     + "e.status,e.note),join);"));
        assertTrue("and not its words again", describe.contains(
                "if(captionNotSent==null){if(visible(v.caption)){append(sentence,v.caption.getText(),join);}}"));
        final String album = bare(read(JAVA + "MediaAlbumUi.java"));
        assertTrue(album.contains("finalStringnotSent=ChatCaptionHelper.spokenNotSent(context,itemView.findViewById("
                                  + "R.id.ft_caption_text),join);"));
        assertTrue(album.contains("(notSent==null)?caption:notSent,"));
        assertTrue(album.contains("AirEditHistory.bindCaption(itemView,album.caption);"
                                  + "ChatCaptionHelper.show_not_sent(itemView,album.captionNotSent());"));
        final String caption = bare(read(JAVA + "ChatCaptionHelper.java"));
        assertTrue(caption.contains("AirEditHistory.bindCaption(holder.itemView,caption);show_not_sent(holder.itemView,"
                                    + "GroupBeginCaption.notSentWith(m,caption));"));
        final String entry = bare(read(JAVA + "AirFileEntry.java"));
        assertTrue(entry.contains("v.frame.setTailText(v.caption);v.frame.setTailMark(v.root.findViewById("
                                  + "R.id.air_caption_not_sent));"));
    }

    // ---- the rows ----

    private GroupMessage row(final int type, final boolean ours, final long at, final String text)
    {
        final GroupMessage m = new GroupMessage();
        m.id = nextId++;
        m.TRIFA_MESSAGE_TYPE = type;
        m.direction = ours ? 1 : 0;
        m.group_identifier = GROUP;
        m.tox_group_peer_pubkey = ours ? SELF : MEMBER;
        m.sent_timestamp = at;
        m.rcvd_timestamp = at;
        m.text = text;
        return m;
    }

    /** A photo of ours whose caption took {@code way}: a hash, "" for none that went with it, null for no way. */
    private GroupMessage ourPhoto(final String way)
    {
        final GroupMessage m = row(TRIFA_MSG_FILE.value, true, T0, "photo.jpg");
        m.message_id_tox = "";
        m.begin_caption = way;
        return m;
    }

    /** Item {@code index} of an album of two photos of ours with a caption, whose caption took {@code way}. */
    private GroupMessage ourItem(final int index, final String way)
    {
        final GroupMessage m = row(TRIFA_MSG_FILE.value, true, T0 + index * 400L, "photo" + index + ".jpg");
        m.msg_id_hash = item(ALBUM, index, 2, 0, true);
        m.message_id_tox = "";
        m.begin_caption = way;
        return m;
    }

    /** The row of the caption of {@code file}, as the write of its first BEGIN marks it: its file's row, no id. */
    private GroupMessage captionOf(final GroupMessage file, final String words)
    {
        final GroupMessage m = row(TRIFA_MSG_TYPE_TEXT.value, file.direction == 1, T0 + 2_000L, words);
        m.message_id_tox = "";
        m.begin_caption = Long.toString(file.id);
        return m;
    }

    // ---- binding them ----

    /** The views of the rows made with the tokens, which give their colours. */
    private static Context context()
    {
        return BubbleTokens.context(ApplicationProvider.getApplicationContext(), 1f);
    }

    /** The row of {@code photo} bound into {@code holder} as GroupMessagelistAdapter binds it, its caption after it. */
    private static void bind(final Holder holder, final GroupMessage photo, final GroupMessage caption)
    {
        final Context context = holder.itemView.getContext();
        final List<GroupMessage> rows = new ArrayList<>(Arrays.asList(photo, caption));
        ChatCaptionHelper.apply_group_caption_state(context, rows, 0, holder,
                                                    new GroupMessagelistAdapter(context, rows).album_index);
    }

    private static void bindAlone(final Holder holder, final GroupMessage photo)
    {
        final Context context = holder.itemView.getContext();
        final List<GroupMessage> rows = new ArrayList<>(Arrays.asList(photo));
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

    /**
     * A row with the views of a caption as the layouts of a file of ours have them (message_list_ft_outgoing): the
     * words, and under them the mark, gone until it is shown.
     */
    private static final class Holder extends RecyclerView.ViewHolder
    {
        final AirEntryTextView caption;
        final TextView mark;

        Holder(final Context context)
        {
            super(new LinearLayout(context));
            ((LinearLayout) itemView).setOrientation(LinearLayout.VERTICAL);
            itemView.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                                   ViewGroup.LayoutParams.WRAP_CONTENT));
            caption = new AirEntryTextView(context);
            caption.setId(R.id.ft_caption_text);
            caption.setVisibility(View.GONE);
            ((LinearLayout) itemView).addView(caption);
            mark = new TextView(context);
            mark.setId(R.id.air_caption_not_sent);
            mark.setText("not sent");
            mark.setVisibility(View.GONE);
            ((LinearLayout) itemView).addView(mark);
        }
    }
}
