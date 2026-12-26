package com.zoffcc.applications.trifa;

import android.content.Context;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.test.core.app.ApplicationProvider;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (G-36, CNT-07): while chats are chosen the chat list is as iOS's in its editing mode
 * (ChatListController.setEditing): the header over the list is dimmed and takes nothing, the sideways swipe between
 * the filters waits (AirFilterSwipeTest), and a row offers TalkBack no long press, as the rows have no menu then. A
 * choice lost every chat a search, another filter or a stray swipe took out of the list (docs/MESSAGE-MENU.md 5.1).
 * AirFragment.quietHeader is found by reflection so that this test compiles before the code it holds: a test that
 * does not compile stops every test of the app.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ChatChoiceLikeIosTest
{
    @Test
    public void the_header_is_dimmed_and_takes_nothing_while_chats_are_chosen()
    {
        final Header header = new Header();
        quiet(header, true);
        assertEquals("iOS's header while choosing", 0.4f, header.root.getAlpha(), 0.001f);
        for (final View control : header.controls())
        {
            assertFalse(header.name(control) + " is off", control.isEnabled());
        }
        assertTrue("words that are no control stay as they are", header.words.isEnabled());
    }

    @Test
    public void after_the_choice_the_header_takes_what_it_took_before_and_nothing_more()
    {
        final Header header = new Header();
        quiet(header, true);
        quiet(header, true);
        quiet(header, false);
        assertEquals(1f, header.root.getAlpha(), 0.001f);
        for (final View control : header.controls())
        {
            assertTrue(header.name(control) + " is on again", control.isEnabled());
        }
        assertFalse("a control off before the choice stays off", header.off.isEnabled());
        assertTrue("nothing kept once the choice ended", header.quieted.isEmpty());
    }

    @Test
    public void the_head_of_a_choice_quiets_the_header_over_the_list()
    {
        final String fragment = source("AirFragment.java");
        assertTrue(squeeze(fragment).contains("headerArea = root.findViewById(R.id.air_header);"));
        final String show = squeeze(body(fragment, "private void showChoice()"));
        assertTrue(show, show.contains("quietHeader(headerArea, active, quietedHeader);"));
    }

    @Test
    public void a_row_offers_no_long_press_while_chats_are_chosen()
    {
        // The long press of a row opens its menu, which a row has not while chats are chosen (AirFragment.onMenu):
        // TalkBack offered it all the same, and nothing came of it.
        final String bind = squeeze(body(source("AirAdapter.java"), "void bindChoice()"));
        assertTrue(bind, bind.contains("itemView.setLongClickable(!choosing);"));
    }

    // ---- the header ----

    /**
     * A header as the list's: a field, controls in rows and nested, one out of sight (as Paste until the clipboard
     * holds an ID), one of a long press alone, words that are no control, and a control that is off already.
     */
    private static final class Header
    {
        final LinearLayout root;
        final EditText field;
        final View create;
        final View firstPill;
        final View secondPill;
        final View paste;
        final View held;
        final TextView words;
        final View off;
        final List<View> quieted = new ArrayList<>();

        Header()
        {
            final Context context = ApplicationProvider.getApplicationContext();
            root = new LinearLayout(context);
            field = new EditText(context);
            create = control(context);
            final LinearLayout pills = new LinearLayout(context);
            firstPill = control(context);
            secondPill = control(context);
            pills.addView(firstPill);
            pills.addView(secondPill);
            paste = control(context);
            paste.setVisibility(View.GONE);
            held = new View(context);
            held.setOnLongClickListener(v -> true);
            words = new TextView(context);
            words.setText("Khandaq");
            off = control(context);
            off.setEnabled(false);
            for (final View child : new View[]{field, create, pills, paste, held, words, off})
            {
                root.addView(child);
            }
        }

        List<View> controls()
        {
            return Arrays.asList(field, create, firstPill, secondPill, paste, held);
        }

        String name(final View control)
        {
            final String[] names = {"the field", "New", "the first pill", "the second pill", "Paste", "the held one"};
            return names[controls().indexOf(control)];
        }

        private static View control(final Context context)
        {
            final View view = new View(context);
            view.setOnClickListener(v -> { });
            return view;
        }
    }

    /** AirFragment.quietHeader(header, quiet, quieted), or a failure that says it is not there. */
    private static void quiet(final Header header, final boolean quiet)
    {
        final Method method;
        try
        {
            method = AirFragment.class.getDeclaredMethod("quietHeader", View.class, boolean.class, List.class);
        }
        catch (NoSuchMethodException e)
        {
            throw new AssertionError("AirFragment.quietHeader(View, boolean, List<View>) is not there");
        }
        method.setAccessible(true);
        try
        {
            method.invoke(null, header.root, quiet, header.quieted);
        }
        catch (IllegalAccessException e)
        {
            throw new AssertionError(e);
        }
        catch (InvocationTargetException e)
        {
            throw new AssertionError(e.getCause());
        }
    }

    // ---- reading the sources ----

    /** The text between the braces of the first block that follows {@code head}. */
    private static String body(final String text, final String head)
    {
        final int at = text.indexOf(head);
        assertTrue(head + " not found", at >= 0);
        final int open = text.indexOf('{', at);
        assertTrue("no opening brace", open >= 0);
        int depth = 0;
        for (int i = open; i < text.length(); i++)
        {
            final char c = text.charAt(i);
            if (c == '{')
            {
                depth++;
            }
            else if (c == '}')
            {
                depth--;
                if (depth == 0)
                {
                    return text.substring(open + 1, i);
                }
            }
        }
        throw new AssertionError("unbalanced braces");
    }

    /** Line comments out, whitespace runs to one space: the code as one line. */
    private static String squeeze(final String text)
    {
        return text.replaceAll("(?m)//.*$", "").replaceAll("\\s+", " ").trim();
    }

    private static String source(final String name)
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        for (final String root : new String[]{"src/main/java/", "app/src/main/java/"})
        {
            final File f = new File(root + "com/zoffcc/applications/trifa/" + name);
            if (f.isFile())
            {
                try
                {
                    return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
                }
                catch (IOException e)
                {
                    throw new AssertionError(f + ": " + e.getMessage());
                }
            }
        }
        throw new AssertionError(name + " not found from " + new File("").getAbsolutePath());
    }
}
