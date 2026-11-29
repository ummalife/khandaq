package com.zoffcc.applications.trifa;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (inbox #50, 29.11.2026): where a member we remove from a group leaves the screens and the reaction wakes,
 * pinned on the sources with their comments left out. What the removal does is GroupMemberWeRemoveTest's; these are
 * the lines no unit test sees otherwise: the screens on show are told, and a reaction of ours asks the lookup that
 * leaves a removed author out.
 */
public class GroupMemberWeRemoveWiringTest
{
    @Test
    public void our_kick_forgets_the_member_and_tells_the_screens_as_a_kick_exit_does() throws Exception
    {
        final String kick = body(code("GroupMemberActions.java"), "private static void kickPeer(");
        final int took = kick.indexOf("if (result >= 0)");
        final int forget = kick.indexOf("forget_group_member_we_removed(group_id, peer_pubkey);");
        assertTrue(took > 0);
        assertTrue(forget > took);
        assertTrue(forget < kick.indexOf("toast(context, context.getString(R.string.air_group_kicked_format"));
        // The member is not kept as an observer any more.
        assertFalse(kick.contains("TOX_GROUP_ROLE_OBSERVER"));

        final String forgets = body(code("HelperGroup.java"), "static void forget_group_member_we_removed(");
        final int forgot = forgets.indexOf("forget_group_member_for_good(group_identifier, pubkey);");
        assertTrue(forgot > 0);
        assertTrue(forgets.indexOf("on_group_members_changed(group_identifier);") > forgot);
        assertTrue(forgets.indexOf("update_group_in_friendlist(group_identifier);") > forgot);
        assertTrue(forgets.indexOf("update_group_in_groupmessagelist(group_identifier, true);") > forgot);
    }

    @Test
    public void a_reaction_of_ours_wakes_the_contact_the_lookup_gives_while_it_is_away() throws Exception
    {
        final String reaction = bare(body(code("PushPreviewSender.java"),
                                          "static void wakeForGroupReaction("));
        final int lookup = reaction.indexOf(
                "finalStringauthor=reactionWakeContact(MainActivity.context_s,now.group_identifier,"
                + "now.tox_group_peer_pubkey);");
        assertTrue(lookup > 0);
        final int away = reaction.indexOf("if((author==null)||!isOffline(author)){return;}");
        assertTrue(away > lookup);
        assertTrue(reaction.indexOf("sendOneWake(author,payload);") > away);
        assertFalse(reaction.contains("friendsWithPresence("));
    }

    // ---- helpers ----

    private static String code(final String name) throws java.io.IOException
    {
        return AntispamOnRequestTest.code(source(name));
    }

    private static String bare(final String text)
    {
        return text.replaceAll("\\s+", "");
    }

    private static String body(final String text, final String head)
    {
        final int at = text.indexOf(head);
        assertTrue(head + " not found", at >= 0);
        final int open = text.indexOf('{', at);
        assertTrue("no opening brace", open >= 0);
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
        throw new AssertionError("unbalanced braces");
    }

    private static String source(final String name) throws java.io.IOException
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        for (final String root : new String[]{"src/main/java", "app/src/main/java"})
        {
            final java.io.File file = new java.io.File(root, "com/zoffcc/applications/trifa/" + name);
            if (file.isFile())
            {
                return new String(java.nio.file.Files.readAllBytes(file.toPath()),
                                  java.nio.charset.StandardCharsets.UTF_8);
            }
        }
        throw new AssertionError(name + " not found from " + new java.io.File("").getAbsolutePath());
    }
}
