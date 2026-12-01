package com.zoffcc.applications.trifa;

import android.graphics.Color;
import android.graphics.RectF;
import android.view.View;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

/**
 * KHANDAQ (01.12.2026, #102): the ground of a bubble: four radii by start and end, mirrored with the interface, each at
 * most half of the bubble's height, and a fill the selected one comes over.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class AirBubbleDrawableTest
{
    private static final int FILL = 0xFFD9EFEA;
    private static final int SELECTED = 0xFFC3E3DB;

    private static AirBubbleDrawable ground(final int width, final int height)
    {
        final AirBubbleDrawable ground = new AirBubbleDrawable();
        ground.setFills(FILL, SELECTED);
        ground.setBounds(0, 0, width, height);
        return ground;
    }

    /** The radii at the top left, the top right, the bottom right and the bottom left. */
    private static void radii(final AirBubbleDrawable ground, final float topLeft, final float topRight,
                              final float bottomRight, final float bottomLeft)
    {
        assertArrayEquals(new float[]{topLeft, topLeft, topRight, topRight, bottomRight, bottomRight, bottomLeft,
                                      bottomLeft}, ground.radii(), 0f);
    }

    @Test
    public void the_corners_are_by_start_and_end_and_mirror_with_the_interface()
    {
        final AirBubbleDrawable ground = ground(200, 60);
        ground.setCorners(16f, 6f, 10f, 4f);
        radii(ground, 16f, 6f, 10f, 4f);
        ground.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        radii(ground, 6f, 16f, 4f, 10f);
        ground.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        radii(ground, 16f, 6f, 10f, 4f);
    }

    @Test
    public void a_radius_is_at_most_half_of_the_height()
    {
        final AirBubbleDrawable ground = ground(200, 20);
        ground.setCorners(16f, 16f, 6f, 16f);
        radii(ground, 10f, 10f, 6f, 10f);
        // A taller bubble has its radii back.
        ground.setBounds(0, 0, 200, 40);
        radii(ground, 16f, 16f, 6f, 16f);
    }

    @Test
    public void the_shape_fills_its_bounds()
    {
        final AirBubbleDrawable ground = ground(200, 60);
        ground.setCorners(16f, 16f, 16f, 6f);
        final RectF box = new RectF();
        ground.shape().computeBounds(box, true);
        assertEquals(new RectF(0f, 0f, 200f, 60f), box);
    }

    @Test
    public void the_selected_fill_stands_in_for_the_fill()
    {
        final AirBubbleDrawable ground = ground(200, 60);
        assertEquals(FILL, ground.color());
        ground.setSelected(1f);
        assertEquals(SELECTED, ground.color());
        ground.setSelected(0f);
        assertEquals(FILL, ground.color());
        // Half way: between the two.
        ground.setSelected(0.5f);
        assertEquals((Color.red(FILL) + Color.red(SELECTED)) / 2f, Color.red(ground.color()), 1f);
        assertEquals(255, Color.alpha(ground.color()));
        // Never more than all of it.
        ground.setSelected(3f);
        assertEquals(1f, ground.selected(), 0f);
    }

    @Test
    public void over_nothing_the_selected_fill_comes_in_by_its_opacity()
    {
        // A large emoji has no fill at rest.
        final AirBubbleDrawable ground = ground(80, 60);
        ground.setFills(Color.TRANSPARENT, SELECTED);
        assertEquals(0, Color.alpha(ground.color()));
        ground.setSelected(0.5f);
        assertEquals(128, Color.alpha(ground.color()), 1);
        assertEquals(Color.red(SELECTED), Color.red(ground.color()), 1);
        ground.setSelected(1f);
        assertEquals(SELECTED, ground.color());
    }
}
