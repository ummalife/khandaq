package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (testers' ideas, 0.2.67; wave 1, 30.11.2026): the seven quick reactions in a pill over the menu of a message
 * held down (AirReactionBar.pill in AirMessagePopup). A tap toggles our reaction as the React dialog does.
 * KHANDAQ (redesign v2, C03 Select; design/DESIGN.md Select): Select has no pill since 20.12.2026, as on iOS; React
 * stays in the menu of its bar at the top (SelectTapPicksTest: the tap the pill took).
 */
public class AirReactionBarTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String RES = "src/main/res/";

    @Test
    public void each_emoji_has_its_target_or_a_share_of_a_narrow_phone()
    {
        // Seven 48dp targets and 4dp on both sides.
        assertEquals(344, AirReactionBar.width(7, 48, 4, 400));
        assertEquals(330, AirReactionBar.width(7, 48, 4, 330));
        // Not laid out yet: the natural width.
        assertEquals(344, AirReactionBar.width(7, 48, 4, 0));
        assertEquals(344, AirReactionBar.width(7, 48, 4, -16));
    }

    @Test
    public void the_bar_offers_the_seven_of_the_dialog_and_toggles_them_the_same_way()
    {
        assertEquals(7, HelperMessageReaction.QUICK_REACTIONS.length);
        final String bar = read(JAVA + "AirReactionBar.java");
        assertTrue(bar.contains("for (final String emoji : HelperMessageReaction.quickReactions())"));
        assertTrue(bar.contains("cell.setSelected(ours);"));
        // The menu marks ours on the message, an album's on its item 0, and a pick toggles it there.
        final String popup = read(JAVA + "AirMessagePopup.java");
        assertTrue(popup.contains("reactions = AirReactionBar.pill(activity, "
                                  + "HelperMessageReaction.ownEmojiOf(held.group, held.reactedId()),"));
        assertTrue(method(popup, "private void react(final String emoji)")
                           .contains("HelperMessageReaction.toggleOwnReaction(held.group, held.reactedId(), emoji);"));
        // Taps on the pill do not fall through to the message under it.
        assertTrue(bar.contains("plate.setOnTouchListener((v, event) -> true);"));
        // No shadow: in the design only a toast, a dialog and a sheet cast one.
        assertTrue(bar.contains("plate.setOutlineProvider(null);"));

        final String helper = read(JAVA + "HelperMessageReaction.java");
        final String toggle = method(helper, "static void toggleOwnReaction(final boolean group, final long id, final String emoji)");
        assertTrue(toggle.contains("orma.selectFromGroupMessage().idEq(id).toList()"));
        assertTrue(toggle.contains("toggleOwnGroupReaction(rows.get(0), emoji);"));
        assertTrue(toggle.contains("orma.selectFromMessage().idEq(id).toList()"));
        assertTrue(toggle.contains("toggleOwnFriendReaction(rows.get(0), emoji);"));
        // The dialog of the menu toggles with the same two.
        assertTrue(helper.contains("emoji -> toggleOwnFriendReaction(m, emoji)"));
        assertTrue(helper.contains("emoji -> toggleOwnGroupReaction(gm, emoji)"));
        final String own = method(helper, "static String ownEmojiOf(final boolean group, final long id)");
        assertEquals(2, count(own, "actorEmoji(rows.get(0).reactions, OWN_MARKER)"));
    }

    @Test
    public void the_selection_bar_brings_no_pill_and_keeps_react_in_its_menu()
    {
        final String mode = read(JAVA + "ToolbarActionMode.java");
        // No pill over the message picked: it stood over the message above, whose tap it took (SelectTapPicksTest).
        assertFalse(mode.contains("AirReactionBar"));
        final String prepare = method(mode, "public boolean onPrepareActionMode(");
        final int can = prepare.indexOf("final boolean can_react = HelperMessageReaction.canReactToCurrentSelection();");
        assertTrue(can > 0);
        assertTrue(prepare.indexOf("reactItem.setVisible(can_react);") > can);
        // React stays in the menu, with the dialog behind it.
        final String menu = read(RES + "menu/toolbar_message_activity.xml");
        assertTrue(menu.contains("android:id=\"@+id/action_react\""));
        assertTrue(mode.contains("HelperMessageReaction.reactSelectedDirectMessage(context);"));
        assertTrue(mode.contains("HelperMessageReaction.reactSelectedGroupMessage(context);"));
    }

    @Test
    public void both_chats_ask_again_once_the_held_message_is_selected()
    {
        // The selection bar starts before the message joins the selection; the chats prepare it again after, and its
        // React sees the message.
        // KHANDAQ (wave 1, 30.11.2026): the long press puts the message in the selection, then opens its menu, whose
        // Select starts the bar (start_selection); with no window for the menu the bar starts at once.
        final String directChat = read(JAVA + "MessageListActivity.java");
        final String direct = method(directChat, "static long_click_message_return onLongClick_message_helper(");
        assertTrue(direct.indexOf("add_to_selection(message_);") > 0);
        assertTrue(direct.indexOf("start_selection(context);") > direct.indexOf("add_to_selection(message_);"));
        assertTrue(method(directChat, "static void add_to_selection(").contains("selected_messages.add(message_.id);"));
        assertTrue(method(directChat, "static void start_selection(").contains("amode.invalidate();"));
        final String groupChat = read(JAVA + "GroupMessageListActivity.java");
        final String group = method(groupChat,
                                    "static GroupMessageListActivity.long_click_message_return onLongClick_message_helper(");
        assertTrue(group.indexOf("add_to_selection(message_);") > 0);
        assertTrue(group.indexOf("start_selection(context);") > group.indexOf("add_to_selection(message_);"));
        assertTrue(method(groupChat, "static void add_to_selection(").contains("selected_group_messages.add(message_.id);"));
        assertTrue(method(groupChat, "static void start_selection(").contains("amode.invalidate();"));
    }

    @Test
    public void the_bar_looks_as_a_raised_pill_and_is_named_in_all_four_languages()
    {
        final String plate = read(RES + "drawable/air_bg_reaction_bar.xml");
        assertTrue(plate.contains("?attr/kqRaised"));
        assertTrue(plate.contains("?attr/kqLineStrong"));
        assertTrue(plate.contains("@dimen/kq_radius_round"));
        assertTrue(read(RES + "values/air_dimens.xml").contains("<dimen name=\"air_reaction_bar_emoji\">24dp</dimen>"));
        // TalkBack names the pill as it appears with the menu's word for it.
        assertTrue(read(JAVA + "AirReactionBar.java")
                           .contains("ViewCompat.setAccessibilityPaneTitle(plate, context.getString(R.string.chat_react_action));"));
        final String[][] expected = {
                {"values", "React"},
                {"values-ru", "Реакция"},
                {"values-ar", "تفاعل"},
                {"values-zh-rCN", "回应"},
        };
        for (final String[] language : expected)
        {
            final Matcher found = Pattern.compile("<string name=\"chat_react_action\">([^<]*)</string>")
                                         .matcher(read(RES + language[0] + "/strings.xml"));
            assertTrue(language[0], found.find());
            assertEquals(language[0], language[1], found.group(1));
        }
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

    /** The body of the method whose declaration starts with {@code signature}. */
    private static String method(final String source, final String signature)
    {
        final int start = source.indexOf(signature);
        assertTrue(signature, start > 0);
        assertEquals(signature + " is declared once", start, source.lastIndexOf(signature));
        final int end = source.indexOf("\n    }\n", start);
        assertTrue(signature, end > start);
        return source.substring(start, end);
    }

    private static String read(final String name)
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        for (final String root : new String[]{"", "app/"})
        {
            final File f = new File(root + name);
            if (f.isFile())
            {
                try
                {
                    return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).replace("\r\n", "\n");
                }
                catch (IOException e)
                {
                    throw new AssertionError(name + ": " + e.getMessage());
                }
            }
        }
        throw new AssertionError(name + " not found from " + new File("").getAbsolutePath());
    }
}
