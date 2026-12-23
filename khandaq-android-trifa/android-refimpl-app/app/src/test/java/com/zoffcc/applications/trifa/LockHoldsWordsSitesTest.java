package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (SEC-01, docs/DESIGN-spaces.md 7.1, docs/SPOKEN.md section 6): what a screen of ours says by itself goes
 * through the lock's gate (ToastGate.say, ToastGate.later): the messages in transit gone, the mark of the first
 * message not read, "Saved" of the profile, a snackbar, the words under a row of a sheet and under the composer; the
 * in-app band and the chat's speech ask the same (ToastGate.holdsWords). Every announcement kept
 * (SpokenAnnounceTest.KEPT), every line said once (SpokenOnce) and every snackbar made past AirToast.show is on a list
 * with what it does under a lock: the answer to a touch, which no lock comes between; the lock's own words; the call
 * screen, which comes over the lock (9.4); a gate of its own; or not yet, the next step. A new one fails here.
 */
public class LockHoldsWordsSitesTest
{
    private static final String JAVA = "src/main/java/";
    private static final String TRIFA = JAVA + "com/zoffcc/applications/trifa/";

    private static final String GATE = "the lock's gate itself: it waits for the lock to go";
    private static final String TOUCH = "the answer to a touch on the screen in front, which no lock comes between";
    private static final String SPEECH = "a gate of its own: AirChatSpeech.open asks ToastGate.holdsWords";
    private static final String FOCUS = "a gate of its own: the focus of its window, which a page of a lock takes";
    private static final String LOCK = "the lock's own words, on its page";
    private static final String CALL = "the call screen, which comes over the lock (docs/DESIGN-spaces.md 9.4)";
    private static final String NEXT = "not yet: it asks no lock, the next step (docs/DESIGN-spaces.md 7.1)";

    /** Each announcement kept (SpokenAnnounceTest.KEPT), by its key: what it does under a lock. */
    private static final Map<String, String> UNDER_LOCK = new TreeMap<>();

    static
    {
        UNDER_LOCK.put("ToastGate.say", GATE);
        // A copy.
        UNDER_LOCK.put("AirAppearanceExchange.copy", TOUCH);
        UNDER_LOCK.put("AirErrorDetails.copy", TOUCH);
        UNDER_LOCK.put("AirGroupDossierActivity.copy", TOUCH);
        UNDER_LOCK.put("AirIdReadyActivity.copyId", TOUCH);
        UNDER_LOCK.put("AirNetworkActivity.putOnClipboard", TOUCH);
        UNDER_LOCK.put("AirQrFullScreen.copy", TOUCH);
        UNDER_LOCK.put("GroupMemberActions.copyToClipboard", TOUCH);
        UNDER_LOCK.put("GroupPeerInfoActivity.copyKey", TOUCH);
        UNDER_LOCK.put("ProfileContentFragment.copyToClipboard", TOUCH);
        // A busy step the person started, the link's request sent, the verdict as a key is typed and its Add.
        UNDER_LOCK.put("AirStepKit.setBusy", TOUCH);
        UNDER_LOCK.put("LinkCardActivity.onAction", TOUCH);
        UNDER_LOCK.put("AirNewContactActivity.refreshVerdict", TOUCH);
        UNDER_LOCK.put("AirNewContactActivity.followVerdict", TOUCH);
        // The speed of a voice note, at a tap on its pill.
        UNDER_LOCK.put("me/jagar/chatvoiceplayerlibrary/VoicePlayerView.onClick", TOUCH);
        UNDER_LOCK.put("me/jagar/chatvoiceplayerlibrary/vVoicePlayerView.onClick", TOUCH);
        UNDER_LOCK.put("AirChatSpeech.notSent", SPEECH);
        UNDER_LOCK.put("AirChatSpeech.tellNow", SPEECH);
        UNDER_LOCK.put("TheirVideosAskedFor.drawn", FOCUS);
        UNDER_LOCK.put("PinActivity.endWait", LOCK);
        UNDER_LOCK.put("CallingActivity.show_call_ended", CALL);
        // The next voice note as one ends; a line of AirUi.sayOnLine a screen reader does not reach (the composer's,
        // whose words that come by themselves reach it through ToastGate.later) or that opens a code for support.
        UNDER_LOCK.put("PlayNextChain.announce", NEXT);
        UNDER_LOCK.put("AirUi.sayOnLine", NEXT);
    }

    /** The lines said once (SpokenOnce), by the file that makes them: how many, and what they do under a lock. */
    private static final String[][] SPOKEN_ONCE = {
            {"AirBandView.java", "1", "the band, which comes with no lock only: AirBand.isLocked asks the gate"},
            {"AirNewContactActivity.java", "2", "the answers to the key typed and to Send, on the page in front"},
            {"AirNoNetworkBand.java", "1", NEXT},
            {"AirUi.java", "1", "the lines of AirUi.sayOnLine: what comes by itself to the composer and under a row of "
                                + "a sheet reaches them through ToastGate.later; the others: " + NEXT},
            {"CallStateSpeech.java", "1", CALL},
            {"MediaAlbumViewer.java", "1", FOCUS + ": the new place of a page the person turned (accessibility A-12)"},
            {"MediaSendPreviewActivity.java", "2", "the counter: an edit of the person's that failed, as its editor "
                                                   + "gives the page back, and the new place of the item on screen, as "
                                                   + "Move earlier or Move later is pressed on the page in front "
                                                   + "(accessibility A-14); a caption too long for an album, as a key "
                                                   + "is typed on the page in front (accessibility A-13)"},
    };

    /** The snackbars made past AirToast.show, which waits for the lock (AirToast.make): by file, how many, and why. */
    private static final String[][] SNACKBARS = {
            {"AirFragment.java", "1", "a request or an invitation declined, with Undo, at its tap"},
    };

    @Test
    public void every_announcement_kept_says_what_it_does_under_a_lock()
    {
        assertEquals("an announcement kept (docs/SPOKEN.md section 6) says what it does under a lock",
                     SpokenAnnounceTest.KEPT.keySet(), UNDER_LOCK.keySet());
        for (final Map.Entry<String, String> kept : UNDER_LOCK.entrySet())
        {
            if (GATE.equals(kept.getValue()))
            {
                assertTrue(kept.getKey(), kept.getKey().startsWith("ToastGate."));
            }
        }
        assertTrue(code("AirChatSpeech.java").contains("ToastGate.holdsWords(screen)"));
        assertTrue(code("TheirVideosAskedFor.java").contains("returnrow.hasWindowFocus()&&row.isShown()"));
    }

    @Test
    public void what_a_screen_says_by_itself_goes_through_the_gate()
    {
        assertTrue(code("AirChatPanel.java").contains(
                "privatevoidannounce(finalintmessage){ToastGate.say(root,activity.getString(message));}"));
        assertTrue(code("AirUnreadMark.java").contains(
                "ToastGate.say(list,list.getContext().getString(R.string.air_unread_mark));"));
        assertTrue(code("ProfileContentFragment.java").contains(
                "if(root!=null){ToastGate.say(root,getString(words));}"));
        final String toast = code("AirToast.java");
        assertTrue(toast.contains("ToastGate.later(anchor.getContext(),text,ToastGate.Keep.untilUnlock(acts?durationMs"
                                  + ":ToastGate.UNTIL_UNLOCK_MS,()->ToastGate.onScreen(anchor)),bar::show);"));
        assertEquals("a snackbar shown past the gate", 0, count(toast, ".show()"));
        assertTrue(code("AirSheet.java").contains(
                "ToastGate.later(context,words,ToastGate.Keep.UNTIL_UNLOCK,()->sayUnderOrTellNow(anchor,context,title,"
                + "words,failed));"));
        final String composer = code("AirComposerNotice.java");
        assertEquals("say, sayInGroup and sayInChat", 3, count(composer, "MAIN.post(()->afterLock(text,()->{"));
        assertTrue(composer.contains("ToastGate.later(app,text,ToastGate.Keep.UNTIL_UNLOCK,said);"));
        assertTrue(composer.contains("if(app!=null&&ToastGate.holdsWords(app)){return;}finalCharSequencewords="
                                     + "returnWords;"));
        assertTrue(code("AirBand.java").contains("return(a==null)||ToastGate.holdsWords(a);"));
        for (final String asker : new String[]{"AirBand.java", "AirChatSpeech.java"})
        {
            assertFalse(asker + " asks less than the gate", code(asker).contains("AppLockHelper.isGateUp("));
        }
    }

    @Test
    public void every_line_said_once_is_on_the_list_with_what_it_does_under_a_lock()
    {
        assertEquals("the lines said once, by file", listed(SPOKEN_ONCE), found("newSpokenOnce("));
    }

    @Test
    public void every_snackbar_shows_through_the_gate_or_is_on_the_list()
    {
        final Map<String, Integer> made = found("Snackbar.make(");
        assertEquals("a snackbar is made by AirToast.make only", Map.of("AirToast.java", 1), made);
        final Map<String, Integer> past = found("AirToast.make(");
        past.remove("AirToast.java");
        assertEquals("the snackbars made past AirToast.show, by file", listed(SNACKBARS), past);
    }

    // ---- helpers ----

    private static Map<String, Integer> listed(final String[][] list)
    {
        final Map<String, Integer> listed = new TreeMap<>();
        for (final String[] entry : list)
        {
            assertFalse("a reason for " + entry[0], entry[2].isEmpty());
            listed.put(entry[0], Integer.parseInt(entry[1]));
        }
        return listed;
    }

    /** How many times each source of the app has {@code what} in its code (no comment, no string), by file. */
    private static Map<String, Integer> found(final String what)
    {
        final Map<String, Integer> found = new TreeMap<>();
        for (final Path source : sources())
        {
            final int n = count(bare(ToastGateSitesTest.codeOnly(read(source.toFile()))), what);
            if (n > 0)
            {
                found.put(source.getFileName().toString(), n);
            }
        }
        return found;
    }

    /** The code of a source of the package of the app, without its comments and with no white space. */
    private static String code(final String name)
    {
        return bare(ToastGateSitesTest.codeOnly(read(file(TRIFA + name))));
    }

    private static String bare(final String text)
    {
        return text.replaceAll("\\s+", "");
    }

    private static int count(final String text, final String what)
    {
        int n = 0;
        for (int at = text.indexOf(what); at >= 0; at = text.indexOf(what, at + what.length()))
        {
            n++;
        }
        return n;
    }

    /** Every Java and Kotlin source of the app. */
    private static List<Path> sources()
    {
        try (Stream<Path> walk = Files.walk(file(JAVA).toPath()))
        {
            final List<Path> found = walk.filter(p -> {
                final String name = p.getFileName().toString();
                return name.endsWith(".java") || name.endsWith(".kt");
            }).sorted().collect(Collectors.toCollection(ArrayList::new));
            assertTrue("the sources were not found", found.size() > 500);
            return found;
        }
        catch (IOException e)
        {
            throw new AssertionError(e);
        }
    }

    private static String read(final File file)
    {
        try
        {
            return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
        }
        catch (IOException e)
        {
            throw new AssertionError(file.getPath(), e);
        }
    }

    /** A path of the app's module, from the module or from the project, as Gradle or an IDE runs the test. */
    private static File file(final String path)
    {
        for (final String base : new String[]{"", "app/"})
        {
            final File f = new File(base + path);
            if (f.exists())
            {
                return f;
            }
        }
        throw new AssertionError("not found: " + path);
    }
}
