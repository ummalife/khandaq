package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.stream.Stream;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (GRP-25, 22.12.2026): the QA hooks of groups (QaGroupBroadcastReceiver: a walk's group, its roles and its
 * photo, the state of the photo and whether the JPEG held is that state's, jpeg_matches) are in no release build. Only
 * the debug manifest declares the receiver, not exported; no code and no resource of the main source set names it but
 * its own class; it does nothing in a build that is not a debug one, and what it answers goes to a debug build's log;
 * and a merged release manifest, when one was built, has none of it (as AutoDeleteDebugHookTest holds its hook).
 */
public class QaGroupHookNotInReleaseTest
{
    private static final String RECEIVER = "QaGroupBroadcastReceiver";
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    private static File module()
    {
        return new File("src/main").isDirectory() ? new File(".") : new File("app");
    }

    private static String read(final File f)
    {
        try
        {
            return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        }
        catch (final IOException e)
        {
            throw new AssertionError(f.getPath(), e);
        }
    }

    @Test
    public void the_debug_manifest_alone_declares_the_receiver_and_does_not_export_it()
    {
        final String debug = read(new File(module(), "src/debug/AndroidManifest.xml"));
        final String name = "com.zoffcc.applications.trifa." + RECEIVER;
        final int at = debug.indexOf(name);
        assertTrue(at >= 0);
        final String tag = debug.substring(debug.lastIndexOf("<receiver", at), debug.indexOf("/>", at));
        assertTrue("not exported", tag.contains("android:exported=\"false\""));
        assertFalse("declared once", debug.indexOf(RECEIVER, at + name.length()) >= 0);
        assertFalse(read(new File(module(), "src/main/AndroidManifest.xml")).contains(RECEIVER));
    }

    @Test
    public void nothing_of_the_main_source_set_but_its_own_class_names_it()
    {
        try (Stream<Path> files = Files.walk(new File(module(), "src/main").toPath()))
        {
            files.filter(p -> !p.getFileName().toString().equals(RECEIVER + ".java"))
                 .filter(p -> p.toString().endsWith(".java") || p.toString().endsWith(".xml")
                              || p.toString().endsWith(".kt"))
                 .forEach(p -> {
                     // Comments may say where a thing is used from; code and resources may not.
                     final String text = p.toString().endsWith(".xml") ? read(p.toFile())
                                                                       : ChatPinsTest.bare(read(p.toFile()));
                     assertFalse(p + " names the receiver", text.contains(RECEIVER));
                 });
        }
        catch (final IOException e)
        {
            throw new AssertionError(e);
        }
    }

    @Test
    public void it_does_nothing_in_a_build_that_is_not_a_debug_one()
    {
        final String source = ChatPinsTest.read(JAVA + RECEIVER + ".java");
        final String receive = ChatPinsTest.bare(ChatPinsTest.body(source, "public void onReceive("));
        assertTrue(receive.startsWith("{if(!BuildConfig.DEBUG||intent==null||intent.getAction()==null){return;}"));
        // The answer of the photo's state, jpeg_matches among it, is this receiver's, to a debug build's log.
        final String code = ChatPinsTest.bare(source);
        assertTrue(code.contains("HelperGeneric.logI(TAG,\"qa_group_photo:stateset_at=\""));
        assertTrue(code.contains("+\"jpeg_matches=\"+(matches?1:0)"));
    }

    @Test
    public void a_merged_release_manifest_has_none_of_it()
    {
        final File intermediates = new File(module(), "build/intermediates");
        if (!intermediates.isDirectory())
        {
            return;
        }
        try (Stream<Path> files = Files.walk(intermediates.toPath()))
        {
            files.filter(p -> p.getFileName().toString().equals("AndroidManifest.xml")
                              && p.toString().toLowerCase(Locale.ROOT).contains("release")
                              && p.toString().contains("merged"))
                 .forEach(p -> assertFalse(p + " has the receiver", read(p.toFile()).contains(RECEIVER)));
        }
        catch (final IOException e)
        {
            throw new AssertionError(e);
        }
    }
}
