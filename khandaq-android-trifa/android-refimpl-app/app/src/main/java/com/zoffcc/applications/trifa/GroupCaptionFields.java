package com.zoffcc.applications.trifa;

/**
 * KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4): the caption of a group file of ours, and the line of a forward
 * of it, in the fields of the file's BEGIN, in a group where the first sight decides for the file
 * (DESIGN-ngc-signed-history-sync.md section 12 rule 7).
 * <p>
 * Behind a switch of the build ({@link #SEND}), off until the readers of iOS and the desktop are in the stores; with
 * it off, a caption goes there as section 12 rule 7 says it goes now.
 */
final class GroupCaptionFields
{
    /** The build switch of the caption in the fields of a BEGIN of ours: a constant of the build, not a setting. */
    static final boolean SEND = false;
    /** SEND, which only the tests change, for their own process. */
    static volatile boolean sendOn = SEND;
    /**
     * g_opts key prefix of the bytes the caption of our file goes in, kept from its first BEGIN for every BEGIN of it
     * after: this prefix and the id of the file's row; the value, Base64 of the tail of v1 or of the bytes of a BEGIN
     * of v2 after its first 355.
     */
    static final String PREFIX = "kqfcap:";
    /** The most kept bytes of rows gone that one start sweeps (start). */
    static final int SWEPT_AT_MOST = 1000;

    private GroupCaptionFields()
    {
    }

    /** The trigger that deletes the bytes kept of our file with its row, whichever way the row goes, where missing. */
    static void setTriggers()
    {
    }

    /**
     * At each start of a profile, before anything is deleted: the trigger, and the bytes kept of rows that went without
     * it swept, at most SWEPT_AT_MOST.
     */
    static void start()
    {
    }
}
