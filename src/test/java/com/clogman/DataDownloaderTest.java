package com.clogman;

import com.clogman.ClogmanPlugin.RestrictionData;
import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.sun.net.httpserver.HttpServer;
import java.io.File;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import okhttp3.Cache;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import org.junit.After;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class DataDownloaderTest
{
    private static final Gson GSON = new Gson();
    private static final Instant NOW = Instant.parse("2026-12-01T00:00:00Z");

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private HttpServer server;
    private OkHttpClient client;
    private DataDownloader downloader;

    // What the server gives, and what it was asked
    private volatile int status = 200;
    private volatile byte[] body;
    private volatile String redirect;
    private volatile CountDownLatch hold = new CountDownLatch(0);
    private final List<String> requests = Collections.synchronizedList(new ArrayList<>());
    private final List<Integer> answers = Collections.synchronizedList(new ArrayList<>());

    // What is kept on disk
    private volatile String kept;
    private volatile boolean diskBroken;

    private final RestrictionData bundled = GSON.fromJson(json(0), RestrictionData.class);
    private final BlockingQueue<RestrictionData> found = new LinkedBlockingQueue<>();

    private static String json(int revision)
    {
        JsonObject json = DataCheckTest.json();
        json.addProperty("revision", revision);
        return json.toString();
    }

    private static HttpServer serve(com.sun.net.httpserver.HttpHandler handler) throws IOException
    {
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0);
        server.createContext("/", handler);
        server.start();
        return server;
    }

    @Before
    public void setUp() throws IOException
    {
        give(json(1));
        server = serve(exchange ->
        {
            requests.add(exchange.getRequestHeaders().getFirst("User-Agent"));
            try
            {
                hold.await(10, TimeUnit.SECONDS);
            }
            catch (InterruptedException e)
            {
                throw new IOException(e);
            }
            String etag = "\"" + Arrays.hashCode(body) + "\"";
            exchange.getResponseHeaders().set("ETag", etag);
            exchange.getResponseHeaders().set("Cache-Control", "max-age=0");
            if (redirect != null)
            {
                exchange.getResponseHeaders().set("Location", redirect);
            }
            boolean unchanged = etag.equals(exchange.getRequestHeaders().getFirst("If-None-Match"));
            int code = redirect != null ? 302 : unchanged ? 304 : status;
            answers.add(code);
            if (code != 302 && code != 304 && body.length > 0)
            {
                exchange.sendResponseHeaders(code, body.length);
                try
                {
                    exchange.getResponseBody().write(body);
                }
                catch (IOException e)
                {
                    // It was told not to read on
                }
            }
            else
            {
                exchange.sendResponseHeaders(code, -1);
            }
            exchange.close();
        });
        client = new OkHttpClient.Builder().cache(new Cache(new File(folder.getRoot(), "http"), 20_000_000)).build();
        downloader = newDownloader();
    }

    @After
    public void tearDown()
    {
        hold.countDown();
        server.stop(0);
        client.dispatcher().executorService().shutdownNow();
        client.connectionPool().evictAll();
    }

    private DataDownloader newDownloader()
    {
        return newDownloader(bundled);
    }

    private DataDownloader newDownloader(RestrictionData bundled)
    {
        HttpUrl url = HttpUrl.get("http://127.0.0.1:" + server.getAddress().getPort() + "/data.json");
        return new DataDownloader(client, GSON, url, new DataDownloader.Storage()
        {
            @Override
            public String read() throws IOException
            {
                if (diskBroken)
                {
                    throw new IOException("disk");
                }
                return kept;
            }

            @Override
            public void write(String text) throws IOException
            {
                if (diskBroken)
                {
                    throw new IOException("disk");
                }
                kept = text;
            }
        }, bundled);
    }

    private void give(String text)
    {
        body = text.getBytes(StandardCharsets.UTF_8);
    }

    private RestrictionData check(Duration later, RestrictionData current) throws InterruptedException
    {
        downloader.check(NOW.plus(later), current, found::add);
        // Everything is reported by the time the call is done
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (client.dispatcher().runningCallsCount() + client.dispatcher().queuedCallsCount() > 0)
        {
            assertTrue("still running", System.nanoTime() < end);
            Thread.sleep(2);
        }
        return found.poll();
    }

    private RestrictionData check(Duration later) throws InterruptedException
    {
        return check(later, bundled);
    }

    private RestrictionData check() throws InterruptedException
    {
        return check(Duration.ZERO);
    }

    @Test
    public void newerDataIsReportedAndKept() throws Exception
    {
        RestrictionData data = check();
        assertEquals(1, data.revision);
        assertEquals(bundled.collectionLogItems.keySet(), data.collectionLogItems.keySet());
        assertEquals(json(1), kept);
        assertEquals(Collections.singletonList("clogman-mode (https://github.com/Dangeresque/clogman-mode)"), requests);
    }

    @Test
    public void dataThatIsNotNewerIsLeftAlone() throws Exception
    {
        // The same revision as in use, and an older one
        give(json(0));
        assertNull(check());
        give(json(3));
        assertNull(check(Duration.ofDays(1), GSON.fromJson(json(4), RestrictionData.class)));
        assertEquals(2, requests.size());
        assertNull(kept);
    }

    @Test
    public void unusableDataIsLeftAlone() throws Exception
    {
        JsonObject otherFormat = DataCheckTest.json();
        otherFormat.addProperty("schemaVersion", 3);
        otherFormat.addProperty("revision", 9);
        JsonObject tooSmall = DataCheckTest.json();
        tooSmall.add("collectionLogItems", new JsonObject());
        String good = json(1);
        String[] bodies = {"", "null", "[]", "<html>", good.substring(0, good.length() / 2), otherFormat.toString(),
            tooSmall.toString(), good.replace("\"item_ids\":[1007]", "\"item_ids\":[\"x\"]"),
            good.replace("\"revision\":1", "\"revision\":-1")};
        for (int i = 0; i < bodies.length; i++)
        {
            give(bodies[i]);
            assertNull(bodies[i], check(Duration.ofDays(i)));
        }
        assertEquals(bodies.length, requests.size());
        assertNull(kept);
    }

    @Test
    public void errorsOfTheServerAreLeftAlone() throws Exception
    {
        int[] codes = {404, 429, 500};
        for (int i = 0; i < codes.length; i++)
        {
            status = codes[i];
            assertNull(check(Duration.ofDays(i)));
        }
        assertEquals(codes.length, requests.size());
        assertNull(kept);
    }

    @Test
    public void unreachableServerIsLeftAlone() throws Exception
    {
        server.stop(0);
        assertNull(check());
        assertNull(kept);
    }

    @Test
    public void dataThatIsTooLargeIsNotRead() throws Exception
    {
        JsonObject json = DataCheckTest.json();
        json.addProperty("revision", 1);
        json.addProperty("padding", new String(new char[5_000_000]).replace('\0', 'x'));
        give(json.toString());
        assertNull(check());
        assertNull(kept);
    }

    @Test
    public void redirectToAnotherHostIsNotUsed() throws Exception
    {
        byte[] elsewhere = json(9).getBytes(StandardCharsets.UTF_8);
        AtomicInteger otherHits = new AtomicInteger();
        HttpServer other = serve(exchange ->
        {
            otherHits.incrementAndGet();
            exchange.sendResponseHeaders(200, elsewhere.length);
            exchange.getResponseBody().write(elsewhere);
            exchange.close();
        });
        try
        {
            redirect = "http://localhost:" + other.getAddress().getPort() + "/";
            assertNull(check());
            assertNull(kept);
            // Never even asked
            assertEquals(0, otherHits.get());
            assertEquals(1, requests.size());
        }
        finally
        {
            other.stop(0);
        }
    }

    @Test
    public void redirectOnTheSameHostIsNotFollowedEither() throws Exception
    {
        redirect = "http://127.0.0.1:" + server.getAddress().getPort() + "/elsewhere.json";
        assertNull(check());
        assertNull(kept);
        assertEquals(1, requests.size());
        // Counts as a failure, so it is tried again sooner. (New data, as this server gives the
        // redirect the data's ETag, which would make the cached redirect count as unchanged.)
        redirect = null;
        give(json(2));
        assertNull(check(Duration.ofMinutes(59)));
        assertEquals(2, check(DataDownloader.RETRY_INTERVAL).revision);
        assertEquals(2, requests.size());
    }

    @Test
    public void checksOnceADay() throws Exception
    {
        check();
        check(Duration.ofHours(23));
        assertEquals(1, requests.size());
        check(Duration.ofHours(24));
        assertEquals(2, requests.size());
    }

    @Test
    public void triesAgainSoonerAfterAProblem() throws Exception
    {
        status = 500;
        check();
        check(Duration.ofMinutes(59));
        assertEquals(1, requests.size());
        status = 200;
        give("broken");
        check(Duration.ofHours(1));
        give(json(1));
        assertEquals(1, check(Duration.ofHours(2)).revision);
    }

    @Test
    public void triesAgainSoonerAfterBeingOffline() throws Exception
    {
        int port = server.getAddress().getPort();
        server.stop(0);
        check();
        server = HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), port), 0);
        server.createContext("/", exchange ->
        {
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        assertNull(check(Duration.ofMinutes(59)));
        assertEquals(1, check(Duration.ofHours(1)).revision);
    }

    @Test
    public void unchangedDataIsNotSentAgain() throws Exception
    {
        check();
        assertNull(check(Duration.ofDays(1), GSON.fromJson(kept, RestrictionData.class)));
        // Nor in the next session
        downloader = newDownloader();
        assertEquals(1, check().revision);
        assertEquals(Arrays.asList(200, 304, 304), answers);
    }

    @Test
    public void onlyOneDownloadAtATime() throws Exception
    {
        hold = new CountDownLatch(1);
        downloader.check(NOW, bundled, found::add);
        downloader.check(NOW.plus(Duration.ofDays(5)), bundled, found::add);
        hold.countDown();
        assertEquals(1, found.poll(10, TimeUnit.SECONDS).revision);
        assertEquals(1, requests.size());
    }

    @Test
    public void nothingIsReportedOrKeptAfterCancelling() throws Exception
    {
        hold = new CountDownLatch(1);
        downloader.check(NOW, bundled, found::add);
        while (requests.isEmpty())
        {
            Thread.sleep(2);
        }
        downloader.cancel();
        hold.countDown();
        assertNull(found.poll(300, TimeUnit.MILLISECONDS));
        assertNull(kept);
        // But it can be started again at once
        assertEquals(1, check().revision);
    }

    @Test
    public void cancellingForgetsWhenTheLastCheckWas() throws Exception
    {
        check();
        assertNull(check());
        downloader.cancel();
        assertEquals(1, check().revision);
    }

    @Test
    public void keptDataIsUsedIfItIsNewer()
    {
        assertSame(bundled, downloader.loadBest());
        kept = json(1);
        assertEquals(1, downloader.loadBest().revision);
        // The plugin was updated and came with data as new
        RestrictionData newerBundled = GSON.fromJson(json(1), RestrictionData.class);
        assertSame(newerBundled, newDownloader(newerBundled).loadBest());
    }

    @Test
    public void keptDataIsCheckedLikeAnyOther()
    {
        String otherFormat = json(1).replace("\"schemaVersion\":2", "\"schemaVersion\":1");
        String truncated = json(1).substring(0, 100);
        for (String text : new String[]{"", "{", "null", "{}", otherFormat, truncated})
        {
            kept = text;
            assertSame(bundled, downloader.loadBest());
        }
    }

    @Test
    public void brokenDiskOnlyMeansNothingIsKept() throws Exception
    {
        diskBroken = true;
        assertSame(bundled, downloader.loadBest());
        assertEquals(1, check().revision);
    }

    @Test
    public void addressIsWhereTheDataIsPublished()
    {
        assertEquals("https://raw.githubusercontent.com/Dangeresque/clogman-mode/data/v2/clog_restrictions.json",
            DataDownloader.URL.toString());
    }
}
