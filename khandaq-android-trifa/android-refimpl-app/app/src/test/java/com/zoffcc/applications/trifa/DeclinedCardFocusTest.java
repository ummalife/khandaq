package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Context;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (accessibility A-61, 23.12.2026; docs/SPOKEN.md sections 4 and 5): Decline on a request's or an invitation's
 * card, and its Undo. TalkBack's focus, which stood on Decline, went with the card while "Request declined" came at
 * once; Undo took its own focus away with the toast, and the card came back with nothing said. Now the toast comes once
 * the list is laid out without the card, after the row in its place took the focus, as Accept's answer does (A-19:
 * AirFocusKeep.spokenRow and giveRow, whose own tests are AcceptedCardFocusTest); Undo taken with TalkBack's focus
 * gives it to the card back once the card is shown (AirFocusKeep.spokenOn and giveRowShown). The app's rows need its
 * resources, which the unit tests do not load: rows of words stand for them here, and the wiring of AirFragment and
 * AirAdapter is read in their sources.
 */
@RunWith(RobolectricTestRunner.class)
// Each Android from 11 to 14 the suite runs (12 as 12L): where a focus goes is the framework's.
@Config(sdk = {30, 32, 33, 34})
public class DeclinedCardFocusTest
{
    private static final String FRAGMENT = "src/main/java/com/zoffcc/applications/trifa/AirFragment.java";
    private static final String ADAPTER = "src/main/java/com/zoffcc/applications/trifa/AirAdapter.java";

    @Rule
    public final Screens screens = new Screens();

    private ActivityController<Activity> screen;
    private AccessibilityManager accessibility;
    private RecyclerView list;
    private Rows rows;
    /** The views TalkBack's focus came to, in turn, by their names. */
    private final List<String> focused = new ArrayList<>();
    /** How much of each of them was shown (its alpha) as TalkBack's focus came to it. */
    private final List<Float> shownAsFocused = new ArrayList<>();

    @Before
    public void setUp()
    {
        final Context app = ApplicationProvider.getApplicationContext();
        accessibility = (AccessibilityManager) app.getSystemService(Context.ACCESSIBILITY_SERVICE);
    }

    @After
    public void tearDown()
    {
        shadowOf(accessibility).setTouchExplorationEnabled(false);
        shadowOf(accessibility).setEnabled(false);
    }

    // A window of Robolectric is not shown, and ViewRootImpl takes TalkBack's focus off a window not shown at its next
    // traversal (as AcceptedCardFocusTest says): the events tell where it went, and how much of the view showed then.
    // Robolectric runs a list's item animations through in one step of its clock, so what shows is read from the event.

    @Test
    public void a_card_back_by_undo_takes_talkbacks_focus_once_it_is_shown_not_while_it_comes()
    {
        spoken();
        open("Requests", "card B", "Chats", "chat C");

        back("card A", 1);
        idle(1000L);

        assertEquals("the card back, as one", List.of("card A"), focused);
        assertEquals("shown whole as it took the focus, its fade in done", 1f, shownAsFocused.get(0), 0f);
    }

    @Test
    public void a_list_with_no_animations_gives_it_as_the_card_is_laid_out()
    {
        spoken();
        open("Requests", "card B", "Chats", "chat C");
        list.setItemAnimator(null);

        back("card A", 1);
        idle(20L);

        assertEquals(List.of("card A"), focused);
    }

    @Test
    public void a_card_back_whose_row_reads_nothing_gives_it_to_the_next_row()
    {
        spoken();
        open("Requests", "card B", "Chats", "chat C");

        back("blank A", 1);
        idle(1000L);

        assertEquals("past a row that reads nothing, as giveRow goes", List.of("card B"), focused);
    }

    @Test
    public void undo_knows_talkbacks_focus_on_itself_alone()
    {
        spoken();
        open("Requests", "card A", "Chats", "chat C");
        final View decline = view("Decline A");
        assertTrue(decline.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));

        assertTrue("TalkBack's focus on it", AirFocusKeep.spokenOn(decline));
        assertFalse("not on the card around it", AirFocusKeep.spokenOn(view("card A")));
        assertFalse("nor on another row", AirFocusKeep.spokenOn(view("chat C")));
        shadowOf(accessibility).setTouchExplorationEnabled(false);
        shadowOf(accessibility).setEnabled(false);
        assertFalse("with no screen reader, none", AirFocusKeep.spokenOn(decline));
    }

    /**
     * AirFragment: where TalkBack's focus stands is read at Decline, before the card goes; the toast waits for the list
     * without the card and comes after the row in its place took the focus, once.
     */
    @Test
    public void decline_reads_the_place_and_its_toast_comes_after_the_row_in_its_place_took_the_focus()
    {
        assertTrue("Decline on a card names its button",
                   bare(read(ADAPTER)).contains("decline.setOnClickListener(v->{if(request!=null)"
                                                + "{listener.onDecline(v,request);}});"));
        final String source = bare(read(FRAGMENT));
        final String decline = body(source, "publicvoidonDecline(");
        assertInOrder(decline,
                      "if(getView()==null||declining.contains(request.id)){return;}",
                      "finalintplace=list!=null?AirFocusKeep.spokenRow(list,control):RecyclerView.NO_POSITION;",
                      "endWaiting();",
                      "if(undoBar!=null){undoBar.dismiss();}",
                      "declined=newDeclined(request,place);",
                      "declining.add(request.id);render();");
        assertFalse("no toast before the card is gone", decline.contains("AirToast"));
        assertTrue("nothing after the list is drawn without the card",
                   decline.endsWith("declining.add(request.id);render();}"));
        assertTrue("the record names the card by its row",
                   body(source, "Declined(finalAirModel.Requestrequest,finalintplace)")
                           .contains("this.row=AirModel.Item.of(request).id();"));
        assertTrue("each list the adapter takes says it, once without the card",
                   body(source, "privatevoidrender(").contains(
                           "sayDeclined(snapshot.rows);sayUndone(snapshot.rows);sayAccepted(snapshot.rows);});"));
        assertInOrder(body(source, "privatevoidsayDeclined("),
                      "if(card==null||card.gone||target==null){return;}",
                      "for(finalAirModel.Rowshown:rows){if(card.row.equals(shown.id())){return;}}",
                      "card.gone=true;",
                      "AirFocusKeep.giveRow(target,card.place,()->{if(declined==card){declined=null;offerUndo(card);}"
                      + "});");
        assertInOrder(body(source, "privatevoidofferUndo("),
                      "AirToast.make(root,getString(card.invite?R.string.air_invite_declined"
                      + ":R.string.air_request_declined),UNDO_MS)",
                      "undoBar.show();");
    }

    /** AirFragment: Undo taken with TalkBack's focus on it gives the focus to the card back, once it is shown. */
    @Test
    public void undo_with_talkbacks_focus_on_it_gives_the_focus_to_the_card_back()
    {
        final String source = bare(read(FRAGMENT));
        assertInOrder(body(source, "privatevoidofferUndo("),
                      ".setAction(R.string.air_undo,v->card.spokenUndo=AirFocusKeep.spokenOn(v))",
                      "finalbooleanundo=event==DISMISS_EVENT_ACTION;endDecline(card,undo);",
                      "if(undo&&card.spokenUndo){undone=card.row;}render();");
        assertInOrder(body(source, "privatevoidsayUndone("),
                      "if(row==null||target==null){return;}undone=null;",
                      "if(row.equals(rows.get(at).id())){AirFocusKeep.giveRowShown(target,at);return;}");
        assertTrue("a screen left forgets it", body(source, "publicvoidonStop(").contains("undone=null;"));
    }

    /**
     * AirFragment: a card declined whose toast has not come yet, as another is declined or the screen goes, ends as
     * one whose toast went: its request is removed, kept as answered.
     */
    @Test
    public void a_decline_whose_toast_has_not_come_ends_as_declined_when_another_comes_or_the_screen_goes()
    {
        final String source = bare(read(FRAGMENT));
        assertInOrder(body(source, "privatevoidendWaiting("),
                      "finalDeclinedcard=declined;declined=null;if(card!=null){endDecline(card,false);}");
        assertInOrder(body(source, "publicvoidonDestroyView("),
                      "endWaiting();if(undoBar!=null){undoBar.dismiss();undoBar=null;}");
        assertInOrder(body(source, "privatevoidendDecline("),
                      "declining.remove(card.id);if(undo){return;}",
                      "if(card.invite){notRead=AirInviteStore.removeByThePerson(card.id)"
                      + "==AirInviteStore.Taken.NOT_READ;}else{notRead=AirRequestStore.declineByThePerson("
                      + "card.publicKey)==AirRequestStore.Declined.NOT_READ;}");
    }

    /** The card {@code name} back in the list at {@code place}, as Undo brings it, and the focus given it then. */
    private void back(final String name, final int place)
    {
        rows.names.add(place, name);
        rows.notifyItemInserted(place);
        AirFocusKeep.giveRowShown(list, place);
    }

    private View view(final String name)
    {
        final View view = list.findViewWithTag(name);
        assertTrue(name + " on the screen", view != null);
        return view;
    }

    /** The list of {@code names} alone on a screen, its rows laid out. */
    private void open(final String... names)
    {
        screen = screens.build(Activity.class).setup();
        final Context context = screen.get();
        list = new RecyclerView(context);
        list.setLayoutManager(new LinearLayoutManager(context));
        rows = new Rows();
        rows.names.addAll(Arrays.asList(names));
        list.setAdapter(rows);
        screen.get().setContentView(list);
        screen.windowFocusChanged(true);
        idle(100L);
        focused.clear();
        shownAsFocused.clear();
    }

    /** TalkBack on: touch exploration, as a screen reader asks it. */
    private void spoken()
    {
        shadowOf(accessibility).setEnabled(true);
        shadowOf(accessibility).setTouchExplorationEnabled(true);
    }

    private static void idle(final long ms)
    {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms));
    }

    /** Each view by its name in the list of where TalkBack's focus went, and how much of it showed. */
    private final View.AccessibilityDelegate recorder = new View.AccessibilityDelegate()
    {
        @Override
        public void sendAccessibilityEventUnchecked(@NonNull final View host, @NonNull final AccessibilityEvent event)
        {
            if (event.getEventType() == AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED)
            {
                focused.add(String.valueOf(host.getTag()));
                shownAsFocused.add(host.getAlpha());
            }
            super.sendAccessibilityEventUnchecked(host, event);
        }
    };

    /**
     * The rows by their names, as the app's: "Requests" and "Chats" headings; a card ("card A") of a title, then
     * Decline; a card that reads nothing ("blank A"); a chat ("chat C"), a control.
     */
    private final class Rows extends RecyclerView.Adapter<RecyclerView.ViewHolder>
    {
        private static final int HEADING = 0;
        private static final int CARD = 1;
        private static final int CHAT = 2;
        private static final int BLANK = 3;

        final List<String> names = new ArrayList<>();

        @Override
        public int getItemViewType(final int position)
        {
            final String name = names.get(position);
            if (name.startsWith("card "))
            {
                return CARD;
            }
            if (name.startsWith("chat "))
            {
                return CHAT;
            }
            return name.startsWith("blank ") ? BLANK : HEADING;
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull final ViewGroup parent, final int kind)
        {
            final Context context = parent.getContext();
            final View row;
            switch (kind)
            {
                case CARD:
                {
                    final LinearLayout card = new LinearLayout(context);
                    card.setOrientation(LinearLayout.VERTICAL);
                    card.addView(recorded(new TextView(context)));
                    card.addView(recorded(new Button(context)));
                    row = card;
                    break;
                }
                case CHAT:
                {
                    final LinearLayout chat = new LinearLayout(context);
                    chat.setClickable(true);
                    chat.setFocusable(true);
                    chat.setOnClickListener(v -> { });
                    chat.addView(new TextView(context));
                    row = chat;
                    break;
                }
                case BLANK:
                {
                    row = new View(context);
                    row.setMinimumHeight(40);
                    break;
                }
                default:
                    row = new TextView(context);
                    break;
            }
            row.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                              ViewGroup.LayoutParams.WRAP_CONTENT));
            return new RecyclerView.ViewHolder(recorded(row))
            {
            };
        }

        @Override
        public void onBindViewHolder(@NonNull final RecyclerView.ViewHolder holder, final int position)
        {
            final String name = names.get(position);
            final View row = holder.itemView;
            row.setTag(name);
            final String letter = name.substring(name.length() - 1);
            switch (getItemViewType(position))
            {
                case CARD:
                {
                    final ViewGroup card = (ViewGroup) row;
                    text(card.getChildAt(0), "Contact request " + letter, "title " + letter);
                    text(card.getChildAt(1), "Decline", "Decline " + letter);
                    break;
                }
                case CHAT:
                    text(((ViewGroup) row).getChildAt(0), "Chat " + letter, "name " + letter);
                    break;
                case HEADING:
                    ((TextView) row).setText(name);
                    break;
                default:
                    break;
            }
        }

        @Override
        public int getItemCount()
        {
            return names.size();
        }

        private <T extends View> T recorded(final T view)
        {
            view.setAccessibilityDelegate(recorder);
            return view;
        }

        private void text(final View view, final String words, final String name)
        {
            ((TextView) view).setText(words);
            view.setTag(name);
        }
    }
}
