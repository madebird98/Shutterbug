package com.shutterbug.upload;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.Flow;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.IntConsumer;

/**
 * Sending requests to the upload sites. Every request gets a fresh HTTP/1.1 connection: big uploads went about
 * twice as fast over HTTP/1.1 as over HTTP/2 in testing, and a connection kept from an earlier request (like the
 * key test) can go stale in the meantime. Errors say how far the request got, and the details go to the log.
 */
final class Http {
    static final String USER_AGENT = "Shutterbug/1.0";
    private static final Logger LOG = LoggerFactory.getLogger("shutterbug");
    private static final int CHUNK = 64 * 1024;

    private Http() {}

    /** A request body that counts how much of it was handed to the network, for progress and error messages. */
    static final class Body {
        final byte[] bytes;
        final AtomicLong sent = new AtomicLong();
        private final IntConsumer percent;
        private int lastPercent = -1;

        /** percent (may be null) gets 0..100 as the body goes out, from a background thread. */
        Body(byte[] bytes, IntConsumer percent) {
            this.bytes = bytes;
            this.percent = percent;
        }

        HttpRequest.BodyPublisher publisher() {
            sent.set(0);
            List<byte[]> chunks = new ArrayList<>();
            for (int i = 0; i < bytes.length; i += CHUNK) {
                chunks.add(Arrays.copyOfRange(bytes, i, Math.min(bytes.length, i + CHUNK)));
            }
            HttpRequest.BodyPublisher inner = HttpRequest.BodyPublishers.ofByteArrays(chunks);
            Flow.Publisher<ByteBuffer> counting = subscriber -> inner.subscribe(new Flow.Subscriber<>() {
                @Override
                public void onSubscribe(Flow.Subscription subscription) {
                    subscriber.onSubscribe(subscription);
                }

                @Override
                public void onNext(ByteBuffer item) {
                    long now = sent.addAndGet(item.remaining());
                    subscriber.onNext(item);
                    report(now);
                }

                @Override
                public void onError(Throwable throwable) {
                    subscriber.onError(throwable);
                }

                @Override
                public void onComplete() {
                    subscriber.onComplete();
                }
            });
            return HttpRequest.BodyPublishers.fromPublisher(counting, bytes.length);
        }

        private synchronized void report(long now) {
            if (percent == null || bytes.length == 0) return;
            int p = (int) (now * 100 / bytes.length);
            if (p != lastPercent) {
                lastPercent = p;
                percent.accept(p);
            }
        }

        int percentSent() {
            return bytes.length == 0 ? 100 : (int) (sent.get() * 100 / bytes.length);
        }
    }

    /**
     * Sends a request on a new connection. site names the site in messages; body is the request body that was
     * used for it (null when there is none).
     */
    static HttpResponse<String> send(String site, HttpRequest request, Body body)
            throws UploadException, InterruptedException {
        long start = System.nanoTime();
        try (HttpClient http = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(20))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build()) {
            return http.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            long seconds = (System.nanoTime() - start) / 1_000_000_000L;
            String stage = body == null ? "" : ", sent " + body.sent.get() + " of " + body.bytes.length + " bytes";
            // the request address is left out on purpose: it can hold the key
            LOG.warn("{} request failed after {} s{}: {}", site, seconds, stage, e.toString());
            throw new UploadException(0, explain(site, e, body));
        }
    }

    private static String explain(String site, IOException e, Body body) {
        boolean sending = body != null && body.bytes.length > 0 && body.sent.get() > 0
                && body.sent.get() < body.bytes.length;
        if (e instanceof HttpConnectTimeoutException) {
            return "Could not connect to " + site + " (it took too long) - check your internet connection";
        }
        if (e instanceof HttpTimeoutException) {
            return sending
                    ? "The upload to " + site + " stalled at " + body.percentSent() + "% - your connection may be too slow, try again"
                    : site + " took too long to answer, try again later";
        }
        if (sending) {
            return "The connection to " + site + " broke off during the upload (" + body.percentSent() + "%), try again";
        }
        return "Could not reach " + site + " - check your internet connection";
    }
}
