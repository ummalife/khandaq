package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * The demo world that draws the store screenshots, which store reviewers see, holds the same people on Android
 * (AirDemoWorld, debug source set) and iOS (OCTManagerMock): every key in it is one toxcore takes, the last of its 32
 * bytes under 0x80 (crypto_core.c, public_key_valid), and the own ID of the iOS demo has the check toxcore computes.
 * Three keys had that bit set: a request to a whole ID made of one was refused, and New contact names such an ID as
 * not valid (docs/PARITY.md CNT-13). Their replacements keep the tone of their tiles (theme_vectors.json).
 */
public class DemoKeysUsableTest
{
    private static final Pattern KEY = Pattern.compile("\"([0-9A-Fa-f]{64})\"");
    private static final Pattern ADDRESS = Pattern.compile("\"([0-9A-Fa-f]{76})\"");

    @Test
    public void every_key_of_the_demo_world_is_one_toxcore_takes() throws IOException
    {
        final List<String> keys = new ArrayList<>();
        for (final String path : new String[]{
                "src/debug/java/com/zoffcc/applications/trifa/AirDemoWorld.java",
                "../../../khandaq-ios/Antidote/OCTManagerMock.swift"})
        {
            final Matcher key = KEY.matcher(read(path));
            while (key.find())
            {
                keys.add(key.group(1));
            }
        }
        assertTrue("the demo keys of both platforms: " + keys.size(), keys.size() >= 12);
        for (final String key : keys)
        {
            assertTrue(key + " has its last byte 0x80 or more", usable(key));
        }
    }

    @Test
    public void the_own_id_of_the_ios_demo_is_whole_and_usable() throws IOException
    {
        final Matcher address = ADDRESS.matcher(read("../../../khandaq-ios/Antidote/OCTManagerMock.swift"));
        assertTrue(address.find());
        final String id = address.group(1);
        assertTrue(id + " has its key's last byte 0x80 or more", usable(id));
        assertEquals(check(id.substring(0, 72)), id.substring(72));
    }

    private static boolean usable(final String hex)
    {
        return Integer.parseInt(hex.substring(62, 64), 16) < 0x80;
    }

    private static String check(final String keyAndAntispam)
    {
        final int[] check = {0, 0};
        for (int i = 0; i < keyAndAntispam.length() / 2; i++)
        {
            check[i % 2] ^= Integer.parseInt(keyAndAntispam.substring(2 * i, 2 * i + 2), 16);
        }
        return String.format("%02X%02X", check[0], check[1]);
    }

    private static String read(final String path) throws IOException
    {
        final File file = new File(path);
        assertTrue(file.getAbsolutePath(), file.isFile());
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
    }
}
