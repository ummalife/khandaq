package com.zoffcc.applications.trifa;

/**
 * Keeps voice message recording and playback mutually exclusive in chat screens.
 */
public final class ChatVoiceSessionHelper
{
    private ChatVoiceSessionHelper()
    {
    }

    // KHANDAQ (#20): Telegram-style single voice playback across BOTH player implementations
    // (incoming bubbles use vVoicePlayerView, outgoing use VoicePlayerView) — they share this one
    // registry so starting any voice pauses whichever one was playing before.
    public interface ActiveVoicePlayer
    {
        void pauseForHandoff();
    }

    private static java.lang.ref.WeakReference<ActiveVoicePlayer> sActiveVoicePlayer = null;

    public static void becomeActiveVoicePlayer(final ActiveVoicePlayer player)
    {
        final ActiveVoicePlayer prev = (sActiveVoicePlayer != null) ? sActiveVoicePlayer.get() : null;
        if (prev != null && prev != player)
        {
            try
            {
                prev.pauseForHandoff();
            }
            catch (Exception ignored)
            {
            }
        }
        sActiveVoicePlayer = new java.lang.ref.WeakReference<>(player);
    }

    /** Call before starting microphone capture. */
    public static void onVoiceRecordingStarting()
    {
        // KHANDAQ: playback is global now — pause it (keeps the resume position) before recording.
        ChatVoicePlaybackManager.pause();
        stopAllVisibleVoicePlayback();
        // KHANDAQ (12.12.2026, docs/VIDEO-MESSAGES.md section 5): a circle that plays with sound pauses where it
        // stands, as a second tap pauses it (iOS PlayNext.recordingStarts), so the microphone does not hear it; a
        // muted autoplay goes on. The audio focus goes with the pause above (PlaybackFocus.settle). A circle's
        // recording then stops every circle (CircleRecorder.begin).
        CirclePlayback.pauseSound();
        // KHANDAQ (task 29, docs/PLAY-NEXT.md): a recording ends the chain: nothing waited for starts after it.
        PlayNextChain.cancel();
        // KHANDAQ (task 49, docs/DESIGN-ear-playback.md): the ear goes now, before the recording sets up its audio.
        EarPlayback.recordingStarts();
    }

    /** Call before starting voice message playback. */
    public static void onVoicePlaybackStarting()
    {
        cancelActiveVoiceRecording();
        // KHANDAQ (task 29): a note the person starts ends any wait of the chain; the chain goes on from this one.
        PlayNextChain.cancel();
    }

    public static void stopAllVisibleVoicePlayback()
    {
        try
        {
            if (MainActivity.message_list_fragment != null)
            {
                MainActivity.message_list_fragment.stopVisibleVoicePlayback();
            }
        }
        catch (Exception ignored)
        {
        }

        try
        {
            if (MainActivity.group_message_list_fragment != null)
            {
                MainActivity.group_message_list_fragment.stopVisibleVoicePlayback();
            }
        }
        catch (Exception ignored)
        {
        }
    }

    public static void cancelActiveVoiceRecording()
    {
        try
        {
            if (MessageListActivity.ml_is_recording)
            {
                MessageListActivity.cancelVoiceRecording();
            }
        }
        catch (Exception ignored)
        {
        }

        try
        {
            if (GroupMessageListActivity.ml_is_recording)
            {
                GroupMessageListActivity.signal_group_voice_recording_cancel();
            }
        }
        catch (Exception ignored)
        {
        }
    }
}
