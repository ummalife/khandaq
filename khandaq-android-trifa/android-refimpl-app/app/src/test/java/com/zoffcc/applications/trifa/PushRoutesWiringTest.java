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
     * The request for a route id takes the proxy from three fields of MainActivity, which a new process has not read
     * yet: asked for before them, it went out directly, past Orbot or the own proxy (until 21.12.2026).
     */
    @Test
    public void the_start_asks_for_the_route_id_only_once_the_proxy_is_read()
    {
        final String capability = read("KhandaqPushCapability.java");
        final String proxy = between(capability, "static Proxy relayProxy()", "\n    }\n")
                             + between(capability, "static boolean relayHeld()", "\n    }\n");
        final String main = read("MainActivity.java");
        final String start = between(main, "private void onCreateContinue(", "\n    }\n");
        final int asks = start.indexOf("PushRoutes.started();");
        for (final String field : new String[]{"PREF__own_proxy", "PREF__own_proxy_fault", "PREF__orbot_enabled"})
        {
            assertTrue(field, proxy.contains("MainActivity." + field));
            final int read = start.indexOf(" " + field + " = ");
            assertTrue(field, read > 0);
            assertTrue(field + " is read before the request", read < asks);
            // Read once in the start: no later value the request would have needed.
            assertEquals(field, 1, count(start, " " + field + " = "));
        }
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
