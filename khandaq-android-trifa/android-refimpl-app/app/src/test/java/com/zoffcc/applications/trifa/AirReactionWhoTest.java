package com.zoffcc.applications.trifa;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (inbox #172, 21.12.2026; design/DESIGN.md, "Who reacted"): a long press on a chip of a group's message lists
 * who reacted with what: you on top, then the others in the order of the chips and, under each emoji, in the order
 * they reacted; a row is the member's face, the name and the emoji. An emoji the rules hide is on neither the chips
 * nor the list, and nor are the members hidden here.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class AirReactionWhoTest
{
    private static final String OWN = HelperMessageReaction.OWN_MARKER;
    private static final String A = key("A1A1A1");
    private static final String B = key("B2B2B2");
    private static final String C = key("C3C3C3");
    private static final String THUMB = "\uD83D\uDC4D";
    private static final String HEART = "\u2764\uFE0F";
    /** Always removed by the emoji rules (tools/emoji/emoji_vectors.json, offered). */
    private static final String BEER = "\uD83C\uDF7A";
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    private Context context;

    /** A member's key of 64 hex digits that starts with {@code start}. */
    private static String key(final String start)
    {
        final StringBuilder key = new StringBuilder(start);
        while (key.length() < 64)
        {
            key.append('0');
        }
        return key.toString();
    }

    @Before
    public void setUp()
    {
        context = AirReactionFacesTest.appContext();
    }

    private static List<String> listed(final String json)
    {
        final List<String> people = new ArrayList<>();
        for (final AirReactionWho.Person person : AirReactionWho.people(json))
        {
            people.add(person.toString());
        }
        return people;
    }

    @Test
    public void you_on_top_then_the_others_in_the_order_of_the_chips_and_of_their_reactions()
    {
        final String json = "[{\"e\":\"" + HEART + "\",\"p\":[\"" + B + "\"]},"
                            + "{\"e\":\"" + THUMB + "\",\"p\":[\"" + A + "\",\"" + OWN + "\",\"" + C + "\"]},"
                            + "{\"e\":\"\",\"p\":[],\"t\":{\"" + OWN + "\":1766300000}}]";
        final List<String> expected = new ArrayList<>();
        expected.add(OWN + " " + THUMB);
        expected.add(B + " " + HEART);
        expected.add(A + " " + THUMB);
        expected.add(C + " " + THUMB);
        assertEquals(expected, listed(json));
        assertTrue(AirReactionWho.people(json).get(0).you());
        assertFalse(AirReactionWho.people(json).get(1).you());
    }

    @Test
    public void a_hidden_emoji_no_one_and_nothing_readable_list_no_one()
    {
        assertFalse(KhandaqEmojiShown.offered(BEER));
        final List<String> expected = new ArrayList<>();
        expected.add(A + " " + THUMB);
        assertEquals(expected, listed("[{\"e\":\"" + BEER + "\",\"p\":[\"" + B + "\"]},"
                                      + "{\"e\":\"" + HEART + "\",\"p\":[]},"
                                      + "{\"e\":\"" + THUMB + "\",\"p\":[\"\",\"" + A + "\"]}]"));
        assertTrue(listed(null).isEmpty());
        assertTrue(listed("").isEmpty());
        assertTrue(listed("[]").isEmpty());
        assertTrue(listed("not json").isEmpty());
    }

    @Test
    public void a_member_is_named_as_the_author_of_their_entry()
    {
        // No group and no database here: the label of the key, as an entry of theirs shows it.
        assertEquals(HelperGroup.group_entry_author_label(null, A), AirReactionWho.memberName("test-group", A));
        assertEquals("", AirReactionWho.memberName("test-group", ""));
    }

    @Test
    public void a_row_is_the_face_the_name_and_the_emoji_and_talkback_hears_name_and_emoji()
    {
        final AirReactionWho.Person you = new AirReactionWho.Person(OWN, THUMB);
        final View yours = AirReactionWho.row(context, new AirReactionWho.Row(you, "You", "Isa", null));
        final LinearLayout line = (LinearLayout) yours;
        assertEquals(3, line.getChildCount());
        final AirTileView tile = (AirTileView) line.getChildAt(0);
        assertEquals(AirTileView.Kind.ME, tile.kind());
        assertEquals(44, tile.getLayoutParams().width);
        assertEquals(44, tile.getLayoutParams().height);
        final TextView name = (TextView) line.getChildAt(1);
        assertEquals("You", name.getText().toString());
        assertEquals(12, ((LinearLayout.LayoutParams) name.getLayoutParams()).getMarginStart());
        assertEquals(1f, ((LinearLayout.LayoutParams) name.getLayoutParams()).weight, 0f);
        final TextView emoji = (TextView) line.getChildAt(2);
        assertEquals(THUMB, emoji.getText().toString());
        assertEquals(AirTranscript.spokenName("You") + ", " + THUMB, yours.getContentDescription().toString());
        assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO, name.getImportantForAccessibility());
        assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO, emoji.getImportantForAccessibility());
        assertTrue(yours.isFocusable());
        assertEquals(48, yours.getMinimumHeight());

        final AirReactionWho.Person omar = new AirReactionWho.Person(A, HEART);
        final ViewGroup theirs = (ViewGroup) AirReactionWho.row(context,
                                                                new AirReactionWho.Row(omar, "Omar", "Omar", null));
        assertEquals(AirTileView.Kind.PERSON, ((AirTileView) theirs.getChildAt(0)).kind());
        assertEquals(AirTranscript.spokenName("Omar") + ", " + HEART, theirs.getContentDescription().toString());
    }

    @Test
    public void the_sheet_reads_off_the_main_thread_and_opens_on_it_titled_who_reacted()
    {
        final String who = ChatPinsTest.read(JAVA + "AirReactionWho.java");
        final String show = ChatPinsTest.bare(ChatPinsTest.body(who, "static void show(final View anchor"));
        ChatPinsTest.assertInOrder(show, "finalList<Person>people=people(reactionsJson);",
                                   "READER.execute(()->{", "memberName(groupId,person.key)",
                                   "AirMemberContacts.photoOf(groupId,person.key)",
                                   "newHandler(Looper.getMainLooper()).post(()->open(context,rows));");
        final String open = ChatPinsTest.bare(ChatPinsTest.body(who, "static AirSheet open("));
        ChatPinsTest.assertInOrder(open,
                                   "AirSheet.create(context,context.getString(R.string.air_reaction_who_reacted),null);",
                                   "list.addView(row(sheet.context,row),AirScreenKit.matchWidth());",
                                   "sheet.add(scroll,R.dimen.kq_space_8);", "sheet.show();");
        final String hold = ChatPinsTest.bare(ChatPinsTest.body(who, "static void holdToShow("));
        assertTrue(hold.contains("chip.setOnLongClickListener(v->{show(v,groupId,reactionsJson);returntrue;});"));
        assertEquals("Who reacted", context.getString(R.string.air_reaction_who_reacted));
    }
}
