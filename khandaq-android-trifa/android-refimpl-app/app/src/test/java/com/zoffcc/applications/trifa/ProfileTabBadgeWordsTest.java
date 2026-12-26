package com.zoffcc.applications.trifa;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (09.12.2026): the dot of our node on the Profile tab is a Material badge without a number, and Material's
 * NavigationBarItemView (1.13.0) adds the content description of a visible badge to the tab's: TalkBack heard
 * "Profile, New notification" in every language, which the dot is not. The badge says the state of our node in the
 * words of the line under your name in the "you" block (AirUi.networkText of the state AirNetworkActivity.stateNow
 * reads, as AirRepository does for that line), set before it shows, and the dot takes its colour from the same state,
 * so what is heard is what is shown: it was amber ("connecting") on a phone with no network while the words said "no
 * network". The tab needs an activity and Material's theme, which the unit tests lack (no includeAndroidResources), so
 * the wiring is read from the sources, as the other audit tests do, and the words from the strings themselves.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ProfileTabBadgeWordsTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String RES = "src/main/res/";
    private static final String STATE = "finalAirModel.NetworkStatestate=AirNetworkActivity.stateNow();";
    private static final String[] NETWORK_WORDS = {
            "air_net_direct", "air_net_relay", "air_net_connecting", "air_net_restricted", "air_net_offline"};
    /** What makes a Material badge on a view of the app. */
    private static final Pattern BADGE = Pattern.compile("getOrCreateBadge\\(|BadgeDrawable\\.create\\(");

    @Test
    public void the_dot_of_the_profile_tab_is_spoken_as_the_state_of_our_node()
    {
        final String update = bare(ChatPinsTest.body(code("ProfileTabConnectionIndicator.java"),
                                                     "private static void update("));
        final int state = update.indexOf(STATE);
        final int badge = update.indexOf("finalBadgeDrawablebadge=nav.getOrCreateBadge(R.id.bottom_nav_profile);");
        final int colour = update.indexOf("badge.setBackgroundColor(colorOf(state));");
        final int words = update.indexOf("badge.setContentDescriptionNumberless(AirUi.networkText(activity,state));");
        final int shown = update.indexOf("badge.setVisible(true);");
        assertTrue(state >= 0);
        assertTrue(badge > state);
        assertTrue("the dot's colour is not the state its words say", colour > badge);
        assertTrue("the badge of the Profile tab keeps Material's \"New notification\"", words > badge);
        // Its words are set before it shows: a reader never hears the default in between.
        assertTrue(shown > words);
        assertTrue(shown > colour);
        // One state for both: nothing else of the connection decides the dot.
        assertEquals(1, count(Pattern.compile("stateNow\\(").matcher(update)));
        assertEquals(-1, update.indexOf("bootstrapping"));
        assertEquals(-1, update.indexOf("global_self_connection_status"));
    }

    @Test
    public void the_dot_takes_the_colour_of_the_state_its_words_say()
    {
        final int green = ProfileTabConnectionIndicator.COLOR_ONLINE;
        final int amber = ProfileTabConnectionIndicator.COLOR_CONNECTING;
        final int red = ProfileTabConnectionIndicator.COLOR_OFFLINE;
        assertEquals(green, ProfileTabConnectionIndicator.colorOf(AirModel.NetworkState.DIRECT));
        assertEquals(green, ProfileTabConnectionIndicator.colorOf(AirModel.NetworkState.RELAY));
        // Connecting, a restricted network too, as the "you" block and the You screen say it (NET-01).
        assertEquals(amber, ProfileTabConnectionIndicator.colorOf(AirModel.NetworkState.CONNECTING));
        assertEquals(amber, ProfileTabConnectionIndicator.colorOf(AirModel.NetworkState.RESTRICTED));
        // No network at all: red, with "no network: messages wait".
        assertEquals(red, ProfileTabConnectionIndicator.colorOf(AirModel.NetworkState.OFFLINE));
        assertNotEquals(green, amber);
        assertNotEquals(amber, red);
        assertNotEquals(green, red);
    }

    @Test
    public void the_words_are_those_of_the_line_under_your_name()
    {
        // The profile card of Settings (the "you" block of Air before the redesign v2) says the same words, for the
        // same state, in its line and in what TalkBack hears of it; your photo on top of Chats says them too.
        final String card = bare(code("AirProfileCard.java"));
        // KHANDAQ (redesign v2, W1): the card says Online as the kit's, whether direct or through a relay; every
        // other state in the words of the line of Chats.
        assertTrue(card.contains("finalStringwords=stateWords(context,network);"));
        assertTrue(card.contains("+stateWords(context,network));"));
        assertTrue(card.contains("if(network==AirModel.NetworkState.DIRECT||network==AirModel.NetworkState.RELAY)"
                                 + "{returncontext.getString(R.string.air_you_presence_online);}"
                                 + "returnAirUi.networkText(context,network);"));
        assertTrue(bare(code("AirFragment.java")).contains("+AirUi.networkText(context,network));"));
        final String from = "AirModel.NetworkState.from(TRIFAGlobals.global_self_connection_status,"
                            + "TRIFAGlobals.HAVE_INTERNET_CONNECTIVITY,NetworkConnectivityMonitor.defaultNetworkLost(),"
                            + "RestrictedNetworkMode.MODE.restricted());";
        // KHANDAQ (Android NET-09, docs/NETWORK.md rule 69): connecting while the check of a return holds it.
        assertTrue(bare(ChatPinsTest.body(code("AirNetworkActivity.java"), "static AirModel.NetworkState stateNow("))
                           .contains("returnReturnCheck.SHARED.ownNode(" + from.substring(0, from.length() - 1)
                                     + ",SystemClock.elapsedRealtime());"));
        // KHANDAQ (PRS-03): the list's own node, held in its first seconds online until the contacts' reports settle.
        assertTrue(bare(ChatPinsTest.body(code("AirRepository.java"), "private static Data build("))
                           .contains("finalAirModel.NetworkStatenetwork=OWN_NODE_SHOWN.ownNode("
                                     + "AirNetworkActivity.stateNow(),latest.loaded,SystemClock.elapsedRealtime());"));
        // One word for each state, none of them Material's.
        final String networkText = bare(ChatPinsTest.body(code("AirUi.java"), "static String networkText("));
        for (final String key : NETWORK_WORDS)
        {
            assertTrue(key, networkText.contains("context.getString(R.string." + key + ");"));
        }
    }

    @Test
    public void every_badge_the_app_makes_says_its_own_words() throws IOException
    {
        final List<String> silent = new ArrayList<>();
        int badges = 0;
        final List<Path> sources;
        try (Stream<Path> walk = Files.walk(mainSources()))
        {
            sources = walk.filter(path -> path.toString().endsWith(".java")).collect(Collectors.toList());
        }
        assertTrue(sources.size() > 100);
        for (final Path source : sources)
        {
            final String text = AntispamOnRequestTest.code(
                    new String(Files.readAllBytes(source), StandardCharsets.UTF_8));
            final int made = count(BADGE.matcher(text));
            badges += made;
            if (made > count(Pattern.compile("setContentDescriptionNumberless\\(").matcher(text)))
            {
                silent.add(source.getFileName().toString());
            }
        }
        // The Profile tab's dot is the one badge today; a new one says what it is too.
        assertTrue(badges >= 1);
        assertEquals(new ArrayList<String>(), silent);
    }

    @Test
    public void the_words_are_in_every_language_of_the_set()
    {
        final List<String> missing = new ArrayList<>();
        for (final String qualifier : AppLanguageList.QUALIFIERS)
        {
            final String folder = "en".equals(qualifier) ? "values" : "values-" + qualifier;
            final String strings = read(RES + folder + "/strings_air.xml");
            for (final String key : NETWORK_WORDS)
            {
                final String said = word(strings, key);
                // Whether each is translated is the checker's (check_app_languages.py): Dutch says "online, direct".
                if (said == null || said.trim().isEmpty())
                {
                    missing.add(qualifier + ": " + key + " = " + said);
                }
            }
        }
        assertEquals(37, AppLanguageList.QUALIFIERS.length);
        assertEquals(new ArrayList<String>(), missing);
    }

    private static Path mainSources()
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        for (final String root : new String[]{"src/main/java", "app/src/main/java"})
        {
            final Path dir = Paths.get(root);
            if (Files.isDirectory(dir))
            {
                return dir;
            }
        }
        throw new AssertionError("src/main/java not found from " + Paths.get("").toAbsolutePath());
    }

    private static String word(final String strings, final String key)
    {
        final Matcher found = Pattern.compile("<string name=\"" + key + "\">([^<]*)</string>").matcher(strings);
        return found.find() ? found.group(1) : null;
    }

    private static int count(final Matcher matcher)
    {
        int n = 0;
        while (matcher.find())
        {
            n++;
        }
        return n;
    }

    private static String code(final String name)
    {
        return AntispamOnRequestTest.code(read(JAVA + name));
    }

    private static String read(final String path)
    {
        return BubbleTokens.read(path);
    }

    private static String bare(final String source)
    {
        return source.replaceAll("\\s+", "");
    }
}
