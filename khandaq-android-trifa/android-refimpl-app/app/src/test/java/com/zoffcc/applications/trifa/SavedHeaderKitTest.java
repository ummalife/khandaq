package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, C09, the kit's saved): the header of Saved Messages has the bookmark on the soft accent ground
 * and, in the presence line's place, where the notes are kept ("only on this device", the words of their row in the
 * list), before the first read too; nothing else of a person's header shows for them.
 */
public class SavedHeaderKitTest
{
    @Test
    public void saved_messages_say_where_they_are_kept_under_their_name() throws IOException
    {
        final String panel = new String(Files.readAllBytes(
                Paths.get("src/main/java/com/zoffcc/applications/trifa/AirChatPanel.java")), StandardCharsets.UTF_8)
                .replaceAll("\\s+", "");
        final int first = panel.indexOf("privatevoidbindHeaderOnly()");
        final String before = panel.substring(first, panel.indexOf("privatevoidbindHeader(", first));
        assertTrue(before.contains("setText(presence,activity.getString(R.string.air_hint_saved));"
                                   + "presence.setTextColor(AirBars.colour(activity,AirBars.INK_2,"
                                   + "R.color.kq_ink_2));"
                                   + "presence.setVisibility(View.VISIBLE);}else{presence.setVisibility(View.GONE);}"));
        assertTrue(panel.contains("finalStringspokenPresence=saved?activity.getString(R.string.air_hint_saved)"
                                  + ":presenceText(s,own,line);"));
        final String tile = new String(Files.readAllBytes(
                Paths.get("src/main/java/com/zoffcc/applications/trifa/AirTileView.java")), StandardCharsets.UTF_8)
                .replaceAll("\\s+", "");
        assertTrue(tile.contains("caseSAVED:returnAirUi.color(context,R.color.kq_selected);"));
        assertTrue(tile.contains("icon.setImageResource(R.drawable.kq_ic_bookmark);"));
    }
}
