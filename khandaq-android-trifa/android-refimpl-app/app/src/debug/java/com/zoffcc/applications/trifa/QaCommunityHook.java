package com.zoffcc.applications.trifa;

import android.content.Context;
import android.util.Log;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * KHANDAQ (task 32, docs/COMMUNITY-HINT.md rule 10): debug builds only (src/debug). The file {@link #FILE} in the app's
 * own files, put there with adb (run-as), names the chat id of a group of a test, the QA Community, which the card at
 * the top of a chat and the section of the dossier take for Khandaq Community, and nothing else does; so a hand pass
 * never needs the real Community. Read once at the start of the process (AirDemoWorldInstaller); a release build has
 * no such class and never reads the file.
 */
final class QaCommunityHook
{
    static final String FILE = "qa-community";
    private static final String TAG = "trifa.QaCommunity";
    /** The file is a chat id with a line break or two: anything longer names nothing. */
    private static final long MAX_BYTES = 256;

    private QaCommunityHook()
    {
    }

    static void installIfAsked(final Context context)
    {
        final File file = new File(context.getFilesDir(), FILE);
        if (!file.isFile() || file.length() > MAX_BYTES)
        {
            return;
        }
        try
        {
            final String named = KhandaqCommunity.qaCommunity(true, new String(Files.readAllBytes(file.toPath()),
                                                                                StandardCharsets.UTF_8));
            KhandaqCommunity.qaChatId = named;
            Log.i(TAG, (named == null) ? "files/qa-community names no group"
                                       : "the QA Community is the group " + named.substring(0, 8));
        }
        catch (IOException e)
        {
            Log.w(TAG, "files/qa-community: " + e.getClass().getSimpleName());
        }
    }
}
