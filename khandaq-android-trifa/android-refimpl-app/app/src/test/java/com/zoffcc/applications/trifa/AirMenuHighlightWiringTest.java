package com.zoffcc.applications.trifa;

import org.junit.Test;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (01.12.2026, inbox #102): the message whose menu is up in the selected fill of its bubble, in the sources: the
 * menu lights it when its window is up and lets it go in every way the menu goes, both chats tell a row each time they
 * bind it, one function says what of a row lights, and the fill and the scrim are the design's tokens.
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
                     + "if(keyboardUp(decor)){keyboardWait=waitForKeyboard();hideKeyboard();}"
                     + "window.showAtLocation(decor,Gravity.NO_GRAVITY,0,0);ScreenshotGuard.mark(window);light();"
                     + "if(keyboardWait!=null){keyboardWait.start(KEYBOARD_WAIT_MS);}"
                     + "else{root.post(this::placeAndEnter);}}",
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
        assertTrue(bare(body(popup, "static FrameLayout layers(")).contains(
                "root.setOnClickListener(v->close.run());"));
        assertTrue(bare(popup).contains("activity.getString(R.string.air_msg_menu_title),this::close);"));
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

        // The fill first, then the selection of a message nothing was done with; a second time does nothing.
        assertEquals("{unlight();if(!handled){ToolbarActionMode.clear_selection();}handled=true;}",
                     bare(body(popup, "private void letGo()")));
        final String unlight = bare(body(popup, "private void unlight()"));
        assertInOrder(unlight, "finalAirMenuHighlightUi.Rowsrows=lit;lit=null;if(rows==null){return;}", "rows.clear();",
                      "rows.unwatch(changes);", "decor.getViewTreeObserver().removeOnPreDrawListener(follow);",
                      "root.getViewTreeObserver().removeOnPreDrawListener(follow);");
        // Select keeps the message in the selection, whose fill is the same one.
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
    public void both_chats_tell_a_row_whether_it_is_lit_each_time_they_bind_it()
    {
        for (final String name : ADAPTERS)
        {
            assertTrue(name, bare(java(name)).contains("this.menu_highlight=newAirMenuHighlightUi.Rows(this,items);"));
            // Whole: after everything else the bind does, also when it failed.
            assertTrue(name, bare(body(java(name), "public void onBindViewHolder(RecyclerView.ViewHolder holder,"))
                    .endsWith("menu_highlight.bound(holder,position);}"));
            // In part: the selection's payload says first whether the row is chosen.
            final String part = "public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder,";
            assertTrue(name, bare(body(java(name), part))
                    .contains("MediaAlbumUi.afterBind(context,album_index,position,holder);"
                              + "ForwardLineUi.afterBind(line_index,position,holder);"
                              + "AirBubbles.bound" + (name.startsWith("Group") ? "Group" : "Direct")
                              + "(this,holder.itemView,m,position);"
                              // KHANDAQ (GRP-16, decision 3): in a group's feed, the title of its topic said first.
                              + (name.startsWith("Group")
                                 ? "ForumTopicFeedTitles.spoken(feed_titles,holder.itemView,position);" : "")
                              + "menu_highlight.bound(holder,position);return;"));
        }
        // Drawn again by that payload, so no picture loads anew.
        assertTrue(bare(body(java("AirMenuHighlightUi.java"), "private void redraw(")).contains(
                "adapter.notifyItemChanged(at,MessagelistAdapter.PAYLOAD_SELECTION);"));
    }

    @Test
    public void one_function_says_what_of_a_row_lights()
    {
        final String ui = java("AirMenuHighlightUi.java");
        assertEquals("{finalAirBubbleRowrow=AirBubbleRow.of(itemView);return(row==null)?null:row.bubble();}",
                     bare(body(ui, "static AirBubbleLayout shape(final View itemView)")));
        assertEquals("and no other names the row", 1, count(bare(ui), "AirBubbleRow.of("));
        // The fill and what the scrim of the menu leaves out.
        assertTrue(bare(body(ui, "void bound(final RecyclerView.ViewHolder holder, final int position)")).contains(
                "finalAirBubbleLayoutbubble=shape(holder.itemView);if(bubble!=null){bubble.setMenuOpen(here&&"
                + "highlight.covers(MediaAlbumUi.idOf(list.get(position))));}"));
        final String seen = bare(body(ui, "static Cutout seen(final View itemView)"));
        assertTrue(seen.contains("finalAirBubbleLayoutbubble=shape(itemView);"));
        // Its place and its corners are the ground's own, so a large emoji leaves out the plate under it alone.
        assertTrue(seen.contains("newRect(bubble.groundBox())"));
        assertTrue(seen.contains("bubble.ground().radii()"));
        final String popup = java("AirMessagePopup.java");
        assertTrue(bare(body(popup, "private void cutScrim()")).contains(
                "AirMenuHighlightUi.seen(list.getChildAt(i))"));
        assertFalse(bare(ui).contains("layout_message_container"));
        assertFalse(bare(popup).contains("layout_message_container"));
        assertFalse("a row has no ground", bare(ui).contains("setBackground"));

        // Every message held down has its bubble in a row that spans the log.
        for (final String entry : ENTRIES)
        {
            final String xml = read(RES + "layout/" + entry + ".xml");
            final int at = xml.indexOf("android:id=\"@+id/layout_message_container\"");
            assertTrue(entry, at >= 0);
            assertTrue(entry, xml.substring(0, at).trim().endsWith("<com.zoffcc.applications.trifa.AirBubbleRow"));
            final String attributes = xml.substring(at, xml.indexOf('>', at));
            assertTrue(entry, attributes.contains("android:layout_width=\"match_parent\""));
            assertFalse(entry, attributes.contains("android:layout_margin"));
            assertEquals(entry, 1, count(xml, "<com.zoffcc.applications.trifa.AirBubbleLayout"));
        }
    }

    @Test
    public void the_bubble_fades_into_its_selected_fill_in_the_tap_time()
    {
        // KHANDAQ (01.12.2026, #102): on the out curve, at once with reduced motion (AirMenuHighlightRowsTest).
        final String menu = bare(body(java("AirBubbleLayout.java"), "void setMenuOpen(final boolean open)"));
        assertTrue(menu.contains("fade.setDuration(getResources().getInteger(R.integer.kq_dur_tap));"));
        assertTrue(menu.contains("AnimationUtils.loadInterpolator(getContext(),R.interpolator.kq_ease_out)"));
        assertInOrder(menu, "if(AirUi.reducedMotion()||!isAttachedToWindow()){menu=target;remark();return;}",
                      "ValueAnimator.ofFloat(menu,target)");
        for (final String values : new String[]{"values", "values-night"})
        {
            for (final AirBubbleFill fill : AirBubbleFill.values())
            {
                final boolean dark = values.endsWith("night");
                assertNotEquals(fill + " " + values, BubbleTokens.color(BubbleTokens.colorName(fill.fill), dark),
                                BubbleTokens.color(BubbleTokens.colorName(fill.selected), dark));
            }
        }
        // The bubble alone: nothing of the row moves or fades for it.
        final String ui = bare(java("AirMenuHighlightUi.java"));
        assertFalse(ui.contains("animate("));
        assertFalse(ui.contains("Animator"));
    }

    @Test
    public void the_scrim_is_the_token_and_leaves_out_the_shape_of_the_bubble()
    {
        // The scrim is the same one as before, all of the screen.
        final String popup = bare(java("AirMessagePopup.java"));
        assertTrue(popup.contains("scrim=newScrim(AirUi.color(activity,R.color.kq_scrim));"));
        assertTrue(popup.contains("root.setBackground(scrim);"));
        final String scrim = body(java("AirMessagePopup.java"), "private static final class Scrim extends ColorDrawable");
        assertInOrder(bare(body(scrim, "public void draw(@NonNull final Canvas canvas)")),
                      "canvas.clipOutRect(light.shown());", "super.draw(canvas);",
                      "canvas.clipRect(light.shown());canvas.drawPath(tips,tipPaint);");
        // Worked out when the message moves, not while it is drawn.
        assertInOrder(bare(body(scrim, "void leaveOut(final List<AirMenuHighlightUi.Cutout> lights)")),
                      "if(!left.equals(lights)){", "light.addTips(tips);", "invalidateSelf();");
        assertTrue(bare(scrim).contains("tipPaint=newPaint(Paint.ANTI_ALIAS_FLAG);"));
        // The bubble's own round: one function cuts the corners of a picture and those of the scrim.
        assertTrue(bare(java("AirBubbleLayout.java")).contains("AirBubbleDrawable.addTips(corners,"));
        assertTrue(bare(body(java("AirMenuHighlightUi.java"), "void addTips(final Path out)")).contains(
                "AirBubbleDrawable.addTips(out,"));
    }

    @Test
    public void the_menu_stands_on_the_side_of_the_bubble()
    {
        // KHANDAQ (01.12.2026, #102): a call and a saved message are ours or theirs as their bubbles are.
        final String popup = java("AirMessagePopup.java");
        for (final String open : new String[]{"static boolean openDirect(", "static boolean openGroup("})
        {
            assertTrue(open, bare(body(popup, open)).contains("held.atEnd=AirTranscript.ours(m);"));
        }
        // KHANDAQ (inbox #135): the screen of the menu is built by layers(), at the side the message stands.
        assertTrue(bare(popup).contains("root=layers(activity,scrim,reactions,reactionParams,card(),held.atEnd,side,"));
        final String layers = bare(body(popup, "static FrameLayout layers("));
        assertTrue(layers.contains("column.setGravity(atEnd?Gravity.END:Gravity.START);"));
        assertTrue(layers.contains("Gravity.TOP|(atEnd?Gravity.END:Gravity.START));"));
        assertTrue(bare(popup).contains("column.setPivotX(held.atEnd?column.getWidth():0f);"));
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
