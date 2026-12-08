package com.clogman;

import com.clogman.ClogmanPlugin.RestrictionData;
import com.google.gson.Gson;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import lombok.extern.slf4j.Slf4j;
import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * Downloads newer restriction data than the plugin came with, and keeps the last good copy.
 * Whatever goes wrong only means that the data stays as it is.
 *
 * The client's own HTTP cache makes asking for data that hasn't changed cheap.
 */
@Slf4j
class DataDownloader
{
    static final HttpUrl URL = HttpUrl.get(
        "https://raw.githubusercontent.com/Dangeresque/clogman-mode/data/v"
            + RestrictionData.SCHEMA_VERSION + "/clog_restrictions.json");

    static final String USER_AGENT = "clogman-mode (https://github.com/Dangeresque/clogman-mode)";

    // Many times what it is now
    static final long MAX_BYTES = 5_000_000;
    private static final int TIMEOUT_SECONDS = 60;

    static final Duration INTERVAL = Duration.ofHours(24);
    static final Duration RETRY_INTERVAL = Duration.ofHours(1);

    /**
     * Where the last good copy is kept.
     */
    interface Storage
    {
        /**
         * The text last written, or null if there is none.
         */
        String read() throws IOException;

        void write(String text) throws IOException;
    }

    private final OkHttpClient httpClient;
    private final Gson gson;
    private final HttpUrl url;
    private final Storage storage;
    private final RestrictionData bundled;

    private Call call;
    private Instant nextCheck = Instant.MIN;

    DataDownloader(OkHttpClient httpClient, Gson gson, HttpUrl url, Storage storage, RestrictionData bundled)
    {
        // Only ever from where we ask: a redirect is not followed, so no other host is ever contacted
        this.httpClient = httpClient.newBuilder().followRedirects(false).followSslRedirects(false).build();
        this.gson = gson;
        this.url = url;
        this.storage = storage;
        this.bundled = bundled;
    }

    /**
     * The copy kept from an earlier download if it can be used and is newer than the bundled data,
     * otherwise the bundled data.
     */
    RestrictionData loadBest()
    {
        try
        {
            String text = storage.read();
            RestrictionData kept = text == null ? null : parse(text, "kept");
            return kept != null && DataCheck.isNewer(kept, bundled) ? kept : bundled;
        }
        catch (IOException | RuntimeException e)
        {
            log.warn("Could not read the kept restriction data", e);
            return bundled;
        }
    }

    /**
     * Downloads the data unless that was done recently or is being done. Returns at once.
     *
     * @param current what is in use now
     * @param onNewer called on an HTTP thread with data newer than that, if there is any
     */
    synchronized void check(Instant now, RestrictionData current, Consumer<RestrictionData> onNewer)
    {
        if (call != null || now.isBefore(nextCheck))
        {
            return;
        }

        call = httpClient.newCall(new Request.Builder().url(url).header("User-Agent", USER_AGENT).build());
        call.timeout().timeout(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        call.enqueue(new Callback()
        {
            @Override
            public void onFailure(Call call, IOException e)
            {
                log.debug("Could not download restriction data", e);
                finish(call, now.plus(RETRY_INTERVAL));
            }

            @Override
            public void onResponse(Call call, Response response)
            {
                RestrictionData data = null;
                String text = null;
                try (Response r = response)
                {
                    text = readBody(r);
                    data = parse(text, "downloaded");
                }
                catch (IOException | RuntimeException e)
                {
                    log.warn("Could not download restriction data: {}", e.toString());
                }

                if (!finish(call, now.plus(data != null ? INTERVAL : RETRY_INTERVAL))
                    || data == null || !DataCheck.isNewer(data, current))
                {
                    return;
                }

                try
                {
                    storage.write(text);
                }
                catch (IOException | RuntimeException e)
                {
                    // Good for this session at least
                    log.warn("Could not keep the downloaded restriction data", e);
                }
                log.info("Downloaded restriction data revision {} ({})", data.revision, data.generated);
                onNewer.accept(data);
            }
        });
    }

    /**
     * Gives up on a download in progress. Nothing is reported after this, and the next check
     * downloads again whenever it is.
     */
    synchronized void cancel()
    {
        if (call != null)
        {
            call.cancel();
            call = null;
        }
        nextCheck = Instant.MIN;
    }

    /**
     * Returns whether the call is still wanted.
     */
    private synchronized boolean finish(Call finished, Instant next)
    {
        if (finished != call)
        {
            return false;
        }
        call = null;
        nextCheck = next;
        return true;
    }

    private String readBody(Response response) throws IOException
    {
        // A redirect is not followed, so it ends up here as a failure too
        ResponseBody body = response.body();
        if (!response.isSuccessful() || body == null)
        {
            throw new IOException("Status " + response.code());
        }
        if (body.contentLength() > MAX_BYTES || body.source().request(MAX_BYTES + 1))
        {
            throw new IOException("Too large");
        }
        return body.string();
    }

    private RestrictionData parse(String text, String what)
    {
        RestrictionData data;
        try
        {
            data = gson.fromJson(text, RestrictionData.class);
        }
        catch (RuntimeException e)
        {
            log.warn("The {} restriction data can't be read: {}", what, e.toString());
            return null;
        }

        String problem = DataCheck.findProblem(data, bundled);
        if (problem != null)
        {
            log.warn("The {} restriction data can't be used: {}", what, problem);
            return null;
        }
        return data;
    }
}
