package com.zoffcc.applications.trifa;

import android.content.Context;

import androidx.test.core.app.ApplicationProvider;

import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The folders of the app in a unit test (22.12.2026, DeleteGuard). Before the test runs, every static folder of the
 * app is one in this temporary folder: the SD_CARD_* folders under its "external" folder, as the start makes them
 * under the external files folder (ToxStart.makeFoldersAudioAndChannels), and app_files_directory as its "files". The
 * delete guard takes this folder for one of the app's own, with the folders of Robolectric's application. And a delete
 * takes an entry away only from a folder of the test: this one or one of Robolectric's application, each inside the
 * temporary folder of this JVM. Any other fails the test at once, and nothing goes. After the test all of it is as it
 * was.
 * <p>
 * In a test without Robolectric the static folders stay as they are: there MainActivity cannot even be loaded (its
 * static part logs through android.util.Log, which such a test does not have), so no code of the test reads them.
 * <p>
 * Why: a unit test of the start ran the cleanup of the temporary files with SD_CARD_TMP_DIR still "", and "" + "/"
 * was the root of the computer's disk, from which the cleanup deleted until the test ended.
 */
public class OwnFolders extends TemporaryFolder
{
    private String tmpBefore;
    private String staticBefore;
    private String exportBefore;
    private String debugBefore;
    private String outgoingBefore;
    private String filesBefore;
    private List<File> rootsBefore;
    private Context appBefore;
    private DeleteGuard.Remover removerBefore;
    private boolean robolectric;
    /** The real names of the folders a delete of this test may take an entry from. */
    private List<String> allowed = Collections.emptyList();

    /** The external files folder of the app in this test, as Context.getExternalFilesDir(null) is on a phone. */
    public File external()
    {
        return new File(getRoot(), "external");
    }

    @Override
    protected void before() throws Throwable
    {
        super.before();
        rootsBefore = DeleteGuard.testRoots;
        appBefore = DeleteGuard.known();
        removerBefore = DeleteGuard.remover;
        final Context application = robolectricApplication();
        robolectric = application != null;
        allowed = folders(application);
        DeleteGuard.testRoots = Collections.singletonList(getRoot());
        DeleteGuard.remover = this::removeInside;
        if (!robolectric)
        {
            return;
        }
        DeleteGuard.know(application);
        tmpBefore = MainActivity.SD_CARD_TMP_DIR;
        staticBefore = MainActivity.SD_CARD_STATIC_DIR;
        exportBefore = MainActivity.SD_CARD_FILES_EXPORT_DIR;
        debugBefore = MainActivity.SD_CARD_FILES_DEBUG_DIR;
        outgoingBefore = MainActivity.SD_CARD_FILES_OUTGOING_WRAPPER_DIR;
        filesBefore = MainActivity.app_files_directory;
        MainActivity.SD_CARD_TMP_DIR = made(external(), "tmpdir") + "/";
        MainActivity.SD_CARD_STATIC_DIR = made(external(), "_staticdir") + "/";
        MainActivity.SD_CARD_FILES_EXPORT_DIR = made(external(), "vfs_export") + "/";
        MainActivity.SD_CARD_FILES_DEBUG_DIR = made(external(), "debug") + "/";
        MainActivity.SD_CARD_FILES_OUTGOING_WRAPPER_DIR = made(external(), "outgoing") + "/";
        MainActivity.app_files_directory = made(getRoot(), "files");
    }

    @Override
    protected void after()
    {
        if (robolectric)
        {
            MainActivity.SD_CARD_TMP_DIR = tmpBefore;
            MainActivity.SD_CARD_STATIC_DIR = staticBefore;
            MainActivity.SD_CARD_FILES_EXPORT_DIR = exportBefore;
            MainActivity.SD_CARD_FILES_DEBUG_DIR = debugBefore;
            MainActivity.SD_CARD_FILES_OUTGOING_WRAPPER_DIR = outgoingBefore;
            MainActivity.app_files_directory = filesBefore;
        }
        DeleteGuard.testRoots = rootsBefore;
        DeleteGuard.know(appBefore);
        DeleteGuard.remover = removerBefore;
        super.after();
    }

    /**
     * Takes away an entry that lies in a folder of this test, every link on the way to it resolved, and nothing else:
     * a delete anywhere else fails the test, whatever the guard decided.
     */
    public void removeInside(final Path entry) throws IOException
    {
        final Path parent = entry.toAbsolutePath().getParent();
        final String where = (parent == null) ? null : name(parent.toFile());
        for (final String folder : allowed)
        {
            if ((where != null) && (where.equals(folder) || where.startsWith(folder + "/")))
            {
                Files.deleteIfExists(entry);
                return;
            }
        }
        throw new AssertionError("a delete outside the folders of the test: " + entry);
    }

    /**
     * The real names of the folders of this test: this one, and the data, external files and external cache folders of
     * Robolectric's application. Each lies inside the temporary folder of this JVM, else the test fails before it runs.
     */
    private List<String> folders(final Context application)
    {
        final List<File> all = new ArrayList<>();
        all.add(getRoot());
        if (application != null)
        {
            all.add(application.getDataDir());
            Collections.addAll(all, application.getExternalFilesDirs(null));
            Collections.addAll(all, application.getExternalCacheDirs());
        }
        final String temp = name(new File(System.getProperty("java.io.tmpdir")).getAbsoluteFile());
        final List<String> names = new ArrayList<>();
        for (final File folder : all)
        {
            if (folder == null)
            {
                continue;
            }
            final String name = name(folder);
            if ((temp == null) || (temp.length() <= 3) || (name == null) || !name.startsWith(temp + "/"))
            {
                throw new AssertionError("a folder of the test outside the temporary folder of the JVM: " + folder);
            }
            names.add(name);
        }
        return names;
    }

    /** The name of a folder as it really is, with '/' between its parts (DeleteGuard), or null. */
    private static String name(final File folder)
    {
        final String real = DeleteGuard.real(folder);
        return (real == null) ? null : DeleteGuard.normal(real);
    }

    private static String made(final File parent, final String name)
    {
        final File folder = new File(parent, name);
        if (!folder.isDirectory() && !folder.mkdirs())
        {
            throw new AssertionError("not made: " + folder);
        }
        return folder.getAbsolutePath();
    }

    /** Robolectric's application, or null in a test without Robolectric. */
    private static Context robolectricApplication()
    {
        try
        {
            return ApplicationProvider.getApplicationContext();
        }
        catch (RuntimeException | LinkageError e)
        {
            return null;
        }
    }
}
