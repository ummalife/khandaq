package com.zoffcc.applications.trifa;

import android.content.res.Configuration;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AppCompatDelegate;

import com.zoffcc.applications.sorm.OrmaDatabase;

import java.io.File;
import java.io.IOException;
import java.sql.SQLException;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.json.JSONObject;

/**
 * KHANDAQ (task 16, stage 2): the theme belongs to the profile (design/DESIGN.md, "One appearance document"). Its
 * document is the row {@link #PROFILE_KEY} of TRIFADatabaseGlobalsNew, in the encrypted database of the profile. The
 * choice is said as dark_mode_pref said it: "0" as in the system, "1" dark, "2" light.
 * <p>
 * Before a profile is open the app follows the system: the process starts so (MainApplication), and the screens
 * before a profile ({@link #beforeProfile}) keep the system's mode whatever the last profile chose, so they never
 * tell which space was opened last. The mode a profile chose comes in when it opens, before its main screen.
 * <p>
 * dark_mode_pref, the mode this phone kept for everyone before, is read once by a profile from before that holds no
 * document yet and is never written again; a profile made or moved in here takes nothing of it. So is global_font_size,
 * the old text size of seven steps (stage 4): a profile from before whose document holds no message size yet takes
 * it as `type.message` (tokens.json type-scale.android-steps), a new one starts at M.
 */
final class ProfileAppearance
{
    private static final String TAG = "trifa.ProfileAppear";

    /** The row of the profile's document in TRIFADatabaseGlobalsNew. */
    static final String PROFILE_KEY = "appearance";
    /** The mode of every profile before stage 2, in the shared preferences: read once, never written. */
    static final String LEGACY_KEY = "dark_mode_pref";
    /** The text size of every profile before stage 4, an index of the seven old sizes: read once, never written. */
    static final String LEGACY_FONT_KEY = "global_font_size";

    static final String SYSTEM = "0";
    static final String DARK = "1";
    static final String LIGHT = "2";

    /** Where the document of the open profile is kept. */
    interface Store
    {
        @Nullable
        String read();

        void write(@NonNull String json);
    }

    @Nullable
    private static AppearanceDocument document = null;
    @Nullable
    private static Store store = null;
    private static int generation = 0;
    /**
     * KHANDAQ (task 16, stage 2b, part 2): the theme a card of Appearance shows on the whole screen before Apply; null
     * while none is previewed. Never written: Apply writes it, Cancel, Back, leaving the screen or the app going to the
     * background drop it (design/DESIGN.md, "Themes on the clients").
     */
    @Nullable
    private static String preview = null;
    /**
     * KHANDAQ (task 16, stage 3, part 3): the folder of the open profile's photos (KqPhotoFolder), set by whoever opens
     * the profile before it opens; null without one (a photo then draws as none and nothing is swept).
     */
    @Nullable
    private static KqPhotoFolder photos = null;
    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, level F, 02.01.2027): no photo of the open profile is swept in this session. Its
     * opening found no document of a profile from before, or a stored one this version does not read, so which photos
     * the profile's document names is not known. A new profile has none of before. Set by each {@link #open}.
     */
    private static boolean sweepHeld = false;
    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, level F): the stored document is one this version does not read, and nothing has
     * been written over it since the opening: a choice that changes nothing writes nothing then ({@link #choose}).
     */
    private static boolean storedUnread = false;
    /**
     * KHANDAQ (task 16, stage 5): the document a preview of an imported look draws its text in, on the thread that
     * draws it and only while it does ({@link #drawIn}); the text settings read it in place of the open profile's.
     */
    private static final ThreadLocal<AppearanceDocument> drawing = new ThreadLocal<>();
    /**
     * KHANDAQ (task 16, stage 5): the mode of the look an import applied, for the screen that comes to the front next to
     * be made again in it ({@link #takeRemake}, KqActivity.onStart); null when none waits.
     */
    @Nullable
    private static String remake = null;

    private ProfileAppearance()
    {
    }

    /** The document the text settings are read from: the one a preview draws in on this thread, else the profile's. */
    @Nullable
    private static AppearanceDocument shown()
    {
        final AppearanceDocument previewed = drawing.get();
        return previewed != null ? previewed : document;
    }

    /**
     * The profile opens: its document, or for a profile without one, a document made of what this phone showed
     * before ({@code legacyChoice}) or, for a new profile, of the defaults, saved at once. A stored document this
     * version does not read is in force as one without a document, and stays stored as it is. Any thread; nothing is
     * applied here (see {@link #apply}). Returns the choice of the profile.
     */
    @NonNull
    static String open(@NonNull final Store profile, @Nullable final String legacyChoice, final boolean newProfile)
    {
        return open(profile, legacyChoice, null, newProfile);
    }

    /**
     * As {@link #open(Store, String, boolean)}, with what global_font_size kept ({@code legacyFontStep}, null when
     * nothing): a profile from before whose document holds no message size takes it once, written into the document;
     * a new profile writes M, so it never takes the phone's later.
     */
    @NonNull
    static synchronized String open(@NonNull final Store profile, @Nullable final String legacyChoice,
                                    @Nullable final String legacyFontStep, final boolean newProfile)
    {
        final String stored = profile.read();
        AppearanceDocument kept = AppearanceDocument.read(stored);
        // KHANDAQ (docs/KEEP-HISTORY.md, level F, 02.01.2027): a stored document this version does not read, one a
        // newer version wrote perhaps, is never written over here: the profile shows what the phone showed meanwhile,
        // and the first change of its appearance writes the document of now in its place. Taken for none, it had the
        // defaults written over it, and the sweep deleted every photo it named.
        final boolean readWhole = kept != null;
        final boolean unread = !readWhole && stored != null;
        boolean write = false;
        if (kept == null && newProfile)
        {
            // KHANDAQ (task 16, stage 4): a profile made on the phone starts with the compact chat list and M; one
            // from before reads as Regular, the row it showed. Restore writes the same document.
            kept = AppearanceDocument.newProfile();
            write = true;
        }
        else if (kept == null)
        {
            kept = new AppearanceDocument();
            kept.setMode(modeOf(legacyChoice == null ? SYSTEM : legacyChoice));
            write = true;
        }
        if (!kept.hasMessageSize())
        {
            // KHANDAQ (task 16, stage 4): the old text size moves into the profile. What reads as M stays unwritten
            // in a document from before, so opening one that shows the default writes nothing.
            final float message = newProfile ? 1f : KqTypeScale.fromAndroidStep(legacyFontStep);
            if (newProfile || message != 1f)
            {
                kept.setMessageSize(message);
                write = true;
            }
        }
        if (write && !unread)
        {
            profile.write(kept.toJson());
        }
        document = kept;
        store = profile;
        storedUnread = unread;
        sweepHeld = !readWhole && !newProfile;
        if (sweepHeld)
        {
            Log.i(TAG, "open: no sweep in this session, the document was not read whole");
        }
        preview = null;
        remake = null;
        generation++;
        showText();
        // KHANDAQ (task 16, stage 3, part 3): at each opening of the profile, every file of its folder no entry names
        // goes (design/DESIGN.md "The sweep"): what a crash left, and every photo of a profile made or moved in here.
        sweep();
        return choiceOf(kept.mode());
    }

    /**
     * KHANDAQ (task 16, stage 3, part 3): the folder of the photos of the profile about to open (KqPhotoFolder.of on the
     * phone; a temporary folder in the tests). Before {@link #open}.
     */
    static synchronized void usePhotos(@Nullable final KqPhotoFolder folder)
    {
        photos = folder;
    }

    /**
     * The sweep of the open profile's folder by its document, never in a session whose opening did not read the
     * document whole (sweepHeld); called holding the lock of the class.
     */
    private static void sweep()
    {
        if (photos == null || document == null || sweepHeld)
        {
            return;
        }
        try
        {
            final int gone = photos.sweep(document.json());
            if (gone > 0)
            {
                // The count only: never a name, an id or a path (design/DESIGN.md "Nothing leaves the device").
                Log.i(TAG, "sweep: " + gone + " removed");
            }
        }
        catch (RuntimeException e)
        {
            Log.i(TAG, "sweep:EE");
        }
    }

    /**
     * The profile closes (Log out): nothing reads its mode any more. The night mode in force is left as it is, so
     * no screen of the closing session is drawn again; the screens before a profile follow the system by themselves,
     * and the next profile sets its own when it opens.
     */
    static synchronized void close()
    {
        document = null;
        store = null;
        photos = null;
        preview = null;
        remake = null;
        generation++;
        showText();
    }

    static synchronized boolean isOpen()
    {
        return document != null;
    }

    /** The choice in force: the open profile's, or as in the system before a profile opens. */
    @NonNull
    static synchronized String choice()
    {
        return document == null ? SYSTEM : choiceOf(document.mode());
    }

    /** A choice made in the app: written into the open profile, then in force. Main thread. */
    static void choose(@NonNull final String choice)
    {
        synchronized (ProfileAppearance.class)
        {
            if (document != null && store != null)
            {
                final String before = document.toJson();
                document.setMode(modeOf(choice));
                // KHANDAQ (docs/KEEP-HISTORY.md, level F): a choice that changes nothing writes nothing over a stored
                // document this version does not read.
                if (!storedUnread || !before.equals(document.toJson()))
                {
                    try
                    {
                        store.write(document.toJson());
                        storedUnread = false;
                    }
                    catch (RuntimeException e)
                    {
                        // In force for this session all the same; the next open reads what was kept before.
                        Log.i(TAG, "choose:EE:" + e.getMessage());
                    }
                }
            }
        }
        apply(choice);
    }

    /**
     * KHANDAQ (task 16, stage 4): the chat list of the open profile, regular or compact; before a profile opens,
     * Regular.
     */
    @NonNull
    static synchronized String density()
    {
        return document == null ? AppearanceDocument.DENSITY_REGULAR : document.density();
    }

    /** The face of Latin and Cyrillic in people's words: plex or system; Plex before a profile opens. */
    @NonNull
    static synchronized String latin()
    {
        final AppearanceDocument shown = shown();
        return shown == null ? AppearanceDocument.FACE_PLEX : shown.latin();
    }

    /** The face of Arabic in people's words: plex, naskh or system; Plex before a profile opens. */
    @NonNull
    static synchronized String arabic()
    {
        final AppearanceDocument shown = shown();
        return shown == null ? AppearanceDocument.FACE_PLEX : shown.arabic();
    }

    /** KHANDAQ (task 16, stage 4): the message size of the open profile; M before a profile opens. */
    static synchronized float messageSize()
    {
        final AppearanceDocument shown = shown();
        return shown == null ? 1f : shown.messageSize();
    }

    /**
     * KHANDAQ (task 16, stage 4): the interface size of the open profile; M before a profile opens, so the sign-in and
     * the first launch are as the system draws them (KqInterfaceSize).
     */
    static synchronized float interfaceSize()
    {
        return document == null ? 1f : document.interfaceSize();
    }

    /** Whether message text is one step heavier (Heavier); Regular before a profile opens. */
    static synchronized boolean heavier()
    {
        final AppearanceDocument shown = shown();
        return shown != null && shown.heavier();
    }

    /** The line spacing of message text; Normal before a profile opens. */
    @NonNull
    static synchronized KqTypeScale.Spacing spacing()
    {
        final AppearanceDocument shown = shown();
        return shown == null ? KqTypeScale.Spacing.NORMAL : shown.spacing();
    }

    /**
     * Whether the text settings are the defaults: the message size and the interface size M, Regular, Normal, Plex for
     * every script.
     */
    static synchronized boolean textIsDefault()
    {
        return messageSize() == 1f && interfaceSize() == 1f && !heavier() && spacing() == KqTypeScale.Spacing.NORMAL
               && AppearanceDocument.FACE_PLEX.equals(latin()) && AppearanceDocument.FACE_PLEX.equals(arabic());
    }

    /**
     * How many times a profile opened or closed, or the chat list, the faces or the text settings were chosen, in
     * this process: the list made before a choice binds its rows again when it comes back (AirFragment). Message text
     * takes the faces, its size, weight and spacing on every bind (AirTranscript.bodySize).
     */
    static synchronized int generation()
    {
        return generation;
    }

    // ---- the theme (task 16, stage 2b, part 2; design/DESIGN.md "Themes on the clients") ----

    /** The theme the open profile chose: an authored id of the tokens, or "custom"; Air before a profile opens. */
    @NonNull
    static synchronized String theme()
    {
        return document == null ? KqPaletteTokens.THEMES[0] : document.theme();
    }

    /**
     * The authored theme the screens are drawn in: the one previewed, else the open profile's (for the person's
     * colours, their base); Air before a profile opens.
     */
    @NonNull
    static synchronized String paletteTheme()
    {
        if (preview != null)
        {
            return preview;
        }
        return document == null ? KqPaletteTokens.THEMES[0] : document.theme(false).base;
    }

    /** Black background in the dark theme, the open profile's; off before a profile opens. */
    static synchronized boolean black()
    {
        return document != null && document.black();
    }

    /** The theme previewed on Appearance and not applied, or null. */
    @Nullable
    static synchronized String preview()
    {
        return preview;
    }

    /**
     * A tap on a theme card: the theme is drawn on the whole screen until Apply or Cancel, and nothing is written. The
     * card of the theme in force ends a preview (Cancel); another card previews that one. True when the preview
     * changed, so the screen is made again in it.
     */
    static synchronized boolean previewTheme(@NonNull final String theme)
    {
        if (document == null)
        {
            return false;
        }
        final String next = theme.equals(document.theme()) ? null : theme;
        if (next == null ? preview == null : next.equals(preview))
        {
            return false;
        }
        preview = next;
        return true;
    }

    /** Cancel, Back, leaving Appearance or the app going to the background: the theme in force again. */
    static synchronized boolean cancelPreview()
    {
        if (preview == null)
        {
            return false;
        }
        preview = null;
        return true;
    }

    /** Apply: the theme previewed is written into the open profile; the person's colours stay as they were. */
    static boolean applyPreview()
    {
        synchronized (ProfileAppearance.class)
        {
            if (preview == null || document == null || store == null)
            {
                return false;
            }
            document.setTheme(preview);
            preview = null;
            keep();
            return true;
        }
    }

    /**
     * Black background in the dark theme, written into the open profile at once, as the mode is. It changes the dark
     * side alone: the caller makes a dark screen again in it.
     */
    static boolean chooseBlack(final boolean black)
    {
        synchronized (ProfileAppearance.class)
        {
            if (document == null || store == null || document.black() == black)
            {
                return false;
            }
            document.setBlack(black);
            keep();
            return true;
        }
    }

    // ---- the person's colours (task 16, stage 2b, part 3; design/DESIGN.md "Your colours") ----

    /**
     * Task 56 (level 4): what the app draws of the person's colours, by base, side, seeds and whether this device
     * draws screens: worked out once per choice and side.
     */
    private static final Map<String, Drawn> drawnSides = new HashMap<>();

    /** What the app draws of a person's colours on a side: the seeds it takes (KqDerive.drawnSeeds), their palette. */
    private static final class Drawn
    {
        @NonNull
        final KqDerive.Seeds seeds;
        @NonNull
        final KqDerive.Palette palette;

        Drawn(@NonNull final KqDerive.Seeds seeds, @NonNull final KqDerive.Palette palette)
        {
            this.seeds = seeds;
            this.palette = palette;
        }
    }

    /**
     * The roles of the person's colours on a screen drawn by night or by day (KqPalette.color reads the bubble fills,
     * inks, meta, links, plates, the seen mark, the accent and the ground of it; on Android 11 and later every role
     * through KqCustomColours), in the order of KqPaletteTokens.ROLES: the base's palette with the person's seeds of
     * that side derived over it, their bars and screens among them (task 56) as the app draws them ({@link #drawn}).
     * Null while the theme is not "custom", a theme is previewed, or no profile is open.
     */
    @Nullable
    static synchronized int[] customInForce(final boolean night)
    {
        final Drawn inForce = drawnInForce(night);
        return inForce == null ? null : inForce.palette.colors;
    }

    /**
     * Task 56 (level 4, design/DESIGN.md "Colours of the whole app"): the roles of the person's bars on a screen drawn
     * by night or by day, by KqDeriveTokens.BAR_ROLES, laid over the palette of {@link #customInForce}; null where that
     * is, or when the side has no bars seed.
     */
    @Nullable
    static synchronized int[] barsInForce(final boolean night)
    {
        final Drawn inForce = drawnInForce(night);
        return inForce == null ? null : inForce.palette.bars;
    }

    @Nullable
    private static Drawn drawnInForce(final boolean night)
    {
        if (document == null || preview != null || !AppearanceDocument.THEME_CUSTOM.equals(document.theme()))
        {
            return null;
        }
        final String variant = !night ? AppearanceDocument.VARIANT_LIGHT
                                      : document.black() ? AppearanceDocument.VARIANT_BLACK
                                                         : AppearanceDocument.VARIANT_DARK;
        return drawn(document.theme(false).base, document.everySeed(variant), variant);
    }

    /**
     * What the app draws of a person's seeds over a base on a side (task 56): every seed, their screens only where
     * this device draws them (KqCustomColours.drawsScreens) and while no warning of theirs holds Apply
     * (KqDerive.drawnSeeds); worked out once and kept while the process lives.
     */
    @NonNull
    private static Drawn drawn(@NonNull final String base, @NonNull final Map<String, String> seeds,
                               @NonNull final String variant)
    {
        final boolean screens = KqCustomColours.drawsScreens();
        final String key = base + "/" + variant + "/" + seeds + "/" + screens;
        Drawn made = drawnSides.get(key);
        if (made == null)
        {
            if (drawnSides.size() >= 16)
            {
                drawnSides.clear();
            }
            final KqDerive.Seeds taken = KqDerive.drawnSeeds(
                    base, KqDerive.colours(seeds, AppearanceDocument.ALL_SEEDS), variant, screens);
            made = new Drawn(taken, KqDerive.derivePalette(taken, variant));
            drawnSides.put(key, made);
        }
        return made;
    }

    /**
     * Task 56 (level 5, design/DESIGN.md "Export and import, in detail"): what the app will draw of the person's
     * colours of {@code document} on a side (light, dark or black) once that document is in force, as it draws those
     * in force ({@link #customInForce}, {@link #barsInForce}): the palette and the bars of the preview of an import.
     * Null for an authored theme.
     */
    @Nullable
    static synchronized KqDerive.Palette drawnOf(@NonNull final AppearanceDocument document,
                                                 @NonNull final String variant)
    {
        if (!AppearanceDocument.THEME_CUSTOM.equals(document.theme()))
        {
            return null;
        }
        return drawn(document.theme(false).base, document.everySeed(variant), variant).palette;
    }

    /**
     * What "Your colours" opens with: the base, the theme in force (its authored theme, or the base of the person's
     * colours while they are the theme), and the colours stored, when their base is that theme, of the light side then
     * the dark one, bars and screens among them (task 56, level 5); none before a profile opens.
     */
    @NonNull
    static synchronized Opening openColours()
    {
        if (document == null)
        {
            return new Opening(KqPaletteTokens.THEMES[0], new LinkedHashMap<>(), new LinkedHashMap<>(), false);
        }
        final String base = document.theme(false).base;
        final boolean ours = base.equals(document.customBase());
        return new Opening(base, ours ? document.everySeed(AppearanceDocument.VARIANT_LIGHT) : new LinkedHashMap<>(),
                           ours ? document.everySeed(AppearanceDocument.VARIANT_DARK) : new LinkedHashMap<>(),
                           document.black());
    }

    /** What "Your colours" opens with (openColours). */
    static final class Opening
    {
        @NonNull
        final String base;
        @NonNull
        final Map<String, String> light;
        @NonNull
        final Map<String, String> dark;
        /** Whether the dark side is drawn black. */
        final boolean black;

        Opening(@NonNull final String base, @NonNull final Map<String, String> light,
                @NonNull final Map<String, String> dark, final boolean black)
        {
            this.base = base;
            this.light = light;
            this.dark = dark;
            this.black = black;
        }
    }

    /**
     * Apply of "Your colours": `theme` custom and the colours of both sides over the base written into the open
     * profile; an open preview of a theme goes. False before a profile opens.
     */
    static boolean applyColours(@NonNull final String base, @NonNull final Map<String, String> light,
                                @NonNull final Map<String, String> dark)
    {
        synchronized (ProfileAppearance.class)
        {
            if (document == null || store == null)
            {
                return false;
            }
            document.setCustom(base, light, dark);
            preview = null;
            keep();
            return true;
        }
    }

    // ---- the chat wallpapers (task 16, stage 3, part 1; design/DESIGN.md "Chat backgrounds") ----

    /** The authored palettes derived for the fit of a wallpaper, by theme and side: derived once per process. */
    private static final Map<String, int[]> authoredPalettes = new HashMap<>();

    /**
     * The wallpaper of every chat of the open profile, as the conversations draw it: as it is read, a photo whose file
     * is not on this phone as none (task 16, stage 3, part 3, derive.drawn_background); none before a profile opens.
     */
    @NonNull
    static synchronized KqBackground.Background background()
    {
        return chatBackground(null).background;
    }

    /**
     * Apply of Chat wallpaper: the wallpaper of every chat written into the open profile; the conversations draw it
     * when they come back. False before a profile opens or when it is the one stored.
     */
    static boolean applyBackground(@NonNull final KqBackground.Background background)
    {
        return applyPhoto(null, background, null, null);
    }

    /**
     * KHANDAQ (task 16, stage 3, part 2): what the conversation of a chat draws (its key the person's public key or
     * the group's chat id): the chat's own entry, else the wallpaper of every chat; every chat's for a null key, and
     * none before a profile opens. Part 3: a photo whose file is not in the profile's folder draws as none in the same
     * scope, and its entry stays (derive.drawn_background); the row of Appearance and the dossier say None for it.
     */
    @NonNull
    static synchronized KqBackground.Resolved chatBackground(@Nullable final String chatKey)
    {
        if (document == null)
        {
            return new KqBackground.Resolved(KqBackground.SCOPE_ALL, KqBackground.Background.none());
        }
        final KqBackground.Resolved resolved = document.chatBackground(chatKey);
        if (!KqBackground.PHOTO.equals(resolved.background.kind))
        {
            return resolved;
        }
        final String id = resolved.background.photo;
        return KqBackground.drawn(document.json(), chatKey,
                                  photos != null && photos.has(id) ? Collections.singleton(id)
                                                                   : Collections.<String>emptySet());
    }

    /**
     * KHANDAQ (task 16, stage 3, part 3): the samples kept in the entry a chat draws (its own, else every chat's;
     * derive.stored_samples), or null when it keeps no two well formed colours and the screen takes them again.
     */
    @Nullable
    static synchronized String[] storedSamples(@Nullable final String chatKey)
    {
        return document == null ? null : KqBackground.storedSamples(document.entryOf(chatKey));
    }

    /** The file of a photo of the open profile while it is in its folder; null otherwise. */
    @Nullable
    static synchronized File photoFile(@Nullable final String id)
    {
        return photos != null && photos.has(id) ? photos.file(id) : null;
    }

    /**
     * Apply on a chat's screen: the chat's own wallpaper written into the open profile; its conversation draws it
     * when it comes back. False before a profile opens or when the stored document stays as it was.
     */
    static boolean applyChatBackground(@NonNull final String chatKey,
                                       @NonNull final KqBackground.Background background)
    {
        return applyPhoto(chatKey, background, null, null);
    }

    /**
     * KHANDAQ (task 16, stage 3, part 3, design/DESIGN.md "Its id and its way to the disk"): Apply of a wallpaper with
     * a photo's samples and, for a newly chosen photo, its file: &lt;id&gt;.jpg.part written and renamed, then the
     * document (the chat's entry for a key, else `background`), then the sweep, all under the lock of the class, so no
     * other write sweeps the file between its rename and the document. {@code jpeg} null keeps the file there (a
     * changed Dim) or writes none (another kind). False before a profile opens, when the file could not be written
     * (nothing is written then), or when the stored document stays as it was. Any thread; not the main one with a
     * file.
     */
    static boolean applyPhoto(@Nullable final String chatKey, @NonNull final KqBackground.Background background,
                              @Nullable final String[] samples, @Nullable final byte[] jpeg)
    {
        synchronized (ProfileAppearance.class)
        {
            if (document == null || store == null)
            {
                return false;
            }
            if (jpeg != null)
            {
                if (photos == null || !KqBackground.PHOTO.equals(background.kind) || background.photo == null)
                {
                    return false;
                }
                try
                {
                    photos.write(background.photo, jpeg);
                }
                catch (IOException e)
                {
                    // The step and the size only (design/DESIGN.md "Nothing leaves the device").
                    Log.i(TAG, "photo: write failed, " + jpeg.length + " bytes");
                    return false;
                }
            }
            final String before = document.toJson();
            if (chatKey != null)
            {
                document.setChatBackground(chatKey, background, samples);
            }
            else
            {
                document.setBackground(background, samples);
            }
            if (before.equals(document.toJson()))
            {
                return false;
            }
            keep();
            return true;
        }
    }

    /**
     * Reset for this chat, at once: the chat's entry leaves the open profile, and it draws the wallpaper of every
     * chat again. False when it had none.
     */
    static boolean resetChatBackground(@NonNull final String chatKey)
    {
        synchronized (ProfileAppearance.class)
        {
            if (document == null || store == null || !document.resetChatBackground(chatKey))
            {
                return false;
            }
            keep();
            return true;
        }
    }

    /**
     * A chat goes (a contact removed, a group left or deleted): its own wallpaper goes with it (design/DESIGN.md "A
     * wallpaper for one chat, in detail"). Clearing its history keeps it. Any thread.
     */
    static void chatGone(@Nullable final String chatKey)
    {
        if (chatKey != null && !chatKey.isEmpty())
        {
            resetChatBackground(chatKey);
        }
    }

    /** The side the dark screens of the open profile draw: black while it asks for it, else dark. */
    @NonNull
    static synchronized String darkVariant()
    {
        return black() ? AppearanceDocument.VARIANT_BLACK : AppearanceDocument.VARIANT_DARK;
    }

    /**
     * The palette in force on a side (light, dark or black) by KqPaletteTokens.ROLES, the preview of a theme left
     * aside: the person's colours over their base while they are the theme, as the app draws them (task 56: their
     * screens where they are drawn, {@link #customInForce}), else the authored theme's palette (the vectors
     * "authored", to the last digit of its overlay). For the fit of a wallpaper on each side; derived once.
     */
    @NonNull
    static synchronized int[] palette(@NonNull final String variant)
    {
        if (document != null && AppearanceDocument.THEME_CUSTOM.equals(document.theme()))
        {
            return drawn(document.theme(false).base, document.everySeed(variant), variant).palette.colors;
        }
        final String theme = document == null ? KqPaletteTokens.THEMES[0] : document.theme();
        final String key = theme + "/" + variant;
        int[] made = authoredPalettes.get(key);
        if (made == null)
        {
            made = KqDerive.themePalette(theme, variant).colors;
            authoredPalettes.put(key, made);
        }
        return made;
    }

    /**
     * The seeds the palette in force on a side was derived from (as {@link #palette}): the person's colours over
     * their base while they are the theme, else the authored theme's. For the Fix of a solid colour that blends.
     */
    @NonNull
    static synchronized KqDerive.Seeds seeds(@NonNull final String variant)
    {
        if (document != null && AppearanceDocument.THEME_CUSTOM.equals(document.theme()))
        {
            return drawn(document.theme(false).base, document.everySeed(variant), variant).seeds;
        }
        return KqDerive.Seeds.of(document == null ? KqPaletteTokens.THEMES[0] : document.theme(), variant);
    }

    /**
     * Restore default appearance: the document of a new profile, with the keys this version does not know kept; an
     * open preview goes. Returns the choice of the mode it leaves (as in the system), for the caller to make the app
     * again in it.
     */
    @NonNull
    static String restoreDefaults()
    {
        synchronized (ProfileAppearance.class)
        {
            preview = null;
            if (document == null || store == null)
            {
                return choice();
            }
            document = document.restored();
            keep();
            showText();
            return choiceOf(document.mode());
        }
    }

    // ---- export and import (task 16, stage 5; design/DESIGN.md "Export and import, in detail") ----

    /**
     * The look of the open profile as it travels (KqExchange.lookOf): the portable keys as this phone reads them, a
     * photo wallpaper with its settings only when the person includes the photo; the defaults before a profile opens.
     */
    @NonNull
    static synchronized Map<String, Object> exportLook(final boolean includePhoto)
    {
        return KqExchange.lookOf(document == null ? null : document.json(), includePhoto);
    }

    /**
     * The stored file of the wallpaper of every chat while it is a photo whose file is in the profile's folder: what
     * "Include my photo" sends, and whose size it says; null otherwise, and the switch is not shown.
     */
    @Nullable
    static synchronized File exportPhoto()
    {
        final KqBackground.Background every = chatBackground(null).background;
        return KqBackground.PHOTO.equals(every.kind) ? photoFile(every.photo) : null;
    }

    /** The open profile's document as JSON, a copy; null before a profile opens. What a preview applies a look to. */
    @Nullable
    static synchronized JSONObject documentJson()
    {
        return document == null ? null : document.json();
    }

    /**
     * The text of a preview drawn in {@code look} (the document Apply would write): {@code draw} runs here, on this
     * thread, and every text setting it reads is the look's; other threads and what comes after read the profile's.
     */
    static void drawIn(@NonNull final AppearanceDocument look, @NonNull final Runnable draw)
    {
        final AppearanceDocument before = drawing.get();
        drawing.set(look);
        try
        {
            draw.run();
        }
        finally
        {
            if (before == null)
            {
                drawing.remove();
            }
            else
            {
                drawing.set(before);
            }
        }
    }

    /**
     * Apply of an imported look (design/DESIGN.md "Applying"): the look replaces the look of the open profile as a
     * whole (KqExchange.applyLook, the vectors "applies"), with "chats", every key this version does not know, and
     * density, type.interface and the wallpaper of every chat where the look leaves them out kept. A photo that
     * travelled is written the stage 3 way under the lock of the class: its file (.part, rename) under {@code photoId},
     * then the document with its samples, then the sweep, which removes the photo it replaced. Returns the choice of the
     * mode the look leaves, which the screen that comes to the front next is made again in ({@link #takeRemake}); null
     * before a profile opens, or when the photo's file could not be written (nothing is written then). Any thread; not
     * the main one with a photo.
     */
    @Nullable
    static String applyLook(@NonNull final Map<String, Object> look, @Nullable final String photoId,
                            @Nullable final String[] samples, @Nullable final byte[] jpeg)
    {
        synchronized (ProfileAppearance.class)
        {
            if (document == null || store == null)
            {
                return null;
            }
            if (KqExchange.travelled(look))
            {
                if (photos == null || jpeg == null || !KqBackground.isPhotoId(photoId))
                {
                    return null;
                }
                try
                {
                    photos.write(photoId, jpeg);
                }
                catch (IOException e)
                {
                    // The step and the size only (design/DESIGN.md "Privacy").
                    Log.i(TAG, "import: photo write failed, " + jpeg.length + " bytes");
                    return null;
                }
            }
            final AppearanceDocument written =
                    AppearanceDocument.read(KqExchange.applyLook(document.json(), look, photoId, samples).toString());
            if (written == null)
            {
                return null;
            }
            document = written;
            preview = null;
            keep();
            showText();
            remake = choiceOf(document.mode());
            return remake;
        }
    }

    /**
     * The mode of a look an import applied, once: the screen that comes to the front next is made again in it, as
     * Restore default appearance makes Settings again (ThemeTransitionHelper.remakeInChoice); null when none waits.
     */
    @Nullable
    static synchronized String takeRemake()
    {
        final String choice = remake;
        remake = null;
        return choice;
    }

    /** A choice of the chat list, written into the open profile. */
    static void chooseDensity(@NonNull final String density)
    {
        synchronized (ProfileAppearance.class)
        {
            if (document == null || store == null || document.density().equals(density))
            {
                return;
            }
            document.setDensity(density);
            keep();
        }
    }

    /** A choice of the faces per script, written into the open profile. */
    static void chooseFaces(@NonNull final String latin, @NonNull final String arabic)
    {
        synchronized (ProfileAppearance.class)
        {
            if (document == null || store == null
                || (document.latin().equals(latin) && document.arabic().equals(arabic)))
            {
                return;
            }
            document.setFaces(latin, arabic);
            keep();
        }
    }

    /** A choice of the message size (a preset or a size of the slider), written into the open profile. */
    static void chooseMessageSize(final float factor)
    {
        final float size = KqTypeScale.size(factor, KqTypeScale.Kind.MESSAGE);
        synchronized (ProfileAppearance.class)
        {
            if (document == null || store == null || (document.hasMessageSize() && document.messageSize() == size))
            {
                return;
            }
            document.setMessageSize(size);
            keep();
            showText();
        }
    }

    /**
     * A choice of the interface size (a preset or a size of the slider), written into the open profile. True when it
     * changed: the activity on screen is made again in it (KqInterfaceSize).
     */
    static boolean chooseInterfaceSize(final float factor)
    {
        final float size = KqTypeScale.size(factor, KqTypeScale.Kind.INTERFACE);
        synchronized (ProfileAppearance.class)
        {
            if (document == null || store == null || document.interfaceSize() == size)
            {
                return false;
            }
            document.setInterfaceSize(size);
            keep();
            return true;
        }
    }

    /** A choice of Heavier, written into the open profile. */
    static void chooseHeavier(final boolean heavier)
    {
        synchronized (ProfileAppearance.class)
        {
            if (document == null || store == null || document.heavier() == heavier)
            {
                return;
            }
            document.setHeavier(heavier);
            keep();
        }
    }

    /** A choice of the line spacing, written into the open profile. */
    static void chooseSpacing(@NonNull final KqTypeScale.Spacing spacing)
    {
        synchronized (ProfileAppearance.class)
        {
            if (document == null || store == null || document.spacing() == spacing)
            {
                return;
            }
            document.setSpacing(spacing);
            keep();
        }
    }

    /**
     * Default of the text settings: the message size and the interface size M, Regular, Normal and Plex for every
     * script, written into the open profile (design/DESIGN.md, "Font settings": Default puts the section back). The
     * chat list stays. True when the interface size changed with it, so the activity is made again.
     */
    static boolean chooseDefaultText()
    {
        synchronized (ProfileAppearance.class)
        {
            if (document == null || store == null || textIsDefault())
            {
                return false;
            }
            final boolean resized = document.interfaceSize() != 1f;
            document.setInterfaceSize(1f);
            document.setMessageSize(1f);
            document.setHeavier(false);
            document.setSpacing(KqTypeScale.Spacing.NORMAL);
            document.setFaces(AppearanceDocument.FACE_PLEX, AppearanceDocument.FACE_PLEX);
            keep();
            showText();
            return resized;
        }
    }

    /**
     * The views of the older layouts size message text by the index of the old table (TRIFAGlobals.MESSAGE_TEXT_SIZE);
     * it follows the message size in force, the nearest of the old sizes. Called holding the lock of the class.
     */
    private static void showText()
    {
        MainActivity.PREF__global_font_size = KqTypeScale.androidStep(document == null ? 1f
                                                                                       : document.messageSize());
    }

    /**
     * Writes the open document and counts the choice, then sweeps the folder of its photos (task 16, stage 3, part 3:
     * after each write of the document, a replaced, reset or restored photo and a gone chat's go); called holding the
     * lock of the class.
     */
    private static void keep()
    {
        generation++;
        try
        {
            store.write(document.toJson());
        }
        catch (RuntimeException e)
        {
            // In force for this session all the same; the next open reads what was kept before. Nothing is swept: the
            // kept document may still name a photo this one does not.
            Log.i(TAG, "keep:EE:" + e.getMessage());
            return;
        }
        // KHANDAQ (docs/KEEP-HISTORY.md, level F): the document of now is stored, in place of one not read too.
        storedUnread = false;
        sweep();
    }

    /**
     * A profile made or moved in on this phone is about to open: it starts as in the system, so the main screen is
     * made once, in the mode it keeps. Main thread.
     */
    static void startNewProfile()
    {
        close();
        apply(SYSTEM);
    }

    /** The choice in force for every screen not pinned by {@link #beforeProfile}. Main thread. */
    static void apply(@NonNull final String choice)
    {
        MainApplication.applyDarkModeFromPref(choice);
    }

    /**
     * A screen before a profile (the launch screen's activity, the sign-in, the first launch) keeps the system's mode,
     * whatever the default of the app is. Before super.onCreate. AppCompat then does not draw it again when a
     * profile's mode comes in under it.
     */
    static void beforeProfile(@NonNull final AppCompatActivity activity)
    {
        activity.getDelegate().setLocalNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);
    }

    /** Whether a choice draws dark, the system being dark or not. */
    static boolean nightOf(@NonNull final String choice, final boolean systemNight)
    {
        switch (choice)
        {
            case SYSTEM:
                return systemNight;
            case DARK:
                return true;
            default:
                return false;
        }
    }

    /** Whether a configuration draws dark. */
    static boolean nightOf(@NonNull final Configuration configuration)
    {
        return (configuration.uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
    }

    /** The store of the open database: TRIFADatabaseGlobalsNew. */
    @NonNull
    static Store profileDatabase()
    {
        return new Store()
        {
            /**
             * KHANDAQ (docs/KEEP-HISTORY.md, 01.01.2027): null only for a profile with no row of the document; a read
             * that failed throws, where get_g_opts says null for both. Taken for no row, it made open() write a
             * document of defaults over the profile's, and the sweep delete every photo the profile's named.
             */
            @Nullable
            @Override
            public String read()
            {
                final List<Object[]> rows;
                try
                {
                    rows = OrmaDatabase.query_rows_with_args(
                            "SELECT value FROM TRIFADatabaseGlobalsNew WHERE key = ?", 1, PROFILE_KEY);
                }
                catch (SQLException e)
                {
                    throw new IllegalStateException("the appearance did not read: " + e.getMessage(), e);
                }
                final Object value = rows.isEmpty() ? null : rows.get(0)[0];
                return value == null ? null : value.toString();
            }

            @Override
            public void write(@NonNull final String json)
            {
                HelperGeneric.set_g_opts(PROFILE_KEY, json);
            }
        };
    }

    /** A dark_mode_pref value as the document says it; anything but "0" and "1" was light (applyDarkModeFromPref). */
    @NonNull
    static String modeOf(@NonNull final String choice)
    {
        switch (choice)
        {
            case SYSTEM:
                return AppearanceDocument.MODE_SYSTEM;
            case DARK:
                return AppearanceDocument.MODE_DARK;
            default:
                return AppearanceDocument.MODE_LIGHT;
        }
    }

    @NonNull
    static String choiceOf(@NonNull final String mode)
    {
        switch (mode)
        {
            case AppearanceDocument.MODE_DARK:
                return DARK;
            case AppearanceDocument.MODE_LIGHT:
                return LIGHT;
            default:
                return SYSTEM;
        }
    }
}
