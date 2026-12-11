package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 29, docs/PLAY-NEXT.md): what ends a chain reaches it from the screens that cannot be built in a JVM test
 * here, read from their sources, as the other wiring tests do: leaving a conversation (its screen's onPause stops the
 * circles, which ends the chain), a recording of a voice note or of a circle, and the app's context for the audio focus
 * before any screen.
 */
public class PlayNextWiringTest
{
    private static final String TRIFA = "src/main/java/com/zoffcc/applications/trifa/";

    @Test
    public void leaving_either_conversation_ends_the_chain()
    {
        for (final String screen : new String[]{"MessageListActivity.java", "GroupMessageListActivity.java"})
        {
            final String code = flat(TRIFA + screen);
            final int pause = code.indexOf("protectedvoidonPause(){");
            assertTrue(screen, pause >= 0);
            assertTrue(screen, code.indexOf("CirclePlayback.stopAll();", pause) > pause);
        }
        final String circles = flat(TRIFA + "CirclePlayback.java");
        assertTrue(circles.contains("staticvoidstopAll(){stop();PlayNextChain.cancel();}"));
    }

    @Test
    public void a_recording_ends_the_chain()
    {
        final String helper = flat(TRIFA + "ChatVoiceSessionHelper.java");
        final int recording = helper.indexOf("publicstaticvoidonVoiceRecordingStarting(){");
        final String body = helper.substring(recording, helper.indexOf("publicstaticvoid", recording + 1));
        assertTrue(body, body.contains("PlayNextChain.cancel();"));
        // a circle's recording ends it through stopAll
        final String recorder = flat(TRIFA + "CircleRecorder.java");
        assertTrue(recorder.contains("ChatVoiceSessionHelper.onVoiceRecordingStarting();CirclePlayback.stopAll();"));
    }

    @Test
    public void the_audio_focus_knows_the_app_before_any_screen()
    {
        assertTrue(flat(TRIFA + "MainApplication.java").contains("PlaybackFocus.remember(this);"));
    }

    private static String flat(final String path)
    {
        try
        {
            return new String(Files.readAllBytes(Paths.get(path)), StandardCharsets.UTF_8).replaceAll("\\s+", "");
        }
        catch (IOException e)
        {
            throw new AssertionError(path, e);
        }
    }
}
