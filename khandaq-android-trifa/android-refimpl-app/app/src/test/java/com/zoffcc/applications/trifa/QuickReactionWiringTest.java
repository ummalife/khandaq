package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.test.core.app.ApplicationProvider;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.xml.parsers.DocumentBuilderFactory;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (MSG-45, docs/QUICK-REACTION.md sections 2, 4, 5 and 8): where the double-tap reaction is wired in the app.
 * Every row of a message that draws chips takes the double tap, a person's and a group's through the function the bar
 * of the menu calls, an album's on its item 0; the bar of the menu asks the same rule of the lines; the parts that open
 * say so, and the chips their emoji; the setting stands on a card of its own after Mirror video messages, with its
 * words in English, Russian, Arabic and Chinese and in every language of the app, and is kept per space.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class QuickReactionWiringTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String RES = "src/main/res/";
    private static final String CONTRACT = "../../../docs/QUICK-REACTION.md";
    private static final String STRINGS = "strings_quick_reaction.xml";
    private static final String[] DIRECT = {"MessageListHolder_text_incoming_not_read",
                                            "MessageListHolder_text_outgoing_not_read",
                                            "MessageListHolder_text_outgoing_read",
                                            "MessageListHolder_file_incoming_state_cancel",
                                            "MessageListHolder_file_outgoing_state_cancel"};
    private static final String[] GROUP = {"GroupMessageListHolder_text_incoming_not_read",
                                           "GroupMessageListHolder_text_outgoing_read",
                                           "GroupMessageListHolder_file_incoming_state_cancel",
                                           "GroupMessageListHolder_file_outgoing_state_cancel"};

    private static String source(final String name)
    {
        return read(JAVA + name + ".java");
    }

    // ---- the rows ----

    @Test
    public void every_row_that_draws_chips_takes_the_double_tap_after_them()
    {
        for (final String holder : DIRECT)
        {
            assertTrue(holder, bare(source(holder)).contains(
                    "emoji->HelperMessageReaction.toggleOwnFriendReaction(m_react,emoji));"
                    + "AirQuickReaction.attachDirect(itemView,m_react);"));
        }
        for (final String holder : GROUP)
        {
            assertTrue(holder, bare(source(holder)).contains(
                    "emoji->HelperMessageReaction.toggleOwnGroupReaction(m_react,emoji));"
                    + "AirQuickReaction.attachGroup(itemView,m_react);"));
        }
        // An album reacts on its item 0, as its chips and its menu, after what its row's holder set.
        assertTrue(bare(source("MediaAlbumUi")).contains(
                "firstItem,emoji));AirQuickReaction.attachAlbum(itemView,album.rowOf(firstItem));"));
        // No row draws chips without it.
        final File[] all = new File(JAVA).listFiles((dir, name) -> name.endsWith(".java"));
        assertNotNull(all);
        int drawing = 0;
        for (final File file : all)
        {
            final String code = read(JAVA + file.getName());
            if (code.contains("ChatReactionsUiHelper.bind_reactions_row("))
            {
                drawing++;
                assertTrue(file.getName(), code.contains("AirQuickReaction.attach"));
            }
        }
        assertEquals(DIRECT.length + GROUP.length + 1, drawing);
    }

    @Test
    public void a_double_tap_puts_the_setting_on_the_lines_that_take_it_through_the_function_of_the_bar()
    {
        final String air = source("AirQuickReaction");
        final String direct = bare(body(air, "static void attachDirect("));
        assertTrue(direct.contains("()->QuickReaction.takes(m,AirBubbles.choosing(context))?QuickReaction.now(prefs)"
                                   + ":null"));
        assertTrue(direct.contains("emoji->HelperMessageReaction.toggleOwnReaction(false,m.id,emoji)"));
        assertTrue(direct.contains("PreferenceManager.getDefaultSharedPreferences(context)"));
        final String group = bare(body(air, "static void attachGroup("));
        assertTrue(group.contains("()->QuickReaction.takes(gm,AirBubbles.choosing(context))?QuickReaction.now(prefs)"
                                  + ":null"));
        assertTrue(group.contains("emoji->HelperMessageReaction.toggleOwnReaction(true,gm.id,emoji)"));
        // The pick of the bar of the menu is the same function.
        assertTrue(bare(source("AirMessagePopup")).contains(
                "HelperMessageReaction.toggleOwnReaction(held.group,held.reactedId(),emoji);"));
        // Both toggles go through the one rule.
        final String reaction = source("HelperMessageReaction");
        assertTrue(bare(body(reaction, "static void toggleOwnFriendReaction(")).contains(
                "finalStringnewJson=toggledOwn(m.reactions,emoji);"));
        assertTrue(bare(body(reaction, "static void toggleOwnGroupReaction(")).contains(
                "finalStringnewJson=toggledOwn(gm.reactions,emoji);"));
    }

    @Test
    public void the_bar_of_the_menu_asks_the_lines_the_rule_of_the_double_tap()
    {
        final String can = bare(body(source("HelperMessageReaction"), "static boolean canReactToCurrentSelection()"));
        assertEquals("a person's and a group's", 3, can.split("returnQuickReaction\\.takes\\(rows\\.get\\(0\\),false\\);",
                                                              -1).length);
        // A file of a person without its id takes the bar no more (D10).
        assertFalse(can.contains("TRIFA_MSG_FILE"));
    }

    @Test
    public void the_parts_that_open_wait_and_the_chips_say_their_emoji()
    {
        final String tap = bare(body(source("MediaTap"), "static void set("));
        assertInOrder(tap, "if(taps==null){", "AirQuickReaction.mark(picture,null);", "return;}",
                      "AirQuickReaction.mark(picture,QuickReaction.Part.PICTURE);");
        assertTrue(bare(source("CircleEntry")).contains("tile.bind(binding);"
                                                        + "AirQuickReaction.mark(tile,QuickReaction.Part.CIRCLE);"));
        assertTrue(bare(source("HelperLocationMessage")).contains(
                "AirQuickReaction.mark(mapView,QuickReaction.Part.LOCATION);mapView.setOnClickListener("));
        assertTrue(bare(source("ChatFileBubbleHelper")).contains(
                "row.setOnClickListener(openListener);"
                + "AirQuickReaction.mark(row,(openListener!=null)?QuickReaction.Part.FILE_ROW:null);"));
        assertTrue(bare(source("AirFileEntry")).contains(
                "v.row.setOnClickListener(null);v.row.setClickable(false);AirQuickReaction.mark(v.row,null);"));
        final String album = bare(source("MediaAlbumUi"));
        assertTrue(album.contains("setOnClickListener(v->cell.tap(v.getContext(),album,container));"
                                  + "AirQuickReaction.mark(this,QuickReaction.Part.PICTURE);returncell;"));
        assertTrue(album.contains("setContentDescription(null);AirQuickReaction.mark(this,null);returnnull;"));
        assertTrue(bare(source("ChatReactionsUiHelper")).contains(
                "shown.setTag(R.id.kq_reaction_chip_emoji,emoji);"));
    }

    @Test
    public void the_row_of_a_message_sees_every_touch_first_and_offers_the_action()
    {
        final String row = source("AirBubbleRow");
        assertEquals("{finalMotionEventseen=(quickTaps==null)?event:quickTaps.observe(this,event);try{return"
                     + "dispatchSeen(seen);}finally{if(seen!=event){seen.recycle();}}}",
                     bare(body(row, "public boolean dispatchTouchEvent(final MotionEvent event)")));
        assertTrue(bare(body(row, "public void onInitializeAccessibilityNodeInfo(")).endsWith(
                "AirQuickReaction.addAction(this,info);}"));
        assertTrue(bare(body(row, "public boolean performAccessibilityAction(")).contains(
                "returnAirQuickReaction.performAction(this,action)||super.performAccessibilityAction(action,arguments);"));
        assertTrue(bare(body(row, "protected void onDetachedFromWindow()")).contains("quickTaps.forget(this);"));
    }

    // ---- the setting (section 4) ----

    @Test
    public void the_setting_is_a_card_of_its_own_after_mirror_video_messages_with_its_line_under_it()
    {
        final String tab = source("SettingsTabFragment");
        final String open = bare(tab);
        final String chats = open.substring(open.indexOf("caseCHATS:"), open.indexOf("break;", open.indexOf(
                "caseCHATS:")));
        assertInOrder(chats, "mirrorVideoMessagesRow(context,prefs)));",
                      "AirScreenKit.addSection(sectionBottom,null,getString(R.string.quick_reaction_setting_note),"
                      + "AirScreenKit.plateOf(context,quickReactionRow(context,prefs)));");
        final String row = bare(body(tab, "private AirSettingRow quickReactionRow("));
        assertInOrder(row, "newAirSettingRow(context,getString(R.string.quick_reaction_setting),true);",
                      "row.setValue(AirQuickReaction.shown(context,QuickReaction.now(prefs)));",
                      "row.setOnClickListener(v->AirQuickReaction.choose(row,QuickReaction.now(prefs),picked->{",
                      "QuickReaction.keep(prefs,picked);",
                      "row.setValue(AirQuickReaction.shown(context,QuickReaction.now(prefs)));",
                      "quickReactionSettingRow=row;returnrow;");
        // Hide emoji of living beings changes what a double tap puts (section 4.2): the row says so at once.
        assertInOrder(bare(body(tab, "private AirSettingRow livingBeingEmojiRow(")),
                      "KhandaqEmojiShown.setHidesLivingBeings(MainActivity.PREF__hide_living_being_emoji);",
                      "if(quickReactionSettingRow!=null){quickReactionSettingRow.setValue("
                      + "AirQuickReaction.shown(context,QuickReaction.now(prefs)));}");
        assertTrue("forgotten as the section closes", open.contains("quickReactionSettingRow=null;"));
        // The choice: the bar of the menu, the reaction now marked as ours, the full list behind its button, Off.
        final String choice = bare(source("AirQuickReaction"));
        assertTrue(choice.contains("bar=AirReactionBar.pill(activity,current,this::pick,this::openFullList);"));
        assertTrue(choice.contains("card=offCard(activity,current==null,()->pick(QuickReaction.OFF));"));
        assertTrue(choice.contains("finalViewlist=AirReactionList.make(activity,this::pick);"));
        // The full list offers no emoji a reaction cannot carry (D13).
        final String list = bare(source("AirReactionList"));
        assertInOrder(list, "finalEmojiViewpanel=newEmojiView(", "leaveOutLong(panel);");
        assertTrue(list.contains("if(QuickReaction.carried(unicode)){pick.picked(unicode);}"));
    }

    @Test
    public void the_setting_is_kept_for_the_space_and_shows_what_a_double_tap_puts()
    {
        final Context app = ApplicationProvider.getApplicationContext();
        final SharedPreferences one = app.getSharedPreferences("space_one", Context.MODE_PRIVATE);
        final SharedPreferences two = app.getSharedPreferences("space_two", Context.MODE_PRIVATE);
        one.edit().clear().commit();
        two.edit().clear().commit();
        final String thumbs = QuickReactionApi.constantOf("DEFAULT");
        final String fire = "\uD83D\uDD25";
        assertEquals("double_tap_reaction", QuickReactionApi.constantOf("PREF"));
        assertEquals(thumbs, now(one));
        keep(one, fire);
        assertEquals(fire, now(one));
        assertEquals("the other space keeps its own", thumbs, now(two));
        keep(two, QuickReactionApi.constantOf("OFF"));
        assertEquals(null, now(two));
        assertEquals(fire, one.getString("double_tap_reaction", null));
        final Context words = AirReactionFacesTest.appContext();
        assertEquals("Off", shown(words, null));
        assertEquals(fire, shown(words, fire));
        // Hide emoji of living beings as it is now (section 4.2): a face it hides puts a thumbs up, and comes back
        // once it is off; what is kept stays as it was picked.
        final String face = "\uD83D\uDE02";
        keep(one, face);
        final boolean hidBefore = KhandaqEmojiShown.hidesLivingBeings();
        try
        {
            KhandaqEmojiShown.setHidesLivingBeings(true);
            assertEquals(thumbs, now(one));
            KhandaqEmojiShown.setHidesLivingBeings(false);
            assertEquals(face, now(one));
        }
        finally
        {
            KhandaqEmojiShown.setHidesLivingBeings(hidBefore);
        }
        assertEquals(face, one.getString("double_tap_reaction", null));
    }

    private static String now(final SharedPreferences prefs)
    {
        try
        {
            return (String) QuickReactionApi.type("QuickReaction").getDeclaredMethod("now", SharedPreferences.class)
                                            .invoke(null, prefs);
        }
        catch (ReflectiveOperationException e)
        {
            throw new AssertionError(e);
        }
    }

    private static void keep(final SharedPreferences prefs, final String picked)
    {
        try
        {
            QuickReactionApi.type("QuickReaction").getDeclaredMethod("keep", SharedPreferences.class, String.class)
                            .invoke(null, prefs, picked);
        }
        catch (ReflectiveOperationException e)
        {
            throw new AssertionError(e);
        }
    }

    private static String shown(final Context context, final String value)
    {
        try
        {
            return QuickReactionApi.type("AirQuickReaction").getDeclaredMethod("shown", Context.class, String.class)
                                   .invoke(null, context, value).toString();
        }
        catch (ReflectiveOperationException e)
        {
            throw new AssertionError(e);
        }
    }

    // ---- the words (section 5) ----

    /** The rows of the table of section 5: what, then the English and the Russian. */
    private static Map<String, String[]> table() throws Exception
    {
        final Map<String, String[]> rows = new LinkedHashMap<>();
        boolean in = false;
        for (final String line : Files.readAllLines(new File(CONTRACT).toPath(), StandardCharsets.UTF_8))
        {
            if (line.startsWith("## 5."))
            {
                in = true;
                continue;
            }
            if (in && line.startsWith("## "))
            {
                break;
            }
            if (!in || !line.startsWith("| ") || line.startsWith("| What"))
            {
                continue;
            }
            final String[] cells = line.split("\\|", -1);
            rows.put(cells[1].trim(), new String[]{cells[2].trim(), cells[3].trim()});
        }
        return rows;
    }

    private static String string(final String folder, final String name) throws Exception
    {
        final File file = new File(RES + folder + "/" + STRINGS);
        assertTrue(file.getPath(), file.isFile());
        final Document strings = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file);
        final NodeList all = strings.getElementsByTagName("string");
        for (int i = 0; i < all.getLength(); i++)
        {
            final Element one = (Element) all.item(i);
            if (name.equals(one.getAttribute("name")))
            {
                return one.getTextContent().replace("\\'", "'").replace("%1$s", "{1}");
            }
        }
        throw new AssertionError(folder + " has no " + name);
    }

    @Test
    public void the_words_of_the_phones_are_the_contracts_in_english_and_russian() throws Exception
    {
        final Map<String, String[]> table = table();
        final Map<String, String> keys = new LinkedHashMap<>();
        keys.put("quick_reaction_setting", "the row, the phones");
        keys.put("quick_reaction_setting_note", "the line, the phones");
        keys.put("quick_reaction_react_with", "the action, ours not that emoji");
        keys.put("quick_reaction_remove", "the action, ours that emoji");
        for (final Map.Entry<String, String> key : keys.entrySet())
        {
            final String[] row = table.get(key.getValue());
            assertNotNull("in the contract: " + key.getValue(), row);
            assertEquals(key.getKey(), row[0], string("values", key.getKey()));
            assertEquals(key.getKey(), row[1], string("values-ru", key.getKey()));
        }
        assertEquals("Off", string("values", "quick_reaction_off"));
        assertEquals("Выкл.", string("values-ru", "quick_reaction_off"));
    }

    @Test
    public void every_language_of_the_app_has_the_words_and_arabic_and_chinese_their_own() throws Exception
    {
        final String[] keys = {"quick_reaction_setting", "quick_reaction_setting_note", "quick_reaction_off",
                               "quick_reaction_react_with", "quick_reaction_remove"};
        final File[] folders = new File(RES).listFiles((dir, name) -> name.startsWith("values-")
                                                                      && new File(dir, name + "/strings_circles.xml")
                                                                              .isFile());
        assertNotNull(folders);
        final List<String> languages = new ArrayList<>();
        for (final File folder : folders)
        {
            languages.add(folder.getName());
            for (final String key : keys)
            {
                final String words = string(folder.getName(), key);
                assertFalse(folder.getName() + " " + key, words.trim().isEmpty());
                assertFalse(folder.getName() + " " + key, words.contains("\u2014") || words.contains("\u2013")
                                                          || words.contains("\u2026"));
                final boolean action = key.endsWith("react_with") || key.endsWith("remove");
                assertEquals(folder.getName() + " " + key, action ? 1 : 0, words.split("\\{1\\}", -1).length - 1);
            }
        }
        assertEquals("the 36 languages besides English", 36, languages.size());
        for (final String folder : new String[]{"values-ar", "values-zh-rCN"})
        {
            for (final String key : keys)
            {
                assertNotEquals(folder + " " + key, string("values", key), string(folder, key));
            }
        }
    }
}
