package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Context;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAccessibilityManager;

import java.time.Duration;
import java.util.List;

import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (accessibility, APP-13 a3b; docs/SPOKEN.md section 4): a field's note gives its hint back once, at the first
 * change of its field after words said on it (AirStepKit.HintBack), not at each key. A note is a polite live region of
 * its own (AirStepKit.fieldNote), and before Android 13 its text set again is a change of it even when it stays the
 * same: the hint was read again at each key while it stood, under the password of the first launch, of Change password
 * and of Encrypted backup, and under the key of Join a group. On a note as fieldNote makes it, but its type, with the
 * real AirUi.sayOnLine and SpokenOnce, the events read as TalkBack reads them (TalkBackReads); the four screens' way to
 * their notes by their sources, as they need the app's resources to be built.
 */
@RunWith(RobolectricTestRunner.class)
// Each Android from 11 to 14 the suite runs (12 as 12L): whether the same text set again is a change is the
// framework's.
@Config(sdk = {30, 32, 33, 34})
public class NoteHintBackTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String HINT = "At least 8 characters.";
    private static final String WORDS = "Too short.";
    /** The fade of the words (kq_dur_state), and a little more. */
    private static final long FADE_MS = 300L;
    /** A key typed as a screen reader's user types: more than a second after the last. */
    private static final long KEY_MS = 1500L;

    @Rule
    public final Screens screens = new Screens();
    private AccessibilityManager accessibility;
    private EditText field;
    private TextView note;
    private AirStepKit.HintBack back;
    /** What TalkBack read of the field and its note, as their column lets the events go on. */
    private final TalkBackReads reads = new TalkBackReads();

    @Before
    public void setUp() throws Exception
    {
        final ActivityController<Activity> screen = screens.build(Activity.class).setup();
        // The app's colours and times for the note (AirUi.sayOnLine, AirStepKit.showHint), which the unit tests do
        // not have.
        final Context context = BubbleTokens.context(screen.get(), 1f);
        final LinearLayout column = new LinearLayout(context)
        {
            @Override
            public boolean onRequestSendAccessibilityEvent(final View child, final AccessibilityEvent event)
            {
                final boolean goes = super.onRequestSendAccessibilityEvent(child, event);
                if (goes)
                {
                    reads.read(child, event);
                }
                return goes;
            }
        };
        column.setOrientation(LinearLayout.VERTICAL);
        field = new EditText(context);
        column.addView(field);
        // The note as AirStepKit.fieldNote makes it, but its type: a polite live region of its own, kept quiet under
        // a lock.
        note = new TextView(context);
        note.setMinLines(2);
        note.setText(HINT);
        note.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        SpokenOnce.quietUnderLock(note);
        column.addView(note);
        back = new AirStepKit.HintBack(note, HINT);
        // As the four screens watch their fields: each change of the field is told to the note's hint.
        field.addTextChangedListener(new TextWatcher()
        {
            @Override
            public void beforeTextChanged(final CharSequence s, final int start, final int count, final int after)
            {
            }

            @Override
            public void onTextChanged(final CharSequence s, final int start, final int before, final int count)
            {
            }

            @Override
            public void afterTextChanged(final Editable s)
            {
                back.key();
            }
        });
        final FrameLayout root = new FrameLayout(screen.get());
        root.addView(column);
        screen.get().setContentView(root);
        screen.windowFocusChanged(true);
        idle(0L);
        assertTrue(note.isAttachedToWindow());
        accessibility = ShadowAccessibilityManager.getInstance(screen.get());
        shadowOf(accessibility).setEnabled(true);
        shadowOf(accessibility).setTouchExplorationEnabled(true);
        reads.clear();
    }

    @After
    public void tearDown()
    {
        shadowOf(accessibility).setTouchExplorationEnabled(false);
        shadowOf(accessibility).setEnabled(false);
    }

    @Test
    public void at_each_key_while_the_hint_stands_the_note_tells_nothing()
    {
        for (int i = 0; i < 4; i++)
        {
            key();
        }
        assertEquals("nothing read of the note at a key", List.of(), reads.of(note));
        assertEquals(HINT, note.getText().toString());
    }

    @Test
    public void after_words_the_hint_comes_back_once_at_the_first_key_and_the_keys_after_it_tell_nothing()
    {
        refused();
        for (int i = 0; i < 4; i++)
        {
            key();
        }
        // The same words said again are said again, and the hint comes back once again.
        refused();
        for (int i = 0; i < 3; i++)
        {
            key();
        }
        assertEquals("the words and the hint back, each once",
                     List.of("live '" + WORDS + "'", "live '" + HINT + "'", "live '" + WORDS + "'",
                             "live '" + HINT + "'"), reads.of(note));
        assertEquals(HINT, note.getText().toString());
    }

    /** The hint comes back through AirStepKit.showHint, at the first change of the field after words, then no more. */
    @Test
    public void the_hint_comes_back_through_show_hint_once_after_words()
    {
        final String kit = body(bare(read(JAVA + "AirStepKit.java")), "staticfinalclassHintBack");
        assertTrue(kit.contains("voidaway(){away=true;}"));
        assertTrue(kit.contains("voidkey(){if(!away){return;}away=false;showHint(note,hint);}"));
    }

    /**
     * The four notes whose hint came back at each key: each says its words in one place, then its hint is away (the
     * statement after the words), and each change of its field asks for it back.
     */
    @Test
    public void the_four_notes_give_their_hint_back_once_after_words_said_on_them()
    {
        // The password of the first launch: its words, as the profile could not be made.
        final String first = bare(read(JAVA + "AirFirstLaunchActivity.java"));
        assertTrue(first.contains("passwordNote=AirStepKit.fieldNote(this,getString(R.string.air_first_password_rule));"
                                  + "passwordHint=newAirStepKit.HintBack(passwordNote,"
                                  + "getString(R.string.air_first_password_rule));"));
        assertEquals("{passwordHint.key();updateWaiting();}", body(first, "privatevoidpasswordChanged()"));
        assertEquals(1, saidThenAway(first, "passwordNote", "passwordHint"));
        assertFalse(first.contains("AirStepKit.showHint(passwordNote,"));

        // Change password: the note of the new pair, its refusal by the rule.
        final String change = bare(read(JAVA + "ChangePasswordActivity.java"));
        assertTrue(change.contains("newNote=AirStepKit.fieldNote(this,getString(R.string.air_first_password_rule));"
                                   + "newHint=newAirStepKit.HintBack(newNote,"
                                   + "getString(R.string.air_first_password_rule));"));
        assertTrue(body(change, "privatevoidchanged(finalAirStepKit.LineFieldfield)").contains(
                "elseif(newHint!=null&&(field==newField||field==repeatField)){newHint.key();}"));
        assertEquals(1, saidThenAway(change, "newNote", "newHint"));
        assertFalse(change.contains("AirStepKit.showHint(newNote,"));

        // Encrypted backup: the rule under its two fields, its refusal of a short or weak password.
        final String backup = bare(read(JAVA + "PasswordBackupHelper.java"));
        assertTrue(backup.contains("finalAirStepKit.HintBackruleBack=newAirStepKit.HintBack(rule,"
                                   + "activity.getString(R.string.air_first_password_rule));"));
        assertTrue(backup.contains("publicvoidafterTextChanged(finalEditables){AirUi.endUnder(pass2);"
                                   + "ruleBack.key();}"));
        assertTrue(backup.contains("pass1.edit.addTextChangedListener(endRefusals);"
                                   + "pass2.edit.addTextChangedListener(endRefusals);"));
        assertEquals(1, saidThenAway(backup, "rule", "ruleBack"));
        assertFalse(backup.contains("AirStepKit.showHint(rule,"));

        // Join a group: the note of the key, which says the verdict on the key as the field changes.
        final String join = bare(read(JAVA + "AirJoinGroupActivity.java"));
        assertTrue(join.contains("keyNote=AirStepKit.fieldNote(this,getString(R.string.air_join_key_hint));"
                                 + "keyHint=newAirStepKit.HintBack(keyNote,getString(R.string.air_join_key_hint));"));
        assertTrue(body(join, "privatevoidrefresh()").contains(
                "if(words==null){keyHint.key();}else{AirUi.sayOnLine(keyNote,words,false);keyHint.away();}"));
        assertEquals(1, saidThenAway(join, "keyNote", "keyHint"));
        assertFalse(join.contains("AirStepKit.showHint(keyNote,"));
    }

    /**
     * How many times words are said on {@code note} in {@code source}, without comments and whitespace; each time,
     * the statement after them is {@code hint}.away().
     */
    private static int saidThenAway(final String source, final String note, final String hint)
    {
        final String said = "AirUi.sayOnLine(" + note + ",";
        int n = 0;
        for (int at = source.indexOf(said); at >= 0; at = source.indexOf(said, at + 1))
        {
            int depth = 0;
            int end = at + "AirUi.sayOnLine".length();
            for (; end < source.length(); end++)
            {
                final char c = source.charAt(end);
                if (c == '(')
                {
                    depth++;
                }
                else if ((c == ')') && (--depth == 0))
                {
                    break;
                }
            }
            assertTrue("the words on " + note + " are followed by " + hint + ".away()",
                       source.startsWith(");" + hint + ".away();", end));
            n++;
        }
        return n;
    }

    /** Words said on the note, as the four screens say a refusal there: then its hint is away. */
    private void refused()
    {
        AirUi.sayOnLine(note, WORDS, true);
        back.away();
        idle(FADE_MS + SpokenOnce.SAYING_MS + KEY_MS);
    }

    /** A key typed in the field. */
    private void key()
    {
        field.append("a");
        idle(KEY_MS);
    }

    private static void idle(final long ms)
    {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms));
    }
}
