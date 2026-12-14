package com.zoffcc.applications.trifa;

import android.content.SharedPreferences;

import java.util.Locale;

import static com.zoffcc.applications.trifa.TRIFAGlobals.KHANDAQ_V1_FILE_TRANSFER_BYTES;

/**
 * KHANDAQ (0.2.57, SPEC-network part 3): a 1:1 file up to 200 MB downloads by itself, and the person can turn
 * that off in Settings.
 *
 * <p>KHANDAQ (task 14, docs/LARGE-FILES.md section 2, automatic download): one rule for a person's file and a group
 * file, {@link #comesByItself}: up to 200 MiB by the mode, a voice note up to 4 MiB under every mode, Khandaq
 * Community on a tap. KHANDAQ (SET-10, 13.12.2026): with nothing beside it: the three older switches of Advanced
 * (pictures up to 12 MiB, videos and all files up to 200 MiB), which narrowed a person's file alone, are gone into
 * the choice once ({@link #mergeOlderSwitchesOnce}).
 */
final class AutoDownloadPreference
{
    /** The three older switches of Advanced (0.2.57 to 0.2.109), read once to merge them, then removed. */
    static final String KEY_PICTURES = "auto_accept_image";
    static final String KEY_VIDEOS = "auto_accept_video";
    static final String KEY_ALL_FILES = "auto_accept_all_upto";
    /** Set once 0.2.57 turned the three switches on for this install. */
    static final String APPLIED_KEY = "auto_download_default_v0257_applied";
    /** Set once the three switches went into the choice (SET-10). */
    static final String MERGED_KEY = "auto_download_older_switches_merged";
    /** The choice: 0 never, 1 Wi-Fi only, 2 always (the default). */
    static final String MODE_KEY = "attachment_download_mode";
    static final int MODE_DEFAULT = 2;

    /** The most a phone takes without a tap (vectors: phoneAutoBytes): the v1 cap of a group file, said "200 MB". */
    static final long PHONE_AUTO_BYTES = KHANDAQ_V1_FILE_TRANSFER_BYTES;
    /** A voice note comes by itself up to this, under every mode (vectors: voiceAutoBytes). */
    static final long VOICE_AUTO_BYTES = 4L * 1024L * 1024L;
    /** The end of the name its sender gives a voice note, on every client. */
    private static final String VOICE_NOTE_SUFFIX = ".file.m4a";
    /** The name this app keeps a voice note under when its own is taken already, and forwards it under. */
    private static final java.util.regex.Pattern TAKEN_VOICE_NOTE = java.util.regex.Pattern.compile(
            ".+\\.[Ff][Ii][Ll][Ee]\\.[Mm]4[Aa]_[A-Za-z0-9]{30,43}\\.[Mm]4[Aa]", java.util.regex.Pattern.DOTALL);

    private AutoDownloadPreference()
    {
    }

    /**
     * The choice an install keeps once its older switches are gone (vectors: olderSwitches): all files on, the choice
     * as it was; all files off, Never (0), whatever pictures and videos said, so that nobody gets by itself more than
     * they chose (decision of 13.12.2026).
     */
    static int mergedMode(final int mode, final boolean pictures, final boolean videos, final boolean allFiles)
    {
        return allFiles ? mode : 0;
    }

    /**
     * Merges the three older switches into the choice, once for this install, before the choice is read; true when it
     * did so now. An install that never started 0.2.57 had them turned on there: all on.
     */
    static boolean mergeOlderSwitchesOnce(final SharedPreferences settings)
    {
        if (settings.getBoolean(MERGED_KEY, false))
        {
            return false;
        }
        final boolean applied = settings.getBoolean(APPLIED_KEY, false);
        final boolean pictures = !applied || settings.getBoolean(KEY_PICTURES, true);
        final boolean videos = !applied || settings.getBoolean(KEY_VIDEOS, true);
        final boolean allFiles = !applied || settings.getBoolean(KEY_ALL_FILES, true);
        final int mode = settings.getInt(MODE_KEY, MODE_DEFAULT);
        settings.edit().
                putInt(MODE_KEY, mergedMode(mode, pictures, videos, allFiles)).
                remove(KEY_PICTURES).
                remove(KEY_VIDEOS).
                remove(KEY_ALL_FILES).
                remove(APPLIED_KEY).
                putBoolean(MERGED_KEY, true).
                apply();
        return true;
    }

    /**
     * Whether {@code name} is the name of a voice note: one that ends in ".file.m4a", as its sender names it.
     * KHANDAQ (14.12.2026, design/DESIGN.md "Files, voice and calls on the phone"; tools/video-messages
     * voiceNames): the one rule of every client, which every part of the app asks: after at least one other
     * character, in any case; or the name this app keeps a voice note under when its own is taken already, and
     * forwards it under (".file.m4a", "_", 30 to 43 letters and digits, ".m4a":
     * HelperFiletransfer.get_incoming_filetransfer_local_filename). The letters are the Latin ones alone, as on
     * every client: no case-insensitive match, which takes some others for them.
     */
    static boolean isVoiceNoteName(final String name)
    {
        if (name == null)
        {
            return false;
        }
        final boolean plain = (name.length() > VOICE_NOTE_SUFFIX.length())
                              && name.toLowerCase(Locale.ROOT).endsWith(VOICE_NOTE_SUFFIX);
        return plain || TAKEN_VOICE_NOTE.matcher(name).matches();
    }

    /**
     * The rule of docs/LARGE-FILES.md section 2 on a phone (vectors: autoDownload): whether a file of theirs, a
     * person's or a group's, comes by itself; otherwise it waits for a tap. {@code mode}: 0 never, 1 Wi-Fi only,
     * 2 always; {@code onWifi} counts for mode 1 only; {@code community}: a file of another member in Khandaq
     * Community. A file of exactly the limit comes; an empty one, or one over the cap, never does.
     */
    static boolean comesByItself(final int mode, final boolean onWifi, final long size, final boolean voiceNote,
                                 final boolean community)
    {
        if ((size <= 0) || (size > LargeFileRules.CAP_BYTES) || community)
        {
            return false;
        }
        if (voiceNote && (size <= VOICE_AUTO_BYTES))
        {
            return true;
        }
        if ((mode == 0) || ((mode == 1) && !onWifi))
        {
            return false;
        }
        return size <= PHONE_AUTO_BYTES;
    }
}
