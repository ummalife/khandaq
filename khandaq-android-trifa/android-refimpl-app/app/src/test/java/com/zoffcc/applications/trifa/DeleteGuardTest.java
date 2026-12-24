package com.zoffcc.applications.trifa;

import android.app.Application;

import androidx.test.core.app.ApplicationProvider;

import org.junit.Assume;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLog;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (22.12.2026): DeleteGuard, the one gate of every delete that goes through a folder. On names: an empty one,
 * a relative one, a root of the file system, a folder of the app itself and anything outside the app's folders are
 * refused. The deletes go inside the folder of the test only and through no link: a link or a junction goes as itself,
 * what it points to stays. With an empty name or a root nothing is touched: the remover of those tests fails at once if
 * it is asked for anything. And no method of the app that lists a folder and deletes goes around the guard, and every
 * test that runs such a delete has the folders of OwnFolders.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class DeleteGuardTest
{
    private static final String PHONE = "/data/user/0/com.khandaq.messenger";
    private static final String COMPUTER = "C:\\Users\\someone\\AppData\\Local\\Temp\\junit1";
    private static final String EXTERNAL = "/storage/emulated/0/Android/data/com.khandaq.messenger/files";
    private static final List<String> ROOTS = Arrays.asList(PHONE, COMPUTER, EXTERNAL);

    @Rule
    public final OwnFolders own = new OwnFolders();

    // ---- the rule, on names ----

    @Test
    public void an_empty_name_a_root_of_the_disk_and_a_path_outside_the_app_are_refused()
    {
        for (final String path : new String[]{null, "", "  ", "/", "//", "\\", "C:\\", "c:/", "C:", "tmpdir/",
                                              "/tmpdir/", "/clipboard", "C:\\Windows", "C:\\Users\\someone",
                                              "/data/user/0", "/storage/emulated/0/DCIM", "/../..", "C:\\.."})
        {
            assertNotNull(path, DeleteGuard.refusal(path, ROOTS));
        }
        assertEquals("an empty name", DeleteGuard.refusal("", ROOTS));
        assertEquals("a root of the file system", DeleteGuard.refusal("/", ROOTS));
        assertEquals("a root of the file system", DeleteGuard.refusal("C:\\", ROOTS));
        assertEquals("outside the app's folders", DeleteGuard.refusal("/etc", ROOTS));
        assertEquals("not a full path", DeleteGuard.refusal("tmpdir/", ROOTS));
    }

    @Test
    public void inside_a_folder_of_the_app_a_delete_may_go()
    {
        assertNull(DeleteGuard.refusal(PHONE + "/cache/backup-spill", ROOTS));
        assertNull(DeleteGuard.refusal(PHONE + "//app_dbs/./main.db/", ROOTS));
        assertNull(DeleteGuard.refusal(EXTERNAL + "/tmpdir//", ROOTS));
        assertNull(DeleteGuard.refusal(COMPUTER + "\\external\\tmpdir\\", ROOTS));
        assertNull("the letter of a drive in either case", DeleteGuard.refusal("c:/Users/someone/AppData/Local/Temp"
                                                                                 + "/junit1/files", ROOTS));
    }

    @Test
    public void a_folder_of_the_app_itself_and_a_way_out_of_it_are_refused()
    {
        assertEquals("a folder of the app itself", DeleteGuard.refusal(PHONE, ROOTS));
        assertEquals("a folder of the app itself", DeleteGuard.refusal(PHONE + "/", ROOTS));
        assertEquals("a folder of the app itself", DeleteGuard.refusal(PHONE + "/cache/..", ROOTS));
        assertNotNull(DeleteGuard.refusal(PHONE + "/../com.other.app", ROOTS));
        assertNotNull(DeleteGuard.refusal(PHONE + "/cache/../../com.other.app/files", ROOTS));
        assertNotNull("a name that only begins as the folder's", DeleteGuard.refusal(PHONE + "x/cache", ROOTS));
        assertNotNull(DeleteGuard.refusal(COMPUTER + "\\..\\junit2", ROOTS));
    }

    @Test
    public void no_folder_counts_when_none_is_known_or_it_is_empty_or_a_root()
    {
        assertNotNull(DeleteGuard.refusal(PHONE + "/cache", null));
        assertNotNull(DeleteGuard.refusal(PHONE + "/cache", Collections.<String>emptyList()));
        assertNotNull(DeleteGuard.refusal("/etc/hosts", Arrays.asList(null, "", "  ", "/", "//", "relative")));
        assertNotNull(DeleteGuard.refusal("C:\\Windows\\Temp", Arrays.asList("C:\\", "c:/", "\\", "C:")));
    }

    // ---- the deletes, inside the folder of the test only ----

    @Test
    public void a_tree_in_the_folder_of_the_test_goes_whole() throws IOException
    {
        final File tree = tree(new File(own.getRoot(), "tree"));
        assertTrue(DeleteGuard.deleteTree(null, tree));
        assertFalse(tree.exists());
        assertTrue("nothing missing is a delete done", DeleteGuard.deleteTree(null, tree));
        assertTrue(own.getRoot().isDirectory());
        assertEquals(0, refusals());
    }

    @Test
    public void a_link_inside_goes_as_itself_and_what_it_points_to_stays() throws IOException
    {
        final Path outside = Files.createTempDirectory("khandaq-guard-outside");
        try
        {
            final File theirs = touch(new File(outside.toFile(), "theirs.txt"));
            final File folder = tree(new File(own.getRoot(), "with-link"));
            final Path link = new File(folder, "link").toPath();
            try
            {
                Files.createSymbolicLink(link, outside);
            }
            catch (IOException | UnsupportedOperationException | SecurityException e)
            {
                Assume.assumeNoException("no symbolic link here", e);
            }
            assertTrue(DeleteGuard.deleteTree(null, folder));
            assertFalse(folder.exists());
            assertTrue("what the link pointed to went", theirs.isFile());

            final File other = tree(new File(own.getRoot(), "emptied"));
            Files.createSymbolicLink(new File(other, "link").toPath(), outside);
            DeleteGuard.emptyFolder(null, other, null);
            assertArrayEquals(new String[0], other.list());
            assertTrue(theirs.isFile());
        }
        finally
        {
            removeOutside(outside);
        }
    }

    @Test
    public void a_junction_inside_goes_as_itself_and_what_it_points_to_stays() throws Exception
    {
        Assume.assumeTrue("junctions are of Windows", File.separatorChar == '\\');
        final Path outside = Files.createTempDirectory("khandaq-guard-junction");
        try
        {
            final File theirs = touch(new File(outside.toFile(), "theirs.txt"));
            final File folder = tree(new File(own.getRoot(), "with-junction"));
            final File junction = new File(folder, "junction");
            junction(junction, outside);
            assertTrue("the junction shows what it points to", new File(junction, "theirs.txt").isFile());

            assertTrue(DeleteGuard.deleteTree(null, folder));
            assertFalse(folder.exists());
            assertTrue("what the junction pointed to went", theirs.isFile());
        }
        finally
        {
            removeOutside(outside);
        }
    }

    /**
     * A name is judged where it really leads: a way through a link (a junction on Windows, which getCanonicalPath
     * leaves as it is) to a folder outside is refused. A link to delete is judged where it lies: inside, it goes as
     * itself and what it points to stays; outside, it stays, though it points inside.
     */
    @Test
    public void a_way_through_a_link_is_judged_where_it_leads_and_a_link_itself_where_it_lies() throws Exception
    {
        final Path outside = Files.createTempDirectory("khandaq-guard-through");
        try
        {
            final File theirs = touch(new File(outside.toFile(), "theirs.txt"));
            final File link = new File(own.getRoot(), "link");
            linkTo(link, outside);
            assertTrue("the link shows what it points to", new File(link, "theirs.txt").isFile());

            nothingAsked();
            assertFalse(DeleteGuard.deleteTree(null, new File(link, "theirs.txt")));
            assertFalse(DeleteGuard.emptyFolder(null, link, null));
            assertFalse(DeleteGuard.allows(null, link));
            assertFalse(DeleteGuard.allows(null, new File(link, "theirs.txt")));
            assertEquals(4, refusals());

            final File mine = tree(new File(own.getRoot(), "mine"));
            final File back = new File(outside.toFile(), "back");
            linkTo(back, mine.toPath());
            assertFalse("a link outside goes nowhere", DeleteGuard.deleteTree(null, back));
            assertTrue(Files.exists(back.toPath(), LinkOption.NOFOLLOW_LINKS));
            assertTrue(new File(mine, "a.txt").isFile());
            assertEquals(5, refusals());

            DeleteGuard.remover = own::removeInside;
            assertTrue("a link inside goes as itself", DeleteGuard.deleteTree(null, link));
            assertFalse(Files.exists(link.toPath(), LinkOption.NOFOLLOW_LINKS));
            assertTrue("what it pointed to stays", theirs.isFile());
            assertEquals(5, refusals());
        }
        finally
        {
            removeOutside(outside);
        }
    }

    @Test
    public void with_an_empty_name_or_a_root_of_the_disk_nothing_is_touched()
    {
        nothingAsked();
        for (final File file : new File[]{null, new File(""), new File("/"), new File("\\"), new File("C:\\"),
                                          new File(File.listRoots()[0].getPath())})
        {
            assertFalse(String.valueOf(file), DeleteGuard.deleteTree(null, file));
            assertFalse(String.valueOf(file), DeleteGuard.emptyFolder(null, file, null));
            assertFalse(String.valueOf(file), DeleteGuard.allows(null, file));
        }
        assertEquals(18, refusals());
    }

    @Test
    public void a_folder_outside_the_app_stays_whole() throws IOException
    {
        final Path outside = Files.createTempDirectory("khandaq-guard-elsewhere");
        try
        {
            final File theirs = touch(new File(outside.toFile(), "theirs.txt"));
            nothingAsked();
            assertFalse(DeleteGuard.deleteTree(null, outside.toFile()));
            assertFalse(DeleteGuard.emptyFolder(null, outside.toFile(), null));
            assertFalse("the folder of the test itself", DeleteGuard.emptyFolder(null, own.getRoot(), null));
            assertFalse("a way out of it", DeleteGuard.deleteTree(null, new File(own.getRoot(), "..")));
            assertTrue(theirs.isFile());
            assertEquals(4, refusals());
        }
        finally
        {
            removeOutside(outside);
        }
    }

    @Test
    public void emptying_keeps_the_folder_and_each_file_kept_with_the_folders_on_its_way() throws IOException
    {
        final File folder = tree(new File(own.getRoot(), "temp"));
        final File kept = touch(new File(new File(new File(folder, "KEY"), "41"), "photo.jpg"));
        final File gone = touch(new File(new File(new File(folder, "KEY"), "42"), "photo.jpg"));
        assertTrue(DeleteGuard.emptyFolder(null, folder, file -> file.getName().equals("photo.jpg")
                                                                 && file.getParentFile().getName().equals("41")));
        assertTrue(kept.isFile());
        assertFalse(gone.getParentFile().exists());
        assertFalse(new File(folder, "a.txt").exists());
        assertFalse(new File(folder, "sub").exists());
        assertFalse("nothing kept", DeleteGuard.emptyFolder(null, folder, null));
        assertTrue(folder.isDirectory());
        assertArrayEquals(new String[0], folder.list());
        assertEquals(0, refusals());
    }

    @Test
    public void in_the_encrypted_store_only_its_folder_of_temporary_files_is_emptied()
    {
        assertTrue(DeleteGuard.allowsInStore(TRIFAGlobals.VFS_PREFIX + TRIFAGlobals.VFS_TMP_FILE_DIR + "/"));
        assertTrue(DeleteGuard.allowsInStore("/tempdir/files/KEY/41"));
        assertEquals(0, refusals());
        for (final String path : new String[]{null, "", "/", "/tempdir", "/datadir/files/",
                                              "/tempdir/files/../../datadir", "tempdir/files/"})
        {
            assertFalse(String.valueOf(path), DeleteGuard.allowsInStore(path));
        }
        assertEquals(7, refusals());
    }

    /**
     * A test without OwnFolders that reaches a delete of the app (through a screen or a service it starts) deletes only
     * in the folders of Robolectric's application, and those lie in the temporary folder of the JVM: nowhere else on
     * the computer that runs the tests.
     */
    @Test
    public void under_robolectric_the_folders_of_the_app_lie_in_the_temporary_folder_of_the_jvm()
    {
        DeleteGuard.testRoots = null;
        final String temp = DeleteGuard.normal(DeleteGuard.real(new File(System.getProperty("java.io.tmpdir"))
                                                                         .getAbsoluteFile()));
        assertTrue(temp, (temp != null) && (temp.length() > 3));
        final List<String> roots = DeleteGuard.roots(ApplicationProvider.getApplicationContext());
        assertTrue(roots.toString(), roots.size() >= 3);
        for (final String root : roots)
        {
            assertTrue(root + " in " + temp, DeleteGuard.normal(root).startsWith(temp + "/"));
        }
    }

    // ---- the locks ----

    /** A method that lists a folder and deletes, on master each of the 14 below; on this branch each asks the guard. */
    @Test
    public void every_method_of_the_app_that_lists_a_folder_and_deletes_asks_the_guard() throws IOException
    {
        final Pattern lists = Pattern.compile("\\.listFiles\\(|\\.list\\(\\)|newDirectoryStream\\(|Files\\.walk\\("
                                              + "|walkFileTree\\(|Files\\.list\\(");
        final Pattern deletes = Pattern.compile("\\.delete\\(\\)|deleteIfExists\\(|Files\\.delete\\(");
        final List<String> around = new ArrayList<>();
        final List<String> asking = new ArrayList<>();
        for (final Path source : sources("src/main/java"))
        {
            for (final String[] method : methods(strip(read(source))))
            {
                if (lists.matcher(method[1]).find() && deletes.matcher(method[1]).find())
                {
                    final String name = source.getFileName() + " " + method[0];
                    (method[1].contains("DeleteGuard.") ? asking : around).add(name);
                }
            }
        }
        assertEquals("around the guard", Collections.<String>emptyList(), around);
        // The scan sees them, so it would see a new one.
        assertTrue(asking.toString(), asking.containsAll(Arrays.asList(
                "BackupSpill.java sweep", "CrashReportFiles.java dropReports", "HelperGeneric.java clearCache",
                "HelperGeneric.java vfs_deleteFilesAndFilesSubDirectories_vfs", "ProfileRestore.java discard")));
        for (final String recursive : new String[]{"AirPhotoCopy.java", "AppLockHelper.java", "DbSecretKeyStorage.java",
                                                   "ExportActivity.java", "HelperGeneric.java", "KqPhotoFolder.java",
                                                   "MyGlideModule.java"})
        {
            assertTrue(recursive, read(Paths.get("src/main/java/com/zoffcc/applications/trifa", recursive))
                    .contains("DeleteGuard."));
        }
    }

    /**
     * A test that runs a delete of the app has the folders of OwnFolders, never the app's own static ones; so does one
     * that runs the start by itself, which empties the folder of temporary files (ToxStart.alone, or the command of the
     * service that asks for it).
     */
    @Test
    public void every_test_that_runs_a_delete_of_the_app_has_its_own_folders() throws IOException
    {
        final Pattern runs = Pattern.compile("vfs_deleteFilesAndFilesSubDirectories_(real|vfs)\\(|cleanup_temp_dirs\\("
                                             + "|HelperGeneric\\.clearCache\\(|AirPhotoCopy\\.(write|copy)\\("
                                             + "|AppLockHelper\\.(deleteTree|eraseLock|beginErase|finishErase"
                                             + "|eraseEverything)\\(|wipeUserProfile\\(|finishPendingWipe\\("
                                             + "|SpaceKeeper\\.(eraseAll"
                                             + "|emptyTemporary|atStart)\\(|sweep_full_export_dir\\("
                                             + "|export_all_files\\(|removeOldDiskCache\\(|BackupSpill\\.sweep\\("
                                             + "|dropReports\\(|ProfileRestore\\.discard\\(|new KqPhotoFolder\\("
                                             + "|KqPhotoFolder\\.of\\(|ToxStart\\.alone\\("
                                             + "|setAction\\(ToxStart\\.ACTION_ALONE\\)");
        final List<String> without = new ArrayList<>();
        for (final Path source : sources("src/test/java"))
        {
            final String code = strip(read(source));
            if (runs.matcher(code).find() && !code.contains("OwnFolders"))
            {
                without.add(source.getFileName().toString());
            }
        }
        assertEquals(Collections.<String>emptyList(), without);
    }

    // ---- helpers ----

    /** A remover that fails the test if it is asked for anything at all. */
    private static void nothingAsked()
    {
        DeleteGuard.remover = entry -> {
            throw new AssertionError("asked to delete " + entry);
        };
    }

    private static int refusals()
    {
        return ShadowLog.getLogsForTag("trifa.DeleteGuard").size();
    }

    static File touch(final File file) throws IOException
    {
        final File parent = file.getParentFile();
        assertTrue(parent.isDirectory() || parent.mkdirs());
        Files.write(file.toPath(), file.getName().getBytes(StandardCharsets.UTF_8));
        return file;
    }

    /** A folder with a file, and a folder in it with another. */
    static File tree(final File folder) throws IOException
    {
        touch(new File(folder, "a.txt"));
        touch(new File(new File(folder, "sub"), "b.txt"));
        return folder;
    }

    /** A junction at {@code at} to the folder {@code to}; the test is left out where none can be made. */
    private static void junction(final File at, final Path to) throws Exception
    {
        final Process made = new ProcessBuilder("cmd", "/c", "mklink", "/J", at.getAbsolutePath(), to.toString())
                .redirectErrorStream(true).start();
        Assume.assumeTrue("mklink did not finish", made.waitFor(30, TimeUnit.SECONDS));
        Assume.assumeTrue("no junction made", (made.exitValue() == 0) && at.isDirectory());
    }

    /** A link at {@code at} to the folder {@code to}: a junction on Windows, else a symbolic link if one can be. */
    private static void linkTo(final File at, final Path to) throws Exception
    {
        if (File.separatorChar == '\\')
        {
            junction(at, to);
            return;
        }
        try
        {
            Files.createSymbolicLink(at.toPath(), to);
        }
        catch (IOException | UnsupportedOperationException | SecurityException e)
        {
            Assume.assumeNoException("no symbolic link here", e);
        }
    }

    /** A folder of the test made outside OwnFolders, with what it holds: never through the guard. */
    private static void removeOutside(final Path outside) throws IOException
    {
        final File[] left = outside.toFile().listFiles();
        if (left != null)
        {
            for (final File f : left)
            {
                Files.delete(f.toPath());
            }
        }
        try
        {
            Files.delete(outside);
        }
        catch (FileSystemException e)
        {
            throw new AssertionError("left: " + outside, e);
        }
    }

    private static List<Path> sources(final String root) throws IOException
    {
        try (Stream<Path> all = Files.walk(Paths.get(root)))
        {
            return all.filter(p -> p.toString().endsWith(".java")).sorted().collect(Collectors.toList());
        }
    }

    private static String read(final Path path) throws IOException
    {
        return new String(Files.readAllBytes(path), StandardCharsets.UTF_8);
    }

    /** The code without its comments and with every string and character empty, its lines kept. */
    static String strip(final String source)
    {
        final StringBuilder out = new StringBuilder(source.length());
        int i = 0;
        while (i < source.length())
        {
            final char c = source.charAt(i);
            if (source.startsWith("//", i))
            {
                final int end = source.indexOf('\n', i);
                i = (end < 0) ? source.length() : end;
            }
            else if (source.startsWith("/*", i))
            {
                final int end = source.indexOf("*/", i + 2);
                final int stop = (end < 0) ? source.length() : end + 2;
                out.append(source.substring(i, stop).replaceAll("[^\\n]", " "));
                i = stop;
            }
            else if ((c == '"') || (c == '\''))
            {
                int j = i + 1;
                while ((j < source.length()) && (source.charAt(j) != c))
                {
                    j += (source.charAt(j) == '\\') ? 2 : 1;
                }
                out.append(c).append(c);
                i = j + 1;
            }
            else
            {
                out.append(c);
                i++;
            }
        }
        return out.toString();
    }

    /** Each method of the stripped code at the level of its class, with its body: {name, body}. */
    static List<String[]> methods(final String code)
    {
        // KHANDAQ (SYS-03, 24.12.2026): a run of characters that are no parenthesis is taken at once ([^()]++), so
        // the loop turns once a run and once a pair of parentheses, not once a character. java.util.regex recurses
        // once a turn: one call of HelperMessage.java, 1990 characters inside its parentheses, took the whole stack
        // of the test's thread while the JIT had not compiled the regex yet. The methods it finds are the same.
        final Pattern signature = Pattern.compile("(\\w+)\\s*\\((?:[^()]++|\\([^()]*\\))*\\)\\s*"
                                                  + "(?:throws\\s+[\\w.,\\s]+)?$");
        final List<String> keywords = Arrays.asList("if", "for", "while", "switch", "catch", "synchronized", "return",
                                                    "new", "else", "try", "do", "finally");
        final List<int[]> open = new ArrayList<>();
        final List<String> names = new ArrayList<>();
        final List<String[]> found = new ArrayList<>();
        int start = 0;
        for (int i = 0; i < code.length(); i++)
        {
            final char c = code.charAt(i);
            if (c == '{')
            {
                final String head = code.substring(start, i).trim();
                final Matcher m = signature.matcher(head);
                String name = null;
                if (m.find() && !keywords.contains(m.group(1)))
                {
                    final String before = head.substring(0, head.indexOf('('));
                    if (!before.contains("=") && !before.matches("(?s).*\\bnew\\s+[\\w.$<>\\[\\]]+\\s*"))
                    {
                        name = m.group(1);
                    }
                }
                open.add(new int[]{i});
                names.add(name);
                start = i + 1;
            }
            else if (c == '}')
            {
                if (!open.isEmpty())
                {
                    final int from = open.remove(open.size() - 1)[0];
                    final String name = names.remove(names.size() - 1);
                    boolean outer = true;
                    for (final String n : names)
                    {
                        outer &= (n == null);
                    }
                    if ((name != null) && outer)
                    {
                        found.add(new String[]{name, code.substring(from, i)});
                    }
                }
                start = i + 1;
            }
            else if (c == ';')
            {
                start = i + 1;
            }
        }
        return found;
    }
}
