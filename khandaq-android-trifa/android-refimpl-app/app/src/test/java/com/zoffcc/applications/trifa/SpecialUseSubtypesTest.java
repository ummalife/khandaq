package com.zoffcc.applications.trifa;

import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

import javax.xml.parsers.DocumentBuilderFactory;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

/**
 * KHANDAQ (23.12.2026): the reviewers of Google Play read the subtype of each special use foreground service from the
 * manifest, so each says what its service does. Since the first public release the three services of calls said
 * "watchdog service", which none of them is: each keeps a call going and plays its audio. The service of a
 * group's video call stops with the group's screen (GroupMessageListActivity.onPause), so its subtype says during
 * the call, not in the background.
 */
public class SpecialUseSubtypesTest
{
    private static final String MANIFEST = "src/main/AndroidManifest.xml";
    private static final String ANDROID = "http://schemas.android.com/apk/res/android";
    private static final String SUBTYPE = "android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE";
    private static final String PACKAGE = "com.zoffcc.applications.trifa.";

    @Test
    public void noServiceCallsItselfAWatchdog() throws Exception
    {
        final String manifest = new String(Files.readAllBytes(new File(MANIFEST).toPath()), StandardCharsets.UTF_8);
        assertFalse(manifest.toLowerCase(Locale.ROOT).contains("watchdog service"));
    }

    @Test
    public void eachSpecialUseServiceSaysWhatItDoes() throws Exception
    {
        final Map<String, String> expected = new LinkedHashMap<>();
        expected.put(PACKAGE + "TrifaToxService", "serverless peer-to-peer messaging");
        expected.put(PACKAGE + "ConfGroupAudioService",
                     "ongoing peer-to-peer group voice call (audio conference): plays the audio of the group in the "
                     + "background");
        expected.put(PACKAGE + "GroupGroupAudioService",
                     "ongoing peer-to-peer group voice and video call: plays the audio of the group during the call");
        expected.put(PACKAGE + "CallAudioService",
                     "ongoing peer-to-peer voice or video call with one person: plays their audio in the background");
        final Map<String, String> subtypes = subtypes();
        assertEquals(expected, subtypes);
        // Each its own: no two services give the reviewers the same words.
        assertEquals(subtypes.size(), new HashSet<>(subtypes.values()).size());
    }

    /** Every service of the manifest whose types hold specialUse, with the subtype it declares, in their order. */
    private static Map<String, String> subtypes() throws Exception
    {
        final DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        final Document manifest = factory.newDocumentBuilder().parse(new File(MANIFEST));
        final NodeList services = manifest.getElementsByTagName("service");
        final Map<String, String> found = new LinkedHashMap<>();
        for (int i = 0; i < services.getLength(); i++)
        {
            final Element service = (Element) services.item(i);
            if (!service.getAttributeNS(ANDROID, "foregroundServiceType").contains("specialUse"))
            {
                continue;
            }
            String subtype = null;
            final NodeList properties = service.getElementsByTagName("property");
            for (int j = 0; j < properties.getLength(); j++)
            {
                final Element property = (Element) properties.item(j);
                if (SUBTYPE.equals(property.getAttributeNS(ANDROID, "name")))
                {
                    // One subtype each: a second would be a second answer to the reviewers.
                    assertEquals(service.getAttributeNS(ANDROID, "name") + " has two subtypes", null, subtype);
                    subtype = property.getAttributeNS(ANDROID, "value");
                }
            }
            found.put(service.getAttributeNS(ANDROID, "name"), subtype);
        }
        return found;
    }
}
