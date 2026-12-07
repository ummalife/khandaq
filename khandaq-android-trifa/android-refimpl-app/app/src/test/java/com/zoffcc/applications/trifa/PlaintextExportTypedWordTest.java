package com.zoffcc.applications.trifa;

import org.junit.Test;

import static com.zoffcc.applications.trifa.SettingsParitySource.body;
import static com.zoffcc.applications.trifa.SettingsParitySource.java;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 25, batch 0): the word typed to confirm a plaintext export (a phone with no lock screen) matches the
 * word of the app's language however the keyboard spells it. Some keyboards of Bengali and Devanagari send a vowel
 * sign as its two parts, which read the same; both sides are compared in NFC, trimmed, and case still counts.
 */
public class PlaintextExportTypedWordTest
{
    /** Bengali "কোড": KA and the vowel sign O (U+09CB), one code point. */
    private static final String BENGALI_COMPOSED = "কোড";
    /** The same word with the vowel sign O as its two parts, E (U+09C7) and AA (U+09BE). */
    private static final String BENGALI_DECOMPOSED = "কোড";
    /** Devanagari "ऩ" (U+0929) and NA with NUKTA (U+0928 U+093C). */
    private static final String DEVANAGARI_COMPOSED = "ऩा";
    private static final String DEVANAGARI_DECOMPOSED = "ऩा";

    @Test
    public void the_two_spellings_of_a_vowel_sign_are_the_same_word()
    {
        assertTrue(PlaintextExportGate.typedWordMatches(BENGALI_COMPOSED, BENGALI_DECOMPOSED));
        assertTrue(PlaintextExportGate.typedWordMatches(BENGALI_DECOMPOSED, BENGALI_COMPOSED));
        assertTrue(PlaintextExportGate.typedWordMatches(DEVANAGARI_COMPOSED, DEVANAGARI_DECOMPOSED));
        assertTrue(PlaintextExportGate.typedWordMatches(DEVANAGARI_DECOMPOSED, DEVANAGARI_COMPOSED));
    }

    @Test
    public void spaces_around_are_trimmed_and_case_still_counts()
    {
        assertTrue(PlaintextExportGate.typedWordMatches("EXPORT", "  EXPORT\n"));
        assertTrue(PlaintextExportGate.typedWordMatches("ЭКСПОРТ", "ЭКСПОРТ "));
        assertFalse(PlaintextExportGate.typedWordMatches("EXPORT", "export"));
        assertFalse(PlaintextExportGate.typedWordMatches("EXPORT", "EXPOR"));
        assertFalse(PlaintextExportGate.typedWordMatches("EXPORT", ""));
        assertFalse(PlaintextExportGate.typedWordMatches("EXPORT", null));
        assertFalse(PlaintextExportGate.typedWordMatches(BENGALI_COMPOSED, "কেড"));
    }

    @Test
    public void the_field_asks_the_rule()
    {
        final String sheet = body(java("PlaintextExportGate.java"),
                                  "private void promptTypedConfirmation(@NonNull final Activity a, @NonNull final "
                                  + "Runnable onGranted)");
        assertTrue(sheet.contains("ok.setEnabled(typedWordMatches(word, s));"));
        assertFalse(sheet.contains("contentEquals"));
    }
}
