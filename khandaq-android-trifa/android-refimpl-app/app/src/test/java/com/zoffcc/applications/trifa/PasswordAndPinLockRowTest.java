package com.zoffcc.applications.trifa;

import org.junit.Test;

import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (Password and PIN, 26.12.2026; docs/DESIGN-spaces.md 13.2): the PIN, when to lock and the fingerprint moved
 * from You > Password and PIN to Settings > Privacy > Lock (task 18, A4), and people still look for them under Password
 * and PIN. That screen has a row Lock, in the words of the row of Privacy, which opens the same Lock screen. It stands
 * on a plate of its own under the profile password, with the lock's glyph, not the key of the password above it. The
 * screens of the app are not made in a unit test (their resources are not there): the tests read the code.
 */
public class PasswordAndPinLockRowTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    @Test
    public void the_row_lock_opens_the_screen_of_privacy_lock_in_its_words()
    {
        final String create = onCreate();
        assertTrue(create.contains("finalAirSettingRowlockRow=newAirSettingRow(this,getString(R.string.air_lock_title),"
                                   + "true).icon(R.drawable.kq_ic_lock);"));
        assertTrue(create.contains("lockRow.setOnClickListener(v->startActivity(newIntent(this,"
                                   + "AirLockSettingsActivity.class)));"));
        // The row of Settings > Privacy: the same words, the same screen.
        final String settings = ChatPinsTest.bare(ChatPinsTest.read(JAVA + "SettingsTabFragment.java"));
        assertTrue(settings.contains("finalIntentlockScreen=newIntent(context,AirLockSettingsActivity.class);"));
        assertTrue(settings.contains("navigationRow(context,R.string.air_lock_title,()->startActivity(lockScreen))"));
    }

    @Test
    public void the_row_stands_on_a_plate_of_its_own_under_the_password_with_the_lock_s_glyph()
    {
        ChatPinsTest.assertInOrder(onCreate(),
                                   "AirScreenKit.addSection(column,getString(R.string.air_first_password_title),",
                                   "AirScreenKit.plateOf(this,passwordRow));",
                                   "newAirSettingRow(this,getString(R.string.air_lock_title),true)"
                                   + ".icon(R.drawable.kq_ic_lock);",
                                   "AirScreenKit.addSection(column,null,null,AirScreenKit.plateOf(this,lockRow));");
    }

    /** The body of ProfileDetailsActivity.onCreate, without comments and whitespace. */
    private static String onCreate()
    {
        final String details = ChatPinsTest.bare(ChatPinsTest.read(JAVA + "ProfileDetailsActivity.java"));
        return ChatPinsTest.body(details, "protectedvoidonCreate(");
    }
}
