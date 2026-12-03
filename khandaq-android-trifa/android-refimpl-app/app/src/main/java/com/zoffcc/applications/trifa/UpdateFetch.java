package com.zoffcc.applications.trifa;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.Proxy;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;
import java.util.concurrent.TimeUnit;

import okhttp3.CookieJar;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * KHANDAQ (task 15): the requests of an update check, as docs/UPDATES.md section 6 has them and the desktop's
 * UpdateNetwork::request makes them. A GET of the manifest with no query string; the headers User-Agent: Khandaq,
 * Accept-Language: * and Accept-Encoding: identity, and nothing else of ours; no cookie, no HTTP cache, no redirect
 * followed, no second try. The only validator sent is If-Modified-Since, the HTTP date of the serial of the file this
 * copy verified before: it comes from signed content, so every copy that holds the same file sends the same one.
 * With 200 the signature is fetched next. A body over its limit is not read. Pure Java with OkHttp, no Android
 * runtime: UpdateFetchTest runs it against a server on 127.0.0.1.
 */
final class UpdateFetch
{
    static final int TIMEOUT_MS = 30_000;
    static final String USER_AGENT = "Khandaq";

    enum Kind
    {
        /** 304 to If-Modified-Since: the file verified before is still the one. */
        UNCHANGED,
        /** The manifest and its signature, neither verified yet. */
        FETCHED,
        FAILED,
    }

    static final class Result
    {
        final Kind kind;
        final byte[] manifest;
        final byte[] signature;
        /** Why it failed, for the log; null otherwise. */
        final String why;

        private Result(final Kind kind, final byte[] manifest, final byte[] signature, final String why)
        {
            this.kind = kind;
            this.manifest = manifest;
            this.signature = signature;
            this.why = why;
        }

        static Result failed(final String why)
        {
            return new Result(Kind.FAILED, null, null, why);
        }
    }

    private UpdateFetch()
    {
    }

    /** A client of its own for one check: no cookie jar, no cache, no redirect, no retry, every wait bounded. */
    static OkHttpClient client(final Proxy proxy, final int timeoutMs)
    {
        final OkHttpClient.Builder builder = new OkHttpClient.Builder().followRedirects(false)
                                                                       .followSslRedirects(false)
                                                                       .retryOnConnectionFailure(false)
                                                                       .cookieJar(CookieJar.NO_COOKIES)
                                                                       .cache(null)
                                                                       .connectTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                                                                       .readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                                                                       .writeTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                                                                       .callTimeout(timeoutMs, TimeUnit.MILLISECONDS);
        if (proxy != null)
        {
            builder.proxy(proxy);
        }
        return builder.build();
    }

    /** The HTTP date (RFC 9110, IMF-fixdate) of seconds since the epoch. */
    static String httpDate(final long seconds)
    {
        final SimpleDateFormat format = new SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US);
        format.setTimeZone(TimeZone.getTimeZone("GMT"));
        return format.format(new Date(seconds * 1000L));
    }

    /** The request of a file; cachedSerial above 0 asks If-Modified-Since its date. */
    static Request request(final String url, final long cachedSerial)
    {
        // OkHttp would add its own User-Agent and ask for gzip: both are said here, so it does neither.
        final Request.Builder builder = new Request.Builder().url(url)
                                                             .get()
                                                             .header("User-Agent", USER_AGENT)
                                                             .header("Accept-Language", "*")
                                                             .header("Accept-Encoding", "identity");
        if (cachedSerial > 0)
        {
            builder.header("If-Modified-Since", httpDate(cachedSerial));
        }
        return builder.build();
    }

    /**
     * The manifest, and with 200 its signature; cachedSerial is the serial of the verified file this copy holds,
     * 0 for none. Blocks for at most two timeouts: never on the main thread.
     */
    static Result fetch(final OkHttpClient client, final String manifestUrl, final String signatureUrl,
                        final long cachedSerial)
    {
        final byte[][] manifest = new byte[1][];
        final int status;
        try
        {
            status = get(client, request(manifestUrl, cachedSerial), UpdatePolicy.MANIFEST_LIMIT, manifest);
        }
        catch (IOException | RuntimeException e)
        {
            return Result.failed(manifestUrl + ": " + e.getClass().getSimpleName() + " " + e.getMessage());
        }
        if (status == 304 && cachedSerial > 0)
        {
            return new Result(Kind.UNCHANGED, null, null, null);
        }
        if (status != 200 || manifest[0] == null)
        {
            return Result.failed(manifestUrl + " answered " + status
                                 + (status == 200 ? " with more than " + UpdatePolicy.MANIFEST_LIMIT + " bytes" : ""));
        }
        final byte[][] signature = new byte[1][];
        final int signatureStatus;
        try
        {
            signatureStatus = get(client, request(signatureUrl, 0), UpdatePolicy.SIGNATURE_LIMIT, signature);
        }
        catch (IOException | RuntimeException e)
        {
            return Result.failed(signatureUrl + ": " + e.getClass().getSimpleName() + " " + e.getMessage());
        }
        if (signatureStatus != 200 || signature[0] == null)
        {
            return Result.failed(signatureUrl + " answered " + signatureStatus);
        }
        return new Result(Kind.FETCHED, manifest[0], signature[0], null);
    }

    /** The status of one GET; with 200 the body in out[0], or null in it when the body is over limit. */
    private static int get(final OkHttpClient client, final Request request, final int limit, final byte[][] out)
            throws IOException
    {
        try (Response response = client.newCall(request).execute())
        {
            final int status = response.code();
            final ResponseBody body = response.body();
            if (status == 200 && body != null)
            {
                out[0] = readLimited(body, limit);
            }
            return status;
        }
    }

    /** The body, or null when it announces or grows past limit bytes: no more than limit + 1 bytes are read. */
    static byte[] readLimited(final ResponseBody body, final int limit) throws IOException
    {
        final long announced = body.contentLength();
        if (announced > limit)
        {
            return null;
        }
        try (InputStream in = body.byteStream())
        {
            final ByteArrayOutputStream out = new ByteArrayOutputStream(announced > 0 ? (int) announced : 8192);
            final byte[] chunk = new byte[8192];
            int total = 0;
            int read;
            while ((read = in.read(chunk, 0, Math.min(chunk.length, limit + 1 - total))) > 0)
            {
                total += read;
                if (total > limit)
                {
                    return null;
                }
                out.write(chunk, 0, read);
            }
            return out.toByteArray();
        }
    }
}
