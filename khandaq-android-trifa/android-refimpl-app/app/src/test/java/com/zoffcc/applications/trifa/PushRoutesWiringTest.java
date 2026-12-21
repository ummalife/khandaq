package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (SEC-05, R2; docs/WAKE.md 2.1): where the app calls PushRoutes, read from the sources: 190/04 first when a
 * friend's link comes up, read before what limits previews, the address of P4 in packet 181 and no other way to it,
 * the token's change, Off, the start and a friend's deletion.
 */
public class PushRoutesWiringTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    private static String read(final String name)
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        for (final String root : new String[]{"", "app/"})
        {
            final File f = new File(root + JAVA + name);
            if (f.isFile())
            {
                try
                {
                    return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).replace("\r\n", "\n");
                }
                catch (IOException e)
                {
                    throw new AssertionError(name + ": " + e);
                }
            }
        }
        throw new AssertionError(name + " not found from " + new File("").getAbsolutePath());
    }

    /** The text from the first {@code from} to the first {@code to} after it. */
    private static String between(final String text, final String from, final String to)
    {
        final int start = text.indexOf(from);
        assertTrue(from, start >= 0);
        final int end = text.indexOf(to, start + from.length());
        assertTrue(to, end > start);
        return text.substring(start, end);
    }

    private static int count(final String text, final String part)
    {
        int found = 0;
        for (int at = text.indexOf(part); at >= 0; at = text.indexOf(part, at + 1))
        {
            found++;
        }
        return found;
    }

    @Test
    public void a_friend_that_comes_online_is_sent_190_04_before_anything_else() throws Exception
    {
        final String status = between(read("MainActivity.java"),
                                      "static void android_tox_callback_friend_connection_status_cb_method(",
                                      "\n    static void ");
        final String online = between(status, "// ******** friend just came online ********",
                                      "update_friend_in_db_capabilities(f);");
        final int told = online.indexOf("PushRoutes.friendOnline(friend_number, f.tox_public_key_string);");
        assertTrue(told > 0);
        assertTrue(told < online.indexOf("tox_friend_get_capabilities(friend_number)"));
        final String offline = between(status, "if (a_TOX_CONNECTION == 0)", "toxav_call_control(");
        assertTrue(offline.contains("PushRoutes.friendOffline(f.tox_public_key_string);"));
        // The address goes only through PushRoutes, after the friend's 10 s when it does not wake routes.
        assertFalse(read("MainActivity.java").contains("send_pushurl_to_friend("));
    }

    @Test
    public void the_start_reads_the_route_id_once_the_database_is_open()
    {
        final String start = between(read("MainActivity.java"), "private void onCreateContinue(", "\n    }\n");
        final int token = start.indexOf("HelperRelay.apply_notification_token_waiting_for_db();");
        assertTrue(token > 0);
        assertTrue(start.indexOf("PushRoutes.started();") > token);
    }

    /**
     * A request to the relay takes the proxy from three fields of MainActivity, and so do the map and, for Orbot, the
     * check for updates. A new process has them empty: what asked before they were read went out directly (until
     * 21.12.2026). So each process reads them before anything can ask, and the start of Tox once more, before it asks
     * for the route id.
     */
    @Test
    public void the_proxy_is_read_before_anything_can_ask()
    {
        final String capability = read("KhandaqPushCapability.java");
        final String asked = between(capability, "static Proxy relayProxy()", "\n    }\n")
                             + between(capability, "static boolean relayHeld()", "\n    }\n");
        final String load = between(read("SocksProxy.java"), "static void load(", "\n    }\n");
        final String main = read("MainActivity.java");
        for (final String field : new String[]{"PREF__own_proxy", "PREF__own_proxy_fault", "PREF__orbot_enabled"})
        {
            assertTrue(field, asked.contains("MainActivity." + field));
            assertEquals(field, 1, count(load, "MainActivity." + field + " = "));
            assertEquals("set there alone: " + field, 1, count(main, " " + field + " = "));
        }

        final String process = between(read("MainApplication.java"), "public void onCreate()", "\n    }\n");
        final int proxy = process.indexOf("SocksProxy.load(");
        final int space = process.indexOf("SpaceKeeper.atStart(this);");
        assertTrue("of the space that runs", space > 0 && space < proxy);
        // Firebase's token, the screens (a check for updates), the network and the worker: what may lead to a request.
        for (final String then : new String[]{"KhandaqPushHelper.initIfAvailable(this);", "AirBand.register(this);",
                                              "NetworkConnectivityMonitor.register(this);",
                                              "NetworkKeepAliveWorker.schedule(this);"})
        {
            assertTrue(then, process.indexOf(then) > proxy);
        }

        final String start = between(main, "private void onCreateContinue(", "\n    }\n");
        final int again = start.indexOf("SocksProxy.load(settings);");
        assertTrue(again > 0 && again < start.indexOf("PushRoutes.started();"));
        assertEquals(1, count(main, "PushRoutes.started();"));
    }

    @Test
    public void packet_190_04_is_read_before_what_limits_previews()
    {
        final String packet = between(read("PushPreviewPeers.java"), "static void onPacket(", "\n    }\n");
        final int ability = packet.indexOf("PushRoutes.onAbility(friendNumber, data, length);");
        assertTrue(ability > 0);
        assertTrue(ability < packet.indexOf("usable()"));
        assertTrue(ability < packet.indexOf("PushPreviewStore.friendKey("));
    }

    @Test
    public void packet_181_carries_what_p4_gives()
    {
        final String friend = read("HelperFriend.java");
        final String send = between(friend, "static void send_pushurl_to_friend(final String friend_pubkey)",
                                    "\n    static void send_pushurl_to_all_friends()");
        final int choice = send.indexOf("final PushRoutes.Give give = PushRoutes.choiceFor(friend_pubkey);");
        assertTrue(choice > 0);
        assertTrue(choice < send.indexOf("tox_friend_send_lossless_packet("));
        assertTrue(send.contains("if (give == PushRoutes.Give.NONE)\n            {\n                return;"));
        assertTrue(send.contains("(give == PushRoutes.Give.ROUTE) ? PushRoutes.routeAddress()"));
        assertTrue(send.contains("(give == PushRoutes.Give.TOKEN)\n"));
        assertEquals(1, count(send, "push_token_to_push_url("));

        final String all = between(friend, "static void send_pushurl_to_all_friends()", "\n    }\n");
        assertTrue(all.contains("if (!PushRoutes.deferred(n.tox_public_key_string))"));
        assertTrue(between(friend, "static void delete_friend(", "\n    }\n")
                           .contains("PushRoutes.forgetFriend(friend_pubkey);"));
    }

    @Test
    public void a_new_token_and_off_reach_the_keeper()
    {
        final String relay = read("HelperRelay.java");
        final String auto = between(relay, "static void apply_notification_token_auto(", "\n    }\n");
        assertTrue(auto.contains("PushRoutes.tokenChanged();"));
        assertFalse(auto.contains("send_pushurl_to_all_friends()"));

        final String changed = between(read("PushOff.java"), "static void settingsChanged(", "\n    }\n");
        final String toOff = between(changed, "if (now)", "return;");
        assertTrue(toOff.contains("PushRoutes.levelOff();"));
        assertTrue(changed.indexOf("PushRoutes.levelOn();") > changed.indexOf(toOff) + toOff.length());
    }

    @Test
    public void the_route_challenge_shares_the_registrations_nonce_handover()
    {
        final String capability = read("KhandaqPushCapability.java");
        final String post = between(capability, "static int postToRelay(", "\n    }\n");
        assertTrue(post.contains("return postJson(url, body, out);"));
        assertFalse(read("PushRoutes.java").contains("KhandaqPushCapability.postJson("));
        final String nonce = between(capability, "public static void onRegistrationNonce(", "\n    }\n");
        assertTrue(nonce.contains("!NONCE_WAITERS.containsKey(cid)"));
        final String challenge = between(capability, "static int challengeFor(", "\n    }\n");
        assertTrue(challenge.contains("awaitNonce(cid)"));
        assertFalse(challenge.contains("Log.i(TAG, \"challengeFor:EE:\" + e.getMessage"));
    }
}
