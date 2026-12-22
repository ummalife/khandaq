package com.zoffcc.applications.trifa;

import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ProviderInfo;
import android.content.res.AssetFileDescriptor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.webkit.MimeTypeMap;

import androidx.core.content.FileProvider;
import androidx.test.core.app.ApplicationProvider;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.junit.Assume.assumeTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (task 46, docs/LINKS.md section 5): an open group's link from its dossier, Copy link, Share link with the
 * words "Join «G» on Khandaq: <link>", the line on its password and the QR code of the link; and the preview of the
 * share sheet, drawn on the phone, for the group's link and for one's own: the name, the tile, never a photo.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class GroupLinkShareTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String RES = "src/main/res/";
    private static final String VECTORS = "../../../tools/links/link_vectors.json";
    private static final String GROUP = "C28CE59C13D3BCD9F8A398F570803A46F74901571C7F832AA3CF31101CFE6604";
    private static final String FSI = "\u2068";
    private static final String PDI = "\u2069";

    /** The app's folders in this test: the delete guard lets the pictures before go from them alone. */
    @Rule
    public final OwnFolders folder = new OwnFolders();

    // ---- the link ----

    @Test
    public void the_link_of_an_open_group_is_the_builders_of_the_vectors() throws IOException
    {
        // tools/links/link_vectors.json, never a copy: the group's key with its name as the hint, cut at 48 bytes.
        for (final String id : new String[]{"build-g", "build-g-name", "build-g-long-name"})
        {
            final JsonObject vector = buildCase(id);
            final JsonElement name = vector.get("name");
            final String want = vector.getAsJsonObject("expect").get("web").getAsString();
            final String ident = vector.get("ident").getAsString();
            assertEquals(id, want, GroupLink.of(ident, name.isJsonNull() ? null : name.getAsString()));
            // The dossier's key is upper case; a stored one is lower case.
            assertEquals(id, want, GroupLink.of(ident.toLowerCase(Locale.ROOT),
                                                name.isJsonNull() ? null : name.getAsString()));
        }
        assertEquals(GroupLink.of(GROUP, null), GroupLink.of(GROUP, ""));
        // No link for what is no group's key.
        assertNull(GroupLink.of(null, "Семья"));
        assertNull(GroupLink.of("", "Семья"));
        assertNull(GroupLink.of(GROUP.substring(2), "Семья"));
        assertNull(GroupLink.of("Z" + GROUP.substring(1), "Семья"));
    }

    @Test
    public void the_words_name_the_group_isolated_or_say_the_group() throws IOException
    {
        final String link = GroupLink.of(GROUP, "Семья");
        final String en = read(RES + "values/strings_links.xml");
        final String ru = read(RES + "values-ru/strings_links.xml");
        final String enNamed = string(en, "link_group_share_text_format");
        final String enUnnamed = string(en, "link_group_share_text_unnamed_format");
        final String ruNamed = string(ru, "link_group_share_text_format");
        final String ruUnnamed = string(ru, "link_group_share_text_unnamed_format");
        // docs/LINKS.md section 5: the texts of the contract.
        assertEquals("Join «%1$s» on Khandaq: %2$s", enNamed);
        assertEquals("Join the group on Khandaq: %1$s", enUnnamed);
        assertEquals("Вступайте в «%1$s» в Khandaq: %2$s", ruNamed);
        assertEquals("Вступайте в группу в Khandaq: %1$s", ruUnnamed);
        assertEquals("Share link", string(en, "link_group_share"));
        assertEquals("Поделиться ссылкой", string(ru, "link_group_share"));
        assertEquals("The password is not in the link: send it separately.", string(en, "link_group_password_note"));
        assertEquals("Пароля в ссылке нет: отправьте его отдельно.", string(ru, "link_group_password_note"));
        assertEquals("Group on Khandaq", string(en, "link_group_share_metadata"));
        assertEquals("Группа в Khandaq", string(ru, "link_group_share_metadata"));

        // The name as the app shows it, isolated (docs/NAMES.md section 6.2), so a right-to-left name keeps its place.
        assertEquals("Join «" + FSI + "Семья" + PDI + "» on Khandaq: " + link,
                     GroupLink.shareText(enNamed, enUnnamed, "Семья", link));
        assertEquals("Вступайте в «" + FSI + "Семья" + PDI + "» в Khandaq: " + link,
                     GroupLink.shareText(ruNamed, ruUnnamed, "Семья", link));
        assertEquals("Join «" + FSI + "عائلة" + PDI + "» on Khandaq: " + link,
                     GroupLink.shareText(enNamed, enUnnamed, "  عائلة \n", link));
        // Its controls are not the name's: a name of them alone is no name.
        assertEquals("Join «" + FSI + "Family" + PDI + "» on Khandaq: " + link,
                     GroupLink.shareText(enNamed, enUnnamed, "\u202EFamily", link));
        // A language written right to left: words that start with a Latin word keep their mark (the overlay of
        // src/ourwords is what the app shows and sends there), and the link goes as it is, so the apps it goes to and
        // our own readers find it.
        final String ur = read("src/ourwords/res/values-ur/our_words_direction.xml");
        final String urText = GroupLink.shareText(string(ur, "link_group_share_text_format"),
                                                  string(ur, "link_group_share_text_unnamed_format"), "Семья", link);
        assertTrue(urText, urText.startsWith("\u200FKhandaq") && urText.endsWith(" " + link));
        assertEquals(GROUP, KhandaqLink.groupKeyIn(urText));
        final String ar = read(RES + "values-ar/strings_links.xml");
        final String arText = GroupLink.shareText(string(ar, "link_group_share_text_format"),
                                                  string(ar, "link_group_share_text_unnamed_format"), "Семья", link);
        assertTrue(arText, arText.contains(FSI + "Семья" + PDI) && arText.endsWith(" " + link));
        assertEquals(GROUP, KhandaqLink.groupKeyIn(arText));
        // No name to show: the group.
        final String bare = GroupLink.of(GROUP, null);
        for (final String none : new String[]{null, "", "   ", "\u202E"})
        {
            assertEquals(String.valueOf(none), "Join the group on Khandaq: " + bare,
                         GroupLink.shareText(enNamed, enUnnamed, none, bare));
        }
    }

    // ---- what goes to the share sheet ----

    @Test
    public void the_intent_carries_the_words_and_the_preview_its_title_and_its_picture()
    {
        final Uri picture = Uri.parse("content://" + KhandaqProviders.STD_FILE_PROVIDER + "/tmpdir/link-preview/t.png");
        final Intent send = LinkShare.send("Join «Семья» on Khandaq: x", "Семья", picture);
        assertEquals(Intent.ACTION_SEND, send.getAction());
        // The words' type stays: the picture is the preview's, not something shared.
        assertEquals("text/plain", send.getType());
        assertNull(send.getData());
        assertEquals("Join «Семья» on Khandaq: x", send.getStringExtra(Intent.EXTRA_TEXT));
        assertEquals("Семья", send.getStringExtra(Intent.EXTRA_TITLE));
        final ClipData clip = send.getClipData();
        assertNotNull(clip);
        assertEquals(1, clip.getItemCount());
        assertEquals(picture, clip.getItemAt(0).getUri());
        assertTrue((send.getFlags() & Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0);
        assertFalse(send.hasExtra(Intent.EXTRA_STREAM));

        // Without a name or a picture: the words alone, and nothing to read.
        for (final String title : new String[]{null, ""})
        {
            final Intent words = LinkShare.send("Add me on Khandaq: x", title, null);
            assertEquals("Add me on Khandaq: x", words.getStringExtra(Intent.EXTRA_TEXT));
            assertFalse(words.hasExtra(Intent.EXTRA_TITLE));
            assertNull(words.getClipData());
            assertEquals(0, words.getFlags() & Intent.FLAG_GRANT_READ_URI_PERMISSION);
        }
    }

    @Test
    public void the_sheet_takes_the_picture_along_and_says_what_it_is_from_android_15()
    {
        final Uri picture = Uri.parse("content://" + KhandaqProviders.STD_FILE_PROVIDER + "/tmpdir/link-preview/t.png");
        final Intent send = LinkShare.send("Join «Семья» on Khandaq: x", "Семья", picture);
        final Intent sheet = LinkShare.chooser(send, "Share link", "Group on Khandaq", 34);
        assertEquals(Intent.ACTION_CHOOSER, sheet.getAction());
        assertEquals("Share link", sheet.getCharSequenceExtra(Intent.EXTRA_TITLE).toString());
        final Intent target = sheet.getParcelableExtra(Intent.EXTRA_INTENT);
        assertNotNull(target);
        assertEquals("Join «Семья» on Khandaq: x", target.getStringExtra(Intent.EXTRA_TEXT));
        // The sheet may read the picture: its grant and its clip go with it.
        assertTrue((sheet.getFlags() & Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0);
        assertNotNull(sheet.getClipData());
        assertEquals(picture, sheet.getClipData().getItemAt(0).getUri());
        // Android 14 and before show no line under the preview.
        assertFalse(sheet.hasExtra(Intent.EXTRA_METADATA_TEXT));
        assertEquals("Group on Khandaq",
                     LinkShare.chooser(send, "Share link", "Group on Khandaq", LinkShare.METADATA_SDK)
                              .getCharSequenceExtra(Intent.EXTRA_METADATA_TEXT).toString());
        assertEquals(35, LinkShare.METADATA_SDK);
        // One's own link has none.
        assertFalse(LinkShare.chooser(send, "Share profile", null, 36).hasExtra(Intent.EXTRA_METADATA_TEXT));
    }

    // ---- the picture ----

    @Test
    public void the_picture_is_the_tile_the_screens_draw()
    {
        final int communityLogo = 0xFF123456;
        final Context context = BubbleTokens.context(ApplicationProvider.getApplicationContext(), 1f,
                                                     id -> id == org.khandaq.messenger.R.drawable.kq_community_tile
                                                           ? new ColorDrawable(communityLogo) : null);
        final int side = 96;
        final int tone = AirModel.Tone.index(GROUP);
        final Bitmap group = LinkShare.tile(context, AirTileView.Kind.GROUP, "Семья", tone, false, side);
        assertEquals(side, group.getWidth());
        assertEquals(side, group.getHeight());
        // The soft ground of the group's tone over the light surface, under its initials; round corners.
        assertNear(AirTileView.toneGround(context, tone), group.getPixel(side / 2, 4));
        assertEquals(0, Color.alpha(group.getPixel(0, 0)));
        assertEquals(0, Color.alpha(group.getPixel(side - 1, side - 1)));
        assertTrue("its initials", differs(group, side / 2, side / 2, AirTileView.toneGround(context, tone)));

        // Ours: our initials on the accent.
        final Bitmap own = LinkShare.tile(context, AirTileView.Kind.ME, "Aisha Rahman", 0, false, side);
        assertNear(BubbleTokens.color("kq_accent", false), own.getPixel(side / 2, 4));
        assertTrue("our initials", differs(own, side / 2, side / 2, BubbleTokens.color("kq_accent", false)));

        // Khandaq Community: its logo, as on every screen that shows it.
        final Bitmap community = LinkShare.tile(context, AirTileView.Kind.GROUP, "Khandaq Community", tone, true, side);
        assertNear(communityLogo, community.getPixel(side / 2, side / 2));
    }

    @Test
    public void the_picture_is_written_as_a_png_in_place_of_the_ones_before() throws IOException
    {
        final File previews = new File(folder.getRoot(), LinkShare.PREVIEW_FOLDER);
        final Bitmap picture = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888);
        picture.eraseColor(0xFF2E7D32);
        final Context app = ApplicationProvider.getApplicationContext();
        final File first = LinkShare.write(app, picture, previews);
        final File second = LinkShare.write(app, picture, previews);
        assertFalse(first.exists());
        assertTrue(second.isFile());
        final String[] left = previews.list();
        assertNotNull(left);
        assertArrayEquals(new String[]{second.getName()}, left);
        assertTrue(second.getName().endsWith(".png"));
        final byte[] bytes = Files.readAllBytes(second.toPath());
        assertArrayEquals(new byte[]{(byte) 0x89, 'P', 'N', 'G'}, java.util.Arrays.copyOf(bytes, 4));
        final Bitmap back = BitmapFactory.decodeFile(second.getPath());
        assertEquals(8, back.getWidth());
        assertNear(0xFF2E7D32, back.getPixel(4, 4));
        // A folder that is not the app's own: nothing is written there, and nothing goes from it.
        final File elsewhere = new File(folder.getRoot().getParentFile(), "not-the-apps-" + System.nanoTime());
        try
        {
            LinkShare.write(app, picture, elsewhere);
            fail("a picture outside the app's folders");
        }
        catch (IOException expected)
        {
            assertFalse(elsewhere.exists());
        }
    }

    /**
     * The picture as the share sheet reads it, where Share link writes it: through the FileProvider of the manifest, by
     * the paths of its res/xml, a typed open of image/* giving the PNG (ContentResolver.loadThumbnail). A folder the
     * paths do not cover, an authority that is not the manifest's, or a file the provider does not call an image leaves
     * the sheet without its picture.
     */
    @Test
    public void the_sheet_reads_the_picture_through_the_apps_provider() throws Exception
    {
        final Context app = ApplicationProvider.getApplicationContext();
        // tmpdir where the app has it (ToxStart.makeFoldersAudioAndChannels); the rule puts it back after the test.
        MainActivity.SD_CARD_TMP_DIR = app.getExternalFilesDir(null).getAbsolutePath() + "/tmpdir/";
        final ProviderInfo provider = ManifestProviders.register(app, StdContentProvider.class);
        try
        {
            // The manifest's: the authority the app asks for, not exported, its grants given.
            assertEquals(KhandaqProviders.STD_FILE_PROVIDER, provider.authority);
            assertFalse(provider.exported);
            assertTrue(provider.grantUriPermissions);
            // A FileProvider tells a file under a root by "/" (SimplePathStrategy.belongsToRoot), as a phone writes
            // its paths: where a path is written with "\", no file is under any root, and the rest cannot be tried.
            assumeTrue("paths written with /", File.separatorChar == '/');
            // A phone's table of types knows png (FileProvider.getType asks it); Robolectric's starts empty.
            shadowOf(MimeTypeMap.getSingleton()).addExtensionMimeTypeMapping("png", "image/png");
            final int side = 96;
            final Bitmap picture = LinkShare.tile(BubbleTokens.context(app, 1f), AirTileView.Kind.GROUP, "Семья",
                                                  AirModel.Tone.index(GROUP), false, side);
            final File file = LinkShare.write(app, picture, LinkShare.previewFolder());
            // As LinkShare.start asks for it.
            final Uri preview = FileProvider.getUriForFile(app, KhandaqProviders.STD_FILE_PROVIDER, file);
            assertEquals(KhandaqProviders.STD_FILE_PROVIDER, preview.getAuthority());
            assertEquals("/tmpdir/" + LinkShare.PREVIEW_FOLDER + "/" + file.getName(), preview.getPath());
            assertEquals("image/png", app.getContentResolver().getType(preview));
            final Bitmap read;
            try (AssetFileDescriptor opened = app.getContentResolver().openTypedAssetFileDescriptor(preview, "image/*",
                                                                                                    null))
            {
                assertNotNull(opened);
                try (InputStream in = opened.createInputStream())
                {
                    read = BitmapFactory.decodeStream(in);
                }
            }
            assertNotNull("a PNG", read);
            assertEquals(side, read.getWidth());
            assertEquals(side, read.getHeight());
            assertNear(picture.getPixel(side / 2, 4), read.getPixel(side / 2, 4));
            // What the paths do not cover is not given out: the app's cache.
            try
            {
                FileProvider.getUriForFile(app, KhandaqProviders.STD_FILE_PROVIDER, new File(app.getCacheDir(), "t.png"));
                fail("the cache is not the provider's");
            }
            catch (IllegalArgumentException expected)
            {
                assertTrue(expected.getMessage(), expected.getMessage().contains("configured root"));
            }
        }
        finally
        {
            ManifestProviders.unregister(app, provider);
        }
    }

    @Test
    public void the_picture_is_served_from_tmpdir_which_the_providers_paths_cover()
    {
        final String share = bare(ChatPinsTest.read(JAVA + "LinkShare.java"));
        assertInOrder(share, "synchronized(WRITING){preview=FileProvider.getUriForFile(app,KhandaqProviders"
                             + ".STD_FILE_PROVIDER,write(app,picture,previewFolder()));}",
                      "finally{picture.recycle();}",
                      "finalIntentchooser=chooser(send(text,title,preview),chooserTitle,metadata,Build.VERSION.SDK_INT);",
                      "if(activity.isFinishing()||activity.isDestroyed()){return;}",
                      "activity.startActivity(chooser);");
        assertTrue(share.contains("finalStringtemp=MainActivity.SD_CARD_TMP_DIR;"));
        // The pictures before go through the delete guard, from a folder of the app's own alone.
        assertInOrder(share, "if(!DeleteGuard.allows(context,folder))", "DeleteGuard.emptyFolder(context,folder,null);",
                      "if(!folder.isDirectory()&&!folder.mkdirs())");
        assertTrue(share.contains("returnnewFile(temp,PREVIEW_FOLDER);"));
        // tmpdir of the external files, and a second space's under spaces/<id>.
        final String paths = bare(ChatPinsTest.read(RES + "xml/stdfilepaths.xml"));
        assertTrue(paths.contains("<external-files-pathpath=\"/tmpdir/\"name=\"tmpdir\"/>"));
        assertTrue(paths.contains("<external-files-pathpath=\"/spaces/\"name=\"spaces\"/>"));
        // A photo is never the picture: the tile alone (docs/GROUP-PHOTO.md, rules 39 and 40).
        assertFalse(share.contains("GroupPhotos"));
        assertFalse(share.contains("photoView()"));
        // One's own link: our name and our tile; the group's: its name, its tone, Community's logo, the line.
        assertTrue(share.contains("start(activity,OwnLink.shareText(activity,link),shown,AirTileView.Kind.ME,0,false,"
                                  + "null,chooserTitle);"));
        assertTrue(share.contains("start(activity,GroupLink.shareText(activity,shown,link),shown,AirTileView.Kind"
                                  + ".GROUP,AirModel.Tone.index(groupId),KhandaqCommunity.isCommunity(groupId),"
                                  + "activity.getString(R.string.link_group_share_metadata),activity.getString(R"
                                  + ".string.link_group_share));"));
    }

    // ---- the dossier ----

    @Test
    public void the_dossier_of_an_open_group_copies_and_shares_its_link()
    {
        final String dossier = bare(ChatPinsTest.read(JAVA + "AirGroupDossierActivity.java"));
        // Under Copy key and Invite: Copy link and Share link, then the line on the password, then the QR code.
        assertTrue(dossier.contains("card(keyLines,privacyNote,AirScreenKit.buttonRow(this,copy,invite),linkRow,"
                                    + "passwordNote,qrLine);"));
        assertTrue(dossier.contains("finalViewcopyLink=AirScreenKit.iconButton(this,getString(R.string.link_copy),"
                                    + "R.drawable.kq_ic_link);"));
        assertTrue(dossier.contains("finalViewshareLink=AirScreenKit.iconButton(this,getString(R.string"
                                    + ".link_group_share),R.drawable.kq_ic_share);"));
        assertTrue(dossier.contains("passwordNote=AirScreenKit.note(this,getString(R.string.link_group_password_note));"));
        // Shown with the key (an open group, AirGroupModel.showsKey), the line while the group has a password.
        final String show = body(ChatPinsTest.read(JAVA + "AirGroupDossierActivity.java"), "private void show(final State s)");
        assertTrue(bare(show).contains("for(finalViewpart:newView[]{keyText,copyButton,linkRow,qrLine})"));
        assertTrue(bare(show).contains("passwordNote.setVisibility(keyShown&&s.password&&!s.left?View.VISIBLE:View.GONE);"));
        // A tap as the group turns invitation only gives nothing.
        final String link = bare(body(ChatPinsTest.read(JAVA + "AirGroupDossierActivity.java"),
                                      "private String link(final String key)"));
        assertTrue(link.contains("returns==null||!keyShown()?null:GroupLink.of(key,s.linkName);"));
        assertTrue(dossier.contains("copy(link,R.string.link_copy,R.string.link_copied);"));
        assertTrue(dossier.contains("LinkShare.group(this,groupId,s.linkName,link);"));
        // The QR code is the link (the camera, the app's scanner and the page read it), its words the key.
        assertTrue(dossier.contains("AirKeyQr.show(this,link!=null?link:\"khandaq:group:\"+key,key,"));
        // The name of the link: toxcore's or the stored one, never the start of the ID a title falls back to.
        assertInOrder(dossier, "finalStringnamed=HelperGroup.get_effective_group_title(groupNum,groupId);",
                      "state.linkName=named==null?\"\":named;",
                      "state.password=Boolean.TRUE.equals(passwordShown(groupNum,groupId,selfRole));");
        // The password as the group's settings say it (GRP-05).
        assertTrue(bare(body(ChatPinsTest.read(JAVA + "AirGroupDossierActivity.java"),
                             "private static Boolean passwordShown("))
                           .contains("returnAirGroupSettingsModel.passwordShown(held,selfRole==AirGroupModel"
                                     + ".ROLE_FOUNDER,setHere);"));
    }

    @Test
    public void ones_own_link_goes_with_the_same_preview_from_every_place()
    {
        assertTrue(bare(ChatPinsTest.read(JAVA + "ProfileContentFragment.java"))
                           .contains("LinkShare.own(activity,link,TRIFAGlobals.global_my_name,getString(R.string"
                                     + ".link_share_profile));"));
        assertTrue(bare(ChatPinsTest.read(JAVA + "AirQrFullScreen.java"))
                           .contains("LinkShare.own(activity,link,name,activity.getString(R.string.link_share_profile));"));
        assertTrue(bare(ChatPinsTest.read(JAVA + "AirIdReadyActivity.java"))
                           .contains("LinkShare.own(this,link,TRIFAGlobals.global_my_name,getString(R.string"
                                     + ".air_first_share));"));
        for (final String name : new String[]{"ProfileContentFragment.java", "AirQrFullScreen.java",
                                              "AirIdReadyActivity.java"})
        {
            assertFalse(name, bare(ChatPinsTest.read(JAVA + name)).contains("newIntent(Intent.ACTION_SEND)"));
        }
    }

    // ---- helpers ----

    private static JsonObject buildCase(final String id) throws IOException
    {
        final File file = new File(VECTORS);
        assertTrue("the vectors are read from the repository: " + file.getAbsolutePath(), file.isFile());
        final JsonObject doc = JsonParser.parseString(new String(Files.readAllBytes(file.toPath()),
                                                                 StandardCharsets.UTF_8)).getAsJsonObject();
        for (final JsonElement item : doc.getAsJsonArray("build_cases"))
        {
            if (id.equals(item.getAsJsonObject().get("id").getAsString()))
            {
                return item.getAsJsonObject();
            }
        }
        throw new AssertionError("no build case " + id);
    }

    private static String read(final String path) throws IOException
    {
        return new String(Files.readAllBytes(new File(path).toPath()), StandardCharsets.UTF_8);
    }

    private static String string(final String strings, final String name)
    {
        final Matcher found = Pattern.compile("<string name=\"" + name + "\">([^<]*)</string>").matcher(strings);
        assertTrue("no " + name, found.find());
        return found.group(1);
    }

    private static void assertNear(final int want, final int got)
    {
        assertTrue(Integer.toHexString(want) + " != " + Integer.toHexString(got),
                   Math.abs(Color.alpha(want) - Color.alpha(got)) <= 2
                   && Math.abs(Color.red(want) - Color.red(got)) <= 2
                   && Math.abs(Color.green(want) - Color.green(got)) <= 2
                   && Math.abs(Color.blue(want) - Color.blue(got)) <= 2);
    }

    /** Whether a pixel of the row through (x, y), a quarter of the tile's side either way, is not {@code ground}. */
    private static boolean differs(final Bitmap tile, final int x, final int y, final int ground)
    {
        for (int dx = -tile.getWidth() / 4; dx <= tile.getWidth() / 4; dx++)
        {
            final int pixel = tile.getPixel(x + dx, y);
            if (Math.abs(Color.red(pixel) - Color.red(ground)) > 24 || Math.abs(Color.green(pixel) - Color.green(ground)) > 24
                || Math.abs(Color.blue(pixel) - Color.blue(ground)) > 24)
            {
                return true;
            }
        }
        return false;
    }
}
