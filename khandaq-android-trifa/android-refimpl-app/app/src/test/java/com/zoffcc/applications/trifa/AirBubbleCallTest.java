package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.view.View;

import com.zoffcc.applications.sorm.Message;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.util.ReflectionHelpers;

import java.util.ArrayList;
import java.util.List;
import java.util.TimeZone;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import androidx.test.core.app.ApplicationProvider;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (01.12.2026, #102): a call in its bubble (design/DESIGN.md, "Bubbles: the conversation on every client"): the
 * phone glyph on the plate, the words in ink, on the side of who called; an answered call of an older history, which
 * does not say who called, at the start edge. The entries of the first builds say it in words of their own. The rows
 * are laid out at 1dp to 1px, the words read from the files of the languages; Android's drawing is read from the
 * sources (comments left out), as the other audit tests do.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class AirBubbleCallTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String PERSON = "A1";
    private static final long NOON = 1_796_126_400_000L;
    private static final long MINUTE = 60_000L;
    private static final int LOG = 360;
    private static final int MARGIN = 12;
    private static final String[] LANGUAGES = {"values", "values-ru", "values-ar", "values-zh-rCN"};
    /**
     * What the builds before 0.2.46 wrote as a call began, in the same languages, as the string files of 0.2.45 have it
     * (it never changed while they wrote it): a voice and a video call to us, a voice and a video call of ours.
     */
    private static final String[][] OLD_WORDS = {
            {"Incoming voice call", "Incoming video call", "Outgoing voice call", "Outgoing video call"},
            {"Входящий голосовой звонок", "Входящий видеозвонок",
             "Исходящий голосовой звонок", "Исходящий видеозвонок"},
            {"مكالمة صوتية واردة", "مكالمة فيديو واردة", "مكالمة صوتية صادرة", "مكالمة فيديو صادرة"},
            {"呼入语音通话", "呼入视频通话", "呼出语音通话", "呼出视频通话"},
    };

    /** {missed, no answer, "Call, %1$s"} in every language of the app, as HelperCall holds them. */
    private final String[][] words = new String[LANGUAGES.length][];
    private Context context;
    private Context appContext;
    private String[][] appWords;

    @Before
    public void theWordsOfTheApp()
    {
        final Context app = ApplicationProvider.getApplicationContext();
        // The app's manifest says android:supportsRtl; without the flag a view never resolves right to left.
        app.getApplicationInfo().flags |= ApplicationInfo.FLAG_SUPPORTS_RTL;
        context = BubbleTokens.context(app, 1f);
        for (int i = 0; i < LANGUAGES.length; i++)
        {
            final String file = BubbleTokens.read("src/main/res/" + LANGUAGES[i] + "/strings_air.xml");
            words[i] = new String[]{said(file, "air_call_missed"), said(file, "air_call_no_answer"),
                                    said(file, "air_call_entry_format")};
        }
        appContext = MainActivity.context_s;
        appWords = ReflectionHelpers.getStaticField(HelperCall.class, "callWords");
        MainActivity.context_s = app;
        ReflectionHelpers.setStaticField(HelperCall.class, "callWords", words);
    }

    @After
    public void theAppsStateBack()
    {
        MainActivity.context_s = appContext;
        ReflectionHelpers.setStaticField(HelperCall.class, "callWords", appWords);
    }

    private static String said(final String file, final String name)
    {
        final Matcher matcher = Pattern.compile("<string name=\"" + name + "\">([^<]+)</string>").matcher(file);
        assertTrue(name, matcher.find());
        return matcher.group(1);
    }

    private static String missed(final String[] language)
    {
        return language[0];
    }

    private static String noAnswer(final String[] language)
    {
        return language[1];
    }

    private static String answered(final String[] language)
    {
        return language[2].replace("%1$s", "4:12");
    }

    /** An entry of a call that ended now. */
    private static Message entry(final String text, final boolean incoming)
    {
        return HelperCall.callEntry(PERSON, text, incoming, NOON);
    }

    /** An entry of an older history, which does not say who called. */
    private static Message olderEntry(final String text)
    {
        final Message m = entry(text, false);
        m.filetransfer_kind = 0;
        return m;
    }

    private static Message text(final int direction, final long ms)
    {
        final Message m = new Message();
        m.tox_friendpubkey = PERSON;
        m.direction = direction;
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_TYPE_TEXT.value;
        m.text = "Salam";
        m.sent_timestamp = ms;
        m.rcvd_timestamp = direction == 0 ? ms : 0L;
        return m;
    }

    /** The bubble of a call stands at the end edge of its row, as ours, or at the start edge, as theirs. */
    private void assertStands(final boolean atEnd, final Message call)
    {
        final boolean ours = AirTranscript.ours(call);
        assertEquals(call.text, atEnd, ours);
        // The fill follows the side, as of any message.
        assertSame(atEnd ? AirBubbleFill.OWN : AirBubbleFill.OTHER, AirTranscript.fillOf(call));
        for (final int direction : new int[]{View.LAYOUT_DIRECTION_LTR, View.LAYOUT_DIRECTION_RTL})
        {
            final AirBubbleRow row = (AirBubbleRow) BubbleRows.row(context, 100).getChildAt(0);
            row.setLayoutDirection(direction);
            row.setSide(ours ? AirBubbleRow.Side.END : AirBubbleRow.Side.START);
            row.measure(View.MeasureSpec.makeMeasureSpec(LOG, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            row.layout(0, 0, LOG, row.getMeasuredHeight());
            final boolean right = atEnd == (direction == View.LAYOUT_DIRECTION_LTR);
            assertEquals(call.text, right ? LOG - MARGIN - BubbleRows.BUBBLE.width() : MARGIN, row.bubbleBox().left);
            assertEquals(call.text, right ? LOG - MARGIN : MARGIN + BubbleRows.BUBBLE.width(), row.bubbleBox().right);
        }
    }

    @Test
    public void a_call_stands_on_the_side_of_who_called()
    {
        for (final String[] language : words)
        {
            assertStands(true, entry(answered(language), false));
            assertStands(false, entry(answered(language), true));
            // Nobody answered it here, and nobody answered it there.
            assertStands(false, entry(missed(language), true));
            assertStands(true, entry(noAnswer(language), false));
        }
        // It did not begin, and it is ours.
        assertStands(true, entry("Call failed", false));
    }

    @Test
    public void a_call_of_an_older_history_stands_where_its_words_say_and_an_answered_one_at_the_start_edge()
    {
        for (final String[] language : words)
        {
            assertStands(false, olderEntry(answered(language)));
            assertStands(false, olderEntry(missed(language)));
            assertStands(true, olderEntry(noAnswer(language)));
        }
        assertStands(true, olderEntry("Call failed"));
    }

    /** The calls of the builds before 0.2.46 in one language: {@link #OLD_WORDS}. */
    private void assertOldCalls(final String[] language)
    {
        for (int i = 0; i < language.length; i++)
        {
            final boolean ours = i >= 2;
            final Message call = olderEntry(language[i]);
            final String row = call.toString();
            assertStands(ours, call);
            assertJoins(true, ours ? 1 : 0, call);
            assertJoins(false, ours ? 0 : 1, call);
            // Its words are shown as they were stored, and the row is as it was.
            assertEquals(language[i], HelperCall.shownText(context, call));
            assertEquals(row, call.toString());

            // A person's own text that says the same is no call: it stands on the side of who wrote it.
            for (final int direction : new int[]{0, 1})
            {
                final Message typed = text(direction, NOON);
                typed.text = language[i];
                final String kept = typed.toString();
                assertFalse(HelperMessageEdit.isLocalCallLogRow(typed));
                assertStands(direction == 1, typed);
                assertEquals(language[i], HelperCall.shownText(context, typed));
                assertEquals(kept, typed.toString());
            }
        }
    }

    @Test
    public void the_calls_of_the_builds_before_0_2_46_stand_on_the_side_of_who_called_in_english()
    {
        assertOldCalls(OLD_WORDS[0]);
    }

    @Test
    public void the_calls_of_the_builds_before_0_2_46_stand_on_the_side_of_who_called_in_russian()
    {
        assertOldCalls(OLD_WORDS[1]);
    }

    @Test
    public void the_calls_of_the_builds_before_0_2_46_stand_on_the_side_of_who_called_in_arabic()
    {
        assertOldCalls(OLD_WORDS[2]);
    }

    @Test
    public void the_calls_of_the_builds_before_0_2_46_stand_on_the_side_of_who_called_in_chinese()
    {
        assertOldCalls(OLD_WORDS[3]);
    }

    @Test
    public void those_words_alone_are_read_as_an_old_call_to_us()
    {
        final List<String> incoming = new ArrayList<>();
        for (final String[] language : OLD_WORDS)
        {
            incoming.add(language[0]);
            incoming.add(language[1]);
        }
        assertEquals(incoming, ReflectionHelpers.getStaticField(HelperCall.class, "OLD_INCOMING"));
        // Words that are more than those, a row without any, and an entry that keeps who called.
        assertStands(true, olderEntry("Incoming voice call, 4:12"));
        assertTrue(HelperCall.weCalled(olderEntry(null)));
        assertStands(true, entry(OLD_WORDS[0][0], false));
        assertStands(false, entry(OLD_WORDS[0][2], true));
    }

    @Test
    public void one_place_decides_the_side_and_the_row_takes_it()
    {
        final String transcript = code("AirTranscript.java");
        assertTrue(transcript.contains(bare("static boolean ours(final Message m) {"
                                            + " if (HelperMessageEdit.isLocalCallLogRow(m)) {"
                                            + " return HelperCall.weCalled(m); }")));
        assertTrue(transcript.contains(bare("look(views, m.id, ours ? AirBubbleRow.Side.END : AirBubbleRow.Side.START,"
                                            + " !callNote")));
        // Its words are read in any language the app ships.
        final String call = code("HelperCall.java");
        assertTrue(call.contains(bare("context_s == null ? null : readStoredCall(m.text, callWords(context_s));")));
        assertTrue(call.contains(bare("context.getString(incoming ? R.string.air_call_missed"
                                      + " : R.string.air_call_no_answer)")));
        // The run, the menu and the arrival ask it too.
        for (final String name : new String[]{"AirBubbles.java", "AirMessagePopup.java", "MessageListFragment.java"})
        {
            assertTrue(name, code(name).contains("AirTranscript.ours(m)"));
        }
    }

    @Test
    public void a_text_is_on_the_side_of_who_wrote_it()
    {
        final Message theirs = new Message();
        theirs.direction = 0;
        theirs.tox_friendpubkey = "A1";
        assertFalse(AirTranscript.ours(theirs));
        final Message ours = new Message();
        ours.direction = 1;
        ours.tox_friendpubkey = "A1";
        assertTrue(AirTranscript.ours(ours));
        // Saved Messages are ours, whichever way they came.
        final Message saved = new Message();
        saved.direction = 0;
        saved.tox_friendpubkey = FavoritesChatHelper.CHAT_ID;
        assertTrue(AirTranscript.ours(saved));
    }

    // ---- the run it is of ----

    /** A call between two messages of one person, a minute apart: of their run, or of none. */
    private static void assertJoins(final boolean joins, final int direction, final Message call)
    {
        final Message[] log = {text(direction, NOON - MINUTE), call, text(direction, NOON + MINUTE)};
        final AirBubbles.Rows rows = new AirBubbles.Rows()
        {
            @Override
            int count()
            {
                return log.length;
            }

            @Override
            long id(final int at)
            {
                return 100L + at;
            }

            @Override
            boolean stands(final int at)
            {
                return true;
            }

            @Override
            AirConversationModel.RunKey key(final int at)
            {
                return AirTranscript.directRunKey(log[at]);
            }
        };
        for (int at = 0; at < log.length; at++)
        {
            final AirBubbleRun.Answer answer = AirBubbles.answer(rows, at, rows.key(at), AirTranscript.ours(log[at]),
                                                                 AirUnreadMark.NONE, TimeZone.getTimeZone("UTC"),
                                                                 new AirBubbleRun.Sizes(16, 6, 16, 2, 8));
            assertEquals(call.text, joins && at > 0, answer.joinsAbove);
            assertEquals(call.text, joins && at < log.length - 1, answer.joinsBelow);
        }
    }

    @Test
    public void a_call_is_of_the_run_of_who_called()
    {
        for (final String[] language : words)
        {
            for (final Message theirs : new Message[]{entry(answered(language), true), entry(missed(language), true),
                                                      olderEntry(answered(language)), olderEntry(missed(language))})
            {
                assertJoins(true, 0, theirs);
                assertJoins(false, 1, theirs);
            }
            for (final Message ours : new Message[]{entry(answered(language), false), entry(noAnswer(language), false),
                                                    olderEntry(noAnswer(language))})
            {
                assertJoins(true, 1, ours);
                assertJoins(false, 0, ours);
            }
        }
    }

    // ---- what it looks like ----

    @Test
    public void the_phone_glyph_is_ink_on_a_plate_of_its_bubble_and_the_words_stand_beside_its_middle()
    {
        final String transcript = code("AirTranscript.java");
        assertTrue(transcript.contains(bare("callNote ? callGlyph(context, fill) : null")));
        assertTrue(transcript.contains(bare("AppCompatResources.getDrawable(context, R.drawable.air_bg_bubble_plate);")));
        assertTrue(transcript.contains(bare("DrawableCompat.setTint(glyph, AirUi.color(context, fill.ink));")));
        assertTrue(transcript.contains(bare("DrawableCompat.setTint(plate, AirUi.color(context, fill.plate));")));
        assertTrue(transcript.contains(bare("final int size = res.getDimensionPixelSize(R.dimen.kq_size_control);"
                                            + " final int inset = (size - res.getDimensionPixelSize("
                                            + "R.dimen.kq_size_icon)) / 2;")));
        assertTrue(transcript.contains(bare("views.text.setGravity(Gravity.START | (callNote ? Gravity.CENTER_VERTICAL"
                                            + " : Gravity.TOP));")));
        // Its meta stands at the end edge level with the bottom, as beside a file.
        assertTrue(transcript.contains(bare("views.frame.setTextBody(!callNote);")));
        // The glyph of a file stands on a tinted plate of its own (redesign v2, C05 files).
        assertTrue(BubbleTokens.read("src/main/res/layout/chat_file_attachment_row.xml").contains(
                "android:background=\"@drawable/air_file_glyph_plate\""));
        final String plate = BubbleTokens.read("src/main/res/drawable/air_bg_bubble_plate.xml");
        assertTrue(plate.contains("android:radius=\"@dimen/kq_radius_control\""));
    }

    private static String code(final String name)
    {
        return bare(AntispamOnRequestTest.code(BubbleTokens.read(JAVA + name)));
    }

    private static String bare(final String source)
    {
        return source.replaceAll("\\s+", "");
    }
}
