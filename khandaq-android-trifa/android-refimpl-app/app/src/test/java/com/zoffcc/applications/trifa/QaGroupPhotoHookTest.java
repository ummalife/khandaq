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
 * KHANDAQ (GRP-25): the QA hooks of a group's photo and of the roles of its members (QaGroupBroadcastReceiver) read
 * their arguments strictly, draw a picture of its own for each seed from the tones and tokens (no colour literal, the
 * appearance ratchet), and change only a group of a walk: each hook that changes something finds its group through
 * walkGroupId before it acts.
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
    public void a_seed_is_1_to_32_ascii_letters_digits_dashes_or_underscores()
    {
        assertTrue(QaGroupBroadcastReceiver.isSeed("p1"));
        assertTrue(QaGroupBroadcastReceiver.isSeed("a-21_B"));
        assertTrue(QaGroupBroadcastReceiver.isSeed("abcdefghijklmnopqrstuvwxyz012345"));
        assertFalse(QaGroupBroadcastReceiver.isSeed(null));
        assertFalse(QaGroupBroadcastReceiver.isSeed(""));
        assertFalse(QaGroupBroadcastReceiver.isSeed("abcdefghijklmnopqrstuvwxyz0123456"));
        assertFalse(QaGroupBroadcastReceiver.isSeed("p 1"));
        assertFalse(QaGroupBroadcastReceiver.isSeed("p1&x=2"));
        assertFalse(QaGroupBroadcastReceiver.isSeed("\u0661"));
        assertFalse(QaGroupBroadcastReceiver.isSeed("\u00e9"));
    }

    /** The walk's seeds (21 changes from each phone and those of the main walk) draw 50 figures, no two the same. */
    @Test
    public void the_seeds_of_a_walk_draw_figures_no_two_the_same_inside_the_square()
    {
        final java.util.Set<String> seen = new java.util.HashSet<>();
        final java.util.List<String> seeds = new java.util.ArrayList<>();
        for (int k = 1; k <= 21; k++)
        {
            seeds.add(String.format(java.util.Locale.ROOT, "a%02d", k));
            seeds.add(String.format(java.util.Locale.ROOT, "i%02d", k));
        }
        for (int k = 1; k <= 8; k++)
        {
            seeds.add("p" + k);
        }
        for (final String seed : seeds)
        {
            final int[] f = QaGroupBroadcastReceiver.figure(seed, 512);
            assertTrue(seed, seen.add(java.util.Arrays.toString(f)));
            assertTrue(seed, f[0] >= 32 && f[0] < 32 + 128);
            assertTrue(seed, f[1] >= 128 && f[1] < 384 && f[2] >= 128 && f[2] < 384);
            assertTrue(seed, f[3] >= 51 && f[3] < 51 + 64);
        }
        assertEquals(50, seen.size());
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
