package com.zoffcc.applications.trifa;

import android.app.Application;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.Resources;

import androidx.test.core.app.ApplicationProvider;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;
import com.zoffcc.applications.sorm.OrmaDatabase;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 54, docs/CHATLIST-LINE.md rules 1 to 3 and 6): what the line under a chat's name says of a text with
 * no words, of the words of a text, of a draft with none and of an album whose caption has none. A row showed an empty
 * line beside its time and an unread count of 1: its last message drew nothing.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class ChatListLineTest
{
    /** Texts of points that draw nothing: fillers of Hangul, a blank of Braille, a zero width space, marks. */
    private static final String[] NO_WORDS = {"\u3164", "\u2800", "\u115F\u1160\uFFA0", "\u3164\u200B\n\u2800",
                                              "\uFE0F", "\u200F\u3164\u200E"};
    private static final String PERSON = repeat("C1", 32);

    private Context context;

    @Before
    public void setUp()
    {
        context = appWords();
    }

    @After
    public void tearDown()
    {
        TrifaToxService.orma = null;
    }

    @Test
    public void a_text_with_no_visible_word_says_message()
    {
        final String message = context.getString(R.string.chat_list_preview_empty);
        for (final String text : NO_WORDS)
        {
            assertEquals(points(text), message, line(text));
            // A group's message of ours: no author before it.
            final ChatListUiHelper.Preview group = ChatListUiHelper.air_group_preview_parts(context, ours(text));
            assertEquals(points(text), message, group.text);
            assertEquals(points(text), "", group.author);
        }
    }

    @Test
    public void the_words_of_a_text_stand_on_one_line_without_what_is_no_words_at_their_ends()
    {
        assertEquals("See you at one", line("\u3164 See you\nat one \u2800"));
        assertEquals("CR LF is one line break", "See you at one", line("See you\r\nat one"));
        assertEquals("the mark of direction stays, the filler goes", "\u200FSalam", line("\u200F\u3164Salam"));
        assertEquals("the selector of the heart stays, the space goes", "I \u2764\uFE0F",
                     line("I \u2764\uFE0F\u200B "));
        // A long text is cut as before, between whole characters.
        assertEquals(repeat("a", ChatListUiHelper.PREVIEW_MAX_CHARS - 3) + "...", line("\u2800" + repeat("a", 200)));
    }

    @Test
    public void a_draft_with_no_words_leaves_the_line_to_the_last_message()
    {
        for (final String draft : new String[]{null, "", "   ", "\u3164", "\u2800\u200B\n"})
        {
            assertNull(points(draft), ChatDraftHelper.shown_draft(draft));
        }
        final String lunch = "\u2800 Lunch?\n";
        assertEquals(lunch, ChatDraftHelper.shown_draft(lunch));
        assertEquals(context.getString(R.string.chat_list_preview_draft, "Lunch?"),
                     ChatDraftHelper.format_draft_preview(context, lunch));
    }

    @Test
    public void an_album_whose_caption_has_no_words_says_what_it_holds_whichever_of_its_messages_came_last()
    {
        final MediaAlbum.Plan plan = MediaAlbum.plan(Arrays.asList("photo.jpg", "clip.mp4", "photo2.jpg"),
                                                     Arrays.asList(false, true, false), "-", new Random(54));
        assertNotNull(plan);
        final Message caption = new Message();
        caption.tox_friendpubkey = PERSON;
        caption.TRIFA_MESSAGE_TYPE = TRIFA_MSG_TYPE_TEXT.value;
        caption.msg_idv3_hash = plan.captionId;
        caption.text = "\u3164\n\u2800";
        final Message item = new Message();
        item.tox_friendpubkey = PERSON;
        item.TRIFA_MESSAGE_TYPE = TRIFA_MSG_FILE.value;
        item.ft_id_anchor_hex = plan.itemIds.get(2);
        item.filename_fullpath = "/vfs/files/K/photo2.jpg";
        item.text = "photo2.jpg";
        final List<String> asked = new ArrayList<>();
        TrifaToxService.orma = captionOnly(caption, asked);
        final String holds = MediaAlbum.albumText(3, 1, MediaAlbumUi.words(context));
        assertEquals("Album: 2 photos, 1 video", holds);

        assertEquals("the caption came last", holds, MediaAlbumUi.listPreview(context, caption));
        assertEquals("an item came last", holds, MediaAlbumUi.listPreview(context, item));
        assertEquals(1, asked.size());
        final String like = asked.get(0);
        assertTrue(like, like.endsWith("%") && plan.captionId.toUpperCase(Locale.ROOT)
                .startsWith(like.substring(0, like.length() - 1).toUpperCase(Locale.ROOT)));

        // A caption with words is the line, as before; the caption itself then reads as a text.
        caption.text = "\u3164 Our day \u2800";
        assertEquals("Our day", line(MediaAlbumUi.listPreview(context, item)));
        assertNull(MediaAlbumUi.listPreview(context, caption));
        assertEquals("Our day", line(caption.text));
    }

    // ---- helpers ----

    /** The line of a person's text, or of a caption, as the row of the chat shows it. */
    private String line(final String text)
    {
        return ChatListUiHelper.air_message_preview(context, text, null).text;
    }

    /** A group's text of ours. */
    private static GroupMessage ours(final String text)
    {
        final GroupMessage m = new GroupMessage();
        m.group_identifier = repeat("a5", 32);
        m.direction = 1;
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_TYPE_TEXT.value;
        m.text = text;
        return m;
    }

    /** A database whose one message is {@code caption}, as the read of an album's caption asks for it. */
    private static OrmaDatabase captionOnly(final Message caption, final List<String> asked)
    {
        return new OrmaDatabase("", "", false)
        {
            @Override
            public Message selectFromMessage()
            {
                return new Message()
                {
                    @Override
                    public Message tox_friendpubkeyEq(final String tox_friendpubkey)
                    {
                        return this;
                    }

                    @Override
                    public Message directionEq(final int direction)
                    {
                        return this;
                    }

                    @Override
                    public Message msg_idv3_hashLike(final String msg_idv3_hash)
                    {
                        asked.add(msg_idv3_hash);
                        return this;
                    }

                    @Override
                    public Message limit(final int rowcount)
                    {
                        return this;
                    }

                    @Override
                    public List<Message> toList()
                    {
                        return Collections.singletonList(caption);
                    }
                };
            }
        };
    }

    /**
     * The app's words (GroupRelayedHistoryTest.AppStrings, a unit test has no resources of the app) with the counted
     * words of an album in English.
     */
    private static Context appWords()
    {
        final Context base = ApplicationProvider.getApplicationContext();
        final Resources words = new GroupRelayedHistoryTest.AppStrings(base).getResources();
        final Resources both = new Resources(words.getAssets(), words.getDisplayMetrics(), words.getConfiguration())
        {
            @Override
            public String getString(final int id)
            {
                return words.getString(id);
            }

            @Override
            public String getString(final int id, final Object... formatArgs)
            {
                return words.getString(id, formatArgs);
            }

            @Override
            public CharSequence getText(final int id)
            {
                return words.getText(id);
            }

            @Override
            public String getQuantityString(final int id, final int quantity, final Object... formatArgs)
            {
                return String.format(Locale.ROOT, albumPlural(id, quantity), formatArgs);
            }
        };
        return new ContextWrapper(base)
        {
            @Override
            public Resources getResources()
            {
                return both;
            }
        };
    }

    /** The counted words of an album with this id, as res/values/strings_album.xml writes them in English. */
    private static String albumPlural(final int id, final int quantity)
    {
        String name = null;
        try
        {
            for (final Field field : R.plurals.class.getFields())
            {
                if (field.getInt(null) == id)
                {
                    name = field.getName();
                }
            }
        }
        catch (IllegalAccessException e)
        {
            throw new AssertionError(e);
        }
        assertNotNull("no plurals " + id, name);
        final Matcher block = Pattern.compile("<plurals name=\"" + name + "\">(.*?)</plurals>", Pattern.DOTALL)
                                     .matcher(ChatPinsTest.read("src/main/res/values/strings_album.xml"));
        assertTrue(name, block.find());
        final Matcher item = Pattern.compile("<item quantity=\"" + (quantity == 1 ? "one" : "other")
                                             + "\">([^<]*)</item>").matcher(block.group(1));
        assertTrue(name, item.find());
        return item.group(1);
    }

    /** The code points of a text, for a message that names it. */
    private static String points(final String text)
    {
        if (text == null)
        {
            return "null";
        }
        final StringBuilder out = new StringBuilder();
        text.codePoints().forEach(p -> out.append(out.length() == 0 ? "" : " ").append(Integer.toHexString(p)));
        return "[" + out + "]";
    }

    private static String repeat(final String piece, final int times)
    {
        final StringBuilder out = new StringBuilder();
        for (int i = 0; i < times; i++)
        {
            out.append(piece);
        }
        return out.toString();
    }
}
