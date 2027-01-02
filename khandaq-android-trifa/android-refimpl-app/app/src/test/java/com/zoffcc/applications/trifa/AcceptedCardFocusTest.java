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
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.platform.app.InstrumentationRegistry;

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
 * KHANDAQ (accessibility A-19, 23.12.2026; docs/SPOKEN.md sections 4 and 5): Accept on a request's card. The card went
 * from under TalkBack's focus with nothing said: the focus went with it, and nothing told the person that the request
 * was accepted. Now the row that takes the card's place in the list takes TalkBack's focus once the list is laid out
 * without the card (AirFocusKeep.spokenRow and giveRow), as RecyclerView gives a keyboard's, and "Request accepted"
 * comes after it as a toast. A focus that stood elsewhere stays there. The rows of the list need the app's resources,
 * which the unit tests do not load: they are built here as the app's are (headings, cards of words with Decline and
 * Accept, a chat, a row of buttons, a row read by its words, a picture with its description, an empty footer), and
 * the wiring of AirFragment and AirAdapter is read in their sources.
 */
@RunWith(RobolectricTestRunner.class)
// Each Android from 11 to 14 the suite runs (12 as 12L): where a focus goes is the framework's.
@Config(sdk = {30, 32, 33, 34})
public class AcceptedCardFocusTest
{
    private static final String FRAGMENT = "src/main/java/com/zoffcc/applications/trifa/AirFragment.java";
    private static final String ADAPTER = "src/main/java/com/zoffcc/applications/trifa/AirAdapter.java";
    /** Accept on every card has one id, as air_request_accept in the app. */
    private static final int ACCEPT = 0x0a19;

    @Rule
    public final Screens screens = new Screens();

    private ActivityController<Activity> screen;
    private AccessibilityManager accessibility;
    private RecyclerView list;
    private Rows rows;
    /** The views TalkBack's focus came to, in turn, by their names. */
    private final List<String> focused = new ArrayList<>();
    /** The views a keyboard's focus came to, in turn. */
    private final List<String> keyboard = new ArrayList<>();
    /** What came after the hand-over: the view TalkBack's focus stood on as the answer came. */
    private final List<String> answered = new ArrayList<>();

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
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false);
    }

    // A window of Robolectric is not shown, and ViewRootImpl takes TalkBack's focus off a window not shown at its next
    // traversal (as AppearanceFocusTest says): where it stands is read as the answer comes, in the traversal that gave
    // it, and the events tell where it went.

    @Test
    public void talkbacks_focus_on_accept_goes_to_the_next_card_then_the_answer_comes()
    {
        spoken();
        open(true, "Requests", "card A", "card B", "Chats", "chat C");
        focusOn("Accept A");

        accept("card A");
        assertEquals("nothing before the list is laid out without the card", List.of(), answered);
        idle(1000L);

        assertEquals("the card in its place, as one, then the answer", List.of("card B"), answered);
        assertEquals("the card takes TalkBack's focus, no other view", List.of("card B"), focused);
    }

    @Test
    public void the_last_card_gives_it_to_the_heading_in_its_place()
    {
        spoken();
        open(true, "Requests", "card A", "card B", "Chats", "chat C");
        focusOn("Accept B");

        accept("card B");
        idle(1000L);

        assertEquals(List.of("Chats"), answered);
        assertEquals(List.of("Chats"), focused);
    }

    @Test
    public void a_row_that_reads_nothing_passes_it_to_the_next_one()
    {
        spoken();
        open(true, "Requests", "card A", "footer", "chat C");
        focusOn("Accept A");

        accept("card A");
        idle(1000L);

        assertEquals(List.of("chat C"), answered);
        assertEquals(List.of("chat C"), focused);
    }

    @Test
    public void with_nothing_after_it_the_row_before_takes_it()
    {
        spoken();
        open(true, "Requests", "card A", "footer");
        focusOn("Accept A");

        accept("card A");
        idle(1000L);

        assertEquals(List.of("Requests"), answered);
        assertEquals(List.of("Requests"), focused);
    }

    @Test
    public void a_row_of_buttons_gives_it_to_its_first_button()
    {
        spoken();
        open(true, "Requests", "card A", "bar D", "chat C");
        focusOn("Accept A");

        accept("card A");
        idle(1000L);

        assertEquals(List.of("Join D"), answered);
        assertEquals(List.of("Join D"), focused);
    }

    @Test
    public void a_row_not_read_as_one_gives_it_to_its_first_words()
    {
        spoken();
        open(true, "Requests", "card A", "note G", "chat C");
        focusOn("Accept A");

        accept("card A");
        idle(1000L);

        assertEquals(List.of("words G"), answered);
        assertEquals(List.of("words G"), focused);
    }

    @Test
    public void a_row_whose_words_are_a_description_takes_it_as_one()
    {
        spoken();
        open(true, "Requests", "card A", "photo H", "chat C");
        focusOn("Accept A");

        accept("card A");
        idle(1000L);

        assertEquals(List.of("photo H"), answered);
        assertEquals(List.of("photo H"), focused);
    }

    @Test
    public void a_focus_that_stood_elsewhere_stays_and_the_answer_still_comes()
    {
        spoken();
        open(true, "Requests", "card A", "card B", "Chats", "chat C");
        // The heading of the chats: a row the card's going moves up, the chat coming to its place.
        focusOn("Chats");

        accept("card A");
        idle(1000L);

        assertEquals("the answer, once", 1, answered.size());
        assertEquals("TalkBack's focus not moved: no view takes it", List.of(), focused);
    }

    @Test
    public void with_no_screen_reader_nothing_moves_and_the_answer_comes_once_the_card_is_gone()
    {
        open(true, "Requests", "card A", "card B", "Chats", "chat C");

        accept("card A");
        assertEquals(List.of(), answered);
        idle(1000L);

        assertEquals(List.of("nothing"), answered);
        assertEquals(List.of(), focused);
        assertEquals(List.of(), keyboard);
    }

    @Test
    public void a_keyboards_focus_goes_to_accept_of_the_next_card_as_the_list_gives_it()
    {
        open(false, "Requests", "card A", "card B", "Chats", "chat C");
        assertFalse("a keyboard's window", list.isInTouchMode());
        assertTrue(view("Accept A").requestFocus());
        keyboard.clear();

        accept("card A");
        idle(1000L);

        assertTrue("Accept of the card in its place", view("Accept B").isFocused());
        assertEquals("straight there, through no other", List.of("Accept B"), keyboard);
        assertEquals(List.of("nothing"), answered);
        assertEquals("no TalkBack, no focus of its", List.of(), focused);
    }

    @Test
    public void the_row_takes_it_once_and_later_drawings_do_not_pull_the_person_back()
    {
        spoken();
        open(true, "Requests", "card A", "card B", "Chats", "chat C");
        focusOn("Accept A");
        accept("card A");
        idle(1000L);
        // The person goes on to the chat; the list changes and is drawn again.
        assertTrue(view("chat C").performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
        rows.notifyItemChanged(rows.names.indexOf("chat C"));
        idle(1000L);
        rows.names.add("chat E");
        rows.notifyItemInserted(rows.names.size() - 1);
        idle(1000L);

        assertEquals("the card in its place once, then where the person went", List.of("card B", "chat C"), focused);
        assertEquals("one answer", List.of("card B"), answered);
    }

    @Test
    public void a_list_in_no_window_answers_at_once()
    {
        final RecyclerView alone = new RecyclerView(ApplicationProvider.getApplicationContext());

        AirFocusKeep.giveRow(alone, 2, () -> answered.add("answer"));

        assertEquals(List.of("answer"), answered);
    }

    /**
     * AirFragment: where TalkBack's focus stands is read at Accept, before the card goes; once the list shows it gone,
     * the row in its place takes it and "Request accepted" comes, once, not after words the card said, nor on a screen
     * left meanwhile.
     */
    @Test
    public void accept_reads_the_place_and_the_list_without_the_card_gives_it_and_says_accepted()
    {
        assertTrue("Accept on a card names its button",
                   bare(read(ADAPTER)).contains("accept.setOnClickListener(v->{if(request!=null)"
                                                + "{listener.onAccept(v,request);}});"));
        final String source = bare(read(FRAGMENT));
        assertInOrder(body(source, "publicvoidonAccept("),
                      "finalintplace=list!=null?AirFocusKeep.spokenRow(list,control):RecyclerView.NO_POSITION;",
                      "if(request.kind==AirModel.Request.Kind.GROUP_CONTACT){acceptGroupContact(request,place);"
                      + "return;}",
                      "if(!acceptContactRequest(request.publicKey))"
                      + "{sayOnCard(getString(R.string.add_friend_failed_not_ready));return;}"
                      + "accepted=newAccepted(request,place,true);");
        assertInOrder(body(source, "privatevoidacceptGroupContact("),
                      "GroupContactExchange.accept(context,pending,(text,failed)->{said[0]=true;"
                      + "returnsayOnCard(text);});",
                      "if(asked){AirRequestStore.remove(request.publicKey);AirRepository.requestRefresh();"
                      + "accepted=newAccepted(request,place,!said[0]);}");
        assertTrue("the record names the card by its row",
                   source.contains("this.row=AirModel.Item.of(request).id();"));
        assertTrue("each list the adapter takes says it, once without the card",
                   body(source, "privatevoidrender(").contains("sayAccepted(snapshot.rows);});"));
        assertInOrder(body(source, "privatevoidsayAccepted("),
                      "if(answer==null||target==null||root==null){return;}",
                      "for(finalAirModel.Rowshown:rows){if(answer.row.equals(shown.id())){return;}}",
                      "accepted=null;",
                      "AirFocusKeep.giveRow(target,answer.place,()->{if(answer.says&&root.isAttachedToWindow())"
                      + "{AirToast.show(root,root.getContext().getString(R.string.air_nc_accepted_title));}});");
        assertTrue("a screen left forgets it", body(source, "publicvoidonStop(").contains("accepted=null;"));
    }

    /**
     * Accept on a card: whether TalkBack's focus stands in its row is read, the card goes from the list, and the row in
     * its place is given the focus, as AirFragment does once the adapter shows the list without it.
     */
    private void accept(final String card)
    {
        final int place = AirFocusKeep.spokenRow(list, view("Accept " + card.substring(card.length() - 1)));
        final int at = rows.names.indexOf(card);
        rows.names.remove(at);
        rows.notifyItemRemoved(at);
        AirFocusKeep.giveRow(list, place, () -> answered.add(spokenNow()));
    }

    /** TalkBack's focus on the view named {@code name}, as a screen reader puts it; the events of it forgotten. */
    private void focusOn(final String name)
    {
        assertTrue(name, view(name).performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
        focused.clear();
    }

    /** The name of the view of the list with TalkBack's focus now, "nothing" for none. */
    private String spokenNow()
    {
        final String name = spokenIn(list);
        return name != null ? name : "nothing";
    }

    @Nullable
    private static String spokenIn(final View view)
    {
        if (view.createAccessibilityNodeInfo().isAccessibilityFocused())
        {
            return String.valueOf(view.getTag());
        }
        if (view instanceof ViewGroup)
        {
            final ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++)
            {
                final String found = spokenIn(group.getChildAt(i));
                if (found != null)
                {
                    return found;
                }
            }
        }
        return null;
    }

    private View view(final String name)
    {
        final View view = list.findViewWithTag(name);
        assertTrue(name + " on the screen", view != null);
        return view;
    }

    /** The list of {@code names} alone on a screen, in a window of a finger or a keyboard. */
    private void open(final boolean finger, final String... names)
    {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(finger);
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
        list.getViewTreeObserver().addOnGlobalFocusChangeListener((was, now) -> {
            if (now != null)
            {
                keyboard.add(String.valueOf(now.getTag()));
            }
        });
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

    /** Each view by its name in the lists of where a focus went. */
    private final View.AccessibilityDelegate recorder = new View.AccessibilityDelegate()
    {
        @Override
        public void sendAccessibilityEventUnchecked(@NonNull final View host, @NonNull final AccessibilityEvent event)
        {
            if (event.getEventType() == AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED)
            {
                focused.add(String.valueOf(host.getTag()));
            }
            super.sendAccessibilityEventUnchecked(host, event);
        }
    };

    /**
     * The rows of the list by their names, as the app's: "Requests" and "Chats" headings; a card ("card A") of a title
     * and words, no control, then Decline and Accept; a chat ("chat C"), a control; a row ("bar D") of two buttons,
     * Join and Later, and nothing more; a row ("note G") read not as one but by its words; a picture with its
     * description ("photo H"); an empty footer.
     */
    private final class Rows extends RecyclerView.Adapter<RecyclerView.ViewHolder>
    {
        private static final int HEADING = 0;
        private static final int CARD = 1;
        private static final int CHAT = 2;
        private static final int BAR = 3;
        private static final int FOOTER = 4;
        private static final int NOTE = 5;
        private static final int PHOTO = 6;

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
            if (name.startsWith("bar "))
            {
                return BAR;
            }
            if (name.startsWith("note "))
            {
                return NOTE;
            }
            if (name.startsWith("photo "))
            {
                return PHOTO;
            }
            return name.equals("footer") ? FOOTER : HEADING;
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
                    final FrameLayout card = new FrameLayout(context);
                    final LinearLayout inside = new LinearLayout(context);
                    inside.setOrientation(LinearLayout.VERTICAL);
                    inside.addView(recorded(new TextView(context)));
                    inside.addView(recorded(new TextView(context)));
                    final LinearLayout answers = new LinearLayout(context);
                    answers.addView(recorded(new Button(context)));
                    final Button accept = recorded(new Button(context));
                    accept.setId(ACCEPT);
                    answers.addView(accept);
                    inside.addView(answers);
                    card.addView(inside);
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
                case BAR:
                {
                    final LinearLayout bar = new LinearLayout(context);
                    bar.addView(recorded(new Button(context)));
                    bar.addView(recorded(new Button(context)));
                    row = bar;
                    break;
                }
                case FOOTER:
                {
                    row = new View(context);
                    row.setMinimumHeight(40);
                    break;
                }
                case NOTE:
                {
                    final LinearLayout note = new LinearLayout(context);
                    note.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                    note.addView(recorded(new TextView(context)));
                    row = note;
                    break;
                }
                case PHOTO:
                {
                    final FrameLayout photo = new FrameLayout(context);
                    final View picture = new View(context);
                    picture.setMinimumHeight(40);
                    photo.addView(recorded(picture));
                    row = photo;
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
                    final ViewGroup inside = (ViewGroup) ((ViewGroup) row).getChildAt(0);
                    text(inside.getChildAt(0), "Contact request " + letter, "title " + letter);
                    text(inside.getChildAt(1), "Hello from " + letter, "words " + letter);
                    final ViewGroup answers = (ViewGroup) inside.getChildAt(2);
                    text(answers.getChildAt(0), "Decline", "Decline " + letter);
                    text(answers.getChildAt(1), "Accept", "Accept " + letter);
                    break;
                }
                case CHAT:
                    text(((ViewGroup) row).getChildAt(0), "Chat " + letter, "name " + letter);
                    break;
                case BAR:
                    text(((ViewGroup) row).getChildAt(0), "Join", "Join " + letter);
                    text(((ViewGroup) row).getChildAt(1), "Later", "Later " + letter);
                    break;
                case NOTE:
                    text(((ViewGroup) row).getChildAt(0), "Note " + letter, "words " + letter);
                    break;
                case PHOTO:
                {
                    final View picture = ((ViewGroup) row).getChildAt(0);
                    picture.setContentDescription("Photo of " + letter);
                    picture.setTag("picture " + letter);
                    break;
                }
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
