package com.zoffcc.applications.trifa;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * KHANDAQ (PRF-02, docs/PROFILE-BACKUP.md 4 and 7): the content of a version 2 backup laid out from what a client
 * holds ({@link Source}): meta first with its counts, the identity, the profile, the avatar, the look, the per-chat
 * map and its pictures, one section a chat, then one section a file by its SHA-256. The chats are read once, a page
 * at a time by their source: each is laid out, its lines counted and the files they name hashed, and waits sealed in a
 * file of the cache ({@link BackupSpill}) until meta, which comes first and holds the counts, is written. A long
 * history or a file larger than the memory is never held whole. Plain Java; the JVM tests read what it writes with
 * the reader every client passes the vectors with.
 */
final class BackupExport
{
    private BackupExport()
    {
    }

    /** A file a message names, as the device keeps it: its bytes are read when asked, twice at most. */
    interface FileBytes
    {
        /** The bytes, or null when the file is not on this device (any more). */
        InputStream open() throws IOException;
    }

    /** Takes the message lines of a chat one by one. */
    interface LineSink
    {
        void line(Line line) throws IOException;
    }

    /** One chat: its first line and its message lines, read once. */
    interface Chat
    {
        Map<String, Object> header();

        /** The message lines in the order of their t, one by one; a file line's "file" holds name, size and id. */
        void lines(LineSink sink) throws IOException;
    }

    /** A message line and, for a file line, where its bytes are. */
    static final class Line
    {
        final Map<String, Object> line;
        final FileBytes file;

        Line(final Map<String, Object> line, final FileBytes file)
        {
            this.line = line;
            this.file = file;
        }
    }

    /** What a client holds of the profile. */
    interface Source
    {
        String client();

        String app();

        String name();

        long made();

        /** The plain Tox save of the profile (tox_get_savedata). */
        byte[] identity() throws IOException;

        /** The keys this profile blocks, upper case. */
        List<String> blocked();

        /** KHANDAQ (task 31): the default auto-delete timer of the profile, in seconds; 0 for none. */
        default long autoDeleteDefault()
        {
            return 0L;
        }

        /** KHANDAQ (task 32, docs/COMMUNITY-HINT.md rule 9): Got it was pressed on the card of Khandaq Community. */
        default boolean communityHintSeen()
        {
            return false;
        }

        /**
         * KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.9): who sees that the person is online, or null while the
         * setting of this profile was never changed.
         */
        default OnlineSeenBy onlineSeenBy()
        {
            return null;
        }

        /** The person's own picture, PNG or JPEG, or null. */
        byte[] avatar() throws IOException;

        /** A .khandaq-appearance file of the look, its photo only when asked; null for none. */
        byte[] look(boolean withPhotos) throws IOException;

        /** The per-chat map of the appearance document, keyed by the chat's key in upper case; empty for none. */
        Map<String, Object> chatLooks();

        /** The photo of a chat's photo wallpaper, a JPEG, or null. */
        byte[] chatPicture(String key) throws IOException;

        List<Chat> chats() throws IOException;

        /** A folder of the app's cache where the laid out chats wait, sealed; null keeps them in memory. */
        default java.io.File spillFolder()
        {
            return null;
        }
    }

    /**
     * The section "profile" (docs/PROFILE-BACKUP.md 4.3), null when it has nothing to say: the keys blocked, the
     * default auto-delete timer, Got it on the card of Khandaq Community, and who sees that the person is online
     * ({@code onlineSeenBy}, null while the setting was never changed: docs/DESIGN-online-badge.md 12.9, rule 1).
     */
    static Map<String, Object> profileSection(final List<String> blocked, final long autoDeleteDefault,
                                              final boolean hintSeen, final OnlineSeenBy onlineSeenBy)
    {
        if (blocked.isEmpty() && autoDeleteDefault <= 0 && !hintSeen && onlineSeenBy == null)
        {
            return null;
        }
        final Map<String, Object> profile = new LinkedHashMap<>();
        if (!blocked.isEmpty())
        {
            profile.put("blocked", new ArrayList<Object>(blocked));
        }
        if (autoDeleteDefault > 0)
        {
            profile.put("autoDeleteDefault", autoDeleteDefault);
        }
        if (hintSeen)
        {
            profile.put("communityHintSeen", true);
        }
        if (onlineSeenBy != null)
        {
            profile.put(OnlineSeenBy.BACKUP_KEY, onlineSeenBy.value);
        }
        return profile;
    }

    /** What the person chose on the sheet (W10, W12). */
    static final class Choices
    {
        final boolean files;
        final boolean photos;

        Choices(final boolean files, final boolean photos)
        {
            this.files = files;
            this.photos = photos;
        }
    }

    /** Asked between files: false stops the backup (Cancel); bytes so far and the bytes to write in all. */
    interface Progress
    {
        boolean onProgress(long done, long total);
    }

    /** What a backup holds, as meta counts it. */
    static final class Counts
    {
        int chats;
        long messages;
        int files;
        long fileBytes;
    }

    /** Writes the content into out (the sealing writer); counts of what it wrote. */
    static Counts write(final Source source, final Choices choices, final OutputStream out, final Progress progress)
            throws IOException
    {
        try (BackupSpill spill = new BackupSpill(source.spillFolder()))
        {
            return write(source, choices, out, progress, spill);
        }
    }

    private static Counts write(final Source source, final Choices choices, final OutputStream out,
                                final Progress progress, final BackupSpill spill) throws IOException
    {
        // Pass 1: every chat read once and laid out as its section says (a file's line names the hash of its bytes),
        // the lines counted, the files hashed (each once, by its hash), the size of the whole. The chats are not read
        // again: a message that comes or goes meanwhile would make the counts wrong, and a source makes new handles of
        // its files on each read. What is laid out waits in the spill, sealed, until meta is written.
        final List<Chat> chats = source.chats();
        final List<Long> lengths = new ArrayList<>(chats.size());
        final Map<FileBytes, String> hashes = new LinkedHashMap<>();
        final Map<String, FileBytes> files = new LinkedHashMap<>();
        final Map<String, Long> sizes = new LinkedHashMap<>();
        final Counts counts = new Counts();
        counts.chats = chats.size();
        final OutputStream laid = spill.output();
        for (final Chat chat : chats)
        {
            final long start = spill.size();
            laid.write(BackupContent.json(chat.header()));
            laid.write('\n');
            chat.lines(line ->
            {
                counts.messages++;
                if (choices.files && line.file != null && !hashes.containsKey(line.file))
                {
                    final long[] size = {0};
                    final String sha = hash(line.file, size);
                    if (sha != null)
                    {
                        hashes.put(line.file, sha);
                        if (!files.containsKey(sha))
                        {
                            files.put(sha, line.file);
                            sizes.put(sha, size[0]);
                            counts.fileBytes += size[0];
                        }
                    }
                }
                final Map<String, Object> written = line.line;
                if (line.file != null && hashes.containsKey(line.file))
                {
                    @SuppressWarnings("unchecked")
                    final Map<String, Object> file = new LinkedHashMap<>((Map<String, Object>) written.get("file"));
                    file.put("sha256", hashes.get(line.file));
                    written.put("file", file);
                }
                laid.write(BackupContent.json(written));
                laid.write('\n');
            });
            lengths.add(spill.size() - start);
        }
        counts.files = files.size();
        final long total = Math.max(1, counts.fileBytes);
        long done = 0;

        // Pass 2: the sections in the order of their kind.
        final Map<String, Object> countsJson = new LinkedHashMap<>();
        countsJson.put("chats", (long) counts.chats);
        countsJson.put("messages", counts.messages);
        countsJson.put("files", (long) counts.files);
        countsJson.put("fileBytes", counts.fileBytes);
        final Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("format", BackupContent.FORMAT);
        meta.put("made", source.made());
        meta.put("client", source.client());
        meta.put("app", source.app());
        meta.put("name", source.name());
        meta.put("counts", countsJson);
        BackupContent.writeSection(out, BackupContent.META, BackupContent.json(meta));
        BackupContent.writeSection(out, BackupContent.IDENTITY, source.identity());

        // KHANDAQ (task 31, docs/AUTO-DELETE.md 8.3): and the default auto-delete timer. KHANDAQ (task 32,
        // docs/COMMUNITY-HINT.md rule 9): and Got it on the card of Khandaq Community. KHANDAQ (PRS-02): and who sees
        // that the person is online.
        final Map<String, Object> profile = profileSection(source.blocked(), source.autoDeleteDefault(),
                                                           source.communityHintSeen(), source.onlineSeenBy());
        if (profile != null)
        {
            BackupContent.writeSection(out, BackupContent.PROFILE, BackupContent.json(profile));
        }
        final byte[] avatar = source.avatar();
        if (avatar != null && avatar.length <= BackupContent.AVATAR_MAX && BackupContent.pictureKind(avatar) != null)
        {
            BackupContent.writeSection(out, BackupContent.AVATAR, avatar);
        }
        final byte[] look = source.look(choices.photos);
        if (look != null)
        {
            BackupContent.writeSection(out, BackupContent.APPEARANCE, look);
        }
        final Map<String, Object> chatLooks = source.chatLooks();
        if (!chatLooks.isEmpty())
        {
            final Map<String, Object> body = new LinkedHashMap<>();
            body.put("chats", chatLooks);
            BackupContent.writeSection(out, BackupContent.CHAT_LOOKS, BackupContent.json(body));
            if (choices.photos)
            {
                for (final String key : new java.util.TreeSet<>(chatLooks.keySet()))
                {
                    final byte[] picture = source.chatPicture(key);
                    if (picture != null && "jpeg".equals(BackupContent.pictureKind(picture))
                        && picture.length + 64 <= BackupContent.sectionMax(BackupContent.CHAT_PICTURE))
                    {
                        final byte[] keyBytes = key.getBytes(java.nio.charset.StandardCharsets.US_ASCII);
                        BackupContent.writeHead(out, BackupContent.CHAT_PICTURE, false, 64L + picture.length);
                        out.write(keyBytes);
                        out.write(picture);
                    }
                }
            }
        }
        try (InputStream back = spill.input())
        {
            final byte[] buf = new byte[65536];
            for (final long length : lengths)
            {
                BackupContent.writeHead(out, BackupContent.CHAT, false, length);
                long left = length;
                while (left > 0)
                {
                    final int n = back.read(buf, 0, (int) Math.min(buf.length, left));
                    if (n < 0)
                    {
                        throw new IOException("the chats of the backup were cut in the cache");
                    }
                    out.write(buf, 0, n);
                    left -= n;
                }
            }
        }
        for (final Map.Entry<String, FileBytes> file : files.entrySet())
        {
            final long size = sizes.get(file.getKey());
            BackupContent.writeHead(out, BackupContent.FILE, false, 32L + size);
            out.write(unhex(file.getKey()));
            final MessageDigest sha = BackupContent.sha256();
            long written = 0;
            try (InputStream in = file.getValue().open())
            {
                if (in == null)
                {
                    throw new IOException("a file went while the backup was made");
                }
                final byte[] buf = new byte[65536];
                int n;
                while (written < size && (n = in.read(buf, 0, (int) Math.min(buf.length, size - written))) > 0)
                {
                    out.write(buf, 0, n);
                    sha.update(buf, 0, n);
                    written += n;
                }
            }
            if (written != size || !BackupContent.hex(sha.digest()).equals(file.getKey()))
            {
                throw new IOException("a file changed while the backup was made");
            }
            done += size;
            if (progress != null && !progress.onProgress(done, total))
            {
                throw new IOException("cancelled");
            }
        }
        return counts;
    }

    /** The SHA-256 of a file in upper case hex and its size; null when it is not on this device. */
    private static String hash(final FileBytes file, final long[] size) throws IOException
    {
        try (InputStream in = file.open())
        {
            if (in == null)
            {
                return null;
            }
            final MessageDigest sha = BackupContent.sha256();
            final byte[] buf = new byte[65536];
            int n;
            long total = 0;
            while ((n = in.read(buf)) > 0)
            {
                sha.update(buf, 0, n);
                total += n;
            }
            size[0] = total;
            return BackupContent.hex(sha.digest());
        }
    }

    static byte[] unhex(final String hex)
    {
        final byte[] out = new byte[hex.length() / 2];
        for (int i = 0; i < out.length; i++)
        {
            out[i] = (byte) Integer.parseInt(hex.substring(2 * i, 2 * i + 2), 16);
        }
        return out;
    }
}
