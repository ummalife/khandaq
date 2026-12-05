package com.zoffcc.applications.trifa;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.view.View;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * KHANDAQ (task 16, stage 3, design/DESIGN.md "Chat backgrounds"): a wallpaper drawn under the log of a conversation,
 * never moving with it (the background of the log's root, which the list scrolls inside). The ground is chat-ground of
 * the palette in force (the person's colours included) moved by the brightness in OKLCH lightness. A pattern's tile is
 * drawn once at full opacity into an alpha mask, clipped to it, and repeated over the ground by a BitmapShader in
 * ink-3 at the pattern's alpha, so where two strokes cross nothing grows darker; one mask per pattern, scale and
 * screen density, two kept. Aurora's blobs and the dunes' bands, and a gradient, are made once per size of the view.
 * Nothing is mirrored from right to left; nothing moves at rest.
 */
final class KqWallpaper extends Drawable
{
    /** The roles a wallpaper and its fit read: the ground, the ink, the bubbles, the seen mark, the accent. */
    static final String[] ROLES = {"chat-ground", "ink-3", "bubble-own", "bubble-other", "mark-seen", "accent"};
    /** The tile masks kept: the current one and the previous one (design/DESIGN.md "Performance"). */
    static final int TILES_KEPT = 2;

    /** The masks kept, by pattern, scale and density, the oldest first. */
    private static final LinkedHashMap<String, Bitmap> tiles = new LinkedHashMap<>(4, 0.75f, true);
    /** How many masks were drawn in this process (the tests count them). */
    private static int tilesDrawn = 0;

    @NonNull
    final KqBackground.Background background;
    @NonNull
    private final int[] palette;
    private final float density;
    @ColorInt
    private final int ground;
    private final Paint groundPaint = new Paint();
    /** The pattern's ink over the ground: the mask repeated (tiles), the blobs, or the bands; null without one. */
    @Nullable
    private Paint tilePaint = null;
    private final List<Paint> layerPaints = new ArrayList<>();
    private final List<Object> layerShapes = new ArrayList<>();
    @Nullable
    private Paint gradientPaint = null;

    KqWallpaper(@NonNull final KqBackground.Background background, @NonNull final int[] palette, final float density)
    {
        this.background = background;
        this.palette = palette.clone();
        this.density = density;
        ground = groundOf(background, palette);
        groundPaint.setColor(ground);
        final int at = KqBackground.indexOf(background.pattern);
        if (KqBackground.PATTERN.equals(background.kind) && KqBackground.TILE.equals(KqBackgroundTokens.KIND[at]))
        {
            final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
            paint.setShader(new BitmapShader(tile(background.pattern, background.scale, density),
                                             Shader.TileMode.REPEAT, Shader.TileMode.REPEAT));
            paint.setColor(KqBackground.withAlpha(color("ink-3"), KqBackground.patternAlpha(background.intensity)));
            tilePaint = paint;
        }
    }

    /** The ground a wallpaper stands on: a solid's colour or the palette's chat-ground, moved by the brightness. */
    @ColorInt
    static int groundOf(@NonNull final KqBackground.Background background, @NonNull final int[] palette)
    {
        if (KqBackground.SOLID.equals(background.kind) && background.colour != null)
        {
            return KqBackground.groundOf(KqDerive.parse(background.colour), background.brightness);
        }
        if (KqBackground.PHOTO.equals(background.kind))
        {
            // Part 1 has no photo on this device: a photo draws as none, and its entry stays.
            return palette[KqDerive.index("chat-ground")];
        }
        return KqBackground.groundOf(palette, background.brightness);
    }

    /** Whether a wallpaper draws a plain ground: none, a solid colour, or a photo whose file is not on this phone. */
    static boolean plain(@NonNull final KqBackground.Background background)
    {
        return KqBackground.NONE.equals(background.kind) || KqBackground.PHOTO.equals(background.kind)
               || KqBackground.SOLID.equals(background.kind);
    }

    @ColorInt
    private int color(@NonNull final String role)
    {
        return palette[KqDerive.index(role)];
    }

    /** Whether this drawable draws that wallpaper on that palette at that density. */
    boolean draws(@NonNull final KqBackground.Background other, @NonNull final int[] otherPalette,
                  final float otherDensity)
    {
        return background.equals(other) && density == otherDensity && Arrays.equals(palette, otherPalette);
    }

    // ---- the tile mask ----

    /**
     * The mask of a pattern's tile at a scale and a screen density: the tile's lines and dots at full opacity in an
     * ALPHA_8 bitmap of whole pixels, the geometry stretched to them, clipped to it. Made once and kept with the one
     * before it; a third evicts the oldest (the drawables that hold it keep it while they live).
     */
    @NonNull
    static Bitmap tile(@NonNull final String pattern, final double scale, final float density)
    {
        final String key = pattern + "/" + KqBackground.round4(scale) + "/" + density;
        synchronized (tiles)
        {
            final Bitmap kept = tiles.get(key);
            if (kept != null)
            {
                return kept;
            }
        }
        final int at = KqBackground.indexOf(pattern);
        final double[] size = KqBackgroundTokens.TILE[at];
        final double unit = KqBackgroundTokens.UNIT * scale * density;
        final int width = Math.max(1, (int) Math.round(size[0] * unit));
        final int height = Math.max(1, (int) Math.round(size[1] * unit));
        final float sx = (float) (width / size[0]);
        final float sy = (float) (height / size[1]);
        final Bitmap mask = Bitmap.createBitmap(width, height, Bitmap.Config.ALPHA_8);
        final Canvas canvas = new Canvas(mask);
        final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth((float) (KqBackgroundTokens.STROKE * density));
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setStrokeJoin(Paint.Join.ROUND);
        for (final double[] line : KqBackgroundTokens.LINES[at])
        {
            final Path path = new Path();
            path.moveTo((float) line[0] * sx, (float) line[1] * sy);
            for (int i = 2; i + 1 < line.length; i += 2)
            {
                path.lineTo((float) line[i] * sx, (float) line[i + 1] * sy);
            }
            if (KqBackgroundTokens.CLOSED[at])
            {
                path.close();
            }
            canvas.drawPath(path, stroke);
        }
        final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        for (final double[] dot : KqBackgroundTokens.DOTS[at])
        {
            canvas.drawCircle((float) dot[0] * sx, (float) dot[1] * sy, (float) dot[2] * (sx + sy) / 2, fill);
        }
        synchronized (tiles)
        {
            tilesDrawn++;
            tiles.put(key, mask);
            final Iterator<Map.Entry<String, Bitmap>> oldest = tiles.entrySet().iterator();
            while (tiles.size() > TILES_KEPT && oldest.hasNext())
            {
                oldest.next();
                oldest.remove();
            }
        }
        return mask;
    }

    /** The masks kept now (tests). */
    static int tilesKept()
    {
        synchronized (tiles)
        {
            return tiles.size();
        }
    }

    /** The masks drawn in this process (tests). */
    static int tilesDrawn()
    {
        synchronized (tiles)
        {
            return tilesDrawn;
        }
    }

    /** No mask kept (tests). */
    static void forgetTiles()
    {
        synchronized (tiles)
        {
            tiles.clear();
        }
    }

    // ---- what is made once per size ----

    @Override
    protected void onBoundsChange(@NonNull final Rect bounds)
    {
        super.onBoundsChange(bounds);
        layerPaints.clear();
        layerShapes.clear();
        gradientPaint = null;
        final float width = bounds.width();
        final float height = bounds.height();
        if (width <= 0 || height <= 0)
        {
            return;
        }
        if (KqBackground.GRADIENT.equals(background.kind))
        {
            final int[] stops = KqBackground.gradientStops(palette, background.brightness);
            if (stops[0] != stops[1])
            {
                // Linear: the ground at the top, the stop at the bottom. Radial: the ground at the top middle to the
                // stop at 0.9 of the height from it, the stop beyond (tokens backgrounds.draw).
                final Shader shader = KqBackground.RADIAL.equals(background.gradient)
                                      ? new RadialGradient(
                                              bounds.left + (float) KqBackgroundTokens.RADIAL_CENTRE[0] * width,
                                              bounds.top + (float) KqBackgroundTokens.RADIAL_CENTRE[1] * height,
                                              Math.max(1f, (float) KqBackgroundTokens.RADIAL_RADIUS * height), stops[0],
                                              stops[1], Shader.TileMode.CLAMP)
                                      : new LinearGradient(0, bounds.top, 0, bounds.bottom, stops[0], stops[1],
                                                           Shader.TileMode.CLAMP);
                final Paint paint = new Paint();
                paint.setDither(true);
                paint.setShader(shader);
                gradientPaint = paint;
            }
            return;
        }
        if (!KqBackground.PATTERN.equals(background.kind))
        {
            return;
        }
        final int at = KqBackground.indexOf(background.pattern);
        final double alpha = KqBackground.patternAlpha(background.intensity);
        if (KqBackground.BLOBS.equals(KqBackgroundTokens.KIND[at]))
        {
            for (int i = 0; i < KqBackgroundTokens.BLOBS[at].length; i++)
            {
                final double[] blob = KqBackgroundTokens.BLOBS[at][i];
                final int colour = color("own".equals(KqBackgroundTokens.BLOB_ROLES[at][i]) ? "bubble-own"
                                                                                             : "mark-seen");
                final float cx = bounds.left + (float) blob[0] * width;
                final float cy = bounds.top + (float) blob[1] * height;
                final float rx = Math.max(1f, (float) blob[2] * width);
                final float ry = Math.max(1f, (float) blob[3] * height);
                final RadialGradient shader = new RadialGradient(cx, cy, rx, KqBackground.withAlpha(colour, alpha),
                                                                 KqBackground.withAlpha(colour, 0),
                                                                 Shader.TileMode.CLAMP);
                final Matrix oval = new Matrix();
                oval.setScale(1f, ry / rx, cx, cy);
                shader.setLocalMatrix(oval);
                final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
                paint.setDither(true);
                paint.setShader(shader);
                layerPaints.add(paint);
                layerShapes.add(new RectF(cx - rx, cy - ry, cx + rx, cy + ry));
            }
        }
        else if (KqBackground.BANDS.equals(KqBackgroundTokens.KIND[at]))
        {
            final int ink = KqBackground.withAlpha(color("ink-3"), alpha * KqBackgroundTokens.INK_SOFT);
            // A wave through its value every wave-step dp across the view, the last at its right edge.
            final float step = Math.max(1f, (float) KqBackgroundTokens.WAVE_STEP * density);
            for (final double[] band : KqBackgroundTokens.BANDS[at])
            {
                final Path path = new Path();
                for (float px = 0; ; px = Math.min(width, px + step))
                {
                    final double x = px / width;
                    final double y = band[0] + band[1] * Math.sin(2 * Math.PI * (x / band[2] + band[3]));
                    final float py = bounds.top + (float) y * height;
                    if (px == 0)
                    {
                        path.moveTo(bounds.left, py);
                    }
                    else
                    {
                        path.lineTo(bounds.left + px, py);
                    }
                    if (px >= width)
                    {
                        break;
                    }
                }
                path.lineTo(bounds.right, bounds.bottom);
                path.lineTo(bounds.left, bounds.bottom);
                path.close();
                final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
                paint.setColor(ink);
                layerPaints.add(paint);
                layerShapes.add(path);
            }
        }
    }

    @Override
    public void draw(@NonNull final Canvas canvas)
    {
        final Rect bounds = getBounds();
        canvas.drawRect(bounds, groundPaint);
        if (gradientPaint != null)
        {
            canvas.drawRect(bounds, gradientPaint);
        }
        if (tilePaint != null)
        {
            canvas.drawRect(bounds, tilePaint);
        }
        for (int i = 0; i < layerPaints.size(); i++)
        {
            final Object shape = layerShapes.get(i);
            if (shape instanceof Path)
            {
                canvas.drawPath((Path) shape, layerPaints.get(i));
            }
            else
            {
                canvas.drawOval((RectF) shape, layerPaints.get(i));
            }
        }
    }

    @Override
    public void setAlpha(final int alpha)
    {
        // A wallpaper is opaque: it stands for the ground of the conversation.
    }

    @Override
    public void setColorFilter(@Nullable final ColorFilter colorFilter)
    {
        // Never tinted: its colours are the palette's.
    }

    @Override
    public int getOpacity()
    {
        return PixelFormat.OPAQUE;
    }

    // ---- under a log ----

    /** The roles of the wallpaper in the palette in force of a context, by KqPaletteTokens.ROLES (the rest 0). */
    @NonNull
    static int[] paletteOf(@NonNull final Context context)
    {
        final int[] out = new int[KqPaletteTokens.ROLES.length];
        for (final String role : ROLES)
        {
            final int index = KqDerive.index(role);
            out[index] = AirUi.color(context, KqPaletteTokens.COLORS[index]);
        }
        return out;
    }

    /**
     * The wallpaper of every chat of the open profile under the root of a conversation's log, in the palette in force
     * of its context; a plain ground (none, a solid, a photo not on this phone) is a colour, as before. Called as the log
     * is made and when it comes back: nothing is made again while the wallpaper and the palette are those it draws.
     */
    static void under(@NonNull final View log)
    {
        final Context context = log.getContext();
        final KqBackground.Background background = ProfileAppearance.background();
        final int[] palette = paletteOf(context);
        final Drawable now = log.getBackground();
        if (plain(background))
        {
            final int colour = groundOf(background, palette);
            if (!(now instanceof ColorDrawable) || ((ColorDrawable) now).getColor() != colour)
            {
                log.setBackgroundColor(colour);
            }
            return;
        }
        final float density = context.getResources().getDisplayMetrics().density;
        if (now instanceof KqWallpaper && ((KqWallpaper) now).draws(background, palette, density))
        {
            return;
        }
        log.setBackground(new KqWallpaper(background, palette, density));
    }
}
