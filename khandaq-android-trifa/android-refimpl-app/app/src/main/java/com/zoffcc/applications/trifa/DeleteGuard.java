package com.zoffcc.applications.trifa;

import android.content.Context;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;

import java.io.File;
import java.io.IOException;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Deque;
import java.util.List;
import java.util.Locale;

/**
 * KHANDAQ (22.12.2026): the one gate of every delete that goes through a folder. Such a delete goes only inside the
 * app's own folders on this device: its data folder (files, cache, no_backup, databases, shared_prefs, app_*), every
 * external files folder and every external cache folder. It never takes an empty name, a relative one, a root of the
 * file system or one of those folders itself, and it never goes through a link: a link (or a junction on a computer)
 * goes as itself, and what it points to stays. A name is judged where it really leads, every link on the way to it
 * resolved, and a link to delete where it lies. A refusal is written to the log, nothing of it goes, and the delete
 * returns; it never throws.
 * <p>
 * Why: a unit test of the start ran the cleanup of the temporary files while the name of their folder was still empty
 * (MainActivity.SD_CARD_TMP_DIR before the start makes the folders), and "" + "/" was the root of the computer's
 * disk. The cleanup deleted from there, folder after folder, until the test ended.
 */
final class DeleteGuard
{
    private static final String TAG = "trifa.DeleteGuard";

    /** The application's context, from MainApplication.attachBaseContext: where the folders of the app are. */
    @Nullable
    private static volatile Context app = null;

    /** In a unit test only: folders that count as the app's own besides those of a context (OwnFolders). */
    @VisibleForTesting
    @Nullable
    static volatile List<File> testRoots = null;

    /** Takes one entry away: a file, a link as itself, an empty folder. A unit test puts its own here. */
    @VisibleForTesting
    interface Remover
    {
        void remove(@NonNull Path entry) throws IOException;
    }

    @VisibleForTesting
    @NonNull
    static volatile Remover remover = Files::deleteIfExists;

    /** What a delete leaves: a file it keeps stays, with every folder on the way to it. */
    interface Keep
    {
        boolean keeps(@NonNull File file);
    }

    /** What one delete did. */
    private static final class Tally
    {
        /** A file Keep keeps stayed. */
        boolean kept = false;
        /** Something that was to go stayed. */
        boolean failed = false;
    }

    private DeleteGuard()
    {
    }

    /** The application's context, at the start of the process, before any provider, receiver or screen runs. */
    static void know(@Nullable final Context context)
    {
        app = context;
    }

    @VisibleForTesting
    @Nullable
    static Context known()
    {
        return app;
    }

    // ---- the rule, on names only ----

    /**
     * Why {@code path} may not be deleted, or null when it may: it lies inside one of {@code roots} and is neither one
     * of them nor above one. Names only: either separator, "." and ".." taken as they read. The caller gives real
     * names (DeleteGuard.real), so that a link on the way is resolved already.
     */
    @Nullable
    static String refusal(@Nullable final String path, @Nullable final Collection<String> roots)
    {
        if ((path == null) || path.trim().isEmpty())
        {
            return "an empty name";
        }
        final String target = normal(path);
        if (target == null)
        {
            return "not a full path";
        }
        if (isTop(target))
        {
            return "a root of the file system";
        }
        boolean own = false;
        if (roots != null)
        {
            for (final String root : roots)
            {
                final String folder = (root == null) ? null : normal(root);
                if ((folder == null) || isTop(folder))
                {
                    continue;
                }
                if (target.equals(folder))
                {
                    own = true;
                }
                else if (target.startsWith(folder + "/"))
                {
                    return null;
                }
            }
        }
        return own ? "a folder of the app itself" : "outside the app's folders";
    }

    /**
     * The name with '/' between its parts, without "." or "..", and without '/' at its end but for a root: "/", "//"
     * (a network name on a computer) or a drive as "C:/". Null when it is not a full name, or ".." goes above its root.
     */
    @Nullable
    static String normal(@NonNull final String path)
    {
        final String name = path.trim().replace('\\', '/');
        final String top;
        if (name.startsWith("//"))
        {
            top = "//";
        }
        else if (name.startsWith("/"))
        {
            top = "/";
        }
        else if ((name.length() >= 3) && Character.isLetter(name.charAt(0)) && (name.charAt(1) == ':')
                 && (name.charAt(2) == '/'))
        {
            top = name.substring(0, 3).toUpperCase(Locale.ROOT);
        }
        else
        {
            return null;
        }
        final List<String> parts = new ArrayList<>();
        for (final String part : name.substring(top.length()).split("/"))
        {
            if (part.isEmpty() || part.equals("."))
            {
                continue;
            }
            if (part.equals(".."))
            {
                if (parts.isEmpty())
                {
                    return null;
                }
                parts.remove(parts.size() - 1);
                continue;
            }
            parts.add(part);
        }
        final StringBuilder out = new StringBuilder(top);
        for (int i = 0; i < parts.size(); i++)
        {
            out.append(i == 0 ? "" : "/").append(parts.get(i));
        }
        return out.toString();
    }

    private static boolean isTop(@NonNull final String normal)
    {
        return normal.equals("/") || normal.equals("//") || ((normal.length() == 3) && normal.endsWith(":/"));
    }

    // ---- the folders of the app ----

    /**
     * The app's own folders, as they really are: those of {@code context}, else of the application; a second space's
     * context gives the device's (Spaces.unwrapped), whose folders hold every space's.
     */
    @NonNull
    static List<String> roots(@Nullable final Context context)
    {
        final List<String> roots = new ArrayList<>();
        final List<File> forTest = testRoots;
        if (forTest != null)
        {
            for (final File folder : forTest)
            {
                add(roots, folder);
            }
        }
        final Context from = (context != null) ? context : app;
        if (from != null)
        {
            try
            {
                final Context device = Spaces.unwrapped(from);
                add(roots, device.getDataDir());
                for (final File folder : device.getExternalFilesDirs(null))
                {
                    add(roots, folder);
                }
                for (final File folder : device.getExternalCacheDirs())
                {
                    add(roots, folder);
                }
            }
            catch (RuntimeException e)
            {
                Log.w(TAG, "roots: " + e.getClass().getSimpleName());
            }
        }
        return roots;
    }

    private static void add(@NonNull final List<String> roots, @Nullable final File folder)
    {
        final String name = ((folder == null) || !folder.isAbsolute()) ? null : real(folder);
        if (name != null)
        {
            roots.add(name);
        }
    }

    /**
     * The name of {@code file} as it really is, or null when it cannot be read: every link and junction on the way to
     * the part of it that is there resolved (Path.toRealPath; getCanonicalPath leaves a link or a junction as it is on
     * a computer with Windows), the rest as it is written.
     */
    @VisibleForTesting
    @Nullable
    static String real(@NonNull final File file)
    {
        try
        {
            Path at = file.toPath();
            final Deque<String> rest = new ArrayDeque<>();
            while (at != null)
            {
                try
                {
                    Path real = at.toRealPath();
                    for (final String name : rest)
                    {
                        real = real.resolve(name);
                    }
                    return real.toString();
                }
                catch (NoSuchFileException e)
                {
                    final Path name = at.getFileName();
                    if (name == null)
                    {
                        return null;
                    }
                    rest.addFirst(name.toString());
                    at = at.getParent();
                }
            }
            return null;
        }
        catch (IOException | SecurityException | InvalidPathException e)
        {
            return null;
        }
    }

    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, H1c): in the encrypted store, a delete inside the folder of the files of the
     * chats (TRIFAGlobals.VFS_FILE_DIR), never that folder itself nor a name with ".." in it, for what an import left
     * there (ImportLeftovers, the one that asks). Whether it may go into {@code path}; a refusal is written to the log.
     */
    static boolean allowsInChatFiles(@Nullable final String path)
    {
        final String files = TRIFAGlobals.VFS_PREFIX + TRIFAGlobals.VFS_FILE_DIR;
        final String reason = goesUp(path) ? "a name that goes up" : refusal(path, Collections.singletonList(files));
        if (reason != null)
        {
            Log.w(TAG, "refused in the files of the chats: " + reason, new Throwable());
        }
        return reason == null;
    }

    /** Whether a part of the name is "..", whichever the separator. */
    private static boolean goesUp(@Nullable final String path)
    {
        if (path != null)
        {
            for (final String part : path.replace('\\', '/').split("/"))
            {
                if (part.equals(".."))
                {
                    return true;
                }
            }
        }
        return false;
    }

    // ---- the deletes ----

    /** Whether a delete may go into {@code target}, where it really leads; a refusal is written to the log. */
    static boolean allows(@Nullable final Context context, @Nullable final File target)
    {
        return check(context, target, false) == null;
    }

    /**
     * The file or folder at {@code target} goes, with all a folder holds, through no link. True when nothing of it is
     * left; false when the guard refused it or something in it stayed.
     */
    static boolean deleteTree(@Nullable final Context context, @Nullable final File target)
    {
        if (check(context, target, true) != null)
        {
            return false;
        }
        final Tally tally = new Tally();
        deleteEntry(target.toPath(), null, tally);
        return !tally.failed;
    }

    /**
     * What the folder holds goes, through no link, but for the files {@code keep} keeps (none when null) and the
     * folders on the way to them; the folder stays. True when it kept a file. Nothing goes when the guard refused the
     * folder or it is a link.
     */
    static boolean emptyFolder(@Nullable final Context context, @Nullable final File folder, @Nullable final Keep keep)
    {
        if (check(context, folder, false) != null)
        {
            return false;
        }
        final Path dir = folder.toPath();
        try
        {
            if (!isFolder(Files.readAttributes(dir, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS)))
            {
                Log.w(TAG, "refused: not a folder of its own (a link or a file)", new Throwable());
                return false;
            }
        }
        catch (IOException | SecurityException e)
        {
            // Not there: nothing to empty.
            return false;
        }
        final Tally tally = new Tally();
        deleteInside(dir, keep, tally);
        return tally.kept;
    }

    /**
     * In the encrypted store (IOCipher), whose names are its own and hold no link: a delete goes only inside the
     * folder of its temporary files (TRIFAGlobals.VFS_TMP_FILE_DIR and what is under it), never into the files of the
     * chats beside it. Whether it may go into {@code path}; a refusal is written to the log.
     */
    static boolean allowsInStore(@Nullable final String path)
    {
        final String temporary = TRIFAGlobals.VFS_PREFIX + TRIFAGlobals.VFS_TMP_FILE_DIR;
        final String target = (path == null) ? null : normal(path);
        // The folder of the temporary files itself is what the cleanup empties.
        final String reason = ((target != null) && target.equals(normal(temporary)))
                              ? null : refusal(path, Collections.singletonList(temporary));
        if (reason != null)
        {
            Log.w(TAG, "refused in the store: " + reason, new Throwable());
        }
        return reason == null;
    }

    /**
     * Why the guard refuses {@code target}, written to the log, or null. A delete of the entry itself ({@code itself}:
     * a link goes as itself) judges it by the folder it lies in; a delete that goes into it, by where it leads.
     */
    @Nullable
    private static String check(@Nullable final Context context, @Nullable final File target, final boolean itself)
    {
        final String reason;
        if ((target == null) || target.getPath().trim().isEmpty())
        {
            reason = "an empty name";
        }
        else if (!target.isAbsolute())
        {
            reason = "not a full path";
        }
        else
        {
            final File parent = itself ? target.getParentFile() : null;
            final String folder = (parent == null) ? null : real(parent);
            final String name;
            if (parent == null)
            {
                name = real(target);
            }
            else
            {
                name = (folder == null) ? null : new File(folder, target.getName()).getPath();
            }
            reason = (name == null) ? "its name could not be read" : refusal(name, roots(context));
        }
        if (reason != null)
        {
            // No name in the log: it may name a file. The trace says which delete it was.
            Log.w(TAG, "refused: " + reason, new Throwable());
        }
        return reason;
    }

    private static boolean isFolder(@NonNull final BasicFileAttributes a)
    {
        // A junction on a computer is a folder that is "other" too: it goes as itself, as a link does.
        return a.isDirectory() && !a.isSymbolicLink() && !a.isOther();
    }

    /** What the real folder {@code dir} holds goes, through no link, but for what keep keeps. */
    private static void deleteInside(@NonNull final Path dir, @Nullable final Keep keep, @NonNull final Tally tally)
    {
        final List<Path> entries = new ArrayList<>();
        try (DirectoryStream<Path> inside = Files.newDirectoryStream(dir))
        {
            for (final Path each : inside)
            {
                entries.add(each);
            }
        }
        catch (IOException | DirectoryIteratorException | SecurityException e)
        {
            tally.failed = true;
            return;
        }
        for (final Path each : entries)
        {
            deleteEntry(each, keep, tally);
        }
    }

    /** One entry: a real folder is emptied first; a link, a file or anything else goes as itself. */
    private static void deleteEntry(@NonNull final Path entry, @Nullable final Keep keep, @NonNull final Tally tally)
    {
        final BasicFileAttributes a;
        try
        {
            a = Files.readAttributes(entry, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        }
        catch (NoSuchFileException e)
        {
            return;
        }
        catch (IOException | SecurityException e)
        {
            tally.failed = true;
            return;
        }
        if (isFolder(a))
        {
            final Tally below = new Tally();
            deleteInside(entry, keep, below);
            tally.failed |= below.failed;
            if (below.kept)
            {
                tally.kept = true;
                return;
            }
        }
        else if ((keep != null) && a.isRegularFile() && keep.keeps(entry.toFile()))
        {
            tally.kept = true;
            return;
        }
        try
        {
            remover.remove(entry);
        }
        catch (IOException | SecurityException e)
        {
            tally.failed = true;
        }
    }
}
