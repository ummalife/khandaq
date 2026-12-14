package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.Message;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (15.12.2026, DESIGN-forward-multi.md section 3): a file of a person's chat is forwarded under the name it
 * came with, which the first line of its message's text keeps, never the one this device keeps it under when its own
 * was taken already ("voice_1A2B3C4D.file.m4a" kept as "voice_1A2B3C4D.file.m4a_" and letters and digits and
 * ".m4a"), by the rule of a safe name the desktop and iOS keep: one that is empty, "." or could step out of a folder
 * gives the name kept.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ForwardFileNameTest
{
    private static final String CAME = "voice_1A2B3C4D.file.m4a";
    private static final String KEPT = "voice_1A2B3C4D.file.m4a_OfjVgYeIe0gf5wn3syPyuHbZ9SLp96vgVwgiQhKNtc.m4a";

    @Test
    public void a_name_that_cannot_step_out_of_a_folder_is_the_one_it_came_with()
    {
        assertEquals(CAME, FavoritesChatHelper.forwardName(CAME, KEPT));
        for (final String unsafe : new String[]{null, "", ".", "../" + CAME, "a/" + CAME, "a\\" + CAME,
                                                "voice..file.m4a"})
        {
            assertEquals(String.valueOf(unsafe), KEPT, FavoritesChatHelper.forwardName(unsafe, KEPT));
        }
    }

    @Test
    public void a_file_of_a_person_goes_under_the_name_its_message_keeps()
    {
        final Message message = new Message();
        message.text = CAME + "\n4000 bytes";
        message.filename_fullpath = "/vfs/files/7F3A91C0/" + KEPT;
        assertEquals(CAME, FavoritesChatHelper.directForwardName(message));
        assertTrue(AutoDownloadPreference.isVoiceNoteName(FavoritesChatHelper.directForwardName(message)));
        // A first line that could step out of a folder, or none, gives the name kept.
        message.text = "../" + CAME + "\n4000 bytes";
        assertEquals(KEPT, FavoritesChatHelper.directForwardName(message));
        message.text = null;
        assertEquals(KEPT, FavoritesChatHelper.directForwardName(message));
    }

    @Test
    public void the_forward_of_a_person_s_file_asks_for_that_name()
    {
        final String source = BubbleTokens.read(
                "src/main/java/com/zoffcc/applications/trifa/FavoritesChatHelper.java");
        final String forwardFile = ChatPinsTest.body(AntispamOnRequestTest.code(source),
                                                     "static java.io.File forwardFile(final Object row)");
        assertTrue(forwardFile.replaceAll("\\s+", "").contains("name=directForwardName(message);"));
    }
}
