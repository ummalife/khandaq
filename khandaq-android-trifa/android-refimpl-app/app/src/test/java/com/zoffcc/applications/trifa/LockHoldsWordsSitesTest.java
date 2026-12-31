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
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (SEC-01, docs/DESIGN-spaces.md 7.1, docs/SPOKEN.md section 6): what a screen of ours says by itself goes
 * through the lock's gate (ToastGate.say, ToastGate.later): the messages in transit gone, the mark of the first
 * message not read, "Saved" of the profile, a snackbar, the words under a row of a sheet and under the composer, the
 * next voice or video message; the in-app band and the chat's speech ask the same (ToastGate.holdsWords). Every
 * announcement kept (SpokenAnnounceTest.KEPT), every line said once (SpokenOnce) and every snackbar made past
 * AirToast.show is on a list with what it does under a lock: the answer to a touch, which no lock comes between; the
 * lock's own words; the call screen, which comes over the lock (9.4); a gate of its own; or the lock's gate, which
 * says them once the lock goes while still to the point. Every other live region of the app's own is kept quiet
 * under a lock (SpokenOnce.quietUnderLock) or taken off, on a list with what it tells. A new one fails here.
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
    private static final String LATER = "the lock's gate (ToastGate.later): its words wait for the lock to go, and are "
                                        + "said then while still to the point";
    private static final String SPOKEN = "SpokenOnce's own gate: nothing of it is told while a lock holds words, and "
                                         + "its words come once the lock goes, if still to the point";
    private static final String OFF = "no live region where it shows: its screen takes it off; the line says a "
                                      + "notice's plain words through SpokenOnce, and words with Details are "
                                      + "announced, both through the lock's gate (ToastGate.later)";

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
        // A busy step the person started.
        UNDER_LOCK.put("AirStepKit.setBusy", TOUCH);
        // The speed of a voice note, at a tap on its pill.
        UNDER_LOCK.put("me/jagar/chatvoiceplayerlibrary/VoicePlayerView.onClick", TOUCH);
        UNDER_LOCK.put("me/jagar/chatvoiceplayerlibrary/vVoicePlayerView.onClick", TOUCH);
        UNDER_LOCK.put("AirChatSpeech.notSent", SPEECH);
        UNDER_LOCK.put("AirChatSpeech.tellNow", SPEECH);
        UNDER_LOCK.put("TheirVideosAskedFor.drawn", FOCUS);
        UNDER_LOCK.put("PinActivity.endWait", LOCK);
        UNDER_LOCK.put("CallingActivity.show_call_ended", CALL);
        // The next voice note as one ends: said once the lock goes while it still plays, or a circle waits to.
        UNDER_LOCK.put("PlayNextChain.announce", LATER);
    }

    /** The lines said once (SpokenOnce), by the file that makes them: how many, and what they do under a lock. */
    private static final String[][] SPOKEN_ONCE = {
            {"AirBandView.java", "1", "the band, which comes with no lock only: AirBand.isLocked asks the gate"},
            {"AirNewContactActivity.java", "3", "the verdict of the ID as it is typed and the offer that waits, "
                                                + "and the answers to the key typed and to Send, on the page in "
                                                + "front (APP-13 a3)"},
            {"AirNoNetworkBand.java", "1", SPOKEN},
            {"AirUi.java", "1", "the lines of AirUi.sayOnLine: " + SPOKEN + "; on a lock's own page they speak (the "
                                + "PIN's refusal)"},
            {"CallStateSpeech.java", "1", CALL},
            {"GroupMentionInputController.java", "1", "the number the list after \"@\" offers, as a key is "
                                                      + "typed in a group's field on the page in front (GRP-38)"},
            {"LinkCardActivity.java", "1", "the line of the relation: Request sent, as Add to contacts is pressed "
                                           + "on the card in front (APP-13 a2)"},
            {"MediaAlbumViewer.java", "1", FOCUS + ": the new place of a page the person turned (accessibility A-12)"},
            {"MediaSendPreviewActivity.java", "2", "the counter: an edit of the person's that failed, as its editor "
                                                   + "gives the page back, and the new place of the item on screen, as "
                                                   + "Move earlier or Move later is pressed on the page in front "
                                                   + "(accessibility A-14); a caption too long for an album, as a key "
                                                   + "is typed on the page in front (accessibility A-13)"},
    };

    /**
     * Every live region of the app's own outside SpokenOnce, as its layout or its code makes it ("{file} {id or
     * field}"): the source that keeps it quiet under a lock (SpokenOnce.quietUnderLock) or takes it off, the code that
     * does, and what it tells.
     */
    private static final String[][] LIVE_REGIONS = {
            {"activity_group_message_list.xml air_compose_hint", "AirGroupPanel.java",
             "hint.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_NONE);", OFF},
            {"activity_group_message_list.xml air_group_read_only_text", "AirGroupPanel.java",
             "SpokenOnce.quietUnderLock(readOnlyText);",
             "why the group is read only, which a role given or taken changes"},
            {"activity_message_list.xml air_compose_hint", "AirChatPanel.java",
             "hint.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_NONE);", OFF},
            {"activity_rekey_progress.xml rekey_title", "StartMainActivityWrapper.java",
             "SpokenOnce.quietUnderLock(findViewById(R.id.rekey_title));",
             "the state of a change of the password or of a restore at the start"},
            {"bottomsheet_attach.xml attach_selected_count", "AttachSheet.java", "SpokenOnce.quietUnderLock(count);",
             "how many are chosen, which a new row of recent media empties"},
            {"chat_search_steps.xml chat_search_counter", "ChatSearchSession.java",
             "SpokenOnce.quietUnderLock(counter);", "the hit of a search on screen, of how many"},
            {"chat_select_bar.xml chat_select_count", "AirSelectBar.java", "SpokenOnce.quietUnderLock(count);",
             "how many messages are chosen"},
            {"fragment_air.xml air_choice_count", "AirFragment.java", "SpokenOnce.quietUnderLock(choiceCount);",
             "how many chats are chosen"},
            {"AirFirstLaunchActivity.java modeNote", "AirFirstLaunchActivity.java",
             "SpokenOnce.quietUnderLock(modeNote);", "what the way chosen at the first start means"},
            {"AirFragment.java commandRefusal", "AirFragment.java", "SpokenOnce.quietUnderLock(commandRefusal);",
             "why a command was refused"},
            {"AirStepKit.java note", "AirStepKit.java", "SpokenOnce.quietUnderLock(note);",
             "a field's note: its rule, and what is wrong with what was typed"},
            {"PinActivity.java refusal", "PinActivity.java", "refusal=centred(AirStepKit.fieldNote(this,null));",
             "the PIN's refusal, a field's note (AirStepKit.fieldNote), quiet as every note: on its lock's own page it "
             + "speaks"},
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
            if (LATER.equals(kept.getValue()))
            {
                final String file = kept.getKey().substring(0, kept.getKey().indexOf('.')) + ".java";
                assertTrue(kept.getKey(), code(file).contains("ToastGate.later("));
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
        // KHANDAQ (SEC-01, as iOS SpokenGate.later): the next voice or video message, said once the lock goes only
        // while its list is on the screen and it still plays, a circle or waits to (PlayNextChainTest).
        final String next = code("PlayNextChain.java");
        assertTrue(next.contains("ToastGate.later(source,text,ToastGate.Keep.untilUnlock(ToastGate.UNTIL_UNLOCK_MS,"
                                 + "()->((list==null)||ToastGate.onScreen(list))&&plays.getAsBoolean()),()->{"
                                 + "announcedForTests=text;if(list!=null){list.announceForAccessibility(text);}});"));
        assertEquals("said through the gate alone", 1, count(next, "announceForAccessibility("));
        assertTrue(next.contains("announce(list,context,R.string.air_play_next_voice,()->ChatVoicePlaybackManager"
                                 + ".isActivePath(path)&&ChatVoicePlaybackManager.isPlaying());"));
        assertTrue(next.contains("announce(list,context,R.string.air_play_next_circle,()->CirclePlayback.playsOrWaits("
                                 + "group,id));"));
        assertTrue(code("CirclePlayback.java").contains(
                "staticbooleanplaysOrWaits(finalbooleangroup,finallongrowId){return((nextRow==rowId)&&(nextGroup=="
                + "group))||(soundPlays()&&showsRow(playing,group,rowId));}"));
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

    @Test
    public void every_live_region_tells_nothing_under_a_lock_and_is_on_the_list_with_what_it_tells()
    {
        final Set<String> listed = new TreeSet<>();
        for (final String[] entry : LIVE_REGIONS)
        {
            assertFalse("what " + entry[0] + " tells", entry[3].isEmpty());
            assertTrue(entry[0] + " kept quiet under a lock in " + entry[1] + ": " + entry[2],
                       code(entry[1]).contains(bare(entry[2])));
            listed.add(entry[0]);
        }
        assertEquals("the live regions of the app's own, by the layout or the code that makes each", liveRegions(),
                     listed);
        assertTrue("the filter itself", code("SpokenOnce.java").contains(
                "staticvoidquietUnderLock(@NonNullfinalViewview){view.setAccessibilityDelegate(newQuiet());}"));
    }

    // ---- helpers ----

    /**
     * Every live region the app's layouts and code make, but SpokenOnce's own while it says its words: an element of a
     * layout by its id, a view of the code by the receiver or the first argument of setAccessibilityLiveRegion.
     */
    private static Set<String> liveRegions()
    {
        final Set<String> found = new TreeSet<>();
        final Pattern id = Pattern.compile("android:id=\"@\\+id/(\\w+)\"");
        for (final Path layout : layouts())
        {
            final String text = read(layout.toFile()).replaceAll("(?s)<!--.*?-->", "");
            final Matcher live = Pattern.compile("android:accessibilityLiveRegion=\"(polite|assertive)\"")
                                        .matcher(text);
            while (live.find())
            {
                final String tag = text.substring(text.lastIndexOf('<', live.start()), text.indexOf('>', live.end()));
                final Matcher named = id.matcher(tag);
                found.add(layout.getFileName() + " " + (named.find() ? named.group(1) : "(no id)"));
            }
        }
        final Pattern call = Pattern.compile("(\\w+)\\.setAccessibilityLiveRegion\\(([^;]*?)\\);");
        for (final Path source : sources())
        {
            final String name = source.getFileName().toString();
            if (name.equals("SpokenOnce.java"))
            {
                continue;
            }
            final Matcher given = call.matcher(bare(ToastGateSitesTest.codeOnly(read(source.toFile()))));
            while (given.find())
            {
                final String arguments = given.group(2);
                if (arguments.contains("LIVE_REGION_POLITE") || arguments.contains("LIVE_REGION_ASSERTIVE"))
                {
                    final boolean compat = given.group(1).equals("ViewCompat");
                    found.add(name + " " + (compat ? arguments.substring(0, arguments.indexOf(',')) : given.group(1)));
                }
            }
        }
        return found;
    }

    /** Every layout of the app, of each qualifier. */
    private static List<Path> layouts()
    {
        try (Stream<Path> walk = Files.walk(file("src/main/res").toPath(), 2))
        {
            final List<Path> found = walk.filter(p -> p.getFileName().toString().endsWith(".xml")
                                                      && p.getParent().getFileName().toString().startsWith("layout"))
                                         .sorted().collect(Collectors.toCollection(ArrayList::new));
            assertTrue("the layouts were not found", found.size() > 100);
            return found;
        }
        catch (IOException e)
        {
            throw new AssertionError(e);
        }
    }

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
