package com.zoffcc.applications.trifa;

import android.content.Context;
import android.provider.Settings;

import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.TimeZone;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (X-9, docs/MESSAGE-TIME-AND-EDITS.md, 10.12.2026): what the rest of X-9 changes on Android. A text of ours
 * still waiting in a group's queue changes between two passes of the queue, never during one, so it cannot leave with
 * its old words (HelperGroup.run_with_pending_flush); Save asks the rule again in both chats; the time of a message is
 * written on the system's clock in the bubble, the tray and the chat list (MessageClock.timeOfDay).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class MessageEditInPlaceTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String GROUP = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

    private Context contextBefore;

    @Before
    public void appContext()
    {
        contextBefore = MainActivity.context_s;
        MainActivity.context_s = ApplicationProvider.getApplicationContext();
    }

    @After
    public void systemClockAutomatic()
    {
        Settings.System.putString(MainActivity.context_s.getContentResolver(), Settings.System.TIME_12_24, null);
        MainActivity.context_s = contextBefore;
    }

    /**
     * The race the hook closes: a pass of the group's queue reads its waiting rows when it starts and sends them later.
     * A change asked for while a pass runs is not made (the caller asks again); made between two passes, the next pass
     * reads it.
     */
    @Test
    public void a_change_in_place_never_lands_during_a_pass_of_the_queue() throws Exception
    {
        final CoalescingGate gate = flushGate();
        final String key = GROUP.toLowerCase(java.util.Locale.ENGLISH);
        final AtomicReference<String> waiting = new AtomicReference<>("old words");
        final List<String> sent = new ArrayList<>();
        final CountDownLatch passStarted = new CountDownLatch(1);
        final CountDownLatch mayFinish = new CountDownLatch(1);
        // A pass: it reads the waiting text at its start, and sends what it read once it may finish.
        assertTrue(gate.request(key));
        final Thread pass = new Thread(() -> gate.runPasses(key, () -> {
            final String read = waiting.get();
            passStarted.countDown();
            try
            {
                mayFinish.await(5, TimeUnit.SECONDS);
            }
            catch (InterruptedException e)
            {
                Thread.currentThread().interrupt();
            }
            synchronized (sent)
            {
                sent.add(read);
            }
        }));
        pass.start();
        assertTrue(passStarted.await(5, TimeUnit.SECONDS));

        // During the pass the change is refused, and nothing changes.
        assertFalse(HelperGroup.run_with_pending_flush(GROUP, () -> waiting.set("new words")));
        assertEquals("old words", waiting.get());

        mayFinish.countDown();
        pass.join(5000);
        assertFalse(pass.isAlive());
        // The pass sent what it had read, twice at most (the refused change asked for one more pass).
        synchronized (sent)
        {
            assertTrue(sent.size() >= 1);
            for (final String words : sent)
            {
                assertEquals("old words", words);
            }
        }

        // Between passes the change is made, at once, in the caller's thread.
        assertTrue(HelperGroup.run_with_pending_flush(GROUP, () -> waiting.set("new words")));
        assertEquals("new words", waiting.get());
    }

    @Test
    public void save_asks_the_rule_again_in_both_chats_and_keeps_the_words_without_a_way()
    {
        final String edit = bare(read(JAVA + "HelperMessageEdit.java"));
        // A person: under the lock the queue sends under, the row read again; else the way it has now.
        assertInOrder(edit, "staticSaveOutcomesaveDirectEdit(", "finalMessagenow=reread(edited);",
                      "switch(directEditWay(now,System.currentTimeMillis()))",
                      "synchronized(AirChatPanel.UNSENT_LOCK){finalMessagewaiting=reread(now);"
                      + "if(directEditWay(waiting,System.currentTimeMillis())==EditWay.IN_PLACE){"
                      + "orma.updateMessage().idEq(waiting.id).text(newText).execute();",
                      "returnsaveDirectEditByPacket(friendNumber,reread(now),newText);");
        assertInOrder(edit, "privatestaticSaveOutcomesaveDirectEditByPacket(",
                      "if(isDirectEditTooLong(m.tox_friendpubkey,newText)){returnSaveOutcome.TOO_LONG;}",
                      "returnsendOwnFriendEdit(friendNumber,m,newText)?SaveOutcome.SAVED:SaveOutcome.FAILED;");
        // A group: between two passes of its queue.
        assertInOrder(edit, "staticSaveOutcomesaveGroupEdit(", "HelperGroup.run_with_pending_flush(now.group_identifier,",
                      "orma.updateGroupMessage().idEq(waiting.id).text(newText).execute();",
                      "returnsaveGroupEditByPacket(groupNumber,reread(now),newText);");
        // Both chats save through them; without a way the field keeps the words.
        final String direct = bare(body(read(JAVA + "MessageListActivity.java"), "public void send_text_message(final String friend_pubkey, final String message, "
                                                + "final boolean rawStandalone)"));
        assertInOrder(direct, "HelperMessageEdit.savedDirectText(friend_pubkey,edited,newBody);",
                      "HelperMessageEdit.saveDirectEditLater(this,friend_pubkey,edited,newText,outcome->{",
                      "if(outcome==HelperMessageEdit.SaveOutcome.TOO_LONG){",
                      "ChatReplyPreviewController.consumeEditDirect();",
                      // KHANDAQ (19.12.2026, as iOS): the draft of before the edit comes back after a Save.
                      "if(outcome==HelperMessageEdit.SaveOutcome.SAVED){"
                      + "ChatReplyPreviewController.giveBackDraft(ml_new_message);}");
        final String group = bare(body(read(JAVA + "GroupMessageListActivity.java"),
                                       "synchronized public void send_message_onclick("));
        assertInOrder(group, "HelperMessageEdit.saveGroupEditLater(this,edited,newText,outcome->{",
                      "ChatReplyPreviewController.consumeEditGroup();",
                      "if(outcome==HelperMessageEdit.SaveOutcome.SAVED){ChatReplyPreviewController.giveBackDraft("
                      + "ml_new_group_message);}");
        // The menu and the Select bar offer Edit exactly when the rule gives a way, in place too.
        assertTrue(HelperMessageEdit.menuOffersEdit(HelperMessageEdit.EditWay.IN_PLACE));
        assertTrue(bare(read(JAVA + "ToolbarActionMode.java"))
                           .contains("editItem.setVisible(HelperMessageEdit.canEditCurrentSelection());"));
        // The hook is the only change of HelperGroup: between passes of the same gate.
        final String hook = bare(body(read(JAVA + "HelperGroup.java"), "static boolean run_with_pending_flush("));
        assertInOrder(hook, "if(!pending_group_flush_gate.request(key)){returnfalse;}", "change.run();",
                      "pending_group_flush_gate.runPasses(key,()->flush_pending_group_messages_pass(group_identifier))");
    }

    /** X-9 2.3: the bubble and the tray (HelperGeneric.short_time_format), the chat list for today, one clock. */
    @Test
    public void the_bubble_and_the_list_write_the_time_on_the_systems_clock()
    {
        final TimeZone zone = TimeZone.getDefault();
        final Calendar at = Calendar.getInstance(zone);
        at.set(Calendar.HOUR_OF_DAY, 15);
        at.set(Calendar.MINUTE, 32);
        at.set(Calendar.SECOND, 7);
        final long ms = at.getTimeInMillis();
        RuntimeEnvironment.setQualifiers("en-rUS");
        MainActivity.context_s = ApplicationProvider.getApplicationContext();

        Settings.System.putString(MainActivity.context_s.getContentResolver(), Settings.System.TIME_12_24, "12");
        final String twelve = HelperGeneric.short_time_format(ms);
        assertTrue(twelve, twelve.startsWith("3:32") && twelve.contains("PM"));
        assertEquals(twelve, ChatListUiHelper.format_chat_list_time(MainActivity.context_s, ms));

        Settings.System.putString(MainActivity.context_s.getContentResolver(), Settings.System.TIME_12_24, "24");
        final String twentyFour = HelperGeneric.short_time_format(ms);
        assertEquals("15:32", twentyFour);
        assertEquals(twentyFour, ChatListUiHelper.format_chat_list_time(MainActivity.context_s, ms));
        // Never the seconds.
        assertFalse(twentyFour.contains(":07"));
    }

    private static CoalescingGate flushGate() throws Exception
    {
        final Field field = HelperGroup.class.getDeclaredField("pending_group_flush_gate");
        field.setAccessible(true);
        return (CoalescingGate) field.get(null);
    }
}
