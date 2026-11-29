package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (29.11.2026): where contacts' whole IDs and the waiting offers are wired into the app
 * (DESIGN-contact-ids.md), pinned on the sources. Each is a line a merge resolved the easy way would drop with every
 * other test still passing: Copy would put 64 characters again, or an offer would wait for good.
 */
public class ContactIdsWiringTest
{
    private static final String TRIFA = "src/main/java/com/zoffcc/applications/trifa/";

    @Test
    public void packet_161_is_registered_and_dispatched()
    {
        final String main = read(TRIFA + "MainActivity.java");
        final String register = method(main, "private void register_khandaq_lossless_pktids()");
        assertTrue(register.contains("tox_callback_friend_lossless_packet_per_pktid(ContactIds.PKT_CONTACT_ID)"));
        final String dispatch = method(main, "static void android_tox_callback_friend_lossless_packet_cb_method(");
        final int branch = dispatch.indexOf("else if (data[0] == (byte) ContactIds.PKT_CONTACT_ID)");
        assertTrue(branch > 0);
        assertTrue(dispatch.indexOf("ContactIds.onPacket(friend_number, data, length);", branch) > branch);
    }

    @Test
    public void our_id_goes_from_the_connection_callback_before_the_connection_is_written()
    {
        final String online = method(read(TRIFA + "MainActivity.java"),
                                      "static void android_tox_callback_friend_connection_status_cb_method(");
        final int send = online.indexOf("ContactIds.onConnectionChanged(friend_number, f.tox_public_key_string, "
                                        + "f.TOX_CONNECTION_real,");
        final int written = online.indexOf("f.TOX_CONNECTION_real = a_TOX_CONNECTION;");
        assertTrue(send > 0);
        // The connection before the change is what tells a new connection from TCP turning into UDP.
        assertTrue(written > send);
    }

    @Test
    public void a_new_antispam_sends_the_new_id_and_refreshes_ours()
    {
        final String nospam = method(read(TRIFA + "HelperGeneric.java"), "static void set_new_random_nospam_value()");
        final int set = nospam.indexOf("MainActivity.tox_self_set_nospam(new_nospam);");
        assertTrue(set > 0);
        assertTrue(nospam.indexOf("TRIFAGlobals.global_my_toxid = new_toxid;", set) > set);
        assertTrue(nospam.indexOf("ContactIds.antispamChanged();", set) > set);
    }

    @Test
    public void the_id_a_contact_was_added_by_is_kept_and_goes_with_them()
    {
        final String friend = read(TRIFA + "HelperFriend.java");
        final String add = method(friend, "static boolean add_friend_real(String friend_tox_id, @Nullable final "
                                          + "String message,");
        final int given = add.indexOf("final boolean whole_id_given = is_whole_tox_id_input(friend_tox_id);");
        final int normalized = add.indexOf("friend_tox_id = HelperGeneric.normalize_tox_address(friend_tox_id);");
        // Asked before the key of 64 is completed with an antispam of 0.
        assertTrue(given > 0 && normalized > given);
        final int added = add.indexOf("if (friendnum >= 0)");
        assertTrue(add.indexOf("ContactIds.learn(friend_tox_id);", added) > added);

        final String request = method(friend, "static String send_friend_request(final String address, final "
                                              + "String message)");
        final int sent = request.indexOf("if (friendnum >= 0)");
        assertTrue(request.indexOf("if (is_whole_tox_id_input(address))", sent) > sent);
        assertTrue(request.indexOf("ContactIds.learn(friend_tox_id);", sent) > sent);

        assertTrue(method(friend, "static void delete_friend(final String friend_pubkey)")
                           .contains("ContactIds.forget(friend_pubkey);"));
    }

    @Test
    public void the_waiting_offers_are_tried_when_members_change_and_at_the_join_and_go_with_the_group()
    {
        final String group = read(TRIFA + "HelperGroup.java");
        assertTrue(method(group, "static void on_group_members_changed(final String group_identifier)")
                           .contains("GroupContactExchange.membersChanged(key);"));
        final String joined = method(group, "static void on_group_self_joined(final long group_num, @NonNull final "
                                             + "String group_identifier)");
        final int tried = joined.indexOf("GroupContactExchange.membersChanged(group_identifier);");
        // Before the returns that follow the connection status.
        assertTrue(tried > 0 && tried < joined.indexOf("return;", joined.indexOf("tox_group_is_connected(")));
        assertTrue(method(group, "static void set_group_group_we_left(String group_identifier)")
                           .contains("GroupContactExchange.groupLeft(group_identifier);"));
        assertTrue(method(group, "static void delete_group(final String group_identifier)")
                           .contains("GroupContactExchange.groupLeft(group_identifier);"));
    }

    @Test
    public void the_offline_toast_went_and_the_dossier_says_copy_id_or_copy_key_with_its_line()
    {
        final String exchange = read(TRIFA + "GroupContactExchange.java");
        assertFalse(exchange.contains("air_group_contact_offline_format"));
        assertTrue(exchange.contains("R.string.air_group_contact_waiting_format"));

        final String layout = read("src/main/res/layout/air_dossier.xml");
        assertTrue(layout.contains("android:id=\"@+id/air_dossier_copy_label\""));
        final int note = layout.indexOf("android:id=\"@+id/air_dossier_copy_note\"");
        assertTrue(note > layout.indexOf("android:id=\"@+id/air_dossier_key_buttons\""));
        assertTrue(layout.indexOf("android:text=\"@string/air_dossier_id_later\"", note) > note);

        final String panel = read(TRIFA + "AirChatPanel.java");
        final String copy = method(panel, "public void onDossierCopy()");
        assertTrue(copy.contains("ContactIds.copyFor(publicKey,"));
        assertTrue(copy.contains("copy.text"));
        assertTrue(method(panel, "private AirDossier.Content dossierContent(final Snapshot s)")
                           .contains("ContactIds.copyFor(publicKey, s.address)"));

        // The member's sheet copies the contact's whole ID, the bot's sheet a key named as one.
        final String actions = read(TRIFA + "GroupMemberActions.java");
        assertTrue(actions.contains("final boolean copyable = GroupContactExchange.idOfMember(group_id, peer_pubkey) "
                                    + "!= null;"));
        assertTrue(actions.contains("copyToClipboard(context, peer_pubkey, R.string.air_dossier_key_copied)"));
    }

    private static String method(final String source, final String signature)
    {
        final int start = source.indexOf(signature);
        assertTrue(signature, start >= 0);
        final int end = source.indexOf("\n    }\n", start);
        assertTrue(signature, end > start);
        return source.substring(start, end);
    }

    private static String read(final String path)
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        for (final String root : new String[]{"", "app/"})
        {
            final File f = new File(root + path);
            if (f.isFile())
            {
                try
                {
                    return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).replace("\r\n", "\n");
                }
                catch (IOException e)
                {
                    throw new AssertionError(path + ": " + e);
                }
            }
        }
        throw new AssertionError(path + " not found from " + new File("").getAbsolutePath());
    }
}
