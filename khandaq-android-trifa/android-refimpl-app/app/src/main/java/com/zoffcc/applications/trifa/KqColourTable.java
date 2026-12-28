package com.zoffcc.applications.trifa;

import androidx.annotation.NonNull;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;

/**
 * KHANDAQ (task 56, PARITY APP-15, design/DESIGN.md "Colours of the whole app", Android): a table of resources (the
 * format of resources.arsc) that gives colours of the app, by their ids, one value by day and another by night. It is
 * what a ResourcesLoader lays over the app's resources for a person's own colours (KqCustomColours): one package, the
 * one type of the colours, two configurations (notnight and night), every value an ARGB colour. The chunks are those of
 * frameworks/base/libs/androidfw/include/androidfw/ResourceTypes.h, little-endian, each 4-byte aligned. A colour of
 * a side here is a closer match than the app's own colour of no side, so it wins under any order of the packages.
 */
final class KqColourTable
{
    private static final int RES_STRING_POOL_TYPE = 0x0001;
    private static final int RES_TABLE_TYPE = 0x0002;
    private static final int RES_TABLE_PACKAGE_TYPE = 0x0200;
    private static final int RES_TABLE_TYPE_TYPE = 0x0201;
    private static final int RES_TABLE_TYPE_SPEC_TYPE = 0x0202;
    private static final int TABLE_HEADER = 12;
    private static final int STRING_POOL_HEADER = 28;
    private static final int UTF8_FLAG = 1 << 8;
    private static final int PACKAGE_HEADER = 288;
    private static final int PACKAGE_NAME_CHARS = 128;
    private static final int TYPE_SPEC_HEADER = 16;
    private static final int CONFIG_SIZE = 64;
    private static final int TYPE_HEADER = 20 + CONFIG_SIZE;
    /** The byte of ResTable_config that holds uiMode. */
    private static final int CONFIG_UI_MODE_AT = 28 + 1;
    /** The night of uiMode (Configuration.UI_MODE_NIGHT_NO and _YES). */
    static final int UI_MODE_NIGHT_NO = 0x10;
    static final int UI_MODE_NIGHT_YES = 0x20;
    /** The flag of an entry whose value changes with uiMode (ACONFIGURATION_UI_MODE). */
    private static final int SPEC_UI_MODE = 0x1000;
    private static final int NO_ENTRY = 0xFFFFFFFF;
    private static final int ENTRY_SIZE = 8;
    private static final int VALUE_SIZE = 8;
    private static final int TYPE_INT_COLOR_ARGB8 = 0x1c;
    private static final String COLOUR_TYPE = "color";
    /** The longest name of a package or an entry the table writes (one byte of length in its string pool). */
    static final int LONGEST_NAME = 127;

    private KqColourTable()
    {
    }

    /**
     * The table that gives each colour of {@code ids}, named {@code names} (its entry's name), the value of {@code day}
     * by day and that of {@code night} by night. The ids are of one package and of one type, its colours', each once.
     *
     * @throws IllegalArgumentException when the table cannot be written so: no colours, lengths that differ, ids of
     *                                  another package or type, of the framework or of a shared library, an id twice,
     *                                  or a name that is empty, too long or not printable ASCII.
     */
    @NonNull
    static byte[] write(@NonNull final String packageName, @NonNull final int[] ids, @NonNull final String[] names,
                        @NonNull final int[] day, @NonNull final int[] night)
    {
        if (ids.length == 0 || names.length != ids.length || day.length != ids.length || night.length != ids.length)
        {
            throw new IllegalArgumentException("lengths");
        }
        requireName(packageName);
        final int packageId = ids[0] >>> 24;
        final int typeId = (ids[0] >>> 16) & 0xff;
        if (packageId < 0x02 || typeId == 0)
        {
            throw new IllegalArgumentException("package or type");
        }
        final Set<Integer> seen = new HashSet<>();
        int entryCount = 0;
        for (int index = 0; index < ids.length; index++)
        {
            if (ids[index] >>> 24 != packageId || ((ids[index] >>> 16) & 0xff) != typeId)
            {
                throw new IllegalArgumentException("package or type");
            }
            final int entry = ids[index] & 0xffff;
            if (!seen.add(entry))
            {
                throw new IllegalArgumentException("an id twice");
            }
            requireName(names[index]);
            entryCount = Math.max(entryCount, entry + 1);
        }

        final String[] typeNames = new String[typeId];
        for (int index = 0; index < typeId; index++)
        {
            typeNames[index] = index == typeId - 1 ? COLOUR_TYPE : "t" + (index + 1);
        }
        final byte[] typePool = pool(typeNames);
        final byte[] keyPool = pool(names);
        final byte[] spec = typeSpec(typeId, ids, entryCount);
        final byte[] byDay = type(typeId, ids, day, entryCount, UI_MODE_NIGHT_NO);
        final byte[] byNight = type(typeId, ids, night, entryCount, UI_MODE_NIGHT_YES);

        final int packageSize = PACKAGE_HEADER + typePool.length + keyPool.length + spec.length + byDay.length
                                + byNight.length;
        final ByteBuffer pack = little(packageSize);
        pack.putShort((short) RES_TABLE_PACKAGE_TYPE).putShort((short) PACKAGE_HEADER).putInt(packageSize);
        pack.putInt(packageId);
        for (int index = 0; index < PACKAGE_NAME_CHARS; index++)
        {
            pack.putChar(index < packageName.length() ? packageName.charAt(index) : '\0');
        }
        pack.putInt(PACKAGE_HEADER).putInt(typeNames.length);
        pack.putInt(PACKAGE_HEADER + typePool.length).putInt(names.length);
        pack.putInt(0);
        pack.put(typePool).put(keyPool).put(spec).put(byDay).put(byNight);

        final byte[] globalPool = pool(new String[0]);
        final int size = TABLE_HEADER + globalPool.length + packageSize;
        final ByteBuffer table = little(size);
        table.putShort((short) RES_TABLE_TYPE).putShort((short) TABLE_HEADER).putInt(size).putInt(1);
        table.put(globalPool).put(pack.array());
        return table.array();
    }

    private static void requireName(final String name)
    {
        if (name == null || name.isEmpty() || name.length() > LONGEST_NAME)
        {
            throw new IllegalArgumentException("name");
        }
        for (int index = 0; index < name.length(); index++)
        {
            if (name.charAt(index) < 0x21 || name.charAt(index) > 0x7e)
            {
                throw new IllegalArgumentException("name");
            }
        }
    }

    private static ByteBuffer little(final int size)
    {
        return ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN);
    }

    /** A string pool in UTF-8 of short ASCII strings: each a byte of characters, a byte of bytes, its bytes and 0. */
    private static byte[] pool(final String[] strings)
    {
        final ByteArrayOutputStream data = new ByteArrayOutputStream();
        final int[] offsets = new int[strings.length];
        for (int index = 0; index < strings.length; index++)
        {
            offsets[index] = data.size();
            final byte[] bytes = strings[index].getBytes(StandardCharsets.US_ASCII);
            data.write(bytes.length);
            data.write(bytes.length);
            data.write(bytes, 0, bytes.length);
            data.write(0);
        }
        while (data.size() % 4 != 0)
        {
            data.write(0);
        }
        final int stringsStart = strings.length == 0 ? 0 : STRING_POOL_HEADER + 4 * strings.length;
        final int size = STRING_POOL_HEADER + 4 * strings.length + data.size();
        final ByteBuffer out = little(size);
        out.putShort((short) RES_STRING_POOL_TYPE).putShort((short) STRING_POOL_HEADER).putInt(size);
        out.putInt(strings.length).putInt(0).putInt(UTF8_FLAG).putInt(stringsStart).putInt(0);
        for (final int offset : offsets)
        {
            out.putInt(offset);
        }
        out.put(data.toByteArray());
        return out.array();
    }

    /** The spec of the colours' type: every entry the table holds changes with uiMode. */
    private static byte[] typeSpec(final int typeId, final int[] ids, final int entryCount)
    {
        final int size = TYPE_SPEC_HEADER + 4 * entryCount;
        final ByteBuffer out = little(size);
        out.putShort((short) RES_TABLE_TYPE_SPEC_TYPE).putShort((short) TYPE_SPEC_HEADER).putInt(size);
        out.put((byte) typeId).put((byte) 0).putShort((short) 0).putInt(entryCount);
        for (final int id : ids)
        {
            out.putInt(TYPE_SPEC_HEADER + 4 * (id & 0xffff), SPEC_UI_MODE);
        }
        return out.array();
    }

    /** The colours' type in one configuration, which differs from the default in its night alone. */
    private static byte[] type(final int typeId, final int[] ids, final int[] values, final int entryCount,
                               final int uiModeNight)
    {
        final int entriesStart = TYPE_HEADER + 4 * entryCount;
        final int size = entriesStart + ids.length * (ENTRY_SIZE + VALUE_SIZE);
        final ByteBuffer out = little(size);
        out.putShort((short) RES_TABLE_TYPE_TYPE).putShort((short) TYPE_HEADER).putInt(size);
        out.put((byte) typeId).put((byte) 0).putShort((short) 0).putInt(entryCount).putInt(entriesStart);
        out.putInt(CONFIG_SIZE);
        out.put(20 + CONFIG_UI_MODE_AT, (byte) uiModeNight);
        for (int entry = 0; entry < entryCount; entry++)
        {
            out.putInt(TYPE_HEADER + 4 * entry, NO_ENTRY);
        }
        for (int index = 0; index < ids.length; index++)
        {
            final int offset = index * (ENTRY_SIZE + VALUE_SIZE);
            out.putInt(TYPE_HEADER + 4 * (ids[index] & 0xffff), offset);
            out.position(entriesStart + offset);
            out.putShort((short) ENTRY_SIZE).putShort((short) 0).putInt(index);
            out.putShort((short) VALUE_SIZE).put((byte) 0).put((byte) TYPE_INT_COLOR_ARGB8).putInt(values[index]);
        }
        return out.array();
    }
}
