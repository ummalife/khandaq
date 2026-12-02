package com.zoffcc.applications.trifa;

import org.junit.Test;
import org.khandaq.messenger.R;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static com.zoffcc.applications.trifa.AirGroupModel.ROLE_FOUNDER;
import static com.zoffcc.applications.trifa.AirGroupModel.ROLE_MODERATOR;
import static com.zoffcc.applications.trifa.AirGroupModel.ROLE_OBSERVER;
import static com.zoffcc.applications.trifa.AirGroupModel.ROLE_USER;
import static com.zoffcc.applications.trifa.AirGroupModel.VOICE_ALL;
import static com.zoffcc.applications.trifa.AirGroupModel.VOICE_FOUNDER;
import static com.zoffcc.applications.trifa.AirGroupModel.VOICE_MODERATOR;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * GRP-05 (02.12.2026): the line of your role in the dossier of a group. A member of a group whose founder left the
 * writing to the moderators or to themselves read "You are a member. You write in the group". The line says what the
 * bar in place of the field says now; the founder, a moderator and an observer keep theirs, as on iOS and the desktop.
 */
public class AirGroupRoleWordsTest
{
    private static final int[] VOICES = {VOICE_ALL, VOICE_MODERATOR, VOICE_FOUNDER};

    @Test
    public void a_member_reads_where_only_the_moderators_and_the_founder_write()
    {
        assertEquals(R.string.air_group_read_only_moderators, words(ROLE_USER, VOICE_MODERATOR));
    }

    @Test
    public void a_member_reads_where_only_the_founder_writes()
    {
        assertEquals(R.string.air_group_read_only_founder, words(ROLE_USER, VOICE_FOUNDER));
    }

    @Test
    public void a_member_writes_where_everyone_does()
    {
        assertEquals(R.string.air_group_you_user, words(ROLE_USER, VOICE_ALL));
    }

    @Test
    public void the_line_of_a_member_who_reads_is_the_bar_of_the_chat()
    {
        for (final int voice : new int[]{VOICE_MODERATOR, VOICE_FOUNDER})
        {
            final AirGroupModel.ComposeRight right = AirGroupModel.ComposeRight.make(ROLE_USER, voice);
            assertEquals(AirGroupPanel.readOnlyText(right), AirGroupDossierActivity.roleWords(ROLE_USER, right));
        }
    }

    @Test
    public void the_founder_a_moderator_and_an_observer_keep_their_lines_whoever_writes()
    {
        for (final int voice : VOICES)
        {
            assertEquals(R.string.air_group_you_founder, words(ROLE_FOUNDER, voice));
            assertEquals(R.string.air_group_you_moderator, words(ROLE_MODERATOR, voice));
            assertEquals(R.string.air_group_you_observer, words(ROLE_OBSERVER, voice));
        }
    }

    @Test
    public void no_line_while_toxcore_does_not_say_the_role()
    {
        assertEquals(0, AirGroupDossierActivity.roleWords(-1, AirGroupModel.ComposeRight.WRITE));
    }

    @Test
    public void the_dossier_asks_with_the_right_of_the_group_it_read()
    {
        final String dossier = AntispamOnRequestTest.code(
                read("src/main/java/com/zoffcc/applications/trifa/AirGroupDossierActivity.java")).replaceAll("\\s+",
                                                                                                             "");
        assertTrue(dossier.contains("finalintrole=roleWords(s.selfRole,s.group.right);"));
    }

    private static int words(final int role, final int voice)
    {
        return AirGroupDossierActivity.roleWords(role, AirGroupModel.ComposeRight.make(role, voice));
    }

    private static String read(final String name)
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        for (final String root : new String[]{"", "app/"})
        {
            final File f = new File(root + name);
            if (f.isFile())
            {
                try
                {
                    return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).replace("\r\n", "\n");
                }
                catch (IOException e)
                {
                    throw new AssertionError(name + ": " + e.getMessage());
                }
            }
        }
        throw new AssertionError(name + " not found from " + new File("").getAbsolutePath());
    }
}
