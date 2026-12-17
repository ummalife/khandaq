package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.zoffcc.applications.trifa.SettingsParitySource.body;
import static com.zoffcc.applications.trifa.SettingsParitySource.java;
import static com.zoffcc.applications.trifa.SettingsParitySource.read;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 19C, SET-14): Settings > About > Licenses shows the licences in the app, offline, as iOS does; it
 * opened a page of the site that did not exist. The list names every library the build takes and carries the texts
 * of the licences it names.
 */
public class SettingsLicensesTest
{
    private static final String LIST = "src/main/assets/licenses.txt";

    @Test
    public void the_licences_open_in_the_app_and_no_page_of_the_site()
    {
        final String legal = body(java("Aboutpage.java"), "private void addLegalSection()");
        assertTrue(legal, legal.contains("licences.setOnClickListener(v -> AirLongTextActivity.openLicenses(this));"));

        final String support = read("src/main/java/org/khandaq/messenger/KhandaqSupport.java");
        assertFalse(support.contains("LICENSES_URL"));
        assertFalse(support.contains("legal/third-party"));

        final String screen = java("AirLongTextActivity.java");
        assertTrue(screen.contains("static final String LICENSES_ASSET = \"licenses.txt\";"));
        assertTrue(screen.contains("if (kind == KIND_LICENSES) { return readAsset(context, LICENSES_ASSET); }"));
        assertTrue(screen.contains("== KIND_LICENSES ? R.string.Aboutpage_opensource : R.string.air_long_text_title;"));
    }

    @Test
    public void every_library_of_the_build_is_in_the_list()
    {
        final String list = read(LIST);
        final Matcher dependency = Pattern.compile("^\\s*implementation[\\s(]+['\"]([^'\":]+):([^'\":]+):",
                                                   Pattern.MULTILINE).matcher(read("build.gradle"));
        int libraries = 0;
        while (dependency.find())
        {
            libraries++;
            final String group = dependency.group(1);
            final String artifact = dependency.group(2);
            assertTrue(group + ":" + artifact + " is not in " + LIST, listed(list, group, artifact));
        }
        assertTrue("the libraries of build.gradle were not read: " + libraries, libraries >= 50);
    }

    @Test
    public void the_list_names_the_native_libraries_and_carries_the_texts()
    {
        final String list = read(LIST);
        for (final String part : new String[]{"c-toxcore", "libsodium", "Opus", "libvpx", "FFmpeg", "x264", "WebRTC",
                                              "SQLCipher", "IBM Plex", "Noto Naskh Arabic",
                                              "Copyright 2022 The Noto Project Authors", "Kenney", "Lucide"})
        {
            assertTrue(part, list.contains(part));
        }
        for (final String text : new String[]{"Version 2.0, January 2004", "SIL OPEN FONT LICENSE Version 1.1",
                                              "GNU LESSER GENERAL PUBLIC LICENSE", "Version 3, 29 June 2007",
                                              "Version 2, June 1991", "Copyright (c) 2010, The WebM Project authors",
                                              "Copyright (c) 2011, The WebRTC project authors", "ISC License",
                                              "Copyright (c) 2016 Mehdi Sakout",
                                              "Copyright (c) 2026 Lucide Icons and Contributors",
                                              "Copyright (c) 2013-present Cole Bemis"})
        {
            assertTrue(text, list.contains(text));
        }
    }

    /**
     * Whether the list names group:artifact, in brackets after a name, or the whole group (group:*), or a family of
     * groups ((androidx.*) for androidx.camera).
     */
    private static boolean listed(final String list, final String group, final String artifact)
    {
        if (Pattern.compile(Pattern.quote(group + ":" + artifact) + "[,)]").matcher(list).find()
            || list.contains(group + ":*"))
        {
            return true;
        }
        for (int dot = group.indexOf('.'); dot >= 0; dot = group.indexOf('.', dot + 1))
        {
            if (list.contains("(" + group.substring(0, dot) + ".*)"))
            {
                return true;
            }
        }
        return false;
    }
}
