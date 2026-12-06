package com.zoffcc.applications.trifa;

/**
 * KHANDAQ (task 18, A6; docs/DESIGN-spaces.md 9.2, F9): what a notification shows, the four levels of the owner
 * exactly, the same on every client and held to tools/spaces/spaces_vectors.json ("notify"), as the desktop's
 * Air::Notify is:
 *
 * <pre>
 * | Level          | Title           | Body                                         | Avatar   |
 * | Off            | none            | none                                         | none     |
 * | No text        | sender or group | New message, New reaction, Incoming call...  | sender's |
 * | No sender name | Khandaq         | the text, the reaction, the file's kind      | none     |
 * | Normal         | sender or group | the text, a group's led by who wrote it      | sender's |
 * </pre>
 *
 * Pure: no Android, so that the JVM tests hold it to the vectors.
 */
final class NotifyLevel
{
    /** The levels by the numbers they are kept under (NotificationPreference.KEY_LEVEL). */
    static final int OFF = 0;
    static final int NO_TEXT = 1;
    static final int NO_SENDER = 2;
    static final int NORMAL = 3;

    enum Event
    {
        MESSAGE, GROUP_MESSAGE, REACTION, GROUP_REACTION, CALL, FILE, GROUP_FILE
    }

    enum Title
    {
        SENDER, GROUP, KHANDAQ
    }

    enum Body
    {
        TEXT, REACTION, FILE_KIND, NEW_MESSAGE, NEW_REACTION, INCOMING_CALL, NEW_FILE
    }

    /** What a notification shows; null from {@link #shown} at Off. */
    static final class Shown
    {
        final Title title;
        final Body body;
        /** A group's line is led by the name of who wrote, reacted or sent. */
        final boolean author;
        final boolean avatar;
        /** The public version on the device's lock screen: "Khandaq", "New message" (the second space's). */
        final boolean publicVersion;

        Shown(final Title title, final Body body, final boolean author, final boolean avatar,
              final boolean publicVersion)
        {
            this.title = title;
            this.body = body;
            this.author = author;
            this.avatar = avatar;
            this.publicVersion = publicVersion;
        }
    }

    private NotifyLevel()
    {
    }

    static boolean isGroup(final Event event)
    {
        return event == Event.GROUP_MESSAGE || event == Event.GROUP_REACTION || event == Event.GROUP_FILE;
    }

    /** What event shows at level, in a space that is the second (secondSpace) or the main; null at Off. */
    static Shown shown(final int level, final Event event, final boolean secondSpace)
    {
        final int known = of(level);
        if (known == OFF)
        {
            return null;
        }
        final boolean group = isGroup(event);
        switch (known)
        {
            case NO_TEXT:
                return new Shown(group ? Title.GROUP : Title.SENDER, noTextBody(event), false, true, secondSpace);
            case NO_SENDER:
                return new Shown(Title.KHANDAQ, contentBody(event), false, false, secondSpace);
            default:
                // As today: a group's message, reaction or file is led by the name of who wrote, reacted or sent it.
                return new Shown(group ? Title.GROUP : Title.SENDER, contentBody(event), group, true, secondSpace);
        }
    }

    /** A level from its kept number; another number is Normal, as today's setting is. */
    static int of(final int stored)
    {
        return (stored == OFF || stored == NO_TEXT || stored == NO_SENDER) ? stored : NORMAL;
    }

    /** The level today's Show message text (notification_show_content) maps to: on, Normal; off, No text (9.2). */
    static int ofShowText(final boolean showText)
    {
        return showText ? NORMAL : NO_TEXT;
    }

    /** What says only that something came, by what it is. */
    private static Body noTextBody(final Event event)
    {
        switch (event)
        {
            case REACTION:
            case GROUP_REACTION:
                return Body.NEW_REACTION;
            case CALL:
                return Body.INCOMING_CALL;
            case FILE:
            case GROUP_FILE:
                return Body.NEW_FILE;
            default:
                return Body.NEW_MESSAGE;
        }
    }

    /** What it says. */
    private static Body contentBody(final Event event)
    {
        switch (event)
        {
            case REACTION:
            case GROUP_REACTION:
                return Body.REACTION;
            case CALL:
                return Body.INCOMING_CALL;
            case FILE:
            case GROUP_FILE:
                return Body.FILE_KIND;
            default:
                return Body.TEXT;
        }
    }
}
