package com.zoffcc.applications.trifa;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * KHANDAQ (task 15): a server on 127.0.0.1 for the update tests, which answers each path as it is told, closes every
 * connection after one answer, and keeps every request it read: its path and its headers as they came.
 */
final class UpdateTestServer implements Closeable
{
    static final class Reply
    {
        final int status;
        final byte[] body;
        final Map<String, String> headers = new LinkedHashMap<>();
        /** No Content-Length: the body ends with the connection. */
        boolean noLength;
        /** Read the request and never answer. */
        boolean hang;

        Reply(final int status, final byte[] body)
        {
            this.status = status;
            this.body = body == null ? new byte[0] : body;
        }

        Reply header(final String name, final String value)
        {
            headers.put(name, value);
            return this;
        }
    }

    static final class Seen
    {
        final String line;
        final String path;
        /** Names in lower case, in the order they came. */
        final Map<String, String> headers;

        Seen(final String line, final String path, final Map<String, String> headers)
        {
            this.line = line;
            this.path = path;
            this.headers = headers;
        }
    }

    private final ServerSocket socket;
    private final Map<String, Reply> replies = new ConcurrentHashMap<>();
    private final List<Socket> open = new CopyOnWriteArrayList<>();
    final List<Seen> seen = new CopyOnWriteArrayList<>();

    UpdateTestServer() throws IOException
    {
        socket = new ServerSocket(0, 16, InetAddress.getLoopbackAddress());
        final Thread thread = new Thread(this::serve, "update-test-server");
        thread.setDaemon(true);
        thread.start();
    }

    String url(final String path)
    {
        return "http://127.0.0.1:" + socket.getLocalPort() + path;
    }

    void answer(final String path, final Reply reply)
    {
        replies.put(path, reply);
    }

    List<String> paths()
    {
        final List<String> out = new ArrayList<>();
        for (final Seen one : seen)
        {
            out.add(one.path);
        }
        return Collections.unmodifiableList(out);
    }

    private void serve()
    {
        while (!socket.isClosed())
        {
            final Socket client;
            try
            {
                client = socket.accept();
            }
            catch (IOException e)
            {
                return;
            }
            open.add(client);
            final Thread one = new Thread(() -> handle(client), "update-test-connection");
            one.setDaemon(true);
            one.start();
        }
    }

    private void handle(final Socket client)
    {
        try
        {
            final InputStream in = client.getInputStream();
            final String line = readLine(in);
            if (line == null)
            {
                return;
            }
            final Map<String, String> headers = new LinkedHashMap<>();
            String header;
            while ((header = readLine(in)) != null && !header.isEmpty())
            {
                final int colon = header.indexOf(':');
                headers.put(header.substring(0, colon).trim().toLowerCase(Locale.ROOT),
                            header.substring(colon + 1).trim());
            }
            final String[] parts = line.split(" ");
            final String path = parts.length > 1 ? parts[1] : "";
            seen.add(new Seen(line, path, headers));
            final Reply reply = replies.getOrDefault(path, new Reply(404, null));
            if (reply.hang)
            {
                return;
            }
            final StringBuilder head = new StringBuilder("HTTP/1.1 ").append(reply.status).append(" Test\r\n");
            for (final Map.Entry<String, String> one : reply.headers.entrySet())
            {
                head.append(one.getKey()).append(": ").append(one.getValue()).append("\r\n");
            }
            head.append("Connection: close\r\n");
            if (!reply.noLength)
            {
                head.append("Content-Length: ").append(reply.body.length).append("\r\n");
            }
            head.append("\r\n");
            final OutputStream out = client.getOutputStream();
            out.write(head.toString().getBytes(StandardCharsets.ISO_8859_1));
            out.write(reply.body);
            out.flush();
            client.close();
        }
        catch (IOException ignored)
        {
            // The client went away.
        }
    }

    private static String readLine(final InputStream in) throws IOException
    {
        final ByteArrayOutputStream line = new ByteArrayOutputStream();
        int c;
        while ((c = in.read()) >= 0)
        {
            if (c == '\n')
            {
                final byte[] bytes = line.toByteArray();
                final int length = bytes.length > 0 && bytes[bytes.length - 1] == '\r' ? bytes.length - 1
                                                                                         : bytes.length;
                return new String(bytes, 0, length, StandardCharsets.ISO_8859_1);
            }
            line.write(c);
        }
        return line.size() == 0 ? null : line.toString("ISO-8859-1");
    }

    @Override
    public void close() throws IOException
    {
        socket.close();
        for (final Socket one : open)
        {
            try
            {
                one.close();
            }
            catch (IOException ignored)
            {
                // Closed already.
            }
        }
    }
}
