package com.zoffcc.applications.trifa;

import android.app.Application;
import android.content.SharedPreferences;

import androidx.preference.PreferenceManager;
import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;
import org.robolectric.util.ReflectionHelpers.ClassParameter;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (Password and PIN, 26.12.2026; docs/DESIGN-spaces.md 13.1): after Log out the profile opens again only with
 * the lock's PIN or password where a lock is on (LockAfterLogOutTest), so a profile without a password of its own no
 * longer says, under Log out and in its question, that anyone who opens the app on this phone gets back into it. With
 * a lock it says that only someone who knows the PIN, or the lock password, does; a profile with a password says, as
 * before, that it opens again with it, which stands for the PIN. My profile follows a lock turned on, off or changed
 * while it was away, as it follows a first password. The words are in every language of the app.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class LogOutWordsWithLockTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String NO_LOCK = "no lock";

    private Application app;
    private SharedPreferences prefs;

    @Before
    public void setUp()
    {
        app = ApplicationProvider.getApplicationContext();
        prefs = PreferenceManager.getDefaultSharedPreferences(app);
        prefs.edit().clear().commit();
        AppLockHelper.vaultOn = AppLockHelper.LOCK_VAULT;
    }

    @After
    public void tearDown()
    {
        AppLockHelper.clearPin(app);
        prefs.edit().clear().commit();
        AppLockHelper.markProcessUnlocked();
    }

    @Test
    public void what_log_out_means_follows_the_password_and_the_lock()
    {
        final int pin = string("air_you_logout_message_pin");
        final int lockPassword = string("air_you_logout_message_lock_password");
        assertNotEquals("the words of a PIN lock", 0, pin);
        assertNotEquals("the words of a lock password", 0, lockPassword);
        assertEquals(R.string.air_you_logout_message_no_password, meaning(false, -1));
        assertEquals(pin, meaning(false, LockVault.FORMAT_SIX));
        assertEquals(pin, meaning(false, LockVault.FORMAT_FOUR));
        assertEquals(lockPassword, meaning(false, LockVault.FORMAT_PASSWORD));
        // The profile's password stands for the PIN at the sign-in: it says what it said.
        for (final int format : new int[]{-1, LockVault.FORMAT_SIX, LockVault.FORMAT_FOUR, LockVault.FORMAT_PASSWORD})
        {
            assertEquals(String.valueOf(format), R.string.air_you_logout_message, meaning(true, format));
        }
    }

    @Test
    public void the_format_is_the_one_of_a_lock_that_is_on_with_its_pin()
    {
        assertEquals(NO_LOCK, -1, format());
        AppLockHelper.savePin(app, "4590");
        assertEquals("a PIN, the lock off", -1, format());
        AppLockHelper.turnedOn(prefs);
        assertEquals("the PIN record of the builds before the vault: 4 digits", LockVault.FORMAT_FOUR, format());
        AppLockHelper.clearPin(app);
        assertEquals("the lock on without its PIN", -1, format());
    }

    @Test
    public void the_row_and_the_question_say_it_and_my_profile_follows_the_lock()
    {
        final String screen = ChatPinsTest.bare(ChatPinsTest.read(JAVA + "AirYouScreen.java"));
        assertTrue(screen.contains("AirYouScreen(finalLinearLayoutcolumn,finalActionsactions,finalbooleanpasswordSet,"
                                   + "finalintlockFormat)"));
        assertTrue(screen.contains(".detail(context.getString(logoutMeaning(passwordSet,lockFormat)));"));
        final String fragment = ChatPinsTest.bare(ChatPinsTest.read(JAVA + "ProfileContentFragment.java"));
        ChatPinsTest.assertInOrder(ChatPinsTest.body(fragment, "publicvoidlogOut()"),
                                   "finalintlockFormat=AppLockHelper.lockFormat(requireContext());",
                                   "getString(AirYouScreen.logoutMeaning(passwordSet,lockFormat)),");
        ChatPinsTest.assertInOrder(ChatPinsTest.body(fragment, "privatevoidbuildYouScreen("),
                                   "youLockFormat=AppLockHelper.lockFormat(requireContext());",
                                   "you=newAirYouScreen(column,youActions,youPasswordSet,youLockFormat);");
        // The lock on every return, as it changes in Settings > Privacy > Lock too; the password, which Password and
        // PIN sets, after Password and PIN only, as before.
        assertTrue(ChatPinsTest.body(fragment, "publicvoidonResume()").contains(
                "(AppLockHelper.lockFormat(requireContext())!=youLockFormat||(youSecurityOpened"
                + "&&DbSecretKeyStorage.prefersManualPasswordUnlock(requireContext())!=youPasswordSet))"));
    }

    @Test
    public void the_words_are_in_every_language_of_the_app()
    {
        assertEquals("The profile stays on this device. Only someone who knows the PIN can get back into it.",
                     words("values", "air_you_logout_message_pin"));
        assertEquals("The profile stays on this device. Only someone who knows the lock password can get back into it.",
                     words("values", "air_you_logout_message_lock_password"));
        int languages = 0;
        for (final String qualifier : AppLanguageList.QUALIFIERS)
        {
            final String folder = "en".equals(qualifier) ? "values" : "values-" + qualifier;
            for (final String key : new String[]{"air_you_logout_message_pin", "air_you_logout_message_lock_password"})
            {
                assertFalse(folder + " " + key, words(folder, key).trim().isEmpty());
            }
            languages++;
        }
        assertEquals(37, languages);
    }

    // ---- helpers ----

    /** The id of string {@code key} in R, or 0 while there is none (a unit test has no resources to look it up in). */
    private static int string(final String key)
    {
        try
        {
            return R.string.class.getField(key).getInt(null);
        }
        catch (ReflectiveOperationException e)
        {
            return 0;
        }
    }

    private static int meaning(final boolean passwordSet, final int lockFormat)
    {
        return ReflectionHelpers.callStaticMethod(AirYouScreen.class, "logoutMeaning",
                                                  ClassParameter.from(boolean.class, passwordSet),
                                                  ClassParameter.from(int.class, lockFormat));
    }

    private int format()
    {
        return ReflectionHelpers.callStaticMethod(AppLockHelper.class, "lockFormat",
                                                  ClassParameter.from(android.content.Context.class, app));
    }

    /** The text of {@code key} in strings_air.xml of {@code folder}; a missing key fails. */
    private static String words(final String folder, final String key)
    {
        final Matcher found = Pattern.compile("<string name=\"" + key + "\">([^<]*)</string>")
                                     .matcher(ChatPinsTest.read("src/main/res/" + folder + "/strings_air.xml"));
        assertTrue(folder + " " + key, found.find());
        return found.group(1).replace("\\'", "'");
    }
}
