package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.Message;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (01.12.2026, #102): a call in its bubble (design/DESIGN.md, "Bubbles: the conversation on every client"): the
 * phone glyph on the plate, the words in ink, on the side of who called as far as the history tells. Android's drawing
 * is read from the sources (comments left out), as the other audit tests do.
 */
public class AirBubbleCallTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    @Test
    public void a_call_stands_on_the_side_of_who_called()
    {
        final String transcript = code("AirTranscript.java");
        assertTrue(transcript.contains(bare("static boolean ours(final Message m) {"
                                            + " if (HelperMessageEdit.isLocalCallLogRow(m)) {"
                                            + " return !HelperCall.wasMissed(m); }")));
        // Missed here is theirs; its words are read in any language the app ships.
        final String call = code("HelperCall.java");
        assertTrue(call.contains(bare("final StoredCall call = readStoredCall(m.text, callWords(context_s));"
                                      + " return (call != null) && (call.kind == StoredCall.MISSED);")));
        assertTrue(call.contains(bare("context.getString(incoming ? R.string.air_call_missed"
                                      + " : R.string.air_call_no_answer)")));
        // Nothing about it is stored: an entry is written as it always was.
        assertTrue(call.contains(bare("m.tox_friendpubkey = friend_pubkey; m.direction = 1;")));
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
        // The plate of a file's glyph is the same one.
        assertTrue(BubbleTokens.read("src/main/res/layout/chat_file_attachment_row.xml").contains(
                "android:background=\"@drawable/air_bg_bubble_plate\""));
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
