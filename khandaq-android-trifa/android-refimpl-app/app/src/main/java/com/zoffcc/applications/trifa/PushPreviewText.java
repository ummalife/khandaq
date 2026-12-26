package com.zoffcc.applications.trifa;

/**
 * KHANDAQ (0.2.64): what a notification made from a push preview says (docs/PUSH_PREVIEWS.md, "Recipient"): the
 * title and the body for the kind of event, the fallback for an old preview, and the plain words when message
 * previews are turned off. Pure Java; the words come from {@link Labels}, which the app reads from its resources.
 */
final class PushPreviewText
{
    /** A preview older than this (by its ts) is shown as the fallback text. */
    static final long MAX_AGE_SECONDS = 48L * 60L * 60L;
    /**
     * KHANDAQ (NOT-03, docs/PUSH_PREVIEWS.md, A call): a call's wake that comes more than this after its ts is a
     * missed call. It waited in the push service; the 90 s hold the clocks of two devices apart.
     */
    static final long CALL_RINGS_SECONDS = 90L;

    /** The words, in the language of the device. */
    interface Labels
    {
        /** "Khandaq". */
        String appTitle();

        /** "New message". */
        String newMessage();

        /** "New reaction". */
        String newReaction();

        /** KHANDAQ (task 18, A6): "New file", what a file, a voice message, a video or a photo says at No text. */
        default String newFile()
        {
            return newMessage();
        }

        /**
         * KHANDAQ (task 18 R1): "Incoming call", what a call's preview says at every level but Off (DESIGN-spaces.md
         * 9.2, 9.4). Without words for it, the plain "New message" a call's wake said before.
         */
        default String incomingCall()
        {
            return newMessage();
        }

        /** KHANDAQ (NOT-03): "Missed call", a call's wake that came late. Without words for it, "Incoming call". */
        default String missedCall()
        {
            return incomingCall();
        }

        /** The voice message label, its emoji first. */
        String voice();

        /** The video label, its emoji first. */
        String video();

        /** The photo label, its emoji first. */
        String photo();

        /** The file label, its emoji first. */
        String file();

        /** The file label with the file name in place of the word. */
        String fileNamed(String name);

        /** Reacted e to "text". */
        String reactionToText(String emoji, String text);

        String reactionToVoice(String emoji);

        String reactionToVideo(String emoji);

        String reactionToPhoto(String emoji);

        String reactionToFile(String emoji);

        /** Reacted e to your message. */
        String reactionToMessage(String emoji);

        /** KHANDAQ (owner, 28.11): a place sent as a message, its emoji first. */
        String location();

        /** Reacted e to your location. */
        String reactionToLocation(String emoji);

        /**
         * KHANDAQ (owner task 4): a media album, its mark first: "📷 Album: 5 photos", "🎬 Album: 4 videos". Without
         * words for it, the label of its kind.
         */
        default String album(final int count, final int videos)
        {
            return (videos >= count) ? video() : photo();
        }

        /**
         * KHANDAQ (15.12.2026, docs/PUSH_PREVIEWS.md): the line of a forwarded file, "Forwarded from Amina", and
         * "Forwarded" for {@code name} "", a line that names nobody.
         */
        default String forwardedFrom(final String name)
        {
            return name.isEmpty() ? "Forwarded" : "Forwarded from " + name;
        }
    }

    /** Title and body of the notification. */
    static final class Shown
    {
        final String title;
        final String body;
        /** True when the body is a text of the sender, which the app shows as it shows message text. */
        final boolean messageText;
        /**
         * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.15, rules 63 and 68): true when the title is the group's
         * name, which the place of a group with topics follows in the title of its notification; false where the level
         * names no group, for a preview that came too late and where no name of the group is known.
         */
        final boolean namesGroup;

        Shown(final String title, final String body, final boolean messageText)
        {
            this(title, body, messageText, false);
        }

        Shown(final String title, final String body, final boolean messageText, final boolean namesGroup)
        {
            this.title = title;
            this.body = body;
            this.messageText = messageText;
            this.namesGroup = namesGroup;
        }
    }

    private PushPreviewText()
    {
    }

    /**
     * @param localSenderName the name this device knows the sender by, or null when it is not at hand
     * @param showContent     the "show message preview" setting
     */
    static Shown select(final PushPreviewPayload p, final String localSenderName, final boolean showContent,
                        final long nowSeconds, final Labels labels)
    {
        return select(p, localSenderName, null, showContent, nowSeconds, labels);
    }

    /**
     * KHANDAQ (docs/NAMES.md §9): the names a contact and a group have on this device come first; the preview's
     * own {@code n} and {@code g} only for a sender or a group this device does not know, and cleaned (a name by
     * {@link NameRules#sanitizeIncomingName}, a group's name display-safe). In a group's body the sender is isolated.
     *
     * @param localSenderName the name this device knows the sender by (cleaned), or null when it is not at hand
     * @param localGroupName  the name this device knows the group by (display-safe), or null
     * @param showContent     the "show message preview" setting
     */
    static Shown select(final PushPreviewPayload p, final String localSenderName, final String localGroupName,
                        final boolean showContent, final long nowSeconds, final Labels labels)
    {
        return selectAt(p, localSenderName, localGroupName, NotifyLevel.ofShowText(showContent), nowSeconds, labels);
    }

    /**
     * KHANDAQ (task 18, A6; docs/DESIGN-spaces.md 9.2): the same by the level of Notification content. No text names
     * the sender or the group and says only what came; No sender name says the body under "Khandaq", without the
     * sender, the group or who it was in the group; Normal as before. Off shows nothing, which the receiver decides
     * before it asks.
     *
     * @param level a level of {@link NotifyLevel}
     */
    static Shown selectAt(final PushPreviewPayload p, final String localSenderName, final String localGroupName,
                          final int level, final long nowSeconds, final Labels labels)
    {
        if (nowSeconds - p.ts > MAX_AGE_SECONDS)
        {
            return new Shown(labels.appTitle(), labels.newMessage(), false);
        }
        final String sender = firstNonEmpty(NameRules.sanitizeIncomingName(localSenderName),
                                            NameRules.sanitizeIncomingName(p.senderName));
        final String senderTitle = sender != null ? sender : labels.appTitle();
        final boolean group = p.isGroupEvent();
        final String groupTitle = firstNonEmpty(NameRules.sanitizeDisplayText(localGroupName),
                                                NameRules.sanitizeDisplayText(p.groupName));
        final boolean namesGroup = group && groupTitle != null;
        final String title = namesGroup ? groupTitle : senderTitle;
        final boolean reaction = PushPreviewPayload.KIND_REACTION.equals(p.kind);

        if (PushPreviewPayload.KIND_CALL.equals(p.kind))
        {
            // KHANDAQ (task 18 R1; docs/PUSH_PREVIEWS.md, A call): the call rows of the levels, who calls at No text
            // and Normal, "Khandaq" at No sender name, and "Incoming call" at each. Off never gets here. One that
            // came more than 90 s after its ts says "Missed call" (NOT-03).
            final NotifyLevel.Shown rule = NotifyLevel.shown(level, NotifyLevel.Event.CALL, false);
            final boolean named = (rule != null) && (rule.title == NotifyLevel.Title.SENDER);
            final boolean missed = nowSeconds - p.ts > CALL_RINGS_SECONDS;
            return new Shown(named ? senderTitle : labels.appTitle(),
                             missed ? labels.missedCall() : labels.incomingCall(), false);
        }

        if (NotifyLevel.of(level) == NotifyLevel.NO_TEXT)
        {
            return new Shown(title, reaction ? labels.newReaction() : (isFile(p.kind) ? labels.newFile()
                                                                                    : labels.newMessage()), false,
                             namesGroup);
        }

        String body;
        boolean messageText = false;
        switch (p.kind)
        {
            case PushPreviewPayload.KIND_TEXT:
                if (isLocation(p.body))
                {
                    // KHANDAQ (owner, 28.11): a place is named, not shown as its wire text "khandaq-location:...".
                    body = labels.location();
                }
                else if (p.body != null)
                {
                    body = p.body;
                    messageText = true;
                }
                else
                {
                    body = labels.newMessage();
                }
                break;
            case PushPreviewPayload.KIND_VOICE:
                body = labels.voice();
                break;
            case PushPreviewPayload.KIND_VIDEO:
            case PushPreviewPayload.KIND_PHOTO:
                if (p.albumId != null)
                {
                    // KHANDAQ (owner task 4): an album, its caption on the next line (DESIGN-media-albums.md, 5.6);
                    // a forwarded album's goes after its line (below).
                    body = labels.album(p.albumCount, p.albumVideos)
                           + (((p.albumCaption != null) && (p.forwardName == null)) ? "\n" + p.albumCaption : "");
                }
                else
                {
                    body = PushPreviewPayload.KIND_VIDEO.equals(p.kind) ? labels.video() : labels.photo();
                }
                break;
            case PushPreviewPayload.KIND_FILE:
            {
                // KHANDAQ (docs/NAMES.md §8): the file's name display-safe (one line too). KHANDAQ (inbox #141, complaint
                // 2, 19.12.2026): as a file that came over Tox is told (HelperMsgNotification.media_label_for_filename), a
                // voice note by the rule of its name says Voice message, and a name that says nothing (a hash of 32 hex
                // digits and more, a voice note's own name) the word File: it said "File: cff1995f235303b88c4ef...".
                final String name = NameRules.sanitizeDisplayText(p.body);
                if (AutoDownloadPreference.isVoiceNoteName(name))
                {
                    body = labels.voice();
                }
                else
                {
                    body = NameRules.isInternalFileName(name) ? labels.file() : labels.fileNamed(name);
                }
                break;
            }
            default:
                body = reactionBody(p, labels);
                break;
        }
        if ((p.forwardName != null) && isFile(p.kind))
        {
            // KHANDAQ (15.12.2026, docs/PUSH_PREVIEWS.md): a forwarded file's line under its words, as the app folds
            // the line into the file's notification: whom it names, then its words, an album's being its ac.
            final String named = NameRules.sanitizeIncomingName(p.forwardName);
            final String words = (p.albumId != null) ? p.albumCaption : p.forwardCaption;
            body = body + "\n" + labels.forwardedFrom(named.isEmpty() ? "" : NameRules.isolate(named))
                   + ((words != null) ? "\n" + words : "");
        }
        if (NotifyLevel.of(level) == NotifyLevel.NO_SENDER)
        {
            return new Shown(labels.appTitle(), body, messageText);
        }
        if (group && sender != null)
        {
            // A group event names its group in the title and who it was in the body (n: + the body).
            return new Shown(title, NameRules.isolate(sender) + ": " + (messageText ? oneLine(body) : body), false,
                             namesGroup);
        }
        return new Shown(title, body, messageText, namesGroup);
    }

    /** A file, a voice message, a video or a photo: what No text calls "New file". */
    private static boolean isFile(final String kind)
    {
        return PushPreviewPayload.KIND_FILE.equals(kind) || PushPreviewPayload.KIND_VOICE.equals(kind)
               || PushPreviewPayload.KIND_VIDEO.equals(kind) || PushPreviewPayload.KIND_PHOTO.equals(kind);
    }

    /** The body of a reaction by what is known of the reacted message (the table of the spec). */
    static String reactionBody(final PushPreviewPayload p, final Labels labels)
    {
        // KHANDAQ (task 27, docs/DESIGN-emoji.md): a reaction the rules hide says only that there is a new one.
        if (p.emoji == null || !KhandaqEmojiShown.offered(p.emoji))
        {
            return labels.newReaction();
        }
        final String kind = p.reactedKind == null ? "" : p.reactedKind;
        switch (kind)
        {
            case PushPreviewPayload.KIND_TEXT:
                if (isLocation(p.body))
                {
                    return labels.reactionToLocation(p.emoji);
                }
                final String words = p.body == null ? "" : KhandaqEmojiShown.lineOrNothing(p.body);
                return !words.isEmpty() ? labels.reactionToText(p.emoji, oneLine(words))
                                        : labels.reactionToMessage(p.emoji);
            case PushPreviewPayload.KIND_VOICE:
                return labels.reactionToVoice(p.emoji);
            case PushPreviewPayload.KIND_VIDEO:
                return labels.reactionToVideo(p.emoji);
            case PushPreviewPayload.KIND_PHOTO:
                return labels.reactionToPhoto(p.emoji);
            case PushPreviewPayload.KIND_FILE:
                return labels.reactionToFile(p.emoji);
            default:
                return labels.reactionToMessage(p.emoji);
        }
    }

    /**
     * KHANDAQ (owner, 28.11): whether a text is a place sent as a message, the wire text of every client
     * "khandaq-location:LAT,LON" (HelperLocationMessage.encode, iOS LocationMessage.payload).
     */
    static boolean isLocation(final String text)
    {
        return text != null && text.trim().toLowerCase(java.util.Locale.ROOT).startsWith("khandaq-location:");
    }

    /** Line breaks as spaces, ends trimmed: a quoted text and a name sit on one line. */
    static String oneLine(final String text)
    {
        return text.replace("\r\n", " ").replace('\n', ' ').replace('\r', ' ').trim();
    }

    private static String firstNonEmpty(final String first, final String second)
    {
        if (first != null && !first.trim().isEmpty())
        {
            return first.trim();
        }
        if (second != null && !second.trim().isEmpty())
        {
            return second.trim();
        }
        return null;
    }
}
