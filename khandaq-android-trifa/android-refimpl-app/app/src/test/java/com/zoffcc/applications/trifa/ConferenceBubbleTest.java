package com.zoffcc.applications.trifa;

import android.content.Context;
import android.widget.LinearLayout;

import androidx.test.core.app.ApplicationProvider;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (01.12.2026, #102): the old conference screen takes the fills of the bubbles and their radius and nothing else
 * (design/DESIGN.md, "Bubbles: the conversation on every client", "What changes against the transcript"): its own rows,
 * their inks and their sizes stay. A chosen message has the selected fill of its bubble, and its row no ground.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ConferenceBubbleTest
{
    @Test
    public void each_ground_has_its_fill_its_selected_fill_and_the_radius_of_a_bubble()
    {
        ground("conference_bubble_own", "kqBubbleOwn", "kqBubbleOwnSelected");
        ground("conference_bubble_other", "kqBubbleOther", "kqBubbleOtherSelected");
        ground("conference_service_line", "kqServicePlate", "kqBubbleOtherSelected");
    }

    /**
     * Redesign v2 (C06-group): the radii of the shell (AirBubbles), 16 outside and the tail corner (4) at the author's
     * bottom corner, a bubble alone: the end corner for ours, the start corner for theirs, mirrored right to left;
     * a service line stays round.
     */
    @Test
    public void ours_and_theirs_have_the_tail_corner_at_their_authors_bottom_corner()
    {
        tail("drawable/conference_bubble_own", "bottomRightRadius");
        tail("drawable-ldrtl/conference_bubble_own", "bottomLeftRadius");
        tail("drawable/conference_bubble_other", "bottomLeftRadius");
        tail("drawable-ldrtl/conference_bubble_other", "bottomRightRadius");
        assertEquals(3, BubbleTokens.read("src/main/res/drawable/conference_service_line.xml")
                                    .split("<corners android:radius=\"@dimen/kq_radius_bubble\" />", -1).length);
    }

    private static void tail(final String name, final String corner)
    {
        final String xml = BubbleTokens.read("src/main/res/" + name + ".xml");
        assertEquals(name, 3, xml.split("android:" + corner + "=\"@dimen/kq_radius_tail\"", -1).length);
        assertEquals(name, 7, xml.split("Radius=\"@dimen/kq_radius_bubble\"", -1).length);
    }

    private static void ground(final String name, final String fill, final String selected)
    {
        final String xml = BubbleTokens.read("src/main/res/drawable/" + name + ".xml");
        final int chosen = xml.indexOf("<item android:state_activated=\"true\">");
        final int atRest = xml.indexOf("<item>");
        assertTrue(name, chosen > 0 && chosen < atRest);
        assertTrue(name, xml.substring(chosen, atRest).contains("\"?attr/" + selected + "\""));
        assertTrue(name, xml.substring(atRest).contains("\"?attr/" + fill + "\""));
        assertTrue(name, xml.split("@dimen/kq_radius_bubble", -1).length >= 3);
    }

    @Test
    public void the_rows_stand_on_them()
    {
        for (final String theirs : new String[]{"message_list_entry_read", "message_list_entry_read_compact"})
        {
            assertEquals(theirs, "conference_bubble_other", groundOf(theirs, "m_container"));
        }
        for (final String ours : new String[]{"message_list_self_entry", "message_list_self_entry_read",
                                              "message_list_self_entry_read_compact"})
        {
            assertEquals(ours, "conference_bubble_own", groundOf(ours, "text_block_group"));
        }
        // Theirs no longer takes the colour of the peer: its face keeps it.
        final String theirs = code("ConferenceMessageListHolder_text_incoming_not_read.java");
        assertTrue(theirs.contains("textView_container.setBackgroundResource("
                                   + "is_system_message?R.drawable.conference_service_line:"
                                   + "R.drawable.conference_bubble_other);"));
        // Its words in the inks of that fill (task 56, APP-15), no longer black or white by the fill's brightness.
        assertTrue(theirs.contains("AirTranscript.inkWords(textView,is_system_message?AirBubbleFill.SERVICE:"
                                   + "AirBubbleFill.OTHER);"));
        assertFalse(theirs.contains("isColorDarkBrightness"));
        assertTrue(theirs.contains("backgroundColor(peer_color_bg)"));
        assertFalse(theirs.contains("GradientDrawable"));
    }

    /** The drawable the view {@code id} of the layout {@code name} stands on. */
    private static String groundOf(final String name, final String id)
    {
        final String xml = BubbleTokens.read("src/main/res/layout/" + name + ".xml");
        final int view = xml.indexOf("android:id=\"@+id/" + id + "\"");
        assertTrue(name, view > 0);
        final String attributes = xml.substring(view, xml.indexOf('>', view));
        final String before = "android:background=\"@drawable/";
        final int ground = attributes.indexOf(before);
        assertTrue(name, ground > 0);
        return attributes.substring(ground + before.length(), attributes.indexOf('"', ground + before.length()));
    }

    @Test
    public void a_chosen_message_has_the_selected_fill_and_its_row_no_ground()
    {
        final Context context = ApplicationProvider.getApplicationContext();
        for (final int id : new int[]{R.id.m_container, R.id.text_block_group})
        {
            final LinearLayout message = new LinearLayout(context);
            final LinearLayout bubble = new LinearLayout(context);
            bubble.setId(id);
            message.addView(bubble);
            ConferenceMessageListActivity.show_chosen(message, true);
            assertTrue(bubble.isActivated());
            // Nothing that a screen reader says.
            assertFalse(bubble.isSelected());
            assertNull(message.getBackground());
            ConferenceMessageListActivity.show_chosen(message, false);
            assertFalse(bubble.isActivated());
        }
    }

    @Test
    public void a_row_shows_the_choice_of_its_own_screen_as_it_is_bound_and_as_it_is_tapped()
    {
        for (final String holder : new String[]{"ConferenceMessageListHolder_error.java",
                                                "ConferenceMessageListHolder_text_incoming_not_read.java",
                                                "ConferenceMessageListHolder_text_outgoing_read.java"})
        {
            final String bind = code(holder);
            // Ours asked for the choice of the conversation with one person, and lost its own when it was bound again.
            assertTrue(holder, bind.contains("is_selected=selected_conference_messages.contains(m.id);"));
            assertTrue(holder, bind.contains(
                    "ConferenceMessageListActivity.show_chosen(layout_message_container,is_selected);"));
            assertFalse(holder, bind.contains("layout_message_container.setBackground"));
        }
        final String activity = code("ConferenceMessageListActivity.java");
        assertTrue(activity.contains("if(is_selected){show_chosen(v,false);is_selected=false;"));
        assertTrue(activity.contains("{show_chosen(v,true);is_selected=true;"
                                     + "selected_conference_messages.add(message_.id);"));
        assertTrue(activity.contains("show_chosen(v,true);ret.is_selected=true;"
                                     + "selected_conference_messages.add(message_.id);"));
        assertFalse(activity.contains("v.setBackground"));
    }

    private static String code(final String name)
    {
        return AntispamOnRequestTest.code(BubbleTokens.read("src/main/java/com/zoffcc/applications/trifa/" + name))
                                    .replaceAll("\\s+", "");
    }
}
