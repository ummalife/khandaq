package com.zoffcc.applications.trifa;

import org.junit.Test;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (MSG-07, 12.12.2026): the full list of reactions on Android, as iOS has it since B2 (#1265): the button at
 * the end of the seven quick reactions over the menu of a message opens every emoji the rules offer, in the place of the
 * seven and the card, under the message, over the same dim; a pick is the reaction and closes it all; a tap on the dim
 * closes it. The list is the app's picker (vanniktech's EmojiView over the categories KhandaqGoogleEmojiProvider
 * filters, KhandaqEmojiSurfacesTest), as wide as the room up to 400dp and five and a half rows high.
 * <p>
 * The unit tests have no app resources, so the views are not made here: the sizes are checked as numbers, the wiring in
 * the code, as AirMessageMenuWiringTest does.
 */
public class AirReactionListTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    @Test
    public void the_list_is_as_wide_as_the_room_up_to_400dp()
    {
        assertEquals(400, AirReactionList.MAX_WIDTH_DP);
        // A phone of 411dp less 16dp on both sides: all the room.
        assertEquals(379, AirReactionList.width(379, 400));
        // A tablet: 400dp.
        assertEquals(400, AirReactionList.width(568, 400));
        // Not laid out yet: the widest.
        assertEquals(400, AirReactionList.width(0, 400));
    }

    @Test
    public void the_list_shows_five_and_a_half_rows_under_the_categories()
    {
        assertEquals(11, AirReactionList.HALF_ROWS);
        // The row of the categories (36), its line (1), the grid's padding (6) and 5.5 rows of a 36 cell and 6 spacing.
        assertEquals(36 + 1 + 6 + 231, AirReactionList.height(36, 1, 36, 6, 11));
        // Five rows and a half row more: the last row is cut, which says that the list scrolls.
        assertEquals(6 + 5 * 42 + 21, AirReactionList.height(0, 0, 36, 6, 11));
    }

    @Test
    public void the_button_of_the_list_ends_the_seven_over_the_menu_and_not_over_the_selection()
    {
        final String bar = read(JAVA + "AirReactionBar.java");
        final String pill = bare(body(bar, "static LinearLayout pill(final Context context, final String own, "
                                           + "final Pick pick, @Nullable final Runnable expand)"));
        // After the seven, a button with the chevron, called Emoji, whose tap is expand's.
        assertInOrder(pill, "for(finalStringemoji:HelperMessageReaction.quickReactions())",
                      "if(expand!=null){finalImageViewmore=newImageView(plate.getContext());",
                      "more.setImageResource(R.drawable.kq_ic_chevron_down);",
                      "more.setContentDescription(context.getString(R.string.emoji));",
                      "AirUi.markAsButton(more);", "more.setOnClickListener(v->expand.run());");
        // The pill of the selection bar has none.
        assertTrue(bare(body(bar, "static LinearLayout pill(final Context context, final String own, final Pick pick)"))
                           .contains("returnpill(context,own,pick,null);"));
        assertTrue(bare(body(bar, "private void show(final RecyclerView log, final long id, final boolean inGroup)"))
                           .contains("pill(log.getContext(),own,this::pick);"));

        final String popup = bare(read(JAVA + "AirMessagePopup.java"));
        assertTrue(popup.contains("reactions=AirReactionBar.pill(activity,HelperMessageReaction.ownEmojiOf(held.group,"
                                  + "held.reactedId()),this::react,this::openFullList);"));
        // The pill is as wide as its cells, the button with them.
        assertTrue(popup.contains("AirReactionBar.width(AirReactionBar.cells(true),target,padding,room)"));
        assertTrue(bare(body(bar, "static int cells(final boolean expand)"))
                           .contains("returnHelperMessageReaction.quickReactions().length+(expand?1:0);"));
        // The card, the column's last view, and the seven are what the list takes the place of.
        assertTrue(popup.contains("reactionsShown=reactions;cardShown=column.getChildAt(column.getChildCount()-1);"));
    }

    @Test
    public void the_list_takes_the_place_of_the_seven_and_the_card_and_a_pick_closes_it_all()
    {
        final String popup = read(JAVA + "AirMessagePopup.java");
        final String open = bare(body(popup, "private void openFullList()"));
        // One surface at a time: the seven and the card go, the list comes in the column they stood in.
        assertInOrder(open, "finalViewlist=AirReactionList.make(activity,room,this::react);",
                      "if(list==null){return;}", "reactionsShown.setVisibility(View.GONE);",
                      "cardShown.setVisibility(View.GONE);", "list.setClickable(true);", "column.addView(list,",
                      "root.post(this::placeFullList);");
        // Where the card stands: under the message, or above it where there is no room (AirMessageMenu.top).
        assertTrue(bare(body(popup, "private void placeFullList()")).contains("column.setTranslationY(columnTop());"));
        assertTrue(bare(body(popup, "private int columnTop()"))
                           .contains("returnAirMessageMenu.top(rowTop,rowBottom,column.getHeight(),gap,roomTop,roomBottom);"));
        // A pick is a reaction of the menu: toggled on the message, the selection ended, everything closed.
        assertInOrder(bare(body(popup, "private void react(final String emoji)")),
                      "HelperMessageReaction.toggleOwnReaction(held.group,held.reactedId(),emoji);",
                      "ToolbarActionMode.clear_selection();", "close();");
        // A tap on the dim beside the list is the scrim's: it closes the menu.
        assertTrue(bare(body(popup, "static FrameLayout layers(")).contains("root.setOnClickListener(v->close.run());"));
    }

    @Test
    public void the_list_is_the_pickers_panel_filtered_by_the_rules_without_a_backspace()
    {
        final String list = read(JAVA + "AirReactionList.java");
        final String make = bare(body(list, "static View make(final Activity activity, final int room, final Pick pick)"));
        // The panel of the composer's picker, in its colours, over the categories EmojiManager was installed with.
        assertTrue(make.contains("finalEmojiViewpanel=newEmojiView(activity,(view,emoji)->picked(emoji,pick),"
                                 + "(view,emoji)->picked(emoji,pick),colours);"));
        assertTrue(make.contains("AirUi.emojiPanelColors(activity,EmojiPopup.Builder.fromRootView("));
        // The panel reads the recents when it is made, and a builder holds none until build(), which the list never
        // calls: without them the panel threw and the button opened nothing (seen on the emulator, 12.12.2026).
        assertInOrder(make, "EmojiManager.getInstance().verifyInstalled();", ".setRecentEmoji(newRecentEmojiManager(activity));",
                      "finalEmojiViewpanel=newEmojiView(");
        assertTrue(bare(read(JAVA + "MainActivity.java")).contains("EmojiManager.install(newKhandaqGoogleEmojiProvider());"));
        assertFalse(list.contains("GoogleEmojiProvider()"));
        // The keyboard's backspace, the last button of the row of categories, is not there.
        assertTrue(make.contains("tabs.getChildAt(tabs.getChildCount()-1).setVisibility(View.GONE);"));
        // Sized for the room: up to 400dp wide, five and a half rows high.
        assertTrue(make.contains("width(room,Math.round(MAX_WIDTH_DP*density))"));
        assertTrue(make.contains("res.getDimensionPixelSize(R.dimen.emoji_grid_view_column_width),"
                                 + "res.getDimensionPixelSize(R.dimen.emoji_grid_view_spacing),HALF_ROWS)"));
        // An emoji with no text is no reaction.
        assertTrue(bare(body(list, "private static void picked(@Nullable final Emoji emoji, final Pick pick)"))
                           .contains("if(unicode!=null&&!unicode.isEmpty()){pick.picked(unicode);}"));
    }
}
