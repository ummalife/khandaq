package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.Application;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (MSG-13; redesign v2, C03 Select, design/DESIGN.md Select): what holds the place of the field of a chat, the
 * steps of a search or the bar of the messages picked (AirFieldHold). The field goes with its words in it and comes
 * back as it stood, the line under it too, Select's bar stands over the steps of an open search, and the keyboard goes
 * down only as Select takes the field.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class AirFieldHoldTest
{
    private Activity activity;
    private FrameLayout composer;
    private EditText field;
    private View line;
    private View steps;
    private AirSelectBar bar;
    private Chat chat;

    @Before
    public void setUp()
    {
        activity = Robolectric.buildActivity(Activity.class).setup().get();
        final LinearLayout column = new LinearLayout(activity);
        column.setOrientation(LinearLayout.VERTICAL);
        composer = new FrameLayout(activity);
        field = new EditText(activity);
        composer.addView(field);
        line = new View(activity);
        steps = new View(activity);
        steps.setVisibility(View.GONE);
        bar = bar(activity, picked -> "Selected: " + picked, itemId -> {
        });
        column.addView(composer);
        column.addView(line);
        column.addView(steps);
        column.addView(bar.root);
        activity.setContentView(column);
        chat = new Chat();
    }

    @After
    public void tearDown()
    {
        ChatReplyPreviewController.unbind(null);
    }

    /** The bar of the messages picked as chat_select_bar lays it out, made here: the unit tests have no layouts. */
    static AirSelectBar bar(final Activity activity, final java.util.function.IntFunction<String> words,
                            final java.util.function.IntConsumer act)
    {
        final LinearLayout root = new LinearLayout(activity);
        root.setVisibility(View.GONE);
        final ImageButton forward = new ImageButton(activity);
        final ImageButton copy = new ImageButton(activity);
        final TextView count = new TextView(activity);
        final ImageButton delete = new ImageButton(activity);
        root.addView(forward);
        root.addView(copy);
        root.addView(count);
        root.addView(delete);
        return new AirSelectBar(root, forward, copy, count, delete, words, act);
    }

    private AirFieldHold hold(final boolean composerBack, final boolean lineBack)
    {
        final AirFieldHold hold = new AirFieldHold(composer, line, steps, bar, composerBack, lineBack, chat);
        chat.hold = hold;
        return hold;
    }

    @Test
    public void select_takes_the_field_with_its_words_and_its_line_and_gives_them_back_as_they_stood()
    {
        field.setText("words before");
        line.setVisibility(View.INVISIBLE);
        chat.picked = 2;
        final AirFieldHold hold = hold(true, true);

        hold.select(true);
        assertEquals("the field gave its place", View.GONE, composer.getVisibility());
        assertEquals(View.GONE, line.getVisibility());
        assertEquals("Select's bar stands there", View.VISIBLE, bar.root.getVisibility());
        assertEquals("Selected: 2", String.valueOf(bar.count.getText()));
        assertEquals(1, chat.keyboardDowns);
        assertEquals(Arrays.asList(true), chat.told);
        assertTrue(hold.selectHolds());

        hold.select(false);
        assertEquals("the field came back", View.VISIBLE, composer.getVisibility());
        assertEquals("the line came back as it stood", View.INVISIBLE, line.getVisibility());
        assertEquals(View.GONE, bar.root.getVisibility());
        assertEquals("with its words", "words before", String.valueOf(field.getText()));
        assertEquals("the count is said again the next time", "", String.valueOf(bar.count.getText()));
        assertEquals(Arrays.asList(true, false), chat.told);
        assertEquals("the keyboard stays down", 1, chat.keyboardDowns);
        assertFalse(hold.selectHolds());
    }

    @Test
    public void a_field_the_chat_had_put_away_stays_away()
    {
        // A contact blocked: no field to write in, before Select and after it.
        composer.setVisibility(View.GONE);
        final AirFieldHold hold = hold(true, true);
        hold.select(true);
        hold.select(false);
        assertEquals(View.GONE, composer.getVisibility());
        assertEquals(View.VISIBLE, line.getVisibility());
    }

    @Test
    public void the_panel_gives_back_what_it_draws()
    {
        // A group with its panel: the field, its line and the bar of a group read only are the panel's to draw again.
        final AirFieldHold hold = hold(false, false);
        hold.select(true);
        hold.select(false);
        assertEquals(View.GONE, composer.getVisibility());
        assertEquals(View.GONE, line.getVisibility());
        assertEquals("the panel was told the place is free", Arrays.asList(true, false), chat.told);
    }

    @Test
    public void select_stands_over_an_open_search_whose_steps_wait_under_it()
    {
        final AirFieldHold hold = hold(true, true);
        hold.search(true);
        assertEquals("the steps show as the search opens", View.VISIBLE, steps.getVisibility());
        assertEquals(View.GONE, composer.getVisibility());
        assertEquals("a search takes no keyboard down", 0, chat.keyboardDowns);

        hold.select(true);
        assertEquals(View.GONE, steps.getVisibility());
        assertEquals(View.VISIBLE, bar.root.getVisibility());

        hold.select(false);
        assertEquals("the steps are back under the search", View.VISIBLE, steps.getVisibility());
        assertEquals(View.GONE, bar.root.getVisibility());
        assertEquals("the search still holds the field", View.GONE, composer.getVisibility());

        hold.search(false);
        assertEquals(View.VISIBLE, composer.getVisibility());
        assertEquals(Arrays.asList(true, true, true, false), chat.told);
    }

    @Test
    public void the_keyboard_goes_down_once_as_select_takes_the_field_and_the_count_follows_the_picked()
    {
        final AirFieldHold hold = hold(true, true);
        chat.picked = 1;
        hold.selectionChanged();
        assertEquals("no count with no Select", "", String.valueOf(bar.count.getText()));
        hold.select(true);
        hold.select(true);
        assertEquals(1, chat.keyboardDowns);
        chat.picked = 3;
        hold.selectionChanged();
        assertEquals("Selected: 3", String.valueOf(bar.count.getText()));
        assertTrue(bar.forward.isEnabled());
        chat.picked = 0;
        hold.selectionChanged();
        assertFalse("Forward, Copy and Delete wait for one", bar.delete.isEnabled());
    }

    @Test
    public void reply_or_edit_chosen_while_held_ends_select_and_closes_the_search()
    {
        final AirFieldHold hold = hold(true, true);
        hold.search(true);
        hold.select(true);
        hold.giveBack();
        assertEquals(1, chat.ends);
        assertEquals(1, chat.closes);
        assertFalse(hold.selectHolds());
        assertFalse(hold.searchHolds());
        assertEquals(View.VISIBLE, composer.getVisibility());

        // With nothing held, nothing ends.
        hold.giveBack();
        assertEquals(1, chat.ends);
        assertEquals(1, chat.closes);
    }

    /** A chat screen as the hold sees it: what it was told, and what it did. */
    private static final class Chat implements AirFieldHold.Chat
    {
        final List<Boolean> told = new ArrayList<>();
        AirFieldHold hold;
        int keyboardDowns;
        int picked;
        int ends;
        int closes;

        @Override
        public void panelHolds(final boolean held)
        {
            told.add(held);
        }

        @Override
        public void keyboardDown()
        {
            keyboardDowns++;
        }

        @Override
        public int picked()
        {
            return picked;
        }

        @Override
        public void endSelect()
        {
            // As the chat's: the bar at the top ends, and its end lets the hold go.
            ends++;
            hold.select(false);
        }

        @Override
        public void closeSearch()
        {
            closes++;
            hold.search(false);
        }
    }
}
