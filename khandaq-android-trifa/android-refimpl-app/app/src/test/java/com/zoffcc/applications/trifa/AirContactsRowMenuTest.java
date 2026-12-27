package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Context;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.test.core.app.ApplicationProvider;

import com.zoffcc.applications.sorm.FriendList;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (inbox #242, docs/MESSAGE-MENU.md 5.4): a person of the Contacts tab has the menu of their row in the chat
 * list. A row of the page built in the JVM, which has no layouts: its long press is there for a finger and for
 * TalkBack, and opens the menu of the person the row shows, a person with a conversation or a contact without one;
 * a row not bound yet, or whose person has left the snapshot since, opens none. Which items the menu has is
 * ChatRowMenuOrderTest's; that the page asks the chat list's own menu, as the chat list asks it, AirContactsPageTest's.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, qualifiers = "w360dp-h740dp-xhdpi")
public class AirContactsRowMenuTest
{
    private static final String PERSON_A = "A1".repeat(32);
    private static final String PERSON_C = "B2".repeat(32);

    private Context context;

    @Before
    public void open()
    {
        context = OnlineDotListsTest.withWords(BubbleTokens.context(ApplicationProvider.getApplicationContext(), 1f));
    }

    @Test
    public void a_person_s_row_opens_their_menu_on_a_long_press_for_a_finger_and_for_talkback()
    {
        final AirModel.Entry personA = entry(PERSON_A, "Ample", AirModel.EntryKind.DIRECT);
        final AirModel.Entry personC = entry(PERSON_C, "Birch", AirModel.EntryKind.CONTACT);
        final AirContactsPage.People people = new AirContactsPage.People();
        people.set(Arrays.asList(personA, personC), Collections.<String, ChatBubbleUiHelper.AvatarMeta>emptyMap(),
                   sources(PERSON_A, PERSON_C));
        final View row = row();
        // The page's list, which holds the row.
        final FrameLayout list = new FrameLayout(context);
        list.addView(row);
        final AirContactsPage.PersonHolder holder = new AirContactsPage.PersonHolder(row, people);
        assertTrue(row.isLongClickable());
        assertFalse("nobody's row yet", row.performLongClick());

        // TalkBack offers the long press as it does on a row of the chat list: on a row on the screen.
        holder.bind(personA, Collections.<String, ChatBubbleUiHelper.AvatarMeta>emptyMap());
        final Activity screen = Robolectric.buildActivity(Activity.class).setup().get();
        screen.setContentView(list);
        assertTrue(offersLongClick(row));
        // Off the screen again: the JVM cannot inflate the menu the press opens on it.
        ((ViewGroup) list.getParent()).removeView(list);

        assertTrue("a person with a conversation", row.performLongClick());
        settle();
        holder.bind(personC, Collections.<String, ChatBubbleUiHelper.AvatarMeta>emptyMap());
        assertTrue("a contact with no conversation yet", row.performLongClick());
        settle();

        // Removed since the row was drawn: no menu, the next drawing takes the row away.
        people.set(Collections.singletonList(personA), Collections.<String, ChatBubbleUiHelper.AvatarMeta>emptyMap(),
                   sources(PERSON_A));
        assertFalse(row.performLongClick());
    }

    /**
     * The menu's groups of Invite to group are read off the main thread first (AirRowActions.readInviteGroups): that
     * read ends here, and its answer finds the row off the screen, which shows no menu.
     */
    private static void settle()
    {
        shadowOf(AirRowActions.worker().getLooper()).idle();
        shadowOf(Looper.getMainLooper()).idle();
    }

    private static boolean offersLongClick(final View row)
    {
        final AccessibilityNodeInfo node = row.createAccessibilityNodeInfo();
        for (final AccessibilityNodeInfo.AccessibilityAction action : node.getActionList())
        {
            if (action.getId() == AccessibilityNodeInfo.ACTION_LONG_CLICK)
            {
                return true;
            }
        }
        return false;
    }

    private static AirModel.Entry entry(final String key, final String title, final AirModel.EntryKind kind)
    {
        return new AirModel.Entry(AirRepository.FRIEND_PREFIX + key, kind, title, AirModel.Reach.away(600L), "",
                                  AirModel.PreviewStyle.MESSAGE, null, "", 0L, 0, 0, false, null,
                                  AirModel.Tone.index(key));
    }

    /** The chat list's sources of these contacts, by the ids of their rows. */
    private static Map<String, AirRepository.Source> sources(final String... keys)
    {
        final Map<String, AirRepository.Source> sources = new HashMap<>();
        for (final String key : keys)
        {
            final FriendList friend = new FriendList();
            friend.tox_public_key_string = key;
            friend.name = key;
            sources.put(AirRepository.FRIEND_PREFIX + key, new AirRepository.Source(friend, null, null));
        }
        return sources;
    }

    /** The row of air_contacts_row, by its ids: the JVM cannot inflate the app's layouts. */
    private View row()
    {
        final LinearLayout row = new LinearLayout(context);
        row.setId(R.id.air_contacts_row);
        final AirTileView tile = new AirTileView(context);
        tile.setId(R.id.air_contacts_row_tile);
        row.addView(tile, new LinearLayout.LayoutParams(44, 44));
        for (final int id : new int[]{R.id.air_contacts_row_name, R.id.air_contacts_row_reach})
        {
            final TextView text = new TextView(context);
            text.setId(id);
            row.addView(text);
        }
        return row;
    }
}
