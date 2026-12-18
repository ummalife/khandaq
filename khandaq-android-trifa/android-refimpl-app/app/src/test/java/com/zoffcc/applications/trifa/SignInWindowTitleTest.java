package com.zoffcc.applications.trifa;

import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

import javax.xml.parsers.DocumentBuilderFactory;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (05.12.2026): what TalkBack hears as the sign-in page comes, the title of its window and the pane title of
 * the page. It was the activity's label, "Enter Password", for a profile without a password too, whose page says that
 * it opens without one; it is the profile's name and what the page says of it now, and "Opening the profile" while
 * the key is read. The name stands between FSI and PDI, as every name in our words (CNT-09). The titles are made from
 * the strings of each language, read from the resources.
 */
public class SignInWindowTitleTest
{
    private static final String MAIN = "src/main/";
    private static final String JAVA = MAIN + "java/com/zoffcc/applications/trifa/";

    /** The window title of a profile on this page, in the words of language's strings (values, values-ru, ...). */
    private static String title(final String language, final String name, final String state)
    {
        return CheckPasswordActivity.windowTitle(string(language, "air_signin_window_title"), name,
                                                 string(language, "air_signin_profile_fallback"),
                                                 string(language, state));
    }

    @Test
    public void a_profile_with_a_password_is_said_with_the_words_the_page_shows()
    {
        assertEquals("\u2068QApass\u2069. Enter the password first.", title("values", "QApass", "air_signin_enter_password"));
    }

    @Test
    public void a_profile_without_a_password_is_said_to_open_without_one()
    {
        assertEquals("\u2068QAA\u2069. This profile opens without a password, on this phone only.",
                     title("values", "QAA", "air_signin_no_password"));
    }

    @Test
    public void a_profile_that_opens_by_itself_and_a_name_not_known_yet()
    {
        assertEquals("\u2068QAA\u2069. Opening the profile", title("values", "QAA", "air_signin_opening"));
        assertEquals("Profile on this device. Enter the password first.",
                     title("values", "", "air_signin_enter_password"));
        assertEquals("Profile on this device. Enter the password first.",
                     title("values", null, "air_signin_enter_password"));
    }

    @Test
    public void every_language_says_the_name_and_the_state_of_the_page()
    {
        for (final String language : new String[]{"values-ru", "values-ar", "values-zh-rCN"})
        {
            for (final String state : new String[]{"air_signin_enter_password", "air_signin_no_password"})
            {
                final String words = string(language, state);
                final String title = title(language, "QAA", state);
                assertTrue(language + ": " + title, title.startsWith("\u2068QAA\u2069") && title.endsWith(words));
                assertNotEquals(language, string("values", state), words);
            }
            assertTrue(language, title(language, "", "air_signin_no_password").startsWith(
                    string(language, "air_signin_profile_fallback")));
        }
    }

    @Test
    public void the_window_and_its_pane_get_the_same_title_in_every_state() throws IOException
    {
        final String signIn = bare(read(JAVA + "CheckPasswordActivity.java"));
        final String set = body(signIn, "privatevoidtitleWindow(finalCharSequencetitle)");
        assertTrue(set, set.contains("setTitle(title);"));
        assertTrue(set, set.contains("ViewCompat.setAccessibilityPaneTitle(column,title);"));
        assertTrue(body(signIn, "privatevoidshowReading()").startsWith(
                "titleWindow(getString(R.string.air_signin_opening));"));
        assertTrue(body(signIn, "privatevoidkeyRead(@NullablefinalKeyReadread)").contains(
                "profileName=name;pageTitle=windowTitle(this,name,needsPassword?R.string.air_signin_enter_password"
                + ":R.string.air_signin_no_password);titleWindow(pageTitle);"));
        // The page while the profile opens names no profile (tester, 19.12.2026: SignInOpeningTest).
        assertTrue(body(signIn, "privatevoidshowOpening()").contains(
                "titleWindow(getString(R.string.air_signin_opening));"));
        // No title of its own is left: the window says what the page says (five calls and the method).
        assertEquals(6, count(signIn, "titleWindow("));
        assertEquals(1, count(signIn, "setTitle(title);"));
        // The window comes with the words of the bare page, before onCreate names it.
        final String manifest = bare(read(MAIN + "AndroidManifest.xml"));
        assertTrue(manifest.contains("android:name=\"com.zoffcc.applications.trifa.CheckPasswordActivity\""
                                     + "android:configChanges=\"screenSize|locale|touchscreen|navigation|orientation|keyboard"
                                     + "|keyboardHidden\"android:label=\"@string/air_signin_opening\""));
    }

    /**
     * Log in says that the profile opens, in the window's title as on the page's bar: with a password while it is
     * tried, then as it opens; a password that does not open the profile gives the page's title back. "Opening the
     * profile" is said once, the bar not saying its words again (AirMainBarBusyTest).
     */
    @Test
    public void log_in_titles_the_window_with_the_profile_opening() throws IOException
    {
        assertEquals("\u2068QApass\u2069. Opening the profile", title("values", "QApass", "air_signin_opening"));
        final String signIn = bare(read(JAVA + "CheckPasswordActivity.java"));
        final String logIn = body(signIn, "privatevoidsignIn()");
        assertTrue(logIn, logIn.contains("setBusy(true);"));
        final String busy = body(signIn, "privatevoidsetBusy(finalbooleanon)");
        assertTrue(busy, busy.contains("bar.setBusy(on?getString(R.string.air_signin_opening):null);"));
        assertTrue(busy, busy.contains("if(on||pageTitle!=null){titleWindow(on?windowTitle(this,profileName,"
                                       + "R.string.air_signin_opening):pageTitle);}"));
        final String failed = body(signIn, "privatevoidunlockDone(");
        assertTrue(failed, failed.contains("if(TextUtils.isEmpty(hash)){setBusy(false);"));
        final String open = body(signIn, "privatevoidopenProfile(finalStringkey)");
        assertTrue(open, open.contains("bar.setBusy(getString(R.string.air_signin_opening));}"
                                       + "titleWindow(windowTitle(this,profileName,R.string.air_signin_opening));"));
        assertTrue(body(signIn, "privatevoidlogInWithoutPassword(").contains("openProfile(key);"));
    }

    private static String string(final String language, final String name)
    {
        try
        {
            final Document strings = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(
                    new File(MAIN + "res/" + language + "/strings_air_start.xml"));
            final NodeList all = strings.getElementsByTagName("string");
            for (int i = 0; i < all.getLength(); i++)
            {
                final Element one = (Element) all.item(i);
                if (name.equals(one.getAttribute("name")))
                {
                    return one.getTextContent().replace("\\'", "'");
                }
            }
        }
        catch (final Exception e)
        {
            throw new AssertionError(language, e);
        }
        throw new AssertionError(language + " has no " + name);
    }

    private static String read(final String path) throws IOException
    {
        return new String(Files.readAllBytes(Paths.get(path)), StandardCharsets.UTF_8);
    }

    private static String bare(final String source)
    {
        return source.replaceAll("\\s+", "");
    }

    private static int count(final String text, final String part)
    {
        int n = 0;
        for (int at = text.indexOf(part); at >= 0; at = text.indexOf(part, at + part.length()))
        {
            n++;
        }
        return n;
    }

    private static String body(final String text, final String head)
    {
        final int at = text.indexOf(head);
        assertTrue(head + " not found", at >= 0);
        final int open = text.indexOf('{', at);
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
        throw new AssertionError(head + " has no end");
    }
}
