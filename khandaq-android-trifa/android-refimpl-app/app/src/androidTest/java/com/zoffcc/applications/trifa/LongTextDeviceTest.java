package com.zoffcc.applications.trifa;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Activity;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.SystemClock;
import android.preference.PreferenceManager;
import android.util.Log;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.TextView;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;
import com.zoffcc.applications.sorm.Message;
import org.junit.After;
import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 50, docs/LONG-TEXTS.md sections 3 and 5): a long text on a device, in the app as it runs. The counter
 * under the field says nothing while more than 409 characters are left, then how many are left, counted in UTF-16
 * units; past 4096 how many messages a new text goes as. An edit of a text to a person past 4096 says by how many
 * characters, in the colour of a fault, and its Save keeps the text as it was, the edit open. A note of 5000 characters
 * is kept as two notes, cut where the rule cuts. The texts are put in the field as a paste puts them, and Send is the
 * button under the finger, pressed only while it says Send (never the microphone). The profile is made here if the
 * install has none, with UDP and the local network off before its first start, as MediaOpenDeviceTest makes it. The
 * person of the edit is a contact this test adds by a key made up for it: offline, the text to them waits, and the
 * edit is of a text that waits.
 */
@RunWith(AndroidJUnit4.class)
public class LongTextDeviceTest
{
    private static final String TAG = "KQT50";
    private static final String PKG = "com.khandaq.messenger";
    /** The key of the person of the edit, made up: its last byte under 0x80, as toxcore takes a key. */
    private static final String PERSON = "5435300054353000543530005435300054353000543530005435300054353001";
    private static final long UI_MS = 8000L;
    /** 3000 characters: 299 words of nine letters with a space after each, then a tenth with a full stop. */
    private static final String FIRST = repeat("abcdefghi ", 299) + "abcdefghi.";
    /** 1999 characters. */
    private static final String SECOND = repeat("jklmnopqr ", 199) + "jklmnopq.";
    /**
     * 5000 characters with a line break at 3000, the one place of a paragraph in the second half of the first
     * message's room (section 2.1, rule 3.1): the first message ends before it and the next starts after it.
     */
    private static final String FIVE_THOUSAND = FIRST + "\n" + SECOND;

    private static Instrumentation instr;
    private static UiAutomation ui;
    private static Context app;

    @BeforeClass
    public static void aProfile()
    {
        instr = InstrumentationRegistry.getInstrumentation();
        ui = instr.getUiAutomation();
        final AccessibilityServiceInfo info = ui.getServiceInfo();
        info.flags |= AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
                      | AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
        ui.setServiceInfo(info);
        app = instr.getTargetContext();
        assertEquals(5000, FIVE_THOUSAND.length());
        // The network switches of a test profile, before its first start (NetworkDefaults.takeSwitchesOnce).
        final SharedPreferences settings = PreferenceManager.getDefaultSharedPreferences(app);
        settings.edit().putBoolean(NetworkDefaults.SWITCHES_TAKEN_KEY, true).putBoolean(NetworkDefaults.UDP, false)
                .putBoolean(NetworkDefaults.LAN, false).commit();
        final Intent start = app.getPackageManager().getLaunchIntentForPackage(PKG);
        assertNotNull(start);
        start.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        app.startActivity(start);
        if (!waitFor(KhandaqFirstRun::profileIsOpen, 15_000L))
        {
            firstLaunch();
        }
        assertTrue("a profile open", waitFor(KhandaqFirstRun::profileIsOpen, 90_000L));
        assertFalse(settings.getBoolean(NetworkDefaults.UDP, true));
        assertFalse(settings.getBoolean(NetworkDefaults.LAN, true));
        FavoritesChatHelper.ensureInitialized(app);
    }

    /** The first launch, as a person goes: a name, Next, Continue without a password, Create profile. */
    private static void firstLaunch()
    {
        final AccessibilityNodeInfo field = waitForNode(() -> {
            for (final AccessibilityNodeInfo n : byText(app.getString(R.string.air_first_name_placeholder)))
            {
                if (n.isEditable())
                {
                    return n;
                }
            }
            return null;
        }, 30_000L);
        assertNotNull("the page of the name", field);
        final Bundle text = new Bundle();
        text.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "qa");
        assertTrue(field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, text));
        assertTrue("Next", clickText(app.getString(R.string.air_first_next)));
        if (waitForNode(() -> first(byText(app.getString(R.string.air_first_password_skip))), 10_000L) != null)
        {
            assertTrue(clickText(app.getString(R.string.air_first_password_skip)));
        }
        assertTrue("Create profile", clickText(app.getString(R.string.air_first_create)));
        Log.i(TAG, "first launch walked");
    }

    /** No edit open and the field empty, so the draft a chat keeps is empty for the next test. */
    @After
    public void noEditAndAnEmptyField()
    {
        instr.runOnMainSync(() -> {
            if (ChatReplyPreviewController.isEditActive())
            {
                ChatReplyPreviewController.clear();
            }
        });
        for (final MessageListActivity chat : chats())
        {
            instr.runOnMainSync(() -> {
                final EditText field = chat.findViewById(R.id.ml_new_message);
                if (field != null)
                {
                    field.setText("");
                }
            });
        }
        instr.waitForIdleSync();
    }

    // ---- the counter (section 3) ----

    @Test
    public void the_counter_says_nothing_until_409_are_left_and_counts_units()
    {
        final MessageListActivity chat = savedMessages();
        type(chat, repeat("x", 3686));
        counterSaysNothing(chat);
        type(chat, repeat("x", 3687));
        counterSays(chat, quantity(R.plurals.air_compose_chars_left, 409));
        // A letter of two bytes counts one, an emoji outside the Basic Multilingual Plane two.
        type(chat, repeat("\u0436", 3687));
        counterSays(chat, quantity(R.plurals.air_compose_chars_left, 409));
        type(chat, repeat("x", 3685) + "\uD83D\uDE00");
        counterSays(chat, quantity(R.plurals.air_compose_chars_left, 409));
        type(chat, repeat("x", 4096));
        counterSays(chat, quantity(R.plurals.air_compose_chars_left, 0));
    }

    @Test
    public void past_4096_a_new_text_says_how_many_messages_it_goes_as()
    {
        final MessageListActivity chat = savedMessages();
        type(chat, repeat("x", 4097));
        counterSays(chat, quantity(R.plurals.air_compose_parts, 2));
        type(chat, FIVE_THOUSAND);
        counterSays(chat, quantity(R.plurals.air_compose_parts, 2));
        type(chat, repeat("x", 8193));
        counterSays(chat, quantity(R.plurals.air_compose_parts, 3));
    }

    @Test
    public void an_edit_past_4096_says_by_how_much_in_the_colour_of_a_fault_and_save_keeps_the_text()
    {
        thePersonIsAContact();
        final MessageListActivity chat = chatWithThePerson();
        final String words = "t50 " + System.currentTimeMillis();
        type(chat, words);
        send(chat);
        final AtomicReference<Message> row = new AtomicReference<>();
        assertTrue("the text waits for the person", waitFor(() -> {
            row.set(textToThePerson(words));
            return row.get() != null;
        }, 15_000L));
        assertEquals("a text that waits is edited where it waits", HelperMessageEdit.EditWay.IN_PLACE,
                     HelperMessageEdit.directEditWay(row.get(), System.currentTimeMillis()));
        // As Edit of the tray of texts that wait opens it (AirChatPanel.editTrayItem).
        instr.runOnMainSync(() -> {
            ChatReplyPreviewController.startEditDirectMessage(chat, row.get());
            ChatReplyPreviewController.setEditInTransit(true);
        });
        assertTrue("the edit holds the words", waitFor(() -> words.equals(fieldText(chat)), UI_MS));

        type(chat, repeat("y", 4100));
        counterSays(chat, quantity(R.plurals.air_compose_chars_over_edit, 4));
        assertEquals("in the colour of a fault", AirUi.color(chat, R.color.kq_danger), counterOf(chat).colour);

        send(chat);
        SystemClock.sleep(3000L);
        assertTrue("the edit stays open", onMain(ChatReplyPreviewController::isEditActive));
        assertEquals("the text keeps its words", words, rowById(row.get().id).text);
        assertEquals("the field keeps the words", 4100, fieldText(chat).length());
    }

    // ---- Saved Messages (section 5) ----

    @Test
    public void a_note_of_5000_characters_is_kept_as_two_notes_cut_at_its_paragraph()
    {
        final MessageListActivity chat = savedMessages();
        final long before = newestRowId();
        type(chat, FIVE_THOUSAND);
        send(chat);
        assertTrue("two notes", waitFor(() -> notesAfter(before).size() >= 2, 15_000L));
        SystemClock.sleep(1500L);
        final List<Message> notes = notesAfter(before);
        assertEquals("notes kept", 2, notes.size());
        assertEquals("the first note ends before the line break", FIRST, notes.get(0).text);
        assertEquals("the second starts after it", SECOND, notes.get(1).text);
        assertTrue("in order", notes.get(0).sent_timestamp < notes.get(1).sent_timestamp);
        assertTrue("the field gave the text up", waitFor(() -> fieldText(chat).isEmpty(), UI_MS));
    }

    // ---- plumbing ----

    /** What the counter shows: its words, null while it is not on the screen, and their colour. */
    private static final class Said
    {
        final String words;
        final int colour;

        Said(final String words, final int colour)
        {
            this.words = words;
            this.colour = colour;
        }
    }

    private static Said counterOf(final MessageListActivity chat)
    {
        return onMain(() -> {
            final TextView counter = chat.findViewById(R.id.air_compose_counter);
            if ((counter == null) || !counter.isShown())
            {
                return new Said(null, 0);
            }
            return new Said(String.valueOf(counter.getText()), counter.getCurrentTextColor());
        });
    }

    private static void counterSays(final MessageListActivity chat, final String words)
    {
        final boolean said = waitFor(() -> words.equals(counterOf(chat).words), UI_MS);
        assertTrue("the counter says \"" + words + "\", not \"" + counterOf(chat).words + "\"", said);
    }

    private static void counterSaysNothing(final MessageListActivity chat)
    {
        SystemClock.sleep(500L);
        final boolean quiet = waitFor(() -> counterOf(chat).words == null, UI_MS);
        assertTrue("the counter says nothing, not \"" + counterOf(chat).words + "\"", quiet);
    }

    private String quantity(final int plural, final int n)
    {
        return app.getResources().getQuantityString(plural, n, n);
    }

    /** The words in the field, as a paste puts them there. */
    private static void type(final MessageListActivity chat, final String words)
    {
        final boolean[] put = {false};
        instr.runOnMainSync(() -> {
            final EditText field = chat.findViewById(R.id.ml_new_message);
            if (field != null)
            {
                field.setText(words);
                field.setSelection(field.length());
                put[0] = true;
            }
        });
        assertTrue("the field of the chat", put[0]);
        instr.waitForIdleSync();
    }

    private static String fieldText(final MessageListActivity chat)
    {
        return onMain(() -> {
            final EditText field = chat.findViewById(R.id.ml_new_message);
            return (field == null) ? "" : String.valueOf(field.getText());
        });
    }

    /** Send (Save in an edit), pressed only while the button says it: the button is the microphone otherwise. */
    private static void send(final MessageListActivity chat)
    {
        final ImageButton button = onMain(() -> chat.findViewById(R.id.ml_button_recaudio));
        assertNotNull(button);
        assertTrue("the button says Send", waitFor(() -> onMain(() -> ChatInputBarHelper.isSendMode(button)), UI_MS));
        final boolean[] pressed = {false};
        instr.runOnMainSync(() -> {
            if (ChatInputBarHelper.isSendMode(button))
            {
                pressed[0] = button.performClick();
            }
        });
        assertTrue("Send pressed", pressed[0]);
        instr.waitForIdleSync();
    }

    private static MessageListActivity savedMessages()
    {
        FavoritesChatHelper.openChat(app);
        return inFront(FavoritesChatHelper.CHAT_ID);
    }

    private static void thePersonIsAContact()
    {
        assertTrue("the node runs", waitFor(HelperFriend::is_tox_profile_ready, 60_000L));
        if (HelperFriend.main_get_friend(PERSON) == null)
        {
            // Caught there: a throw on the main thread would end the app's process, and the run with it.
            instr.runOnMainSync(() -> {
                try
                {
                    HelperFriend.add_friend_real_norequest(PERSON);
                }
                catch (RuntimeException e)
                {
                    Log.e(TAG, "the person not added", e);
                }
            });
        }
        assertTrue("the person is a contact", waitFor(() -> (HelperFriend.main_get_friend(PERSON) != null)
                                                            && (HelperFriend.tox_friend_by_public_key__wrapper(PERSON)
                                                                >= 0), 20_000L));
    }

    /** As a row of the list of chats opens it (FriendListHolder.show_messagelist_acticvity_for_friend). */
    private static MessageListActivity chatWithThePerson()
    {
        final Intent open = new Intent(app, MessageListActivity.class);
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        open.putExtra("friendnum", HelperFriend.tox_friend_by_public_key__wrapper(PERSON));
        open.putExtra("friend_pubkey", PERSON);
        app.startActivity(open);
        return inFront(PERSON);
    }

    private static MessageListActivity inFront(final String key)
    {
        final AtomicReference<MessageListActivity> found = new AtomicReference<>();
        assertTrue("the chat in front", waitFor(() -> {
            awayFromOthers();
            for (final MessageListActivity chat : chats())
            {
                final String shown = onMain(chat::get_friend_pubkey);
                if (key.equalsIgnoreCase(String.valueOf(shown)))
                {
                    found.set(chat);
                    return true;
                }
            }
            return false;
        }, 20_000L));
        return found.get();
    }

    private static List<MessageListActivity> chats()
    {
        final List<MessageListActivity> found = new ArrayList<>();
        instr.runOnMainSync(() -> {
            for (final Activity a : ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED))
            {
                if (a instanceof MessageListActivity)
                {
                    found.add((MessageListActivity) a);
                }
            }
        });
        return found;
    }

    private static Message textToThePerson(final String words)
    {
        final List<Message> rows = TrifaToxService.orma.selectFromMessage().tox_friendpubkeyEq(PERSON).directionEq(1)
                .textEq(words).toList();
        return ((rows == null) || rows.isEmpty()) ? null : rows.get(0);
    }

    private static Message rowById(final long id)
    {
        final List<Message> rows = TrifaToxService.orma.selectFromMessage().idEq(id).toList();
        assertTrue("the row " + id, (rows != null) && !rows.isEmpty());
        return rows.get(0);
    }

    private static long newestRowId()
    {
        final List<Message> rows = TrifaToxService.orma.selectFromMessage().orderByIdDesc().limit(1).toList();
        return ((rows == null) || rows.isEmpty()) ? 0L : rows.get(0).id;
    }

    private static List<Message> notesAfter(final long id)
    {
        final List<Message> rows = TrifaToxService.orma.selectFromMessage()
                .tox_friendpubkeyEq(FavoritesChatHelper.CHAT_ID).idGt(id).orderByIdAsc().toList();
        return (rows == null) ? new ArrayList<>() : rows;
    }

    /** A dialog of the system over ours goes with Back. */
    private static void awayFromOthers()
    {
        final AccessibilityNodeInfo root = ui.getRootInActiveWindow();
        final CharSequence of = (root == null) ? null : root.getPackageName();
        if ((of != null) && ("android".contentEquals(of) || "com.android.systemui".contentEquals(of)))
        {
            Log.i(TAG, "a window of " + of + " over the app: Back");
            ui.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK);
            SystemClock.sleep(800L);
        }
    }

    /**
     * What {@code what} gives on the main thread. No assertion runs there: one that failed would end the app's process,
     * and the run with it.
     */
    private static <T> T onMain(final Supplier<T> what)
    {
        final AtomicReference<T> got = new AtomicReference<>();
        instr.runOnMainSync(() -> got.set(what.get()));
        return got.get();
    }

    private static String repeat(final String part, final int times)
    {
        final StringBuilder all = new StringBuilder(part.length() * times);
        for (int i = 0; i < times; i++)
        {
            all.append(part);
        }
        return all.toString();
    }

    /** The nodes with the text in the active window, else in any other window on the display. */
    private static List<AccessibilityNodeInfo> byText(final String text)
    {
        final AccessibilityNodeInfo root = ui.getRootInActiveWindow();
        final List<AccessibilityNodeInfo> found = new ArrayList<>();
        if (root != null)
        {
            found.addAll(root.findAccessibilityNodeInfosByText(text));
        }
        if (found.isEmpty())
        {
            for (final AccessibilityWindowInfo window : ui.getWindows())
            {
                final AccessibilityNodeInfo other = window.getRoot();
                if (other != null)
                {
                    found.addAll(other.findAccessibilityNodeInfosByText(text));
                }
            }
        }
        return found;
    }

    private static AccessibilityNodeInfo first(final List<AccessibilityNodeInfo> nodes)
    {
        return nodes.isEmpty() ? null : nodes.get(0);
    }

    /** Clicks the node that says {@code text}, or the nearest clickable one around it. */
    private static boolean clickText(final String text)
    {
        final AccessibilityNodeInfo found = waitForNode(() -> {
            for (final AccessibilityNodeInfo n : byText(text))
            {
                if (text.contentEquals(n.getText() == null ? "" : n.getText())
                    || text.contentEquals(n.getContentDescription() == null ? "" : n.getContentDescription()))
                {
                    return n;
                }
            }
            return null;
        }, 15_000L);
        AccessibilityNodeInfo at = found;
        while (at != null && !at.isClickable())
        {
            at = at.getParent();
        }
        final boolean done = at != null && at.performAction(AccessibilityNodeInfo.ACTION_CLICK);
        SystemClock.sleep(1500L);
        return done;
    }

    interface NodeSource
    {
        AccessibilityNodeInfo get();
    }

    private static AccessibilityNodeInfo waitForNode(final NodeSource source, final long ms)
    {
        final long end = SystemClock.uptimeMillis() + ms;
        do
        {
            final AccessibilityNodeInfo n = source.get();
            if (n != null)
            {
                return n;
            }
            SystemClock.sleep(250L);
        }
        while (SystemClock.uptimeMillis() < end);
        return null;
    }

    private static boolean waitFor(final BooleanSupplier condition, final long ms)
    {
        final long end = SystemClock.uptimeMillis() + ms;
        do
        {
            if (condition.getAsBoolean())
            {
                return true;
            }
            SystemClock.sleep(200L);
        }
        while (SystemClock.uptimeMillis() < end);
        return condition.getAsBoolean();
    }
}
