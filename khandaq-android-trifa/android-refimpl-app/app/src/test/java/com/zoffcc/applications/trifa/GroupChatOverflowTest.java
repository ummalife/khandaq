package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.Resources;
import android.view.Menu;
import android.view.MenuItem;
import android.view.SubMenu;
import android.view.View;

import androidx.appcompat.widget.PopupMenu;
import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 19A, APP-09): every visible item of a group conversation's overflow menu does something. The menu is
 * built from its XML with the app's own ids (the unit tests have no app resources, so the words are the strings'
 * names), the conversation's GroupChatOverflow shows and hides what it shows (Search and the live video stand in the
 * header at every width since the redesign v2, W4; their items for a header without them), Mute notifications is added as ChatMuteMenu adds it, and then each visible item is pressed: an item of the
 * conversation must reach its host, an item of Mute notifications its store or its picker, each exactly once.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class GroupChatOverflowTest
{
    private static final String MENU = "src/main/res/menu/menu_group_chat_header.xml";
    private static final String GROUP_KEY = "5C5C5C5C5C5C5C5C5C5C5C5C5C5C5C5C5C5C5C5C5C5C5C5C5C5C5C5C5C5C5C01";

    private final List<String> done = new ArrayList<>();
    private ChatMuteMenu.Writer writerBefore;
    private ChatMuteMenu.SoundWriter soundWriterBefore;
    private ChatMuteMenu.Pickers pickersBefore;

    private final GroupChatOverflow.Host host = new GroupChatOverflow.Host()
    {
        @Override
        public void search()
        {
            done.add("search");
        }

        @Override
        public void toggleVideo()
        {
            done.add("video");
        }

        @Override
        public void filter(final int kind)
        {
            done.add("filter " + kind);
        }

        @Override
        public void wallpaper()
        {
            done.add("wallpaper");
        }
    };

    @Before
    public void recordWhatTheItemsDo()
    {
        writerBefore = ChatMuteMenu.writer;
        soundWriterBefore = ChatMuteMenu.soundWriter;
        pickersBefore = ChatMuteMenu.pickers;
        ChatMuteMenu.writer = (kind, key, mutedUntil, then) -> done.add("mute " + kind + " " + key);
        ChatMuteMenu.soundWriter = (kind, key, chatSound, then) -> done.add("sound " + chatSound);
        ChatMuteMenu.pickers = new ChatMuteMenu.Pickers()
        {
            @Override
            public void sound(final Context context, final ChatMuteMenu.Chat chat, final Runnable changed)
            {
                done.add("picker sound " + chat.key);
            }

            @Override
            public void date(final Context context, final ChatMuteMenu.Chat chat, final Runnable changed)
            {
                done.add("picker date " + chat.key);
            }
        };
    }

    @After
    public void putTheStoresBack()
    {
        ChatMuteMenu.writer = writerBefore;
        ChatMuteMenu.soundWriter = soundWriterBefore;
        ChatMuteMenu.pickers = pickersBefore;
    }

    @Test
    public void without_their_icons_search_and_video_join_the_filters_and_every_item_acts()
    {
        final Menu menu = overflow(true, false, true);
        assertEquals(Arrays.asList("action_group_search", "action_group_video", "action_group_filter_all",
                                   "action_group_filter_files", "action_group_filter_audio",
                                   "action_group_filter_voice", "action_group_wallpaper", "air_mute_menu"),
                     visible(menu));
        pressEveryItem(menu);
    }

    @Test
    public void below_380dp_search_joins_the_filters_and_every_item_acts()
    {
        final Menu menu = overflow(true, true, false);
        assertEquals(Arrays.asList("action_group_search", "action_group_filter_all", "action_group_filter_files",
                                   "action_group_filter_audio", "action_group_filter_voice", "action_group_wallpaper",
                                   "air_mute_menu"),
                     visible(menu));
        pressEveryItem(menu);
    }

    @Test
    public void with_search_in_the_header_the_menu_is_the_filters_and_mute_notifications_and_every_item_acts()
    {
        final Menu menu = overflow(false, true, false);
        assertEquals(Arrays.asList("action_group_filter_all", "action_group_filter_files", "action_group_filter_audio",
                                   "action_group_filter_voice", "action_group_wallpaper", "air_mute_menu"),
                     visible(menu));
        pressEveryItem(menu);
    }

    @Test
    public void the_conversation_hands_its_overflow_to_the_menu_and_the_items_to_their_actions()
    {
        final String activity = ChatPinsTest.bare(ChatPinsTest.read(
                "src/main/java/com/zoffcc/applications/trifa/GroupMessageListActivity.java"));
        // Redesign v2 (W4): Search and the live video are the header's icons at every width, the kit's header.
        assertTrue(activity.contains("getMenuInflater().inflate(R.menu.menu_group_chat_header,menu);"
                                     + "GroupChatOverflow.prepare(menu,!searchInHeader(),true,"
                                     + "!HelperGroup.is_group_we_left(group_id));"));
        // KHANDAQ (GRP-19): no live video from a group we left, in the header nor by the button's own tap.
        assertTrue(activity.contains("ml_video_icon.setVisibility(GroupChatOverflow.videoInHeader("
                                     + "HelperGroup.is_group_we_left(group_id))?View.VISIBLE:View.GONE);"));
        assertTrue(activity.contains("elseif(HelperGroup.is_group_we_left(group_id)){return;}"));
        // And no Mute notifications in a group we left (rules 2 and 7); a topic's own in place of the group's (GRP-16,
        // docs/DESIGN-group-topics.md 12.15 rule 66).
        assertTrue(activity.contains("if(HelperGroup.is_group_we_left(group_id)){menu.removeGroup(ChatMuteMenu.GROUP);}"
                                     + "elseif(place.kind==ForumTopicPlace.Kind.TOPIC){ChatMuteMenu.refresh(this,menu,"
                                     + "ChatMuteStore.Kind.TOPIC,place.chatId(group_id));}"
                                     + "else{ChatMuteMenu.refresh(this,menu,ChatMuteStore.Kind.GROUP,group_id);}"));
        assertTrue(activity.contains("ChatMuteMenu.refresh(this,menu,ChatMuteStore.Kind.GROUP,group_id);"));
        assertTrue(activity.contains("if(GroupChatOverflow.select(item.getItemId(),overflowHost)){returntrue;}"));
        assertTrue(activity.contains("publicvoidsearch(){enterGroupSearchMode();}"));
        assertTrue(activity.contains("publicvoidtoggleVideo(){toggle_group_video(findViewById(R.id.toolbar));}"));
        assertTrue(activity.contains("publicvoidfilter(finalintkind){apply_group_message_filter(kind);}"));
        // KHANDAQ (task 16, stage 3, part 2): Wallpaper opens the screen of the group's own wallpaper.
        assertTrue(activity.contains("publicvoidwallpaper(){"));
        assertTrue(activity.contains("startActivity(AirWallpaperActivity.forChat(GroupMessageListActivity.this,key,"));

        final String mute = ChatPinsTest.bare(ChatPinsTest.read(
                "src/main/java/com/zoffcc/applications/trifa/ChatMuteMenu.java"));
        assertTrue(mute.contains("()->pickers.sound(context,chat,changed)"));
        assertTrue(mute.contains("()->pickers.date(context,chat,changed)"));
        assertTrue(mute.contains("publicvoidsound(finalContextcontext,finalChatchat,finalRunnablechanged)"
                                 + "{pickSound(context,chat,changed);}"));
        assertTrue(mute.contains("publicvoiddate(finalContextcontext,finalChatchat,finalRunnablechanged)"
                                 + "{pickDate(context,chat,changed);}"));
    }

    @Test
    public void a_group_we_left_offers_no_live_video()
    {
        // KHANDAQ (GRP-19, docs/GROUP-SETTINGS.md section 8, rule 2): nothing goes from a group we left.
        final Context context = withNames();
        final Menu menu = new PopupMenu(context, new View(context)).getMenu();
        final MenuItem video = menu.add(Menu.NONE, R.id.action_group_video, 0, "action_group_video");
        GroupChatOverflow.prepare(menu, false, false, true);
        assertTrue(video.isVisible());
        GroupChatOverflow.prepare(menu, false, false, false);
        assertFalse(video.isVisible());
        assertTrue(GroupChatOverflow.videoInHeader(false));
        assertFalse(GroupChatOverflow.videoInHeader(true));
    }

    @Test
    public void search_stands_in_the_header_where_the_kits_large_phone_has_it()
    {
        // Redesign v2 (W4): the kit's 412dp phone at 100% has it; its 360dp phone and 130% do not.
        assertTrue(GroupChatOverflow.searchInHeader(true, 1f));
        assertTrue(GroupChatOverflow.searchInHeader(true, 1.15f));
        assertFalse(GroupChatOverflow.searchInHeader(true, 1.3f));
        assertFalse(GroupChatOverflow.searchInHeader(true, 2f));
        assertFalse(GroupChatOverflow.searchInHeader(false, 1f));
    }

    // ---- the menu ----

    /** The overflow as the conversation builds it: the XML, GroupChatOverflow.prepare, then Mute notifications. */
    private Menu overflow(final boolean searchOut, final boolean videoInHeader, final boolean muted)
    {
        final Context context = withNames();
        final Menu menu = new PopupMenu(context, new View(context)).getMenu();
        final NodeList items = PresenceInTitleTest.xml(MENU).getDocumentElement().getElementsByTagName("item");
        for (int i = 0; i < items.getLength(); i++)
        {
            final Element item = (Element) items.item(i);
            final String name = item.getAttribute("android:id").replace("@+id/", "");
            final MenuItem added = menu.add(Menu.NONE, id(R.id.class, name), i, name);
            added.setVisible(!"false".equals(item.getAttribute("android:visible")));
        }
        GroupChatOverflow.prepare(menu, searchOut, videoInHeader);
        ChatMuteMenu.add(context, menu, new ChatMuteMenu.Chat(ChatMuteStore.Kind.GROUP, GROUP_KEY,
                                                              muted ? ChatMute.FOREVER : 0L, ChatSound.DEFAULT), null);
        return menu;
    }

    private void pressEveryItem(final Menu menu)
    {
        final Map<Integer, String> expected = new HashMap<>();
        expected.put(R.id.action_group_search, "search");
        expected.put(R.id.action_group_video, "video");
        expected.put(R.id.action_group_filter_all, "filter " + MessageListFragment.ATTACH_ALL);
        expected.put(R.id.action_group_filter_files, "filter " + MessageListFragment.ATTACH_FILES);
        expected.put(R.id.action_group_filter_audio, "filter " + MessageListFragment.ATTACH_AUDIO);
        expected.put(R.id.action_group_filter_voice, "filter " + MessageListFragment.ATTACH_VOICE);
        expected.put(R.id.action_group_wallpaper, "wallpaper");
        int pressed = 0;
        for (int i = 0; i < menu.size(); i++)
        {
            final MenuItem item = menu.getItem(i);
            if (!item.isVisible())
            {
                continue;
            }
            if (item.hasSubMenu())
            {
                pressed += pressMuteNotifications(item.getSubMenu());
                continue;
            }
            done.clear();
            // What GroupMessageListActivity.onOptionsItemSelected does with it.
            assertTrue(item.getTitle() + " has no action", GroupChatOverflow.select(item.getItemId(), host));
            assertEquals(item.getTitle().toString(), Collections.singletonList(expected.get(item.getItemId())), done);
            pressed++;
        }
        assertTrue(pressed > 0);
    }

    /** Each item of Mute notifications reaches the store or opens its picker, for this group. */
    private int pressMuteNotifications(final SubMenu sub)
    {
        assertNotNull(sub);
        int pressed = 0;
        for (int i = 0; i < sub.size(); i++)
        {
            final MenuItem item = sub.getItem(i);
            if (!item.isVisible())
            {
                continue;
            }
            done.clear();
            assertTrue(item.getTitle() + " did nothing", sub.performIdentifierAction(item.getItemId(), 0));
            assertEquals(item.getTitle() + ": " + done, 1, done.size());
            final String what = done.get(0);
            assertTrue(item.getTitle() + ": " + what,
                       what.equals("mute GROUP " + GROUP_KEY) || what.startsWith("sound ")
                       || what.equals("picker sound " + GROUP_KEY) || what.equals("picker date " + GROUP_KEY));
            pressed++;
        }
        // Choose sound, the sound switch, Vibrate only, five times, a date, Forever, and Unmute while muted.
        assertTrue(String.valueOf(pressed), pressed >= 9);
        return pressed;
    }

    private static List<String> visible(final Menu menu)
    {
        final List<String> names = new ArrayList<>();
        for (int i = 0; i < menu.size(); i++)
        {
            final MenuItem item = menu.getItem(i);
            if (item.isVisible())
            {
                names.add(item.getTitle().toString());
            }
        }
        return names;
    }

    // ---- words without the app's resources ----

    /** A context whose strings are their names, as the unit tests have no app resources. */
    private static Context withNames()
    {
        final Context base = ApplicationProvider.getApplicationContext();
        final Resources real = base.getResources();
        final Map<Integer, String> names = names(R.string.class);
        final Resources resources = new Resources(real.getAssets(), real.getDisplayMetrics(), real.getConfiguration())
        {
            @Override
            public CharSequence getText(final int id)
            {
                return name(names, id);
            }

            @Override
            public String getString(final int id)
            {
                return name(names, id);
            }

            @Override
            public String getString(final int id, final Object... args)
            {
                return name(names, id);
            }
        };
        return new ContextWrapper(base)
        {
            @Override
            public Resources getResources()
            {
                return resources;
            }
        };
    }

    private static String name(final Map<Integer, String> names, final int id)
    {
        final String name = names.get(id);
        assertNotNull("no string with id " + id, name);
        return name;
    }

    private static Map<Integer, String> names(final Class<?> type)
    {
        final Map<Integer, String> byId = new HashMap<>();
        for (final Field f : type.getFields())
        {
            if (Modifier.isStatic(f.getModifiers()) && f.getType() == int.class)
            {
                try
                {
                    byId.put(f.getInt(null), f.getName());
                }
                catch (IllegalAccessException e)
                {
                    throw new AssertionError(e);
                }
            }
        }
        return byId;
    }

    private static int id(final Class<?> type, final String name)
    {
        try
        {
            return type.getField(name).getInt(null);
        }
        catch (ReflectiveOperationException e)
        {
            throw new AssertionError("no R.id." + name, e);
        }
    }
}
