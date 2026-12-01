package com.zoffcc.applications.trifa;

import android.content.Context;

/**
 * KHANDAQ (owner task 4): one notification per media album (DESIGN-media-albums.md 5.5). Every message notification
 * passes here (HelperMsgNotification.change_msg_notification): a row of an album says "📷 Album: 5 photos", with the
 * caption on the next line once it is known, and carries the album's mark (PushPreviewSeen.albumMark). The first row
 * of an album alerts and leaves the mark remembered for 30 minutes, so each later row, and a push preview of the album
 * (5.6), only brings the chat's notification up to date, silently, or nothing when it was put away.
 */
final class MediaAlbumAlerts
{
    private static final MediaAlbum.AlertGate GATE = new MediaAlbum.AlertGate();

    /** What the notification of an album's row says, and its event with the album's mark. */
    static final class Shown
    {
        final String text;
        final PushPreviewSeen.Event event;

        Shown(final String text, final PushPreviewSeen.Event event)
        {
            this.text = text;
            this.event = event;
        }
    }

    private MediaAlbumAlerts()
    {
    }

    /**
     * The notification of a row of the chat {@code chatKey} (a person's key, or a group's id with the member's key
     * {@code groupPeerKey}): null when the row is of no album, as far as its event tells.
     */
    static Shown of(final Context context, final String chatKey, final String groupPeerKey,
                    final PushPreviewSeen.Event event, final String text)
    {
        return of(GATE, (context == null) ? MediaAlbum.ENGLISH : MediaAlbumUi.words(context), chatKey, groupPeerKey,
                  event, text, System.currentTimeMillis());
    }

    static Shown of(final MediaAlbum.AlertGate gate, final MediaAlbum.Words words, final String chatKey,
                    final String groupPeerKey, final PushPreviewSeen.Event event, final String text, final long nowMs)
    {
        if ((event == null) || (chatKey == null) || event.reaction)
        {
            return null;
        }
        final boolean group = (groupPeerKey != null) && !groupPeerKey.isEmpty();
        final String author = group ? groupPeerKey : chatKey;
        final MediaAlbum.AlertGate.Verdict verdict;
        if (event.albumWireId != null)
        {
            verdict = (event.albumWhere == MediaAlbum.Where.FILE)
                      ? gate.file(chatKey, author, event.albumWireId, nowMs)
                      : gate.personText(chatKey, author, event.albumWireId, text, nowMs);
        }
        else if (group && event.groupText)
        {
            verdict = gate.groupText(chatKey, author, true, text, nowMs);
        }
        else
        {
            return null;
        }
        if (!verdict.album)
        {
            return null;
        }
        return new Shown(MediaAlbum.alertText(verdict.count, verdict.videos, verdict.caption, words),
                         PushPreviewSeen.withAlbumMark(event, verdict.albumId));
    }
}
