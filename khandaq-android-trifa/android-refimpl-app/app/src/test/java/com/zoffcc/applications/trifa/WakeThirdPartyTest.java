package com.zoffcc.applications.trifa;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;

import com.zoffcc.applications.sorm.FriendList;
import com.zoffcc.applications.sorm.InMemoryOrma;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (NOT-03, docs/WAKE.md A3 and A8, 15.12.2026): a contact's address on a relay of others wakes nothing. Android
 * woke tox.zoff.xyz and toxcon2020.zoff.cc whenever a contact's packet 181 named them, and ntfy, UnifiedPush and Mozilla
 * behind two settings; each wake gave that server this phone's address and the moment it writes, and the token in its
 * URL. Now such a packet keeps nothing and leaves the address kept as it was, an address an older version kept is never
 * woken, no request leaves for one (a proxy of the test sees every connection the wakes make), and the two old settings
 * are forgotten.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class WakeThirdPartyTest
{
    private static final String KEY = "7E5A6B1C2D3E4F50617283940A1B2C3D4E5F60718293A4B5C6D7E8F901122334";
    private static final String TOKEN = "fT3x9aQ_Rk-2:APA91bH.example-token_0123456789";
    private static final String OURS = "https://push.khandaq.org/wake?r=0123456789abcdef0123456789abcdef"
                                       + "&cap=Qk3vN0b1Xc8sY2pL7tR5wE9uI4oA6zD1fG3hJ5kM7n0";
    /** The relays of others Android took before, each as their clients publish an address on them. */
    private static final String[] OTHERS = {
            "https://tox.zoff.xyz/toxfcm/fcm.php?id=" + TOKEN,
            "https://tox.zoff.xyz/toxfcm/fcm.php?id=" + TOKEN + "&type=1",
            "https://toxcon2020.zoff.cc/toxfcm/fcm.php?id=" + TOKEN,
            "https://ntfy.sh/khandaq0123456789",
            "https://gotify1.unifiedpush.org/UP?token=" + TOKEN,
            "https://updates.push.services.mozilla.com/wpush/v2/gAAAAABnKhandaqExampleSubscription0123456789"};

    private InMemoryOrma db;
    private WakeServiceTest.Bed bed;

    @Before
    public void setUp()
    {
        db = new InMemoryOrma();
        TrifaToxService.orma = db;
        final FriendList friend = new FriendList();
        friend.tox_public_key_string = KEY;
        db.insertIntoFriendList(friend);
        bed = new WakeServiceTest.Bed();
        WakeService.useForTest(bed.service);
        MainActivity.PREF__own_proxy = null;
        MainActivity.PREF__own_proxy_fault = null;
        MainActivity.PREF__use_push_service = true;
    }

    @After
    public void tearDown()
    {
        TrifaToxService.orma = null;
        WakeService.useForTest(null);
        MainActivity.PREF__own_proxy = null;
    }

    @Test
    public void a_packet_181_naming_a_relay_of_others_keeps_nothing_and_leaves_what_was_kept()
    {
        for (final String others : OTHERS)
        {
            assertFalse(others, HelperFriend.read_wake_address_packet(KEY, packet(others), packet(others).length));
            assertNull(others, kept());
        }
        assertTrue(HelperFriend.read_wake_address_packet(KEY, packet(OURS), packet(OURS).length));
        assertEquals(OURS, kept());
        bed.runUntil(bed.now);
        assertEquals("W3: the address book has its time", bed.now, bed.book.addressAt(KEY));
        for (final String others : OTHERS)
        {
            assertFalse(others, HelperFriend.read_wake_address_packet(KEY, packet(others), packet(others).length));
            assertEquals("A8: a refused packet leaves the address kept as it was", OURS, kept());
        }
        assertFalse("A1: a packet that is only the id changes nothing",
                    HelperFriend.read_wake_address_packet(KEY, new byte[]{(byte) 181}, 1));
        assertEquals(OURS, kept());
    }

    @Test
    public void an_address_of_others_an_older_version_kept_is_never_woken()
    {
        for (final String others : OTHERS)
        {
            keep(others);
            assertNull(others, HelperFriend.wake_url_for_friend(KEY));
            assertFalse(others, HelperFriend.can_wake_friend_phone(KEY));
            assertFalse(others, PushUrlValidator.isAllowedPushUrl(others));
            assertFalse("the words of a wait and the contact's marks say no signal goes",
                        HelperFriend.can_wake_address(KEY, others));
        }
        keep(OURS);
        assertEquals(OURS, HelperFriend.wake_url_for_friend(KEY));
        assertTrue(HelperFriend.can_wake_address(KEY, OURS));
    }

    @Test
    public void the_words_of_a_wait_and_the_marks_of_a_contact_follow_only_an_address_that_is_woken() throws IOException
    {
        // The tray's line and the dossier's notifications (AirChatPanel), and the list's mark (FriendListHolder), said
        // a signal goes for any address kept, a relay of others' too.
        assertTrue(source("AirChatPanel.java").contains("HelperFriend.can_wake_address(key, friend.push_url),"));
        assertTrue(source("FriendListHolder.java").contains(
                "if (HelperFriend.can_wake_address(fl.tox_public_key_string, fl.push_url))"));
        assertFalse(source("AirChatPanel.java").contains("!TextUtils.isEmpty(friend.push_url)"));
    }

    @Test
    public void no_request_leaves_for_a_relay_of_others_and_ours_goes_through_the_proxy_by_name() throws Exception
    {
        final List<String> asked = new CopyOnWriteArrayList<>();
        final AtomicBoolean done = new AtomicBoolean(false);
        try (ServerSocket server = new ServerSocket(0, 8, InetAddress.getByAddress(new byte[]{127, 0, 0, 1})))
        {
            final Thread proxy = refusingProxy(server, asked, done);
            MainActivity.PREF__own_proxy = SocksProxy.own(true, "127.0.0.1", String.valueOf(server.getLocalPort()));
            for (final String others : OTHERS)
            {
                assertEquals(others, -1, HelperFriend.send_wake_request(others));
            }
            assertTrue("no connection at all for a relay of others: " + asked, asked.isEmpty());

            // The proxy sees the wakes: one to our relay reaches it, by the relay's name, and is refused there.
            assertEquals(-1, HelperFriend.send_wake_request(OURS));
            done.set(true);
            proxy.join(5000);
        }
        assertFalse("our relay's wake went through the proxy", asked.isEmpty());
        for (final String target : asked)
        {
            assertEquals("push.khandaq.org:443", target);
        }
    }

    @Test
    public void the_two_old_settings_turn_nothing_on_and_are_forgotten() throws IOException
    {
        final SharedPreferences settings = RuntimeEnvironment.getApplication()
                                                             .getSharedPreferences("wake-third-party", Context.MODE_PRIVATE);
        settings.edit()
                .putBoolean("allow_push_server_ntfy", true)
                .putBoolean("allow_push_server_sunup", true)
                .putBoolean("an_other_setting", true)
                .commit();
        for (final String others : OTHERS)
        {
            assertFalse(others, PushUrlValidator.isAllowedPushUrl(others));
        }
        PushUrlValidator.forgetOldThirdPartySwitches(settings);
        assertFalse(settings.contains("allow_push_server_ntfy"));
        assertFalse(settings.contains("allow_push_server_sunup"));
        assertTrue(settings.contains("an_other_setting"));

        // MainActivity forgets them each time it reads its settings (AppSettings.load, as it starts and each time it
        // comes back), and keeps no switch of them.
        final String main = source("MainActivity.java");
        final String reads = source("AppSettings.java");
        assertFalse(main.contains("PREF__allow_push_server"));
        assertFalse(reads.contains("PREF__allow_push_server"));
        assertEquals(2, main.split("AppSettings\\.load\\(this, settings\\);", -1).length - 1);
        assertEquals(1, reads.split("PushUrlValidator\\.forgetOldThirdPartySwitches\\(settings\\);", -1).length - 1);
    }

    @Test
    public void a_friends_card_marks_ok_only_an_address_the_validator_takes() throws IOException
    {
        final String card = source("FriendInfoActivity.java");
        final int check = card.indexOf("if (is_valid_pushurl_for_friend_with_whitelist(pushurl_for_friend))");
        final int ok = card.indexOf("\"( OK )\"");
        assertTrue(check >= 0 && ok > check);
        assertTrue(card.substring(check, ok).contains("if (!is_valid)"));
    }

    // ------------------------------------------------------------------------------------------------------- helpers

    private static byte[] packet(final String url)
    {
        final byte[] address = url.getBytes(StandardCharsets.UTF_8);
        final byte[] packet = new byte[address.length + 1];
        packet[0] = (byte) 181;
        System.arraycopy(address, 0, packet, 1, address.length);
        return packet;
    }

    private String kept()
    {
        return db.selectFromFriendList().tox_public_key_stringEq(KEY).get(0).push_url;
    }

    private void keep(final String url)
    {
        db.updateFriendList().tox_public_key_stringEq(KEY).push_url(url).execute();
    }

    private static String source(final String file) throws IOException
    {
        return new String(Files.readAllBytes(Paths.get("src/main/java/com/zoffcc/applications/trifa/" + file)),
                          StandardCharsets.UTF_8);
    }

    /**
     * A SOCKS5 proxy without a password that writes down what each connection asks for ("name:port" or
     * "address:port") and refuses it, until {@code done}.
     */
    private static Thread refusingProxy(final ServerSocket server, final List<String> asked, final AtomicBoolean done)
            throws IOException
    {
        server.setSoTimeout(200);
        final Thread t = new Thread(() -> {
            while (!done.get())
            {
                try (Socket client = server.accept())
                {
                    client.setSoTimeout(5000);
                    final InputStream in = client.getInputStream();
                    final OutputStream out = client.getOutputStream();
                    final byte[] greeting = readFully(in, 2);
                    readFully(in, greeting[1]);
                    out.write(new byte[]{5, 0});
                    out.flush();
                    final byte[] connect = readFully(in, 4);
                    final String host;
                    if (connect[3] == 3)
                    {
                        host = new String(readFully(in, in.read()), StandardCharsets.US_ASCII);
                    }
                    else
                    {
                        host = InetAddress.getByAddress(readFully(in, connect[3] == 1 ? 4 : 16)).getHostAddress();
                    }
                    final byte[] port = readFully(in, 2);
                    asked.add(host + ":" + (((port[0] & 0xff) << 8) | (port[1] & 0xff)));
                    // 5: connection refused.
                    out.write(new byte[]{5, 5, 0, 1, 0, 0, 0, 0, 0, 0});
                    out.flush();
                }
                catch (SocketTimeoutException waited)
                {
                    // Nobody came in 200 ms: look at done again.
                }
                catch (IOException ignored)
                {
                    // A connection that went away: the next.
                }
            }
        }, "refusing-socks5");
        t.setDaemon(true);
        t.start();
        return t;
    }

    private static byte[] readFully(final InputStream in, final int n) throws IOException
    {
        final byte[] buffer = new byte[n];
        int at = 0;
        while (at < n)
        {
            final int got = in.read(buffer, at, n - at);
            if (got < 0)
            {
                throw new IOException("closed after " + at + " of " + n);
            }
            at += got;
        }
        return buffer;
    }
}
