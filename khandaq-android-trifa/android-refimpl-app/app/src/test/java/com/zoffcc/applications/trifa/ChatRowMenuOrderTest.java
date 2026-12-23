package com.zoffcc.applications.trifa;

import android.content.Context;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

import java.io.StringReader;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.xml.parsers.DocumentBuilderFactory;

import androidx.appcompat.widget.PopupMenu;
import androidx.test.core.app.ApplicationProvider;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (wave 1, 30.11.2026): the menu of a row in the list reads as Telegram's: Pin or Unpin, then Mute
 * notifications (ChatMuteMenu, sounds v2), then the rest in the order of its XML. KHANDAQ (X-1, 12.12.2026): the rest
 * is docs/MESSAGE-MENU.md 5.1's, every row case of tools/message-menu, what cannot be taken back after a separator.
 * <p>
 * The unit tests have no app resources, so the menu is not inflated: its items are added from the XML file as
 * MenuInflater adds them (in the file's order, each with its category and order, a group's as their default), Mute
 * notifications as ChatMuteMenu.add adds it, and the menu of the row's own PopupMenu puts them in order.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ChatRowMenuOrderTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String MENUS = "src/main/res/menu/";
    private static final String ANDROID = "http://schemas.android.com/apk/res/android";
    private static final String MUTE = "Mute notifications";

    /** The item of the rows' XML menus for each name of the vectors (Mute notifications is ChatMuteMenu's). */
    private static final Map<String, String> XML_ITEM = new HashMap<>();

    static
    {
        XML_ITEM.put("pin", "item_toggle_pin");
        XML_ITEM.put("unpin", "item_toggle_pin");
        XML_ITEM.put("mute", MUTE);
        XML_ITEM.put("favorite", "item_toggle_favorite");
        XML_ITEM.put("unfavorite", "item_toggle_favorite");
        XML_ITEM.put("wallpaper", "item_wallpaper");
        XML_ITEM.put("info", "item_info");
        XML_ITEM.put("select", "item_select");
        XML_ITEM.put("inviteToGroup", "item_invite_to_group");
        XML_ITEM.put("copyGroupId", "item_copy_group_id");
        XML_ITEM.put("rename", "item_rename");
        XML_ITEM.put("leaveGroup", "item_leave");
        XML_ITEM.put("delete", "item_delete");
        XML_ITEM.put("removeContact", "item_remove_contact");
    }

    /**
     * KHANDAQ (X-1, 12.12.2026): every row case of tools/message-menu, its items shown in its kind's XML menu (as
     * AirRowActions.show shows them, and Mute notifications as the rows add it), reads in the case's order, with one
     * separator, the line PopupMenu draws between two groups, only before what cannot be taken back.
     */
    @Test
    public void every_row_case_reads_in_its_order_with_the_separator_before_what_cannot_be_taken_back()
    {
        int cases = 0;
        for (final JsonElement e : AirRowMenuTest.rowCases())
        {
            final JsonObject c = e.getAsJsonObject();
            assertReadsInOrder(c.get("name").getAsString(), c.getAsJsonObject("facts").get("kind").getAsString(),
                               AirRowMenuTest.names(c.getAsJsonArray("expect")));
            cases++;
        }
        assertEquals(11, cases);
    }

    /**
     * KHANDAQ (inbox #242, docs/MESSAGE-MENU.md 5.4): a person of the Contacts tab has the menu of their row in the chat
     * list without Select (FriendListHolder.show_row_menu with no select): the row cases of a person and of a contact
     * with no conversation yet, Select taken out, in their order, with the one separator.
     */
    @Test
    public void the_contacts_tab_shows_a_person_s_row_menu_without_select()
    {
        int cases = 0;
        for (final JsonElement e : AirRowMenuTest.rowCases())
        {
            final JsonObject c = e.getAsJsonObject();
            final JsonObject facts = c.getAsJsonObject("facts");
            final String kind = facts.get("kind").getAsString();
            if (!"person".equals(kind) && !"contact".equals(kind))
            {
                continue;
            }
            final String name = c.get("name").getAsString();
            final List<String> expected = new ArrayList<>(AirRowMenuTest.names(c.getAsJsonArray("expect")));
            expected.remove("select");
            assertEquals(name, expected,
                         AirRowMenuTest.vectorNames(AirRowActions.items(AirRowMenuTest.facts(facts), false)));
            assertReadsInOrder(name, kind, expected);
            cases++;
        }
        assertEquals(3, cases);
    }

    /**
     * {@code expected} shown in the XML menu of a row of {@code kind} reads in its order, with one separator, only
     * before what cannot be taken back.
     */
    private static void assertReadsInOrder(final String name, final String kind, final List<String> expected)
    {
        final Map<String, String> back = new HashMap<>();
        final Set<String> visible = new HashSet<>();
        for (final String item : expected)
        {
            back.put(XML_ITEM.get(item), item);
            visible.add(XML_ITEM.get(item));
        }
        final List<String[]> shown = shown(fileOf(kind), visible, expected.contains("mute"));
        final List<String> read = new ArrayList<>();
        int separators = 0;
        for (int i = 0; i < shown.size(); i++)
        {
            read.add(back.get(shown.get(i)[0]));
            if (i > 0 && !shown.get(i)[1].equals(shown.get(i - 1)[1]))
            {
                separators++;
                assertTrue(name, Arrays.asList("leaveGroup", "delete", "removeContact")
                                       .contains(back.get(shown.get(i)[0])));
            }
        }
        assertEquals(name, expected, read);
        assertEquals(name, 1, separators);
    }

    @Test
    public void the_items_of_the_model_are_the_items_of_the_xml_menus() throws Exception
    {
        for (final AirRowMenu.Item item : AirRowMenu.Item.values())
        {
            final String xml = XML_ITEM.get(AirRowMenuTest.vectorName(item));
            if (MUTE.equals(xml))
            {
                assertEquals(0, AirRowActions.menuId(item));
                continue;
            }
            assertEquals(item.name(), org.khandaq.messenger.R.id.class.getField(xml).getInt(null),
                         AirRowActions.menuId(item));
        }
    }

    @Test
    public void a_conferences_row_reads_pin_then_mute_notifications_then_the_rest()
    {
        final List<String> shown = new ArrayList<>();
        for (final String[] item : shown("menu_conferencelist_item.xml", null, true))
        {
            shown.add(item[0]);
        }
        assertEquals(Arrays.asList("item_toggle_pin", MUTE, "item_info", "item_toggle_favorite", "item_leave",
                                   "item_delete"), shown);
    }

    @Test
    public void mute_notifications_goes_in_as_the_rows_add_it()
    {
        // The submenu this test adds is the one ChatMuteMenu.add adds, at the order it adds it with.
        final String mute = ChatPinsTest.read(JAVA + "ChatMuteMenu.java");
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(mute,
                "static void add(final Context context, final Menu menu, final Chat chat, final Runnable changed)"))
                           .contains("add(context,menu,chat,changed,GROUP);"));
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(mute,
                "static void add(final Context context, final Menu menu, final Chat chat, final Runnable changed, "
                + "final int group)")).contains("menu.addSubMenu(group,Menu.NONE,ORDER,R.string.air_mute_menu);"));
        for (final String row : new String[]{"FriendListHolder.java", "GroupListHolder.java"})
        {
            // Pin is named before the items are shown, Mute notifications is added in the row's group, then it opens.
            ChatPinsTest.assertInOrder(ChatPinsTest.bare(ChatPinsTest.read(JAVA + row)),
                                       "ChatPins.bindMenuItem(menu.getMenu().findItem(R.id.item_toggle_pin),",
                                       "AirRowActions.show(context,menu.getMenu(),items);",
                                       "ChatMuteMenu.add(v.getContext(),menu.getMenu(),",
                                       "null,R.id.row_menu_main);", "menu.show();");
        }
        ChatPinsTest.assertInOrder(ChatPinsTest.bare(ChatPinsTest.read(JAVA + "ConferenceListHolder.java")),
                                   "ChatPins.bindMenuItem(menu.getMenu().findItem(R.id.item_toggle_pin),",
                                   "ChatMuteMenu.add(v.getContext(),menu.getMenu(),", "menu.show();");
        // The separator is the line between two groups, which the menu draws once asked.
        assertTrue(ChatPinsTest.bare(ChatPinsTest.read(JAVA + "AirRowActions.java"))
                           .contains("androidx.core.view.MenuCompat.setGroupDividerEnabled(menu,true);"));
    }

    private static String fileOf(final String kind)
    {
        switch (kind)
        {
            case "person":
            case "contact":
                return "menu_friendlist_item.xml";
            case "group":
            case "community":
                return "menu_grouplist_item.xml";
            default:
                return "menu_saved_item.xml";
        }
    }

    /**
     * The visible items of a row's menu in the order the menu shows them, each as its name in the XML and the name of
     * its group. {@code visible}: the items shown, null for the XML's own visibility (Pin always, as ChatPins shows it);
     * {@code mute}: Mute notifications added, in the group of Pin.
     */
    private static List<String[]> shown(final String file, final Set<String> visible, final boolean mute)
    {
        final Context context = ApplicationProvider.getApplicationContext();
        final Menu menu = new PopupMenu(context, new View(context)).getMenu();
        final List<String> names = new ArrayList<>();
        final List<String> groups = new ArrayList<>();
        try
        {
            final DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            final Element root = factory.newDocumentBuilder().parse(
                    new InputSource(new StringReader(ChatPinsTest.read(MENUS + file)))).getDocumentElement();
            addItems(menu, root, 0, 0, "", names, groups);
        }
        catch (final Exception e)
        {
            throw new AssertionError(file, e);
        }
        for (int i = 0; i < names.size(); i++)
        {
            final MenuItem item = menu.findItem(i + 1);
            if (visible != null)
            {
                item.setVisible(visible.contains(names.get(i)));
            }
            else if ("item_toggle_pin".equals(names.get(i)))
            {
                item.setVisible(true);
            }
        }
        final String pinGroup = groups.get(names.indexOf("item_toggle_pin"));
        if (mute)
        {
            names.add(MUTE);
            groups.add(pinGroup);
            menu.addSubMenu(groups.size(), Menu.NONE, muteOrder(), MUTE);
        }

        final List<String[]> shown = new ArrayList<>();
        for (int i = 0; i < menu.size(); i++)
        {
            final MenuItem item = menu.getItem(i);
            if (item.isVisible())
            {
                final int at = item.hasSubMenu() && MUTE.equals(String.valueOf(item.getTitle())) ? names.size() - 1
                                                                                                 : item.getItemId() - 1;
                shown.add(new String[]{names.get(at), groups.get(at)});
            }
        }
        return shown;
    }

    /**
     * The items under {@code parent}, as MenuInflater adds them; a group's category, order and id are their default (the
     * id kept as its name in {@code groups}).
     */
    private static void addItems(final Menu menu, final Element parent, final int category, final int order,
                                 final String group, final List<String> names, final List<String> groups)
    {
        final NodeList children = parent.getChildNodes();
        for (int i = 0; i < children.getLength(); i++)
        {
            final Node node = children.item(i);
            if (!(node instanceof Element))
            {
                continue;
            }
            final Element element = (Element) node;
            final int ownCategory = category(element, category);
            final int ownOrder = element.hasAttributeNS(ANDROID, "orderInCategory")
                                 ? Integer.parseInt(element.getAttributeNS(ANDROID, "orderInCategory")) : order;
            if ("group".equals(element.getLocalName()))
            {
                addItems(menu, element, ownCategory, ownOrder,
                         element.getAttributeNS(ANDROID, "id").replace("@+id/", ""), names, groups);
            }
            else if ("item".equals(element.getLocalName()))
            {
                final String name = element.getAttributeNS(ANDROID, "id").replace("@+id/", "");
                names.add(name);
                groups.add(group);
                final MenuItem item = menu.add(Menu.NONE, names.size(), ownCategory | ownOrder, name);
                item.setVisible(!"false".equals(element.getAttributeNS(ANDROID, "visible")));
            }
        }
    }

    private static int category(final Element element, final int fallback)
    {
        switch (element.getAttributeNS(ANDROID, "menuCategory"))
        {
            case "container":
                return Menu.CATEGORY_CONTAINER;
            case "system":
                return Menu.CATEGORY_SYSTEM;
            case "secondary":
                return Menu.CATEGORY_SECONDARY;
            case "alternative":
                return Menu.CATEGORY_ALTERNATIVE;
            default:
                return fallback;
        }
    }

    private static int muteOrder()
    {
        try
        {
            final Field order = ChatMuteMenu.class.getDeclaredField("ORDER");
            order.setAccessible(true);
            return order.getInt(null);
        }
        catch (final ReflectiveOperationException e)
        {
            throw new AssertionError(e);
        }
    }
}
