package com.zoffcc.applications.trifa;

import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import javax.xml.parsers.DocumentBuilderFactory;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 19 B, 03.12.2026): the marks on a row of the chat list as the layout holds them and the adapter shows
 * them (docs/DESIGN-chatlist-badges.md §3): transit, a new reaction, @, the unread count, the pin, from the start edge
 * (mirrored by the layout right to left); the disc on the tint that says "ours", the @ a ring of ink with no fill; the
 * row says them after its unread part with their counts, in the words of §7 in the four languages. The app's
 * resources are not loaded in the unit tests, so the layout and the words are read from their files; what the row
 * looks like drawn is in the native renders of the commit (not a device).
 */
public class ChatBadgeRowTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String RES = "src/main/res/";

    private static String read(final String path) throws Exception
    {
        return new String(Files.readAllBytes(new File(path).toPath()), StandardCharsets.UTF_8).replace("\r\n", "\n");
    }

    private static Document xml(final String path) throws Exception
    {
        final DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        return factory.newDocumentBuilder().parse(new File(path));
    }

    private static final String ANDROID = "http://schemas.android.com/apk/res/android";

    @Test
    public void aNewReactionIsADiscBeforeTheMentionAndTheCount() throws Exception
    {
        final Document row = xml(RES + "layout/air_row.xml");
        final NodeList all = row.getElementsByTagName("*");
        Element flags = null;
        for (int i = 0; i < all.getLength(); i++)
        {
            final Element one = (Element) all.item(i);
            if ("@+id/air_row_unread".equals(one.getAttributeNS(ANDROID, "id")))
            {
                flags = (Element) one.getParentNode();
            }
        }
        final List<String> order = new ArrayList<>();
        for (int i = 0; i < flags.getChildNodes().getLength(); i++)
        {
            if (flags.getChildNodes().item(i) instanceof Element)
            {
                final String id = ((Element) flags.getChildNodes().item(i)).getAttributeNS(ANDROID, "id");
                if (Arrays.asList("@+id/air_row_transit", "@+id/air_row_reaction", "@+id/air_row_mention",
                                  "@+id/air_row_unread", "@+id/air_row_pin").contains(id))
                {
                    order.add(id.substring("@+id/air_row_".length()));
                }
            }
        }
        // The order of the flags of the vectors (ChatBadges.RowFlag), one line of the row; a horizontal layout mirrors
        // it right to left.
        final List<String> vectorOrder = new ArrayList<>();
        for (final ChatBadges.RowFlag flag : ChatBadges.RowFlag.values())
        {
            vectorOrder.add(flag.vectorName);
        }
        assertEquals(vectorOrder, order);
        assertEquals("horizontal", flags.getAttributeNS(ANDROID, "orientation"));

        final Map<String, Element> byId = new HashMap<>();
        for (int i = 0; i < all.getLength(); i++)
        {
            final Element one = (Element) all.item(i);
            byId.put(one.getAttributeNS(ANDROID, "id"), one);
        }
        final Element disc = byId.get("@+id/air_row_reaction");
        final Element at = byId.get("@+id/air_row_mention");
        for (final Element flag : new Element[]{disc, at})
        {
            // At least the badge's 20, and grown with the text at the large sizes (QA 18.12: cut at 200 %).
            assertEquals("wrap_content", flag.getAttributeNS(ANDROID, "layout_width"));
            assertEquals("wrap_content", flag.getAttributeNS(ANDROID, "layout_height"));
            assertEquals("@dimen/kq_size_badge", flag.getAttributeNS(ANDROID, "minWidth"));
            assertEquals("@dimen/kq_size_badge", flag.getAttributeNS(ANDROID, "minHeight"));
            assertEquals("@dimen/kq_space_6", flag.getAttributeNS(ANDROID, "layout_marginStart"));
            assertEquals("gone", flag.getAttributeNS(ANDROID, "visibility"));
            assertEquals("the row says it, not the flag", "no", flag.getAttributeNS(ANDROID, "importantForAccessibility"));
        }
        assertEquals("@drawable/air_bg_reaction_flag", disc.getAttributeNS(ANDROID, "background"));
        assertEquals("@drawable/air_bg_at_flag", at.getAttributeNS(ANDROID, "background"));
        assertEquals("@string/mention_glyph", at.getAttributeNS(ANDROID, "text"));

        final String ground = read(RES + "drawable/air_bg_reaction_flag.xml");
        assertTrue(ground.contains("android:shape=\"oval\""));
        assertTrue("the tint that says ours, no red", ground.contains("<solid android:color=\"?attr/kqBubbleOwn\" />"));
        final String ring = read(RES + "drawable/air_bg_at_flag.xml");
        assertTrue(ring.contains("android:shape=\"oval\""));
        assertTrue(ring.contains("android:width=\"@dimen/kq_stroke_strong\""));
        assertTrue(ring.contains("android:color=\"?attr/kqInk\""));
        assertTrue("no fill", !ring.contains("<solid"));
    }

    @Test
    public void theAdapterDrawsTheFlagsOfTheEntry() throws Exception
    {
        final String adapter = read(JAVA + "AirAdapter.java");
        assertTrue(adapter.contains("final java.util.List<ChatBadges.RowFlag> flags = next.flags();"));
        assertTrue(adapter.contains("reaction.setText(next.reactionEmoji);"));
        assertTrue(adapter.contains(
                "mention.setVisibility(flags.contains(ChatBadges.RowFlag.MENTION) ? View.VISIBLE : View.GONE);"));
        assertTrue(adapter.contains("if (flags.contains(ChatBadges.RowFlag.UNREAD))"));
        // The pin: where flags() has it (pinMarkShows, held to the vectors in ChatBadgesTest).
        assertTrue(adapter.contains("pin.setVisibility(next.pinMarkShows() ? View.VISIBLE : View.GONE);"));
    }

    @Test
    public void aScreenReaderHearsWhatARowShows() throws Exception
    {
        final String ui = read(JAVA + "AirUi.java");
        final int unread = ui.indexOf(
                "context.getString(R.string.air_unread_a11y, countText(context, entry.unreadCount))");
        final int reactions = ui.indexOf("context.getString(R.string.air_badge_reactions_a11y, entry.reactionCount)");
        final int mentions = ui.indexOf("context.getString(R.string.air_badge_mentions_a11y, entry.mentionCount)");
        final int time = ui.indexOf("append(text, entry.timeText, join);", unread);
        assertTrue(unread > 0 && reactions > unread && mentions > reactions && time > mentions);
    }

    @Test
    public void theWordsAreTheContractsInFourLanguages() throws Exception
    {
        final String[] names = {"air_badge_reactions_a11y", "air_badge_mentions_a11y", "air_badge_next_mention",
                                "air_badge_next_reaction", "air_badge_mark_all_read"};
        final Map<String, String[]> words = new HashMap<>();
        words.put("values", new String[]{"new reactions: %1$d", "mentions of you: %1$d", "Next mention, %1$d",
                                         "Next reaction, %1$d", "Mark all as read"});
        words.put("values-ru", new String[]{"новых реакций: %1$d", "упоминаний вас: %1$d",
                                            "Следующее упоминание, %1$d", "Следующая реакция, %1$d",
                                            "Отметить все как прочитанные"});
        words.put("values-ar", new String[]{"تفاعلات جديدة: %1$d", "إشارات إليك: %1$d", "الإشارة التالية، %1$d",
                                            "التفاعل التالي، %1$d", "تعليم الكل كمقروء"});
        words.put("values-zh-rCN", new String[]{"新的表情回应：%1$d", "提到你：%1$d", "下一个提及，%1$d",
                                                "下一个表情回应，%1$d", "全部标为已读"});
        for (final Map.Entry<String, String[]> folder : words.entrySet())
        {
            final Document doc = xml(RES + folder.getKey() + "/strings_air.xml");
            final NodeList strings = doc.getElementsByTagName("string");
            final Map<String, String> found = new HashMap<>();
            for (int i = 0; i < strings.getLength(); i++)
            {
                final Element one = (Element) strings.item(i);
                found.put(one.getAttribute("name"), one.getTextContent());
            }
            for (int i = 0; i < names.length; i++)
            {
                assertEquals(folder.getKey() + " " + names[i], folder.getValue()[i], found.get(names[i]));
            }
        }
        assertTrue(read(RES + "values/strings.xml")
                           .contains("<string name=\"mention_glyph\" translatable=\"false\">\\@</string>"));
    }

    @Test
    public void theJumpButtonsTakeTheLookOfTheDownButton() throws Exception
    {
        final String buttons = read(RES + "layout/air_badge_jumps.xml");
        assertEquals(2, buttons.split("android:background=\"@drawable/air_bg_jump_button\"", -1).length - 1);
        assertEquals(2, buttons.split("android:layout_width=\"40dp\"", -1).length - 1);
        assertEquals("each count drawn as the unread count", 2,
                     buttons.split("android:background=\"@drawable/air_bg_badge\"", -1).length - 1);
        final String ground = read(RES + "drawable/air_bg_jump_button.xml");
        assertTrue(ground.contains("<solid android:color=\"?attr/kqRaised\" />"));
        assertTrue(ground.contains("<corners android:radius=\"@dimen/kq_radius_control\" />"));
        final String log = read(RES + "layout/message_list_layout.xml");
        assertTrue("the down button: kq_raised, the radius of a control, 40dp",
                   log.contains("app:backgroundTint=\"?attr/kqRaised\"")
                   && log.contains("app:shapeAppearanceOverlay=\"@style/ShapeAppearanceOverlay.KQ.Air.Control\"")
                   && log.contains("app:fabSize=\"mini\""));
    }
}
