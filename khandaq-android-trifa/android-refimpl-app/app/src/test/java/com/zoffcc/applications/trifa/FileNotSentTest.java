package com.zoffcc.applications.trifa;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Looper;
import android.view.View;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityManager;
import android.widget.FrameLayout;

import androidx.preference.PreferenceManager;
import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAccessibilityManager;

import java.util.ArrayList;
import java.util.List;

import static com.zoffcc.applications.trifa.AirConversationModel.EntryStatus.DELIVERED;
import static com.zoffcc.applications.trifa.AirConversationModel.EntryStatus.FAILED;
import static com.zoffcc.applications.trifa.AirConversationModel.EntryStatus.NONE;
import static com.zoffcc.applications.trifa.AirConversationModel.EntryStatus.SEEN;
import static com.zoffcc.applications.trifa.AirConversationModel.EntryStatus.SENDING;
import static com.zoffcc.applications.trifa.AirConversationModel.EntryStatus.SENT;
import static com.zoffcc.applications.trifa.AirConversationModel.EntryStatus.TRANSIT;
import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (accessibility A-06 for files, WCAG 4.1.3, 22.12.2026): one of our files that turns Not sent before the
 * person's eyes is told so once, "not sent" and what it is, as a text of ours is (AirChatSpeechTest); before, its mark
 * alone changed in silence. A file to a person takes a row holder of another kind as its state changes, so what its
 * mark showed is kept by its screen and its message (AirFileEntry.MarksShown), and a new holder of it still tells. A
 * file's entry cannot be drawn in the unit tests (the app's resources are not loaded there): the entry's way through
 * its marks is read in its source; the marks and the telling are run here on a chat screen.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class FileNotSentTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    @Rule
    public final Screens screens = new Screens();

    private Application app;
    private SharedPreferences prefs;
    private ActivityController<AirChatSpeechTest.Chat> screen;
    private AirChatSpeechTest.Chat chat;
    private AccessibilityManager accessibility;

    @Before
    public void setUp() throws Exception
    {
        app = ApplicationProvider.getApplicationContext();
        prefs = PreferenceManager.getDefaultSharedPreferences(app);
        prefs.edit().clear().commit();
        AppLockHelper.vaultOn = AppLockHelper.LOCK_VAULT;
        AppLockHelper.markProcessUnlocked();
        screen = screens.build(AirChatSpeechTest.Chat.class).setup();
        screen.windowFocusChanged(true);
        idle();
        chat = screen.get();
        accessibility = ShadowAccessibilityManager.getInstance(chat);
        shadowOf(accessibility).setEnabled(true);
    }

    @After
    public void tearDown()
    {
        shadowOf(accessibility).setEnabled(false);
        prefs.edit().clear().commit();
        AppLockHelper.markProcessUnlocked();
    }

    // ---- what the marks showed ----

    @Test
    public void ours_that_turns_not_sent_on_its_screen_turns_once()
    {
        final AirFileEntry.MarksShown marks = AirFileEntry.MarksShown.of(row(chat));
        assertNotNull(marks);
        assertFalse("its first drawing", marks.turnsNotSent(false, 7L, TRANSIT));
        assertTrue("waiting, then Not sent", marks.turnsNotSent(false, 7L, FAILED));
        assertFalse("drawn again, Not sent already", marks.turnsNotSent(false, 7L, FAILED));
        long id = 20L;
        for (final AirConversationModel.EntryStatus shown : new AirConversationModel.EntryStatus[]{
                TRANSIT, SENDING, SENT, DELIVERED, SEEN})
        {
            id++;
            marks.turnsNotSent(false, id, shown);
            assertTrue(shown + " to Not sent", marks.turnsNotSent(false, id, FAILED));
        }
        assertFalse("drawn anew, Not sent already", marks.turnsNotSent(false, 40L, FAILED));
        marks.turnsNotSent(false, 41L, NONE);
        assertFalse("no mark before", marks.turnsNotSent(false, 41L, FAILED));
        marks.turnsNotSent(false, 42L, SENDING);
        assertFalse("sent", marks.turnsNotSent(false, 42L, SENT));
    }

    /** Declined by the person, a file to them leaves its waiting holder for one of a cancelled file. */
    @Test
    public void a_file_to_a_person_that_takes_another_holder_still_turns()
    {
        final View waiting = row(chat);
        final View cancelled = row(chat);
        assertSame("one screen, one keeping", AirFileEntry.MarksShown.of(waiting),
                   AirFileEntry.MarksShown.of(cancelled));
        AirFileEntry.MarksShown.of(waiting).turnsNotSent(false, 7L, SENDING);
        assertTrue(AirFileEntry.MarksShown.of(cancelled).turnsNotSent(false, 7L, FAILED));
    }

    /** Turned, made again, opened again: what turned Not sent while the screen was away tells nothing. */
    @Test
    public void a_screen_made_again_keeps_nothing_of_the_one_before()
    {
        AirFileEntry.MarksShown.of(row(chat)).turnsNotSent(false, 7L, SENDING);
        final AirChatSpeechTest.Chat again = screens.build(AirChatSpeechTest.Chat.class).setup().get();
        final AirFileEntry.MarksShown marks = AirFileEntry.MarksShown.of(row(again));
        assertNotSame(AirFileEntry.MarksShown.of(row(chat)), marks);
        assertFalse(marks.turnsNotSent(false, 7L, FAILED));
    }

    @Test
    public void one_that_stays_not_sent_after_its_retry_turns_again()
    {
        final AirFileEntry.MarksShown marks = AirFileEntry.MarksShown.of(row(chat));
        marks.turnsNotSent(false, 7L, SENDING);
        assertTrue(marks.turnsNotSent(false, 7L, FAILED));
        final List<View> pressed = new ArrayList<>();
        // A circle's tile presses it with no view.
        marks.retryTold(false, 7L, pressed::add).onClick(null);
        assertEquals("the retry itself, once", 1, pressed.size());
        assertTrue("still Not sent after its Retry", marks.turnsNotSent(false, 7L, FAILED));
        assertFalse("told once more, not again", marks.turnsNotSent(false, 7L, FAILED));

        // Only Not sent takes the press: one the screen never showed is drawn anew.
        marks.retryTold(false, 8L, pressed::add).onClick(null);
        assertEquals(2, pressed.size());
        assertFalse(marks.turnsNotSent(false, 8L, FAILED));
    }

    @Test
    public void a_file_of_a_group_and_a_file_to_a_person_are_kept_apart()
    {
        final AirFileEntry.MarksShown marks = AirFileEntry.MarksShown.of(row(chat));
        marks.turnsNotSent(true, 7L, SENDING);
        assertFalse("another row with the same number", marks.turnsNotSent(false, 7L, FAILED));
        assertTrue(marks.turnsNotSent(true, 7L, FAILED));
        marks.turnsNotSent(false, 9L, SENDING);
        marks.retryTold(true, 9L, view -> { }).onClick(null);
        assertFalse(marks.turnsNotSent(true, 9L, FAILED));
    }

    @Test
    public void a_view_on_no_screen_keeps_nothing()
    {
        assertNull(AirFileEntry.MarksShown.of(new View(app)));
        assertNull(AirFileEntry.MarksShown.of(null));
    }

    // ---- what is told ----

    @Test
    public void not_sent_of_a_file_is_told_once_laid_out_with_what_it_is()
    {
        final View row = row(chat);
        AirFileEntry.tellNotSent(row, "Photo");
        assertEquals("not while the list lays itself out", List.of(), said());
        idle();
        assertEquals(List.of(AirChatSpeech.notSentWords(row.getContext(), "Photo")), said());

        // Under the PIN, nothing.
        screen.pause().stop();
        AirFileEntry.tellNotSent(row, "report.pdf");
        idle();
        assertEquals(1, said().size());
    }

    /** Several that turn Not sent together: each is told once, on its own, as texts are; none is merged. */
    @Test
    public void a_burst_of_files_not_sent_is_told_one_by_one()
    {
        final View photo = row(chat);
        final View file = row(chat);
        AirFileEntry.tellNotSent(photo, "Photo");
        AirFileEntry.tellNotSent(file, "report.pdf");
        idle();
        final Context words = photo.getContext();
        assertEquals(List.of(AirChatSpeech.notSentWords(words, "Photo"),
                             AirChatSpeech.notSentWords(words, "report.pdf")), said());
    }

    // ---- the entry ----

    @Test
    public void the_entry_reads_its_mark_before_it_shows_its_state_and_tells_at_each_end()
    {
        final String file = read(JAVA + "AirFileEntry.java");
        final String render = bare(body(file, "private static void render(final Context context, final Views v,"));
        assertInOrder(render, "hideLegacy(v);",
                      "finalbooleannotSent=notSentNow(v.root,e);",
                      "offers|=action(v.retry,e.retry,false);",
                      "CircleEntry.draw(context,v.root,",
                      "if(notSent){tellNotSent(v.root,CircleRows.spoken(context,e.circle,null,false));}return;}",
                      "stand(v,e.fill,e.status);describe(context,v,e);"
                      + "if(notSent){tellNotSent(v.root,spokenWhat(context,v,e));}");
        assertTrue(render.contains("circleBinding(context,e)"));
        // What TalkBack calls it in the sentence of its entry, and when it is not sent.
        assertTrue(bare(body(file, "private static void describe(final Context context, final Views v,"))
                           .contains("append(sentence,spokenWhat(context,v,e),join);"));
        assertTrue(bare(body(file, "private static CharSequence spokenWhat(final Context context, final Views v,"))
                           .contains("returnspokenWhat(context.getString(R.string.air_voice_spoken),e.voiceNote,"
                                     + "e.voice&&visible(v.player),e.fileName,e.name);"));
        assertInOrder(bare(body(file, "private static boolean notSentNow(final View root, final Entry e)")),
                      "finalMarksShownmarks=e.outgoing?MarksShown.of(root):null;",
                      "if(marks==null){returnfalse;}",
                      "if(e.retry!=null){e.retry=marks.retryTold(e.group,e.rowId,e.retry);}",
                      "returnmarks.turnsNotSent(e.group,e.rowId,e.status);");
        assertTrue(bare(body(file, "static void tellNotSent(final View root, final CharSequence what)"))
                           .contains("AirChatSpeech.notSent(root,AirChatSpeech.notSentWords(root.getContext(),"
                                     + "what));"));
        // Each entry says which file it is.
        assertTrue(bare(body(file, "static void applyDirectState(")).contains("e.rowId=m.id;"));
        assertTrue(bare(body(file, "static void applyGroupState(")).contains("e.rowId=m.id;"));
    }

    // ---- helpers ----

    /** The root of a row on the list of {@code on}, with the app's words. */
    private static View row(final AirChatSpeechTest.Chat on)
    {
        final FrameLayout root = new FrameLayout(new GroupRelayedHistoryTest.AppStrings(on));
        on.list.addView(root);
        return root;
    }

    private static void idle()
    {
        shadowOf(Looper.getMainLooper()).idle();
    }

    private List<String> said()
    {
        final List<String> words = new ArrayList<>();
        for (final AccessibilityEvent event : shadowOf(accessibility).getSentAccessibilityEvents())
        {
            if (event.getEventType() == AccessibilityEvent.TYPE_ANNOUNCEMENT)
            {
                words.add(String.valueOf(event.getText().get(0)));
            }
        }
        return words;
    }
}
