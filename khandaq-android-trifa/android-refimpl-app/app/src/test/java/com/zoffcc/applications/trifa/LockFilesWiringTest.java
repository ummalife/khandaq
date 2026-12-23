package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (lock, 23.12.2026; docs/DESIGN-spaces.md 5.1, 6 "Where it is kept"): the vault and lock/state are written
 * beside the file in use, synced, then moved over it by an atomic move, so a crash leaves the old file or the new one,
 * never half. A move that is not atomic deletes the file in use first and passes every test that writes it
 * (LockSessionTest, LockStateStoreTest), so the atomic move is read from the sources.
 */
public class LockFilesWiringTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    /** A source with each run of white space as one space. */
    private static String code(final String name) throws IOException
    {
        return new String(Files.readAllBytes(Paths.get(JAVA + name)), StandardCharsets.UTF_8).replaceAll("\\s+", " ");
    }

    @Test
    public void the_vault_and_its_tries_are_moved_over_atomically() throws IOException
    {
        assertTrue("the vault", code("LockSession.java")
                .contains("Files.move(next.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE,"));
        assertTrue("lock/state", code("LockStateStore.java")
                .contains("Files.move(next.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE,"));
    }
}
