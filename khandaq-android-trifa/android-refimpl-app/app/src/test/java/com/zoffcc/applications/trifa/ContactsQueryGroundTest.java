package com.zoffcc.applications.trifa;

import org.junit.Test;

import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (QA on the emulator 18.12.2026, the kit's contacts): on the Contacts tab, a page of the ground, the search
 * field stands on the surface, as the kit draws it; field-fill on the ground could hardly be seen.
 */
public class ContactsQueryGroundTest
{
    @Test
    public void the_contacts_search_field_stands_on_the_surface()
    {
        assertTrue(ChatPinsTest.read("src/main/java/com/zoffcc/applications/trifa/AirContactsPage.java")
                               .contains("field.root.setBackgroundResource(R.drawable.air_bg_query_surface);"));
        final String ground = ChatPinsTest.read("src/main/res/drawable/air_bg_query_surface.xml");
        assertTrue(ground.contains("<solid android:color=\"?attr/kqSurface\" />"));
        assertTrue(ground.contains("<corners android:radius=\"@dimen/kq_radius_query_android\" />"));
    }
}
