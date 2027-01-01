package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (docs/KEEP-HISTORY.md, level B, 01.01.2027): Android asks, as Khandaq is uninstalled, whether to keep its
 * data (android:hasFragileUserData, Android 10 and later), so that a person who takes the app off the phone to put it
 * back can keep the profile and its history. The app's own data goes only when the person says so there.
 */
public class FragileUserDataTest
{
    @Test
    public void an_uninstall_asks_whether_to_keep_the_data()
    {
        final String manifest = BubbleTokens.read("src/main/AndroidManifest.xml");
        final Matcher application = Pattern.compile("<application\\b[^>]*>", Pattern.DOTALL).matcher(manifest);
        assertTrue("the application", application.find());
        assertTrue(application.group(), application.group().contains("android:hasFragileUserData=\"true\""));
    }
}
