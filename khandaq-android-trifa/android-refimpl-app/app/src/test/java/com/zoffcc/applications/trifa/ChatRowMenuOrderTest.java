package com.zoffcc.applications.trifa;

import android.content.Context;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;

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
import java.util.List;

import javax.xml.parsers.DocumentBuilderFactory;

import androidx.appcompat.widget.PopupMenu;
import androidx.test.core.app.ApplicationProvider;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (wave 1, 30.11.2026): the menu of a row in the list reads as Telegram's: Pin or Unpin, then Mute
 * notifications (ChatMuteMenu, sounds v2), then the rest in the order of its XML.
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

    @Test
    public void a_contacts_row_reads_pin_then_mute_notifications_then_the_rest()
    {
        assertEquals(Arrays.asList("item_toggle_pin", MUTE, "item_info", "item_rename", "item_add_toxproxy",
                                   "item_toggle_favorite", "item_delete"), shown("menu_friendlist_item.xml"));
    }

    @Test
    public void a_groups_row_and_a_conferences_row_read_the_same_way()
    {
        final List<String> expected = Arrays.asList("item_toggle_pin", MUTE, "item_info", "item_toggle_favorite",
                                                    "item_leave", "item_delete");
        assertEquals(expected, shown("menu_grouplist_item.xml"));
        assertEquals(expected, shown("menu_conferencelist_item.xml"));
    }

    @Test
    public void mute_notifications_goes_in_as_the_rows_add_it()
    {
        // The submenu this test adds is the one ChatMuteMenu.add adds, at the order it adds it with.
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(JAVA + "ChatMuteMenu.java"),
                "static void add(final Context context, final Menu menu, final Chat chat, final Runnable changed)"))
                           .contains("menu.addSubMenu(GROUP,Menu.NONE,ORDER,R.string.air_mute_menu);"));
        for (final String row : new String[]{"FriendListHolder.java", "GroupListHolder.java",
                                             "ConferenceListHolder.java"})
        {
            // Pin is shown before Mute notifications is added, and the menu opens after.
            ChatPinsTest.assertInOrder(ChatPinsTest.bare(ChatPinsTest.read(JAVA + row)),
                                       "ChatPins.bindMenuItem(menu.getMenu().findItem(R.id.item_toggle_pin),",
                                       "ChatMuteMenu.add(v.getContext(),menu.getMenu(),", "menu.show();");
        }
    }

    /** The visible items of a row's menu in the order the menu shows them, by their names in the XML. */
    private static List<String> shown(final String file)
    {
        final Context context = ApplicationProvider.getApplicationContext();
        final Menu menu = new PopupMenu(context, new View(context)).getMenu();
        final List<String> names = new ArrayList<>();
        try
        {
            final DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            final Element root = factory.newDocumentBuilder().parse(
                    new InputSource(new StringReader(ChatPinsTest.read(MENUS + file)))).getDocumentElement();
            addItems(menu, root, 0, 0, names);
        }
        catch (final Exception e)
        {
            throw new AssertionError(file, e);
        }
        // The row shows Pin (ChatPins.bindMenuItem), then adds Mute notifications (ChatMuteMenu.add).
        menu.findItem(names.indexOf("item_toggle_pin") + 1).setVisible(true);
        menu.addSubMenu(ChatMuteMenu.GROUP, Menu.NONE, muteOrder(), MUTE);

        final List<String> shown = new ArrayList<>();
        for (int i = 0; i < menu.size(); i++)
        {
            final MenuItem item = menu.getItem(i);
            if (item.isVisible())
            {
                shown.add(item.hasSubMenu() ? item.getTitle().toString() : names.get(item.getItemId() - 1));
            }
        }
        return shown;
    }

    /** The items under {@code parent}, as MenuInflater adds them; a group's category and order are their default. */
    private static void addItems(final Menu menu, final Element parent, final int category, final int order,
                                 final List<String> names)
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
                addItems(menu, element, ownCategory, ownOrder, names);
            }
            else if ("item".equals(element.getLocalName()))
            {
                final String name = element.getAttributeNS(ANDROID, "id").replace("@+id/", "");
                names.add(name);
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
