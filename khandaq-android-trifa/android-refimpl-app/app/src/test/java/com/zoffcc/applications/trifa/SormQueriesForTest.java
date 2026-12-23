package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.OrmaDatabase;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * KHANDAQ (task 48, PWR-03): the statements of a table the app's sources build with sorm, for a test of what an index
 * changes in their plans (NewestIndexTest). A statement is a chain of sorm's calls from orma.selectFrom&lt;Table&gt;(),
 * orma.update&lt;Table&gt;() or orma.deleteFrom&lt;Table&gt;() on, in one expression of the source outside a
 * comment; it is built again here with sorm's own methods on TrifaToxService.orma, each with a value of its types, and
 * its SQL is what sorm writes for toList, get, count or execute. A chain built over several statements is taken as far
 * as its first one goes.
 */
final class SormQueriesForTest
{
    private static final Pattern CALL = Pattern.compile("\\s*\\.\\s*([A-Za-z_0-9]+)\\s*\\(");

    private SormQueriesForTest()
    {
    }

    /**
     * The SQL of every statement of {@code table} in the app's sources, with where it is ("File.java:line", joined by
     * ", ").
     */
    static Map<String, String> queriesOf(final String table)
    {
        final Pattern start = Pattern.compile("\\b(selectFrom|update|deleteFrom)" + table + "\\(\\)");
        final Map<String, String> queries = new LinkedHashMap<>();
        final File root = new File("src/main/java").isDirectory() ? new File("src/main/java")
                                                                    : new File("app/src/main/java");
        final List<File> files = new ArrayList<>();
        javaFiles(root, files);
        for (final File file : files)
        {
            if (file.getParentFile().getName().equals("sorm"))
            {
                continue; // sorm itself: OrmaDatabase makes the statements
            }
            final String text = withoutComments(BubbleTokens.read(file.getPath()));
            final Matcher found = start.matcher(text);
            while (found.find())
            {
                final Object query = start(found.group(1) + table);
                int at = found.end();
                String end = null;
                boolean terms = false;
                while (true)
                {
                    final Matcher call = CALL.matcher(text);
                    call.region(at, text.length());
                    if (!call.lookingAt())
                    {
                        break;
                    }
                    final String name = call.group(1);
                    final int close = argsEnd(text, call.end() - 1);
                    final int args = argCount(text.substring(call.end(), close - 1));
                    at = close;
                    if (name.equals("toList") || name.equals("get") || name.equals("count") || name.equals("execute"))
                    {
                        end = name;
                        break;
                    }
                    if (!apply(query, name, args))
                    {
                        break;
                    }
                    terms = true;
                }
                final boolean update = ((String) field(query, "sql_start")).startsWith("UPDATE");
                if ((!terms && end == null) || (update && ((String) field(query, "sql_set")).isEmpty()))
                {
                    continue; // nothing built, or an UPDATE that sets nothing yet
                }
                if ("get".equals(end))
                {
                    setField(query, "sql_limit", " limit 1,1 "); // as get(i) runs it
                }
                final String sql = sql(query, table, "count".equals(end));
                final int line = text.substring(0, found.start()).split("\n", -1).length;
                queries.merge(sql, file.getName() + ":" + line, (one, other) -> one + ", " + other);
            }
        }
        return queries;
    }

    /**
     * The SQL sorm writes for {@code query} of {@code table}: execute's for an UPDATE or DELETE, else toList's or
     * count's.
     */
    static String sql(final Object query, final String table, final boolean count)
    {
        final String start = (String) field(query, "sql_start");
        if (start.startsWith("UPDATE") || start.startsWith("DELETE"))
        {
            return start + " " + field(query, "sql_set") + " " + field(query, "sql_where");
        }
        return (count ? "SELECT count(*) as count FROM " + table : start) + " " + field(query, "sql_where") + " "
               + field(query, "sql_orderby") + " " + field(query, "sql_limit");
    }

    /** A field of sorm's query object (or of a bound value), private as they are. */
    static Object field(final Object of, final String name)
    {
        try
        {
            return declared(of, name).get(of);
        }
        catch (IllegalAccessException e)
        {
            throw new AssertionError(e);
        }
    }

    private static void setField(final Object of, final String name, final Object value)
    {
        try
        {
            declared(of, name).set(of, value);
        }
        catch (IllegalAccessException e)
        {
            throw new AssertionError(e);
        }
    }

    private static Field declared(final Object of, final String name)
    {
        for (Class<?> type = of.getClass(); type != null; type = type.getSuperclass())
        {
            try
            {
                final Field field = type.getDeclaredField(name);
                field.setAccessible(true);
                return field;
            }
            catch (NoSuchFieldException e)
            {
                // the superclass's
            }
        }
        throw new AssertionError("no field " + name);
    }

    /** A new statement of sorm, as orma.{@code name}() makes it. */
    private static Object start(final String name)
    {
        try
        {
            return OrmaDatabase.class.getMethod(name).invoke(TrifaToxService.orma);
        }
        catch (ReflectiveOperationException e)
        {
            throw new AssertionError(name, e);
        }
    }

    /** Calls sorm's term {@code name} with {@code args} values of its types; false when the table has no such term. */
    private static boolean apply(final Object query, final String name, final int args)
    {
        for (final Method method : query.getClass().getMethods())
        {
            if (!method.getName().equals(name) || method.getParameterCount() != args
                || method.getReturnType() != query.getClass())
            {
                continue;
            }
            final Object[] values = new Object[args];
            final Class<?>[] types = method.getParameterTypes();
            for (int i = 0; i < args; i++)
            {
                values[i] = types[i] == int.class ? (Object) 1 : types[i] == long.class ? (Object) 1L
                        : types[i] == boolean.class ? (Object) false : types[i] == String.class ? "X" : null;
            }
            try
            {
                method.invoke(query, values);
                return true;
            }
            catch (ReflectiveOperationException e)
            {
                throw new AssertionError(name, e);
            }
        }
        return false;
    }

    /** The text with its comments blanked, its lines where they were. */
    private static String withoutComments(final String text)
    {
        final StringBuilder out = new StringBuilder(text.length());
        int i = 0;
        while (i < text.length())
        {
            final char c = text.charAt(i);
            if (text.startsWith("//", i))
            {
                while (i < text.length() && text.charAt(i) != '\n')
                {
                    out.append(' ');
                    i++;
                }
            }
            else if (text.startsWith("/*", i))
            {
                final int end = text.indexOf("*/", i + 2);
                final int stop = end < 0 ? text.length() : end + 2;
                for (; i < stop; i++)
                {
                    out.append(text.charAt(i) == '\n' ? '\n' : ' ');
                }
            }
            else if (c == '"' || c == '\'')
            {
                // a literal, kept whole: "//" or "/*" in it is no comment
                out.append(c);
                for (i++; i < text.length() && text.charAt(i) != c; i++)
                {
                    out.append(text.charAt(i));
                    if (text.charAt(i) == '\\' && i + 1 < text.length())
                    {
                        out.append(text.charAt(++i));
                    }
                }
                if (i < text.length())
                {
                    out.append(text.charAt(i));
                    i++;
                }
            }
            else
            {
                out.append(c);
                i++;
            }
        }
        return out.toString();
    }

    private static int argsEnd(final String text, final int open)
    {
        int depth = 0;
        for (int i = open; i < text.length(); i++)
        {
            final char c = text.charAt(i);
            if (c == '"' || c == '\'')
            {
                for (i++; text.charAt(i) != c; i++)
                {
                    if (text.charAt(i) == '\\')
                    {
                        i++;
                    }
                }
            }
            else if (c == '(')
            {
                depth++;
            }
            else if (c == ')' && --depth == 0)
            {
                return i + 1;
            }
        }
        return text.length();
    }

    private static int argCount(final String args)
    {
        if (args.trim().isEmpty())
        {
            return 0;
        }
        int depth = 0;
        int count = 1;
        for (int i = 0; i < args.length(); i++)
        {
            final char c = args.charAt(i);
            if (c == '"' || c == '\'')
            {
                for (i++; args.charAt(i) != c; i++)
                {
                    if (args.charAt(i) == '\\')
                    {
                        i++;
                    }
                }
            }
            else if (c == '(' || c == '[' || c == '{')
            {
                depth++;
            }
            else if (c == ')' || c == ']' || c == '}')
            {
                depth--;
            }
            else if (c == ',' && depth == 0)
            {
                count++;
            }
        }
        return count;
    }

    private static void javaFiles(final File dir, final List<File> into)
    {
        final File[] files = dir.listFiles();
        if (files == null)
        {
            return;
        }
        for (final File file : files)
        {
            if (file.isDirectory())
            {
                javaFiles(file, into);
            }
            else if (file.getName().endsWith(".java"))
            {
                into.add(file);
            }
        }
    }
}
