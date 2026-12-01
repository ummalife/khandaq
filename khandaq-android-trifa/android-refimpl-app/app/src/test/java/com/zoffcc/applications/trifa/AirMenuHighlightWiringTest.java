package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (01.12.2026, inbox #102): the message whose menu is up in the selected tint, in the sources: the menu lights
 * it when its window is up and lets it go in every way the menu goes, both chats give a row its ground each time they
 * bind it, one function says how much of a row lights, and the colour is the design's token.
 */
public class AirMenuHighlightWiringTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String RES = "src/main/res/";
    private static final String[] ADAPTERS = {"MessagelistAdapter.java", "GroupMessagelistAdapter.java"};
    /** The rows a message held down stands in: texts, calls and service lines, and the files of both chats. */
    private static final String[] ENTRIES = {"air_entry_text", "message_list_ft_incoming",
                                             "message_list_ft_incoming_compact", "message_list_ft_outgoing",
                                             "message_list_ft_outgoing_compact", "message_group_list_ft_incoming",
                                             "message_group_list_ft_incoming_compact"};

    @Test
    public void the_message_is_lit_when_its_menu_is_up_one_menu_at_a_time()
    {
        final String popup = java("AirMessagePopup.java");
        assertEquals("{decor.addOnAttachStateChangeListener(decorGone);"
                     + "window.showAtLocation(decor,Gravity.NO_GRAVITY,0,0);light();root.post(this::placeAndEnter);}",
                     bare(body(popup, "private void show()")));
        assertInOrder(bare(body(popup, "private void light()")), "try{lit=AirMenuHighlightUi.of(list);",
                      "lit.show(litRows());", "lit.watch(changes);", "catch(Exceptione)");
        // Its album's rows, when it is one.
        assertEquals("{finalMediaAlbumUi.Albumalbum=MediaAlbumUi.albumOf(held.group,held.id);"
                     + "returnAirMenuHighlight.rowsOf(held.id,(album==null)?null:album.rowIds());}",
                     bare(body(popup, "private Set<Long> litRows()")));
        // The menu that was up lets its message go before the next one lights another.
        assertInOrder(bare(body(popup, "private static boolean open(")),
                      "previous.handled=true;previous.dismissNow();", "newAirMessagePopup(activity,held);",
                      "popup.show();");
    }

    @Test
    public void the_message_is_let_go_in_every_way_the_menu_goes()
    {
        final String popup = java("AirMessagePopup.java");
        // An item, a reaction, a tap beside the menu: as it begins to go, not when the fade is over.
        assertTrue(bare(body(popup, "private void pick(")).endsWith("close();}"));
        assertTrue(bare(body(popup, "private void react(")).endsWith("close();}"));
        assertTrue(bare(popup).contains("root.setOnClickListener(v->close());"));
        assertTrue(bare(body(popup, "private void close()")).startsWith("{if(closing){return;}closing=true;letGo();"));
        // Its screen is paused, another menu comes, its window goes: also when the dismissal throws.
        assertTrue(bare(body(popup, "static void dismissShown()")).contains("popup.dismissNow();"));
        for (final String screen : new String[]{"MessageListActivity.java", "GroupMessageListActivity.java"})
        {
            assertTrue(screen, bare(body(java(screen), "protected void onPause()")).contains(
                    "AirMessagePopup.dismissShown();"));
        }
        assertTrue(bare(popup).contains("publicvoidonViewDetachedFromWindow(finalViewv){dismissNow();}"));
        assertTrue(bare(body(popup, "private void dismissNow()")).startsWith("{closing=true;letGo();try{"));
        // Back, and whatever else dismisses the window.
        assertTrue(bare(popup).contains("window.setOnDismissListener(this::onDismissed);"));
        assertTrue(bare(body(popup, "private void onDismissed()")).endsWith("letGo();}"));

        // The tint first, then the selection of a message nothing was done with; a second time does nothing.
        assertEquals("{unlight();if(!handled){ToolbarActionMode.clear_selection();}handled=true;}",
                     bare(body(popup, "private void letGo()")));
        final String unlight = bare(body(popup, "private void unlight()"));
        assertInOrder(unlight, "finalAirMenuHighlightUi.Rowsrows=lit;lit=null;if(rows==null){return;}", "rows.clear();",
                      "rows.unwatch(changes);", "decor.getViewTreeObserver().removeOnPreDrawListener(follow);",
                      "root.getViewTreeObserver().removeOnPreDrawListener(follow);");
        // Select keeps the message in the selection, which shows it in its own look once the tint is gone.
        assertInOrder(bare(body(popup, "private void act(")), "caseSELECT:", "start_selection(activity);");
        assertFalse(bare(body(popup, "private void act(")).contains("light("));
    }

    @Test
    public void a_message_that_leaves_the_log_takes_its_menu_with_it()
    {
        final String popup = java("AirMessagePopup.java");
        final String code = bare(popup);
        for (final String told : new String[]{
                "publicvoidonChanged(){checkSoon();}",
                "publicvoidonItemRangeInserted(finalintpositionStart,finalintitemCount){checkSoon();}",
                "publicvoidonItemRangeRemoved(finalintpositionStart,finalintitemCount){checkSoon();}"})
        {
            assertTrue(told, code.contains(told));
        }
        // After the log has told of its change, in which it may not be changed again.
        assertEquals("{root.post(this::check);}", bare(body(popup, "private void checkSoon()")));
        assertEquals("{if(lit==null){return;}if(lit.holds(held.id)){lit.show(litRows());}else{close();}}",
                     bare(body(popup, "private void check()")));
    }

    @Test
    public void both_chats_give_a_row_its_ground_each_time_they_bind_it()
    {
        for (final String name : ADAPTERS)
        {
            assertTrue(name, bare(java(name)).contains("this.menu_highlight=newAirMenuHighlightUi.Rows(this,items);"));
            // Whole: after everything else the bind does, also when it failed.
            assertTrue(name, bare(body(java(name), "public void onBindViewHolder(RecyclerView.ViewHolder holder,"))
                    .endsWith("menu_highlight.bound(holder,position);}"));
            // In part: the selection's payload gives the row its own ground first.
            final String part = "public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder,";
            assertTrue(name, bare(body(java(name), part))
                    .contains("MediaAlbumUi.afterBind(context,album_index,position,holder);"
                              + "AirBubbles.bound" + (name.startsWith("Group") ? "Group" : "Direct")
                              + "(this,holder.itemView,m,position);menu_highlight.bound(holder,position);return;"));
        }
        // Drawn again by that payload, so no picture loads anew.
        assertTrue(bare(body(java("AirMenuHighlightUi.java"), "private void redraw(")).contains(
                "adapter.notifyItemChanged(at,MessagelistAdapter.PAYLOAD_SELECTION);"));
    }

    @Test
    public void one_function_says_what_of_a_row_lights()
    {
        final String ui = java("AirMenuHighlightUi.java");
        assertEquals("{returnitemView.findViewById(R.id.layout_message_container);}",
                     bare(body(ui, "static View rectangle(final View itemView)")));
        assertEquals("and no other names the view", 1, count(bare(ui), "layout_message_container"));
        // The tint and what the scrim of the menu leaves out.
        assertTrue(bare(body(ui, "private static void ground(")).contains("rectangle(itemView)"));
        assertTrue(bare(body(ui, "static boolean seen(")).contains("rectangle(itemView)"));
        final String popup = java("AirMessagePopup.java");
        assertTrue(bare(body(popup, "private void cutScrim()")).contains(
                "AirMenuHighlightUi.seen(list.getChildAt(i),light)"));
        assertFalse(bare(popup).contains("layout_message_container"));

        // Now it is the entry, which spans the log from edge to edge in each row.
        for (final String entry : ENTRIES)
        {
            final String xml = read(RES + "layout/" + entry + ".xml");
            final int at = xml.indexOf("android:id=\"@+id/layout_message_container\"");
            assertTrue(entry, at >= 0);
            final String attributes = xml.substring(at, xml.indexOf('>', at));
            assertTrue(entry, attributes.contains("android:layout_width=\"match_parent\""));
            assertFalse(entry, attributes.contains("android:layout_margin"));
        }
    }

    @Test
    public void the_tint_is_the_selected_token_in_the_light_and_the_dark_and_has_no_motion()
    {
        final String ui = java("AirMenuHighlightUi.java");
        assertTrue(bare(ui).contains("view.setBackgroundResource(R.drawable.air_bg_entry_menu);"));
        final String ground = read(RES + "drawable/air_bg_entry_menu.xml").replaceAll("(?s)<!--.*?-->", "");
        assertTrue(ground.contains("<solid android:color=\"@color/kq_selected\" />"));
        assertFalse("no colour of its own", ground.contains("#"));
        assertFalse("from edge to edge", ground.contains("corners"));
        assertFalse("nothing moves", ground.contains("padding"));
        assertNotEquals(selected("values"), selected("values-night"));

        // The scrim is the token's too, and the same one as before.
        final String popup = bare(java("AirMessagePopup.java"));
        assertTrue(popup.contains("scrim=newScrim(AirUi.color(activity,R.color.kq_scrim));"));
        assertTrue(popup.contains("root.setBackground(scrim);"));
        assertFalse(bare(ui).contains("animate("));
        assertFalse(bare(ui).contains("Animator"));
    }

    /** The colour of the selected token, as the theme of {@code values} has it. */
    private static String selected(final String values)
    {
        final Matcher m = Pattern.compile("<color name=\"kq_selected\">(#[0-9A-Fa-f]{6})</color>")
                .matcher(read(RES + values + "/kq_colors.xml"));
        assertTrue(values, m.find());
        return m.group(1);
    }

    private static String java(final String name)
    {
        return read(JAVA + name);
    }

    private static int count(final String text, final String part)
    {
        int count = 0;
        for (int at = text.indexOf(part); at >= 0; at = text.indexOf(part, at + part.length()))
        {
            count++;
        }
        return count;
    }
}
