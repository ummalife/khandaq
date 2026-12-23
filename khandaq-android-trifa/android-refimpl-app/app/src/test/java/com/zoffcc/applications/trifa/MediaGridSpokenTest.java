package com.zoffcc.applications.trifa;

import org.junit.Test;
import org.khandaq.messenger.R;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (accessibility A-08, WCAG 1.3.1, 4.1.2): the attach sheet's row of recent photos and videos for TalkBack.
 * Each cell says its kind and its place in the row, whether it is chosen, and what a double tap does on it: Send
 * while nothing is chosen, as a tap sends the cell at once, then Select or Deselect; the action Select starts a
 * choice without sending, and the corner circle is for a finger alone. A cell chosen keeps its view, so TalkBack's
 * focus stays on it. The adapter's views cannot be built in a JVM test here, so the wiring is read from its sources,
 * as the other wiring tests do; MediaGridDeviceTest checks the same on a device.
 */
public class MediaGridSpokenTest
{
    private static final String ADAPTER = "src/main/java/com/zoffcc/applications/trifa/MediaGridAdapter.java";
    private static final String CELL = "src/main/res/layout/item_media_grid.xml";
    private static final String RES = "src/main/res/";

    @Test
    public void a_cell_says_its_kind_then_its_place()
    {
        assertEquals("Photo, 3 of 60", MediaGridAdapter.cellWords("Photo", "3 of 60", SpokenJoin.ENGLISH));
        assertEquals("Video, 1 of 2", MediaGridAdapter.cellWords("Video", "1 of 2", SpokenJoin.ENGLISH));
    }

    @Test
    public void a_double_tap_says_send_until_a_choice_starts_then_select_or_deselect()
    {
        assertEquals(R.string.air_compose_send, MediaGridAdapter.clickWords(false, false));
        assertEquals(R.string.album_select, MediaGridAdapter.clickWords(true, false));
        assertEquals(R.string.album_deselect, MediaGridAdapter.clickWords(true, true));
    }

    @Test
    public void each_bind_names_the_cell_and_shows_its_choice()
    {
        final String code = bare(read(ADAPTER));
        final String bind = body(code, "publicvoidonBindViewHolder(@NonNullVHh,intposition)");
        assertInOrder(bind, "finalbooleanisVideo=", "h.itemView.setContentDescription(cellWords(",
                      "context.getString(isVideo?R.string.media_label_video:R.string.media_label_photo),",
                      "context.getString(R.string.album_grid_place,position+1,getItemCount()),"
                      + "SpokenJoin.of(context)));",
                      "showChoice(h,uri);");
        // A choice changed binds only what shows it, in the view each cell has.
        final String again = body(code, "publicvoidonBindViewHolder(@NonNullfinalVHh,finalintposition,");
        assertInOrder(again, "if(payloads.contains(PAYLOAD_CHOICE)", "showChoice(h,items.get(position));return;}",
                      "super.onBindViewHolder(h,position,payloads);");
    }

    @Test
    public void the_choice_is_a_state_and_the_double_tap_and_the_action_follow_it()
    {
        final String code = bare(read(ADAPTER));
        final String show = body(code, "privatevoidshowChoice(finalVHh,finalUriuri)");
        assertTrue(show.contains("h.itemView.setSelected(isSelected);"));
        assertTrue(show.contains("finalbooleanchoosing=!selected.isEmpty();"));
        assertTrue(show.contains("ViewCompat.replaceAccessibilityAction(h.itemView,"
                                 + "AccessibilityActionCompat.ACTION_CLICK,"
                                 + "context.getString(clickWords(choosing,isSelected)),null);"));
        // The action Select of the bind before goes, and comes back only while nothing is chosen.
        assertInOrder(show, "finalObjectwas=h.itemView.getTag(R.id.media_grid_select);",
                      "ViewCompat.removeAccessibilityAction(h.itemView,(Integer)was);",
                      "if(!choosing){h.itemView.setTag(R.id.media_grid_select,ViewCompat.addAccessibilityAction(",
                      "h.itemView,context.getString(R.string.album_select),",
                      "toggle(view.getContext(),items.get(pos));");
        final String toggle = body(code, "privatevoidtoggle(finalContextcontext,finalUriuri)");
        assertTrue(toggle.contains("notifyItemRangeChanged(0,getItemCount(),PAYLOAD_CHOICE);"));
        assertFalse("a cell chosen keeps its view, and TalkBack's focus", code.contains("notifyDataSetChanged()"));
    }

    @Test
    public void the_corner_circle_is_for_a_finger_alone()
    {
        final String cell = read(CELL).replaceAll("\\s+", " ");
        assertTrue(cell.contains("android:id=\"@+id/media_grid_select\""));
        final String circle = cell.substring(cell.indexOf("android:id=\"@+id/media_grid_select\""));
        assertTrue(circle.substring(0, circle.indexOf("/>"))
                         .contains("android:importantForAccessibility=\"no\""));
    }

    @Test
    public void every_language_has_the_words_of_the_row()
    {
        final List<String> folders = new ArrayList<>();
        final File[] all = new File(new File(RES).isDirectory() ? RES : "app/" + RES).listFiles();
        assertTrue(all != null);
        for (final File folder : all)
        {
            if (folder.getName().startsWith("values") && new File(folder, "strings_album.xml").isFile())
            {
                folders.add(folder.getName());
            }
        }
        assertTrue("the app's 37 languages: " + folders.size(), folders.size() >= 36);
        for (final String folder : folders)
        {
            final String album = read(RES + folder + "/strings_album.xml");
            for (final String key : new String[]{"album_grid_place", "album_select", "album_deselect"})
            {
                assertTrue(folder + ": " + key, album.contains("<string name=\"" + key + "\">"));
            }
            final int at = album.indexOf("<string name=\"album_grid_place\">");
            final String place = album.substring(at, album.indexOf("</string>", at));
            assertTrue(folder + ": the place", place.contains("%1$d") && place.contains("%2$d"));
        }
    }
}
