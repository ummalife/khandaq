package com.zoffcc.applications.trifa;

import androidx.annotation.Nullable;

import java.nio.charset.StandardCharsets;

/**
 * KHANDAQ (batch 0.2.111): the text of a group (a password, a message) as the bytes toxcore takes: standard UTF-8, made
 * here. The native layer read these Strings with GetStringUTFChars, which the JNI contract makes modified UTF-8, where a
 * character outside the BMP (an emoji) is 6 bytes of CESU. Android 13's runtime gave the 4 bytes of standard UTF-8 for
 * an emoji there all the same (seen on an emulator, 13.12.2026); other versions were not checked, and nothing promised
 * it. The bytes the desktop and iOS send are the vectors' (tools/groups/group_settings_vectors.json, password_cases,
 * utf8). The bridges of jni-c-toxcore.c take these bytes as they are.
 */
final class GroupTextBytes
{
    private GroupTextBytes()
    {
    }

    /** The UTF-8 bytes of {@code text}; null for null (no password). */
    @Nullable
    static byte[] of(@Nullable final String text)
    {
        return text == null ? null : text.getBytes(StandardCharsets.UTF_8);
    }
}
