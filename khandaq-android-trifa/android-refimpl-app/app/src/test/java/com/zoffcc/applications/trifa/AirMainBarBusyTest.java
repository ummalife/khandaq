package com.zoffcc.applications.trifa;

import android.content.Context;
import android.widget.TextView;

import androidx.test.core.app.ApplicationProvider;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (05.12.2026): the words of a busy bar are said once. The sign-in page put "Opening the profile" on its bar
 * as the password was tried and again as the profile opened, and TalkBack was given the words twice, 0.6 s apart.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class AirMainBarBusyTest
{
    private static final String OPENING = "Opening the profile";

    /** A button that writes down what it is asked to say. */
    private static final class SaidButton extends TextView
    {
        final List<CharSequence> said = new ArrayList<>();

        SaidButton(final Context context)
        {
            super(context);
        }

        @Override
        public void announceForAccessibility(final CharSequence text)
        {
            said.add(text);
            super.announceForAccessibility(text);
        }
    }

    private final Context context = ApplicationProvider.getApplicationContext();
    private final SaidButton button = new SaidButton(context);
    private final AirStepKit.MainBar bar = new AirStepKit.MainBar(button, new TextView(context), "Log in");

    @Test
    public void the_same_busy_words_twice_are_said_once()
    {
        bar.setBusy(OPENING); // the password is tried
        bar.setBusy(OPENING); // the profile it opened opens
        assertEquals(Collections.singletonList(OPENING), button.said);
        assertEquals(OPENING, button.getText().toString());
        assertTrue(bar.isBusy());
        assertFalse(button.isEnabled());
    }

    @Test
    public void other_words_and_another_try_are_said_again()
    {
        bar.setBusy("Checking the password");
        bar.setBusy("Preparing the profile");
        bar.setBusy(null); // the try ends: the label comes back, nothing is said
        assertEquals("Log in", button.getText().toString());
        assertFalse(bar.isBusy());
        assertTrue(button.isEnabled());
        bar.setBusy(OPENING); // the next try
        bar.setBusy(OPENING);
        assertEquals(Arrays.asList("Checking the password", "Preparing the profile", OPENING), button.said);
    }
}
