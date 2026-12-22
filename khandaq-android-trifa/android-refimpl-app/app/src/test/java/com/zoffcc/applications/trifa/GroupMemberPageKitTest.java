package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, C06, the kit's role): the member's page has no section heading the kit's role does not have:
 * the words over the private message are the field's label; the link and the key, which have no mockup of their own,
 * stand on padded cards under their headings.
 */
public class GroupMemberPageKitTest
{
    private static String page() throws IOException
    {
        return new String(Files.readAllBytes(Paths.get("src/main/java/com/zoffcc/applications/trifa/GroupPeerInfoActivity.java")),
                          StandardCharsets.UTF_8).replaceAll("\\s+", "");
    }

    @Test
    public void the_private_message_has_a_label_not_a_heading() throws IOException
    {
        final String s = page();
        assertTrue(s.contains("messageHeading=AirScreenKit.fieldLabel(this,\"\",messageField);"));
        assertFalse(s.contains("AirScreenKit.heading("));
        assertTrue(s.indexOf("messageField=GroupMemberActions.privateMessageField(this);")
                   < s.indexOf("messageHeading=AirScreenKit.fieldLabel("));
    }

    @Test
    public void the_link_and_the_key_stand_on_cards() throws IOException
    {
        final String s = page();
        assertTrue(s.contains("getString(R.string.air_dossier_link_title),null,card(linkText));"));
        // The sentence under the key is a note of its own, shorter for a member a hidden list hides (GRP-31).
        assertTrue(s.contains("card(AirScreenKit.keyText(this,key),AirScreenKit.leading(copy)),keyNote);"));
        assertTrue(s.contains("finalLinearLayoutcard=AirScreenKit.card(this,true);"));
    }
}
