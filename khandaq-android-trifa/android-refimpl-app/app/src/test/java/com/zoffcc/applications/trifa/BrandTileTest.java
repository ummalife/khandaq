package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (brand, 18.12.2026): the lock and the first screens of a profile show the app's tile of the start
 * (drawable/launch_tile, from the brand's icon) where they showed the older wordmark: the lock its Night form whatever
 * the theme, its ground being dark in both, as iOS does; Create profile and Set password the tile of the theme, Pine on
 * light; 74dp, the size of the profile's photo on the kit's PIN screen. The older wordmark is gone from the resources.
 */
public class BrandTileTest
{
    private static final String RES = "src/main/res/";
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    @Test
    public void the_lock_shows_the_night_tile_at_the_kit_s_size()
    {
        final String code = bare(read(JAVA + "PinActivity.java"));
        assertTrue(code.contains("tile.setImageResource(R.drawable.launch_tile_night);"));
        assertTrue(code.contains("finalintside=res.getDimensionPixelSize(R.dimen.air_brand_tile);"
                                 + "finalLinearLayout.LayoutParamsmarkParams=newLinearLayout.LayoutParams(side,side);"));
        assertFalse(code.contains("khandaq_wordmark"));
        assertTrue(bare(read(RES + "values/air_dimens.xml")).contains("<dimenname=\"air_brand_tile\">74dp</dimen>"));
    }

    @Test
    public void the_first_screens_of_a_profile_show_the_tile_of_the_theme()
    {
        for (final String layout : new String[]{"activity_create_profile.xml", "activity_set_password.xml"})
        {
            final String xml = bare(read(RES + "layout/" + layout));
            assertTrue(layout, xml.contains("android:id=\"@+id/onboarding_logo\""
                                            + "android:layout_width=\"@dimen/air_brand_tile\""
                                            + "android:layout_height=\"@dimen/air_brand_tile\""));
            assertTrue(layout, xml.contains("android:src=\"@drawable/launch_tile\""));
        }
    }

    @Test
    public void the_older_wordmark_is_gone()
    {
        File res = new File(RES);
        if (!res.isDirectory())
        {
            res = new File("app/" + RES);
        }
        final File[] folders = res.listFiles(File::isDirectory);
        assertTrue(folders != null && folders.length > 10);
        final List<String> left = new ArrayList<>();
        for (final File folder : folders)
        {
            final File[] files = folder.listFiles((dir, name) -> name.startsWith("khandaq_wordmark."));
            for (final File file : files == null ? new File[0] : files)
            {
                left.add(folder.getName() + "/" + file.getName());
            }
        }
        assertEquals(new ArrayList<String>(), left);
    }
}
