package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.res.Resources;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowToast;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Duration;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (MED-14, 10.12.2026): a file to a person whom toxcore does not hold (no friend number, outside Saved
 * Messages), on the ways other than the send screen's (#1180): a voice message and a video message recorded in their
 * chat, and a file for a person chosen outside their chat (a share, Send in a personal chat). Each went nowhere without
 * a word; each now says "The file was not sent. Try again", and a Send's caption does not go alone.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class FileWithoutFriendNumberTest
{
    /** A contact of the demo world: in the database, never in toxcore. */
    private static final String PERSON = "D7D7D7D7D7D7D7D7D7D7D7D7D7D7D7D7D7D7D7D7D7D7D7D7D7D7D7D7DDDD0007";

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private Context app;
    /** The app with the words of air_file_prepare_failed, which the resources of a unit test do not hold. */
    private Context words;
    private String notSent;
    private Context contextBefore;
    private Handler handlerBefore;
    private MessageListActivity chatBefore;
    private GroupMessageListActivity groupBefore;
    private String chatKeyBefore;

    @Before
    public void noChatOnScreen()
    {
        app = ApplicationProvider.getApplicationContext();
        notSent = englishWords("air_file_prepare_failed");
        words = withWords(app, notSent);
        contextBefore = MainActivity.context_s;
        handlerBefore = MainActivity.main_handler_s;
        chatBefore = MainActivity.message_list_activity;
        groupBefore = MainActivity.group_message_list_activity;
        chatKeyBefore = MessageListActivity.outgoing_attachment_friend_pubkey;
        // With no conversation on screen the words come as a toast (AirComposerNotice.say), which the test can read.
        MainActivity.context_s = app;
        MainActivity.main_handler_s = new Handler(Looper.getMainLooper());
        MainActivity.message_list_activity = null;
        MainActivity.group_message_list_activity = null;
        ShadowToast.reset();
    }

    @After
    public void putBack()
    {
        MainActivity.context_s = contextBefore;
        MainActivity.main_handler_s = handlerBefore;
        MainActivity.message_list_activity = chatBefore;
        MainActivity.group_message_list_activity = groupBefore;
        MessageListActivity.outgoing_attachment_friend_pubkey = chatKeyBefore;
    }

    @Test
    public void a_recording_in_the_chat_of_a_person_toxcore_does_not_hold_says_it_did_not_go() throws IOException
    {
        // The chat of the person was the last one open; its friend number is -1, as get_current_friendnum gives it.
        MessageListActivity.outgoing_attachment_friend_pubkey = PERSON;
        final File note = folder.newFile("voice_note.ogg");
        Files.write(note.toPath(), new byte[]{1, 2, 3, 4});

        // The call of the voice message and of the video message (a circle), as MessageListActivity makes it.
        final long row = MessageListActivity.add_outgoing_file(words, -1L, note.getParent(), note.getName(), null,
                                                               note.length(), false, true, true);

        assertEquals(-1L, row);
        settle();
        assertEquals(1, ShadowToast.shownToastCount());
        assertEquals(notSent, ShadowToast.getTextOfLatestToast());
    }

    @Test
    public void a_file_for_a_person_chosen_outside_their_chat_without_a_friend_number_says_it_did_not_go()
            throws IOException
    {
        MessageListActivity.outgoing_attachment_friend_pubkey = PERSON;
        final Intent picked = picked();

        // A Send with a caption (the preview of a share): the file could not go, so neither does its caption.
        final OutgoingFilePreparation.Batch batch = OutgoingFilePreparation.ACTIVE.openBatch();
        MessageListActivity.add_attachment(words, picked, picked, -1L, false);
        OutgoingFilePreparation.ACTIVE.closeBatch(batch);

        assertFalse(batch.captionGoes());
        settle();
        assertEquals(1, ShadowToast.shownToastCount());
        assertEquals(notSent, ShadowToast.getTextOfLatestToast());
    }

    @Test
    public void a_file_for_a_person_without_a_friend_number_is_refused_with_saved_messages_open_behind()
            throws IOException
    {
        // Saved Messages stood open behind the share: a send that names no friend takes the chat on screen
        // (add_outgoing_file), so the person's file went into Saved Messages. It is refused before that now.
        MessageListActivity.outgoing_attachment_friend_pubkey = FavoritesChatHelper.CHAT_ID;
        final Intent picked = picked();

        final OutgoingFilePreparation.Batch batch = OutgoingFilePreparation.ACTIVE.openBatch();
        MessageListActivity.add_attachment(words, picked, picked, -1L, false);
        OutgoingFilePreparation.ACTIVE.closeBatch(batch);

        assertFalse(batch.captionGoes());
        settle();
        assertEquals(1, ShadowToast.shownToastCount());
        assertEquals(notSent, ShadowToast.getTextOfLatestToast());
    }

    @Test
    public void the_voice_message_and_the_circle_hand_the_chats_friend_number_to_add_outgoing_file()
    {
        // The first test calls add_outgoing_file as these two do; they stay its callers with the chat's number.
        final String chat = read("java/com/zoffcc/applications/trifa/MessageListActivity.java");
        assertTrue(chat.contains("if (add_outgoing_file(v.getContext(),\n"
                                 + "                                        activity != null ? activity.get_current_friendnum() : -1L,"));
        assertTrue(chat.contains("final long friend = (activity != null) ? activity.get_current_friendnum() : -1L;"));
        assertTrue(chat.contains("() -> add_outgoing_file(MessageListActivity.this, friend, file.getParent(),"));
    }

    /** The words wait up to AirComposerNotice.RETURN_MS for a conversation, then come as a toast. */
    private static void settle()
    {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(AirComposerNotice.RETURN_MS + 100L));
        shadowOf(Looper.getMainLooper()).idle();
    }

    private static Context withWords(final Context context, final String notSent)
    {
        final Resources real = context.getResources();
        final Resources resources = new Resources(real.getAssets(), real.getDisplayMetrics(), real.getConfiguration())
        {
            @Override
            public String getString(final int id)
            {
                return (id == R.string.air_file_prepare_failed) ? notSent : super.getString(id);
            }
        };
        return new ContextWrapper(context)
        {
            @Override
            public Resources getResources()
            {
                return resources;
            }
        };
    }

    /** The English words of a string of strings_air_files.xml, as the app shows them. */
    private static String englishWords(final String name)
    {
        final Matcher found = Pattern.compile("<string name=\"" + name + "\">([^<]*)</string>")
                                     .matcher(read("res/values/strings_air_files.xml"));
        assertTrue(name, found.find());
        return found.group(1);
    }

    private Intent picked() throws IOException
    {
        final File photo = folder.newFile("photo.jpg");
        Files.write(photo.toPath(), "not much of a photo".getBytes(StandardCharsets.UTF_8));
        final Intent picked = new Intent();
        picked.setData(Uri.fromFile(photo));
        return picked;
    }

    private static String read(final String path)
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        for (final String root : new String[]{"src/main/", "app/src/main/"})
        {
            final File file = new File(root + path);
            if (file.isFile())
            {
                try
                {
                    return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
                }
                catch (IOException e)
                {
                    throw new AssertionError(e);
                }
            }
        }
        throw new AssertionError(path + " not found from " + new File("").getAbsolutePath());
    }
}
