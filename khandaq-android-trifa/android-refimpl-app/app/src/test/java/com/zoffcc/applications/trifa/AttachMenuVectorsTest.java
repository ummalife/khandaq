package com.zoffcc.applications.trifa;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.Test;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

import javax.xml.parsers.DocumentBuilderFactory;

import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (X-1, MED-23, 10.12.2026): the attach sheet of a chat, a group and Saved Messages against the attach cases of
 * tools/message-menu/message_menu_vectors.json (docs/MESSAGE-MENU.md section 4) that are a phone's: its row of chips,
 * as bottomsheet_attach.xml stands them, is Gallery, Camera, Video, File, Location; without a camera Camera and Video
 * are hidden (AttachSheet.showCameraWhereThereIsOne), and a group says its limit over them.
 */
public class AttachMenuVectorsTest
{
    private static final String VECTORS = "../../../tools/message-menu/message_menu_vectors.json";
    private static final String LAYOUT = "src/main/res/layout/bottomsheet_attach.xml";

    @Test
    public void the_chips_stand_in_the_order_of_every_phone_case_with_androids_camera()
    {
        final List<String> chips = chips();
        int cases = 0;
        for (final JsonElement e : vectors().getAsJsonObject("cases").getAsJsonArray("attach"))
        {
            final JsonObject c = e.getAsJsonObject();
            final JsonObject f = c.getAsJsonObject("facts");
            // Android's system camera takes one kind at a time; a case of another camera is iOS's.
            final boolean android = "phone".equals(f.get("device").getAsString())
                                    && (!f.has("camera") || !f.get("camera").getAsBoolean()
                                        || (f.has("cameraOneKind") && f.get("cameraOneKind").getAsBoolean()));
            if (!android)
            {
                continue;
            }
            final boolean camera = f.has("camera") && f.get("camera").getAsBoolean();
            final List<String> shown = new ArrayList<>();
            for (final String chip : chips)
            {
                if (camera || !("camera".equals(chip) || "video".equals(chip)))
                {
                    shown.add(chip);
                }
            }
            final List<String> expected = new ArrayList<>();
            for (final JsonElement item : c.getAsJsonObject("expect").getAsJsonArray("items"))
            {
                expected.add(item.getAsString());
            }
            assertEquals(c.get("name").getAsString(), expected, shown);
            cases++;
        }
        // a02, a04 (a person, a group) and a05 (no camera).
        assertEquals(3, cases);
    }

    @Test
    public void both_chats_hide_the_camera_without_one_and_a_group_says_its_limit()
    {
        for (final String chat : new String[]{"MessageListActivity.java", "GroupMessageListActivity.java"})
        {
            assertTrue(chat, bare(read("src/main/java/com/zoffcc/applications/trifa/" + chat)).contains(
                    "finalViewcontent=getLayoutInflater().inflate(R.layout.bottomsheet_attach,null);"
                    + "AttachSheet.showCameraWhereThereIsOne(this,content);"));
        }
        final String sheet = bare(read("src/main/java/com/zoffcc/applications/trifa/AttachSheet.java"));
        assertTrue(sheet.contains("returncontext.getPackageManager().hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY);"));
        assertTrue(sheet.contains("content.findViewById(R.id.attach_chip_camera).setVisibility(shown);"
                                  + "content.findViewById(R.id.attach_chip_video).setVisibility(shown);"));
        // The chips share the row whatever their number: no fixed sum of five.
        assertTrue(!read(LAYOUT).contains("android:weightSum"));
        assertTrue(bare(read("src/main/java/com/zoffcc/applications/trifa/GroupMessageListActivity.java"))
                           .contains("attachLimit.setText(AirByteSize.groupLimitHint(this));"
                                     + "attachLimit.setVisibility(View.VISIBLE);"));
    }

    /** The chips of the row as the layout stands them, by the vectors' names. */
    private static List<String> chips()
    {
        final List<String> out = new ArrayList<>();
        try
        {
            final NodeList nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder()
                                                         .parse(new File(path(LAYOUT)))
                                                         .getElementsByTagName("*");
            for (int i = 0; i < nodes.getLength(); i++)
            {
                final Node node = nodes.item(i);
                final String id = ((Element) node).getAttribute("android:id");
                if (id.startsWith("@+id/attach_chip_") && !id.endsWith("_icon"))
                {
                    out.add(id.substring("@+id/attach_chip_".length()));
                }
            }
        }
        catch (Exception e)
        {
            throw new AssertionError(e);
        }
        return out;
    }

    private static String path(final String file)
    {
        return new File(file).isFile() ? file : "app/" + file;
    }

    private static JsonObject vectors()
    {
        try
        {
            final File file = new File(VECTORS);
            assertTrue("the vectors are read from the repository: " + file.getAbsolutePath(), file.isFile());
            return JsonParser.parseString(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8))
                             .getAsJsonObject();
        }
        catch (Exception e)
        {
            throw new AssertionError(e);
        }
    }
}
