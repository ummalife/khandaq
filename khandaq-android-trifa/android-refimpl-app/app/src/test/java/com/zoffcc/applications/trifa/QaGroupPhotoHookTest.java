package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (GRP-25): the QA hooks of a group's photo and of the roles of its members (QaGroupBroadcastReceiver) read
 * their arguments strictly, and change only a group of a walk: each hook that changes something finds its group
 * through walkGroupId before it acts.
 */
public class QaGroupPhotoHookTest
{
    private static String receiverSource()
    {
        final File module = new File("src/main").isDirectory() ? new File(".") : new File("app");
        final File f = new File(module,
                                "src/main/java/com/zoffcc/applications/trifa/QaGroupBroadcastReceiver.java");
        try
        {
            return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        }
        catch (final IOException e)
        {
            throw new AssertionError(f.getPath(), e);
        }
    }

    @Test
    public void a_colour_is_six_ascii_hex_digits()
    {
        assertEquals(Integer.valueOf(0xFFFF0000), QaGroupBroadcastReceiver.parseColor("ff0000"));
        assertEquals(Integer.valueOf(0xFF12AB9F), QaGroupBroadcastReceiver.parseColor("12Ab9f"));
        assertNull(QaGroupBroadcastReceiver.parseColor(null));
        assertNull(QaGroupBroadcastReceiver.parseColor(""));
        assertNull(QaGroupBroadcastReceiver.parseColor("ff000"));
        assertNull(QaGroupBroadcastReceiver.parseColor("ff00000"));
        assertNull(QaGroupBroadcastReceiver.parseColor("#ff000"));
        assertNull(QaGroupBroadcastReceiver.parseColor("gg0000"));
        assertNull(QaGroupBroadcastReceiver.parseColor("١٢٣٤٥٦"));
    }

    @Test
    public void a_role_is_moderator_user_or_observer_never_founder()
    {
        assertEquals(ToxVars.Tox_Group_Role.TOX_GROUP_ROLE_MODERATOR.value,
                     QaGroupBroadcastReceiver.parseRole("moderator"));
        assertEquals(ToxVars.Tox_Group_Role.TOX_GROUP_ROLE_USER.value, QaGroupBroadcastReceiver.parseRole("user"));
        assertEquals(ToxVars.Tox_Group_Role.TOX_GROUP_ROLE_OBSERVER.value,
                     QaGroupBroadcastReceiver.parseRole("observer"));
        assertEquals(-1, QaGroupBroadcastReceiver.parseRole("founder"));
        assertEquals(-1, QaGroupBroadcastReceiver.parseRole("Moderator"));
        assertEquals(-1, QaGroupBroadcastReceiver.parseRole(""));
        assertEquals(-1, QaGroupBroadcastReceiver.parseRole(null));
    }

    @Test
    public void only_a_group_named_for_the_walk_is_one()
    {
        assertTrue(QaGroupBroadcastReceiver.isWalkGroupName("GRP25 walk w1"));
        assertTrue(QaGroupBroadcastReceiver.isWalkGroupName("GRP25 walk"));
        assertFalse(QaGroupBroadcastReceiver.isWalkGroupName(null));
        assertFalse(QaGroupBroadcastReceiver.isWalkGroupName(""));
        assertFalse(QaGroupBroadcastReceiver.isWalkGroupName("Khandaq Community"));
        assertFalse(QaGroupBroadcastReceiver.isWalkGroupName("Demo Group"));
        assertFalse(QaGroupBroadcastReceiver.isWalkGroupName("grp25 walk"));
        assertFalse(QaGroupBroadcastReceiver.isWalkGroupName(" GRP25 walk"));
    }

    @Test
    public void every_hook_that_changes_a_group_finds_it_through_walkGroupId_first()
    {
        final String source = receiverSource();
        final String[][] hooks = {
                {"case ACTION_SET_GROUP_PHOTO:", "GroupPhotos.set("},
                {"case ACTION_REMOVE_GROUP_PHOTO:", "GroupPhotos.remove("},
                {"case ACTION_SET_GROUP_ROLE:", "GroupMemberActions.setRole("},
        };
        for (final String[] hook : hooks)
        {
            final int start = source.indexOf(hook[0]);
            assertTrue(hook[0], start >= 0);
            final int end = source.indexOf("return;\n            }", start);
            final String body = source.substring(start, end);
            final int guard = body.indexOf("walkGroupId(action, intent)");
            final int change = body.indexOf(hook[1]);
            assertTrue(hook[0] + " changes nothing", change >= 0);
            assertTrue(hook[0] + " acts before walkGroupId", guard >= 0 && guard < change);
            assertTrue(hook[0] + " goes on without a walk group",
                       body.indexOf("if (groupId == null)") > guard && body.indexOf("if (groupId == null)") < change);
        }
    }
}
