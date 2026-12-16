package com.zoffcc.applications.trifa;

import androidx.annotation.Nullable;

import com.zoffcc.applications.sorm.OrmaDatabase;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Locale;

import static com.zoffcc.applications.trifa.TRIFAGlobals.VFS_PREFIX;

/**
 * KHANDAQ (docs/GROUP-PHOTO.md section 7): what this device keeps of each group's photo: the state in the table
 * GroupPhoto of the profile's database (step 10257 of the database) and the JPEG of that state alone in the
 * profile's encrypted file store, one folder a group, the file named by the state's hash. Nothing else: no older photo,
 * no sender, no count (rule 29). Its own table, not columns of GroupDB, so that the profile backup, which reads
 * GroupDB, never carries it (rule 31).
 *
 * <p>A JPEG is written whole under a name of its own and then put in its place; a state is written after its JPEG,
 * and puts away the JPEGs of every other state. A state without its JPEG is "not held yet" (rule 11).
 */
final class GroupPhotoBook
{
    static final String TABLE = "GroupPhoto";
    /** Step 10257 of the database: the table, empty. */
    static final String SCHEMA_SQL = "CREATE TABLE IF NOT EXISTS `" + TABLE + "` (`group_identifier` TEXT NOT NULL"
                                     + " PRIMARY KEY, `set_at` INTEGER NOT NULL, `size` INTEGER NOT NULL,"
                                     + " `hash` TEXT NOT NULL)";
    static final String PUT_SQL = "INSERT OR REPLACE INTO `" + TABLE
                                  + "` (`group_identifier`, `set_at`, `size`, `hash`) VALUES (?, ?, ?, ?)";
    static final String GET_SQL = "SELECT `set_at`, `size`, `hash` FROM `" + TABLE + "` WHERE `group_identifier` = ?";
    static final String DROP_SQL = "DELETE FROM `" + TABLE + "` WHERE `group_identifier` = ?";
    static final String DROP_ALL_SQL = "DELETE FROM `" + TABLE + "`";

    /** The folder of the photos of groups in the encrypted file store. */
    static final String DIR = "/datadir/groupphoto/";
    /** A group's chat id: 32 bytes, in hex. */
    static final int ID_LENGTH = 64;
    static final String JPEG = ".jpg";
    static final String PART = ".part";

    /** The files of the store: the encrypted file store of the profile, a plain folder in tests. */
    interface Files
    {
        @Nullable
        OutputStream create(String path) throws IOException;

        @Nullable
        InputStream open(String path) throws IOException;

        /** The bytes of a file, -1 when there is none. */
        long length(String path);

        boolean rename(String from, String to);

        boolean delete(String path);

        boolean mkdirs(String dir);

        /** The names in a folder, empty for none. */
        String[] list(String dir);
    }

    private final Files files;
    private final String root;

    GroupPhotoBook(final Files files, final String root)
    {
        this.files = files;
        this.root = root.endsWith("/") ? root : root + "/";
    }

    /** The store of the profile open now. */
    static GroupPhotoBook app()
    {
        return new GroupPhotoBook(VFS, VFS_PREFIX + DIR);
    }

    /**
     * A group's id as the table and the folders keep it: its chat id, exactly 64 hex characters, in lower case as
     * GroupDB keeps it; null for anything else. The store takes no other id: it is a name in a path of the VFS, so an
     * id refused leaves every call of the store reading, writing, making and deleting nothing.
     */
    @Nullable
    static String id(@Nullable final String groupId)
    {
        if (groupId == null || groupId.length() != ID_LENGTH)
        {
            return null;
        }
        for (int i = 0; i < ID_LENGTH; i++)
        {
            final char c = groupId.charAt(i);
            if (!((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F')))
            {
                return null;
            }
        }
        return groupId.toLowerCase(Locale.ROOT);
    }

    /** The group's folder, or null for an id the store does not take. */
    @Nullable
    String folder(@Nullable final String groupId)
    {
        final String id = id(groupId);
        return id == null ? null : root + id + "/";
    }

    static String fileName(final GroupPhotoRules.State state)
    {
        return state.hashHex() + JPEG;
    }

    // ---- the state ----

    @Nullable
    GroupPhotoRules.State state(final String groupId)
    {
        final String id = id(groupId);
        if (id == null)
        {
            return null;
        }
        for (final Object[] row : OrmaDatabase.run_query_rows_with_args(GET_SQL, 3, id))
        {
            if (row[0] instanceof Number && row[1] instanceof Number && row[2] instanceof String)
            {
                final String hex = (String) row[2];
                if (hex.length() != 2 * GroupPhotoRules.HASH_SIZE)
                {
                    return null;
                }
                return new GroupPhotoRules.State(((Number) row[0]).longValue(), ((Number) row[1]).intValue(),
                                                 unhex(hex));
            }
        }
        return null;
    }

    /** Holds the state, and puts away the JPEGs of every other state (rule 14). False when it was not written. */
    boolean put(final String groupId, final GroupPhotoRules.State state)
    {
        final String id = id(groupId);
        if (id == null)
        {
            return false;
        }
        final boolean written = OrmaDatabase.run_update_with_args(PUT_SQL, id, state.setAt, (long) state.size,
                                                                  state.hashHex()) > 0;
        if (written)
        {
            keepOnly(root + id + "/", state.hasPhoto() ? fileName(state) : null);
        }
        return written;
    }

    // ---- the JPEG ----

    /** Whether the JPEG of the state is here, whole. */
    boolean hasJpeg(final String groupId, @Nullable final GroupPhotoRules.State state)
    {
        final String folder = folder(groupId);
        return folder != null && state != null && state.hasPhoto()
               && files.length(folder + fileName(state)) == state.size;
    }

    /** The JPEG of the state, or null when it is not here whole. */
    @Nullable
    byte[] jpeg(final String groupId, @Nullable final GroupPhotoRules.State state)
    {
        if (!hasJpeg(groupId, state))
        {
            return null;
        }
        final byte[] bytes = new byte[state.size];
        try (InputStream in = files.open(folder(groupId) + fileName(state)))
        {
            if (in == null)
            {
                return null;
            }
            int done = 0;
            while (done < bytes.length)
            {
                final int n = in.read(bytes, done, bytes.length - done);
                if (n < 0)
                {
                    return null;
                }
                done += n;
            }
            return state.hashIs(GroupPhotoRules.sha256(bytes)) ? bytes : null;
        }
        catch (Exception e)
        {
            return null;
        }
    }

    /** Writes the JPEG of a state whole, then puts it in its place. False when it is not there. */
    boolean putJpeg(final String groupId, final GroupPhotoRules.State state, final byte[] jpeg)
    {
        final String folder = folder(groupId);
        if (folder == null || !state.hasPhoto() || jpeg.length != state.size
            || !state.hashIs(GroupPhotoRules.sha256(jpeg)))
        {
            return false;
        }
        final String part = folder + state.hashHex() + PART;
        final String target = folder + fileName(state);
        files.mkdirs(folder);
        files.delete(part);
        try (OutputStream out = files.create(part))
        {
            if (out == null)
            {
                return false;
            }
            out.write(jpeg);
        }
        catch (Exception e)
        {
            files.delete(part);
            return false;
        }
        if (files.length(part) != jpeg.length)
        {
            files.delete(part);
            return false;
        }
        files.delete(target);
        if (!files.rename(part, target))
        {
            files.delete(part);
            return false;
        }
        return files.length(target) == jpeg.length;
    }

    /** Deletes the JPEG of a state (one this device cannot decode, rule 24). */
    void dropJpeg(final String groupId, final GroupPhotoRules.State state)
    {
        final String folder = folder(groupId);
        if (folder != null && state.hasPhoto())
        {
            files.delete(folder + fileName(state));
        }
    }

    /** Every file of a group's folder under the root but the one named, and the folder when it is left empty. */
    private void keepOnly(final String folder, @Nullable final String keep)
    {
        boolean kept = false;
        for (final String name : files.list(folder))
        {
            if (name.equals(keep))
            {
                kept = true;
            }
            else
            {
                files.delete(folder + name);
            }
        }
        if (!kept)
        {
            files.delete(folder);
        }
    }

    // ---- gone ----

    /** The group went from this device: its state and its JPEG go (rule 30). */
    void forget(final String groupId)
    {
        final String id = id(groupId);
        if (id == null)
        {
            return;
        }
        OrmaDatabase.run_update_with_args(DROP_SQL, id);
        keepOnly(root + id + "/", null);
    }

    /** Every group went: a profile was imported over this one. */
    void forgetAll()
    {
        OrmaDatabase.run_update_with_args(DROP_ALL_SQL);
        // The names the root lists are its own entries, one level down: every one goes, whatever its name.
        for (final String group : files.list(root))
        {
            keepOnly(root + group + "/", null);
        }
        files.delete(root);
    }

    static byte[] unhex(final String s)
    {
        final byte[] b = new byte[s.length() / 2];
        for (int i = 0; i < b.length; i++)
        {
            b[i] = (byte) Integer.parseInt(s.substring(2 * i, 2 * i + 2), 16);
        }
        return b;
    }

    /** The profile's encrypted file store (MainActivity.VFS_ENCRYPT is always on). */
    static final Files VFS = new Files()
    {
        @Override
        public OutputStream create(final String path) throws IOException
        {
            return new info.guardianproject.iocipher.FileOutputStream(new info.guardianproject.iocipher.File(path));
        }

        @Override
        public InputStream open(final String path) throws IOException
        {
            return new info.guardianproject.iocipher.FileInputStream(new info.guardianproject.iocipher.File(path));
        }

        @Override
        public long length(final String path)
        {
            try
            {
                final info.guardianproject.iocipher.File f = new info.guardianproject.iocipher.File(path);
                return f.exists() ? f.length() : -1L;
            }
            catch (Throwable e)
            {
                return -1L;
            }
        }

        @Override
        public boolean rename(final String from, final String to)
        {
            try
            {
                return new info.guardianproject.iocipher.File(from).renameTo(
                        new info.guardianproject.iocipher.File(to));
            }
            catch (Throwable e)
            {
                return false;
            }
        }

        @Override
        public boolean delete(final String path)
        {
            try
            {
                return new info.guardianproject.iocipher.File(path).delete();
            }
            catch (Throwable e)
            {
                return false;
            }
        }

        @Override
        public boolean mkdirs(final String dir)
        {
            try
            {
                final info.guardianproject.iocipher.File f = new info.guardianproject.iocipher.File(dir);
                return f.isDirectory() || f.mkdirs();
            }
            catch (Throwable e)
            {
                return false;
            }
        }

        @Override
        public String[] list(final String dir)
        {
            try
            {
                final String[] names = new info.guardianproject.iocipher.File(dir).list();
                return names == null ? new String[0] : names;
            }
            catch (Throwable e)
            {
                return new String[0];
            }
        }
    };
}
