package com.zoffcc.applications.trifa;

import android.app.Application;

import androidx.activity.ComponentActivity;
import androidx.activity.OnBackPressedCallback;
import androidx.activity.OnBackPressedDispatcher;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.List;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (MSG-13; design/DESIGN.md, the conversation header): Back while the search of a conversation is open closes
 * it as its X with no words does, and only then leaves the conversation. Since the kit's search field took the place of
 * SearchView (redesign v2, W1, 17.12.2026) Back left the chat with its search open (window sel36, 20.12.2026, Android
 * 16, the keyboard down). Here a screen of the test with Back as the system gives it, then the two chats' wiring.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class ChatSearchBackTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    /** A conversation's search for the test: Back's callback, what closed it, and whether it is open. */
    private static final class Search
    {
        final ComponentActivity screen = Robolectric.buildActivity(ComponentActivity.class).setup().get();
        final List<String> closed = new ArrayList<>();
        final OnBackPressedCallback back;
        boolean open;
        /** KHANDAQ (inbox #181): the list of what the search found shows in the place of the log. */
        boolean listShown;

        /** {@code closes} false: a search whose close does not close it. */
        Search(final boolean closes)
        {
            back = ChatSearchBack.attach(screen, () -> {
                if (!listShown)
                {
                    return false;
                }
                closed.add("list");
                listShown = false;
                return true;
            }, () -> {
                closed.add("search");
                if (closes)
                {
                    shut();
                }
            });
        }

        /** As the chats' enter...SearchMode. */
        void openIt()
        {
            open = true;
            back.setEnabled(true);
        }

        /** As the chats' exit...SearchMode, which its X and Back both reach. */
        void shut()
        {
            open = false;
            back.setEnabled(false);
        }

        OnBackPressedDispatcher dispatcher()
        {
            return screen.getOnBackPressedDispatcher();
        }
    }

    @Test
    public void back_closes_an_open_search_and_only_then_leaves_the_chat()
    {
        final Search search = new Search(true);
        // No search open: no callback on, Back is the system's (its predictive animation).
        assertFalse(search.dispatcher().hasEnabledCallbacks());

        search.openIt();
        search.dispatcher().onBackPressed();
        assertEquals("[search]", search.closed.toString());
        assertFalse(search.open);
        assertFalse("Back left the chat with its search open", search.screen.isFinishing());

        search.dispatcher().onBackPressed();
        assertEquals("[search]", search.closed.toString());
        assertTrue(search.screen.isFinishing());
    }

    /** KHANDAQ (inbox #181): Back takes the list of what the search found away first, the search staying open. */
    @Test
    public void back_takes_the_list_away_first_then_closes_the_search_then_leaves()
    {
        final Search search = new Search(true);
        search.openIt();
        search.listShown = true;

        search.dispatcher().onBackPressed();
        assertEquals("[list]", search.closed.toString());
        assertTrue(search.open);
        assertTrue(search.back.isEnabled());
        assertFalse(search.screen.isFinishing());

        search.dispatcher().onBackPressed();
        assertEquals("[list, search]", search.closed.toString());
        assertFalse(search.open);
        assertFalse(search.screen.isFinishing());

        search.dispatcher().onBackPressed();
        assertTrue(search.screen.isFinishing());
    }

    @Test
    public void the_x_closes_it_too_and_back_is_the_systems_again()
    {
        final Search search = new Search(true);
        search.openIt();
        search.shut();
        assertFalse(search.dispatcher().hasEnabledCallbacks());
        search.dispatcher().onBackPressed();
        assertTrue(search.closed.isEmpty());
        assertTrue(search.screen.isFinishing());
    }

    @Test
    public void what_stands_over_the_search_takes_back_first()
    {
        final Search search = new Search(true);
        final List<String> over = new ArrayList<>();
        // Added after the search's, as the dossier of a person (AirChatPanel) and a group call's screen are.
        final OnBackPressedCallback dossier = new OnBackPressedCallback(true)
        {
            @Override
            public void handleOnBackPressed()
            {
                over.add("dossier");
                setEnabled(false);
            }
        };
        search.dispatcher().addCallback(search.screen, dossier);
        search.openIt();

        search.dispatcher().onBackPressed();
        assertEquals("[dossier]", over.toString());
        assertTrue(search.open);

        search.dispatcher().onBackPressed();
        assertEquals("[search]", search.closed.toString());
        assertFalse(search.screen.isFinishing());
    }

    @Test
    public void a_search_its_close_left_open_lets_back_go_on()
    {
        final Search search = new Search(false);
        search.openIt();
        search.dispatcher().onBackPressed();
        assertEquals("[search]", search.closed.toString());
        // Never caught for good: Back went on, and it is the system's from now.
        assertTrue(search.screen.isFinishing());
        assertFalse(search.back.isEnabled());
    }

    @Test
    public void both_chats_close_the_search_with_back_after_what_stands_over_it()
    {
        final String[][] chats = {
                {"MessageListActivity.java", "airPanel=newAirChatPanel(this,friend_pubkey);",
                 "private void enterChatSearchMode()", "private void exitChatSearchMode()"},
                {"GroupMessageListActivity.java", "airPanel=newAirGroupPanel(this);",
                 "private void enterGroupSearchMode()", "private void exitGroupSearchMode()"},
        };
        for (final String[] chat : chats)
        {
            final String source = read(JAVA + chat[0]);
            final String create = bare(body(source, "protected void onCreate(Bundle savedInstanceState)"));
            // Before the callbacks of what stands over the search: the panel's dossier, the drawer, a call's screen.
            // KHANDAQ (inbox #181): the list of what the search found goes first (ChatSearchSession.hideList).
            assertInOrder(create, "searchBack=ChatSearchBack.attach(this,()->(chatSearch!=null)&&chatSearch.hideList(),"
                                  + "this::closeSearchForTheField);", chat[1]);
            assertEquals(chat[0], 1, create.split("ChatSearchBack\\.attach\\(", -1).length - 1);
            if (chat[0].startsWith("Group"))
            {
                assertInOrder(create, "searchBack=ChatSearchBack.attach(", "DrawerBackHelper.attach(this,",
                              "getOnBackPressedDispatcher().addCallback(this,ngc_call_screen_back);");
            }
            // On while the search is open: on as it opens, off as it closes, by Back or by its X.
            assertTrue(chat[0], bare(body(source, chat[2])).endsWith("if(searchBack!=null){searchBack.setEnabled(true);}}"));
            assertTrue(chat[0], bare(body(source, chat[3])).startsWith("{if(searchBack!=null){searchBack.setEnabled(false);}"));
            // Back closes it as its X with no words does: its close listener leaves the search.
            assertInOrder(bare(body(source, "private void closeSearchForTheField()")),
                          "messageSearchView.setQuery(\"\",false);", "messageSearchView.setIconified(true);");
        }
        // The panel adds the dossier's callback as it is made, after the search's.
        assertTrue(read(JAVA + "AirChatPanel.java")
                           .contains("activity.getOnBackPressedDispatcher().addCallback(activity, backCallback);"));
    }
}
