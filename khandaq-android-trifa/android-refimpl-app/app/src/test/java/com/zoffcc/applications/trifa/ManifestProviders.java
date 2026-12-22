package com.zoffcc.applications.trifa;

import android.content.ContentProvider;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.ProviderInfo;
import android.content.res.Resources;
import android.content.res.XmlResourceParser;
import android.os.Bundle;
import android.util.Xml;

import org.khandaq.messenger.BuildConfig;
import org.robolectric.shadows.ShadowPackageManager;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import org.xmlpull.v1.XmlPullParser;

import java.io.File;
import java.io.StringReader;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import javax.xml.parsers.DocumentBuilderFactory;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (task 46; main, 22.12.2026): a content provider of src/main/AndroidManifest.xml as a phone has it, for a
 * unit test. Robolectric here has neither the merged manifest nor the app's resources (testOptions leave
 * includeAndroidResources off; GroupRelayedHistoryTest.AppStrings), so it knows none of the app's providers: this
 * registers the manifest's entry, its authority, its flags and the FileProvider paths of its meta-data, read from
 * res/xml, with the test's package manager. They go under a package of their own whose resources give that file: for
 * the app's own package Robolectric reads the resources of the test's application, which hold none of the app's.
 */
final class ManifestProviders
{
    private static final String MANIFEST = "src/main/AndroidManifest.xml";
    private static final String RES = "src/main/res/";
    private static final String ANDROID = "http://schemas.android.com/apk/res/android";
    /** The meta-data that names a FileProvider's paths (FileProvider.META_DATA_FILE_PROVIDER_PATHS). */
    private static final String FILE_PROVIDER_PATHS = "android.support.FILE_PROVIDER_PATHS";
    /** The package the providers are registered under, and the id its resources give the paths file by. */
    private static final String PACKAGE = "org.khandaq.messenger.manifest.providers";
    private static final int PATHS = 0x7f7f0001;

    private ManifestProviders()
    {
    }

    /** The provider {@code type} of the manifest, registered; {@link #unregister} forgets it. */
    static ProviderInfo register(final Context app, final Class<? extends ContentProvider> type) throws Exception
    {
        final Element entry = entry(type.getName());
        final ApplicationInfo application = new ApplicationInfo();
        application.packageName = PACKAGE;
        final ProviderInfo provider = new ProviderInfo();
        provider.name = type.getName();
        provider.packageName = PACKAGE;
        provider.applicationInfo = application;
        provider.authority = entry.getAttributeNS(ANDROID, "authorities")
                                  .replace("${applicationId}", BuildConfig.APPLICATION_ID);
        provider.exported = Boolean.parseBoolean(entry.getAttributeNS(ANDROID, "exported"));
        provider.grantUriPermissions = Boolean.parseBoolean(entry.getAttributeNS(ANDROID, "grantUriPermissions"));
        final File paths = pathsFile(entry);
        if (paths != null)
        {
            provider.metaData = new Bundle();
            provider.metaData.putInt(FILE_PROVIDER_PATHS, PATHS);
        }
        final PackageInfo info = new PackageInfo();
        info.packageName = PACKAGE;
        info.applicationInfo = application;
        info.providers = new ProviderInfo[]{provider};
        shadowOf(app.getPackageManager()).installPackage(info);
        final Resources base = app.getResources();
        ShadowPackageManager.resources.put(PACKAGE, new Resources(base.getAssets(), base.getDisplayMetrics(),
                                                                  base.getConfiguration())
        {
            @Override
            public XmlResourceParser getXml(final int id)
            {
                return (id == PATHS && paths != null) ? parser(paths) : super.getXml(id);
            }
        });
        return provider;
    }

    /**
     * Forgets {@code provider}: its package, its resources, and the paths a FileProvider keeps by its authority for
     * the process (its attachInfo drops them).
     */
    static void unregister(final Context app, final ProviderInfo provider) throws Exception
    {
        shadowOf(app.getPackageManager()).removePackage(PACKAGE);
        ShadowPackageManager.resources.remove(PACKAGE);
        final Object instance = Class.forName(provider.name).getDeclaredConstructor().newInstance();
        ((ContentProvider) instance).attachInfo(app, provider);
    }

    /** The provider element of {@code name} in the manifest. */
    private static Element entry(final String name) throws Exception
    {
        final DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        final Document manifest = factory.newDocumentBuilder().parse(new File(MANIFEST));
        final NodeList providers = manifest.getElementsByTagName("provider");
        for (int i = 0; i < providers.getLength(); i++)
        {
            final Element each = (Element) providers.item(i);
            if (name.equals(each.getAttributeNS(ANDROID, "name")))
            {
                return each;
            }
        }
        throw new AssertionError("no provider " + name + " in " + MANIFEST);
    }

    /** The paths file the meta-data of {@code entry} names (@xml/...), null for none. */
    private static File pathsFile(final Element entry)
    {
        final NodeList data = entry.getElementsByTagName("meta-data");
        for (int i = 0; i < data.getLength(); i++)
        {
            final Element each = (Element) data.item(i);
            if (FILE_PROVIDER_PATHS.equals(each.getAttributeNS(ANDROID, "name")))
            {
                final String resource = each.getAttributeNS(ANDROID, "resource");
                assertTrue(resource, resource.startsWith("@xml/"));
                final File file = new File(RES + "xml/" + resource.substring("@xml/".length()) + ".xml");
                assertTrue(file.getPath(), file.isFile());
                return file;
            }
        }
        return null;
    }

    /** The XML file {@code file} as a resource's parser: a FileProvider reads its paths with a pull parser's calls. */
    private static XmlResourceParser parser(final File file)
    {
        final XmlPullParser pull = Xml.newPullParser();
        try
        {
            pull.setInput(new StringReader(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8)));
        }
        catch (Exception e)
        {
            throw new AssertionError(file.getPath(), e);
        }
        return (XmlResourceParser) Proxy.newProxyInstance(XmlResourceParser.class.getClassLoader(),
                                                          new Class<?>[]{XmlResourceParser.class},
                                                          (proxy, method, args) -> call(pull, method, args));
    }

    private static Object call(final XmlPullParser pull, final Method method, final Object[] args) throws Throwable
    {
        if ("close".equals(method.getName()) && method.getParameterCount() == 0)
        {
            return null;
        }
        final Method same;
        if (method.getDeclaringClass() == Object.class)
        {
            same = method;
        }
        else
        {
            try
            {
                same = XmlPullParser.class.getMethod(method.getName(), method.getParameterTypes());
            }
            catch (NoSuchMethodException e)
            {
                throw new UnsupportedOperationException(method.getName());
            }
        }
        assertNotNull(same);
        try
        {
            return same.invoke(pull, args);
        }
        catch (InvocationTargetException e)
        {
            throw e.getCause();
        }
    }
}
