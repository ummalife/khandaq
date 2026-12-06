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
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.View;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * KHANDAQ (task 16, stage 3, design/DESIGN.md "Chat backgrounds"): a wallpaper drawn under the log of a conversation,
 * never moving with it (the background of the log's root, which the list scrolls inside). The ground is chat-ground of
 * the palette in force (the person's colours included), or a solid colour's colour of the side drawn, moved by the
 * brightness in OKLCH lightness. A chat's own wallpaper wins over the wallpaper of every chat (part 2). A pattern's
 * tile is drawn once at full opacity into an alpha mask, clipped to it, and repeated over the ground by a BitmapShader
 * in ink-3 at the pattern's alpha, so where two strokes cross nothing grows darker; one mask per pattern, scale and
 * screen density, two kept. Aurora's blobs and the dunes' bands, and a gradient, are made once per size of the view.
 * Nothing is mirrored from right to left; nothing moves at rest.
 * <p>
 * Part 3 ("Your photo"): a photo is its picture aspect-filled and centred, never stretched, under chat-ground at the
 * alpha of the dim of the side drawn. A conversation decodes the stored file once off the main thread and keeps that
 * one bitmap while its log lives; a photo whose file is not on this phone is drawn as none (ProfileAppearance).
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
    /** The side drawn: light, dark or black (a solid colour has one colour for the light side, one for the night). */
    @NonNull
    private final String side;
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
    /** A photo's picture (as stored: upright, blurred); null for the other kinds. */
    @Nullable
    final Bitmap picture;
    @Nullable
    private Paint picturePaint = null;
    private final Matrix pictureFill = new Matrix();
    @Nullable
    private Paint veilPaint = null;

    KqWallpaper(@NonNull final KqBackground.Background background, @NonNull final int[] palette,
                @NonNull final String side, final float density)
    {
        this(background, palette, side, density, null);
    }

    /** A wallpaper; a photo with its picture (none without one: then it is drawn as its plain ground). */
    KqWallpaper(@NonNull final KqBackground.Background background, @NonNull final int[] palette,
                @NonNull final String side, final float density, @Nullable final Bitmap picture)
    {
        this.picture = KqBackground.PHOTO.equals(background.kind) ? picture : null;
        if (this.picture != null)
        {
            picturePaint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
            // Over the picture lies chat-ground at the alpha of the dim of the side drawn.
            final Paint veil = new Paint();
            veil.setColor(KqBackground.withAlpha(palette[KqDerive.index("chat-ground")], background.dim(side)));
            veilPaint = veil;
        }
        this.background = background;
        this.palette = palette.clone();
        this.side = side;
        this.density = density;
        ground = groundOf(background, palette, side);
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

    /**
     * The ground a wallpaper stands on: a solid's colour of the side drawn (light, dark or black) or the palette's
     * chat-ground, moved by the brightness.
     */
    @ColorInt
    static int groundOf(@NonNull final KqBackground.Background background, @NonNull final int[] palette,
                        @NonNull final String side)
    {
        if (KqBackground.SOLID.equals(background.kind) && background.colour(side) != null)
        {
            return KqBackground.groundOf(KqDerive.parse(background.colour(side)), background.brightness);
        }
        if (KqBackground.PHOTO.equals(background.kind))
        {
            // A photo stands on chat-ground: under its picture, or alone while the picture is not here.
            return palette[KqDerive.index("chat-ground")];
        }
        return KqBackground.groundOf(palette, background.brightness);
    }

    /**
     * Whether a wallpaper is laid as a plain ground by {@link #lay}: none, a solid colour, or a photo without its
     * picture (a photo is laid with its picture by {@link #layPhoto}).
     */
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

    /** Whether this drawable draws that wallpaper on that palette and side at that density. */
    boolean draws(@NonNull final KqBackground.Background other, @NonNull final int[] otherPalette,
                  @NonNull final String otherSide, final float otherDensity)
    {
        return background.equals(other) && density == otherDensity && side.equals(otherSide)
               && Arrays.equals(palette, otherPalette);
    }

    /** The picture this drawable holds for a photo, when it is that photo's; null otherwise. */
    @Nullable
    Bitmap pictureOf(@Nullable final String photo)
    {
        return picture != null && photo != null && photo.equals(background.photo) ? picture : null;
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
        if (picture != null)
        {
            // Aspect-filled and centred: the picture covers the view, cut on the longer way, never stretched.
            final float scale = Math.max(width / picture.getWidth(), height / picture.getHeight());
            pictureFill.setScale(scale, scale);
            pictureFill.postTranslate(bounds.left + (width - picture.getWidth() * scale) / 2,
                                      bounds.top + (height - picture.getHeight() * scale) / 2);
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
                // At the soft share of the ink's alpha in its middle, as the waves (design/DESIGN.md, 06.12.2026).
                final int middle = KqBackground.withAlpha(colour, alpha * KqBackgroundTokens.INK_SOFT);
                final RadialGradient shader = new RadialGradient(cx, cy, rx, middle, KqBackground.withAlpha(colour, 0),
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
        if (picture != null && picturePaint != null && veilPaint != null)
        {
            canvas.save();
            canvas.clipRect(bounds);
            canvas.drawBitmap(picture, pictureFill, picturePaint);
            canvas.restore();
            canvas.drawRect(bounds, veilPaint);
            return;
        }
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

    /** The side a context draws: light, or the night side in force of the open profile (dark or black). */
    @NonNull
    static String sideOf(@NonNull final Context context)
    {
        return KqPalette.isNight(context.getResources().getConfiguration()) ? ProfileAppearance.darkVariant()
                                                                             : AppearanceDocument.VARIANT_LIGHT;
    }

    /**
     * What a chat's conversation draws under the root of its log, in the palette in force of its context: the chat's
     * own wallpaper, else the wallpaper of every chat of the open profile ({@code chatKey} the person's public key or
     * the group's chat id; null for a conversation that has none of its own, Saved messages). A plain ground (none, a
     * solid, a photo not on this phone) is a colour, as before. Called as the log is made and when it comes back:
     * nothing is made again while the wallpaper, the palette and the side are those it draws. A photo's file is
     * decoded off the main thread, the plain ground standing meanwhile; the log keeps that one bitmap while it lives.
     */
    static void under(@NonNull final View log, @Nullable final String chatKey)
    {
        final Context context = log.getContext();
        final KqBackground.Background background = ProfileAppearance.chatBackground(chatKey).background;
        final DisplayMetrics metrics = context.getResources().getDisplayMetrics();
        place(log, background, paletteOf(context), sideOf(context), metrics.density,
              Math.max(metrics.widthPixels, metrics.heightPixels));
    }

    /**
     * A wallpaper laid under a log on a palette and a side at a density: as {@link #lay}, a photo with its picture,
     * the stored file decoded off the main thread for a screen whose longer side is {@code longest} pixels while the
     * plain ground stands (nothing when its file is not here).
     */
    static void place(@NonNull final View log, @NonNull final KqBackground.Background background,
                      @NonNull final int[] palette, @NonNull final String side, final float density, final int longest)
    {
        if (!KqBackground.PHOTO.equals(background.kind))
        {
            lay(log, background, palette, side, density);
            return;
        }
        // The log made and coming back asks twice: one decoding of the file is enough.
        final boolean decoding = background.equals(WAITING.get(log));
        if (layPhoto(log, background, palette, side, density, null) || decoding)
        {
            return;
        }
        final File file = ProfileAppearance.photoFile(background.photo);
        if (file == null)
        {
            return;
        }
        PHOTOS.execute(() -> {
            final Bitmap picture = KqPhotoPictures.decodeStored(file, longest);
            if (picture == null)
            {
                // The step only: never the file's name or its id.
                Log.i("trifa.KqWallpaper", "photo: stored file did not decode");
                return;
            }
            log.post(() -> {
                if (background.equals(WAITING.get(log)))
                {
                    layPhoto(log, background, palette, side, density, picture);
                }
            });
        });
    }

    /** The worker that decodes the stored photos of conversations, one at a time. */
    private static final ExecutorService PHOTOS =
            Executors.newSingleThreadExecutor(run -> {
                final Thread thread = new Thread(run, "kq-wallpaper-photo");
                thread.setDaemon(true);
                return thread;
            });
    /** The photo each log waits for while its file decodes (main thread); another wallpaper laid takes its place. */
    private static final WeakHashMap<View, KqBackground.Background> WAITING = new WeakHashMap<>();

    /**
     * A photo laid under a log with its picture: the picture given, else the one the log holds for this photo already.
     * Without either, its plain ground stands, the log waits for the picture, and false is returned.
     */
    static boolean layPhoto(@NonNull final View log, @NonNull final KqBackground.Background background,
                            @NonNull final int[] palette, @NonNull final String side, final float density,
                            @Nullable final Bitmap given)
    {
        final Drawable now = log.getBackground();
        if (now instanceof KqWallpaper && ((KqWallpaper) now).picture != null
            && ((KqWallpaper) now).draws(background, palette, side, density))
        {
            WAITING.remove(log);
            return true;
        }
        final Bitmap held = now instanceof KqWallpaper ? ((KqWallpaper) now).pictureOf(background.photo) : null;
        final Bitmap picture = given != null ? given : held;
        if (picture == null)
        {
            WAITING.put(log, background);
            final int colour = palette[KqDerive.index("chat-ground")];
            if (!(now instanceof ColorDrawable) || ((ColorDrawable) now).getColor() != colour)
            {
                log.setBackgroundColor(colour);
            }
            return false;
        }
        WAITING.remove(log);
        log.setBackground(new KqWallpaper(background, palette, side, density, picture));
        return true;
    }

    /**
     * A wallpaper laid under a log on a palette and a side at a density: a plain ground as a colour, any other as this
     * drawable; nothing made again while the log holds that drawing already.
     */
    static void lay(@NonNull final View log, @NonNull final KqBackground.Background background,
                    @NonNull final int[] palette, @NonNull final String side, final float density)
    {
        WAITING.remove(log);
        final Drawable now = log.getBackground();
        if (plain(background))
        {
            final int colour = groundOf(background, palette, side);
            if (!(now instanceof ColorDrawable) || ((ColorDrawable) now).getColor() != colour)
            {
                log.setBackgroundColor(colour);
            }
            return;
        }
        if (now instanceof KqWallpaper && ((KqWallpaper) now).draws(background, palette, side, density))
        {
            return;
        }
        log.setBackground(new KqWallpaper(background, palette, side, density));
    }
}
