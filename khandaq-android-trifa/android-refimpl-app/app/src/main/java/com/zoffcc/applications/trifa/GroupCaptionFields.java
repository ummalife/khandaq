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

    private GroupCaptionFields()
    {
    }
}
