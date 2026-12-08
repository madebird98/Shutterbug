package com.shutterbug.upload;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;
import java.util.function.IntConsumer;
import java.util.regex.Pattern;

/**
 * Talks to the ImgBB API (v1) with the player's own API key (free, from api.imgbb.com after signing in).
 * Anyone with the link can see an upload. ImgBB has no delete call in its API: each upload comes with a delete
 * page instead, which the player opens in the browser. Uploads can be deleted automatically after a while.
 *
 * Everything here blocks; call it from a background thread.
 */
public final class ImgbbClient {
    /** Where players sign in or make an account. */
    public static final String SIGN_IN_URL = "https://imgbb.com/login";
    /** Where signed-in players get their API key ("Get API key"). */
    public static final String KEY_URL = "https://api.imgbb.com/";
    /** ImgBB's size limit for images. */
    public static final long MAX_BYTES = 32L * 1024 * 1024;
    /** Shortest and longest automatic deletion ImgBB allows, in seconds. */
    public static final long MIN_EXPIRATION = 60;
    public static final long MAX_EXPIRATION = 15_552_000;

    private static final String API = "https://api.imgbb.com/1/upload";
    private static final Pattern KEY = Pattern.compile("[A-Za-z0-9]{16,64}");

    private ImgbbClient() {}

    /**
     * link is the direct image link, page the ImgBB page for it, deleteUrl the page that deletes it and
     * expiresAt when ImgBB deletes it by itself (epoch ms, 0 = never).
     */
    public record Uploaded(String link, String page, String deleteUrl, long expiresAt) {}

    /** True if the text looks like an API key (letters and digits only). */
    public static boolean looksLikeKey(String key) {
        return key != null && KEY.matcher(key.trim()).matches();
    }

    // ================================================================== requests

    /**
     * Uploads an image (PNG or JPEG bytes). The file name sent is generic, never the real one.
     * expirationSeconds above 0 lets ImgBB delete the image by itself after that long. progress (may be null)
     * gets 0..100 from a background thread as the image goes out.
     */
    public static Uploaded upload(String key, byte[] image, boolean jpeg, long expirationSeconds, IntConsumer progress)
            throws IOException, InterruptedException {
        if (image.length > MAX_BYTES) {
            throw new UploadException(0, "Too big for ImgBB (" + (image.length / (1024 * 1024)) + " MB, the limit is 32 MB)");
        }
        String boundary = "----Shutterbug" + UUID.randomUUID().toString().replace("-", "");
        ByteArrayOutputStream body = new ByteArrayOutputStream(image.length + 1024);
        String name = jpeg ? "screenshot.jpg" : "screenshot.png";
        body.writeBytes(("--" + boundary + "\r\n"
                + "Content-Disposition: form-data; name=\"image\"; filename=\"" + name + "\"\r\n"
                + "Content-Type: " + (jpeg ? "image/jpeg" : "image/png") + "\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        body.writeBytes(image);
        body.writeBytes(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));

        long expiration = expirationSeconds <= 0 ? 0
                : Math.max(MIN_EXPIRATION, Math.min(MAX_EXPIRATION, expirationSeconds));
        Http.Body sent = new Http.Body(body.toByteArray(), progress);
        HttpRequest request = base(key, expiration)
                .timeout(Duration.ofMinutes(3))
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .POST(sent.publisher())
                .build();
        long sentAt = System.currentTimeMillis();
        JsonObject data = send(request, sent);
        String link = string(data, "url");
        if (link == null || !link.startsWith("https://")) {
            throw new UploadException(0, "ImgBB sent an answer without a link");
        }
        String page = string(data, "url_viewer");
        String deleteUrl = string(data, "delete_url");
        if (deleteUrl != null && !deleteUrl.startsWith("https://")) deleteUrl = null;
        if (page != null && !page.startsWith("https://")) page = null;
        return new Uploaded(link, page, deleteUrl, expiration > 0 ? sentAt + expiration * 1000 : 0);
    }

    /**
     * Checks that ImgBB accepts the key, without uploading anything: a request with no image is turned down
     * either for the key (bad key) or for the missing image (good key).
     */
    public static void check(String key) throws IOException, InterruptedException {
        HttpRequest request = base(key, 0)
                .timeout(Duration.ofSeconds(20))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(""))
                .build();
        try {
            send(request, null);
        } catch (UploadException e) {
            if (e instanceof KeyRejected || e instanceof Blocked || e.status == 0 || e.status == 429 || e.status >= 500) throw e;
            // any other refusal is about the missing image, so the key itself was accepted
        }
    }

    // ================================================================== plumbing

    /** ImgBB refuses this connection or account altogether. */
    static final class Blocked extends UploadException {
        Blocked(int status) {
            super(status, "ImgBB is refusing uploads from your internet connection or account "
                    + "(\"forbidden\"). This is usually temporary - try again later, or contact ImgBB if it lasts");
        }
    }

    /** The key was turned down. */
    static final class KeyRejected extends UploadException {
        KeyRejected(int status) {
            super(status, "ImgBB did not accept your API key - check it in the upload settings");
        }
    }

    private static HttpRequest.Builder base(String key, long expiration) throws UploadException {
        if (!looksLikeKey(key)) {
            throw new UploadException(0, "That ImgBB API key does not look right (letters and digits only)");
        }
        // ImgBB takes the key in the address (sent encrypted over HTTPS); it is never logged here
        String url = API + "?key=" + URLEncoder.encode(key.trim(), StandardCharsets.UTF_8)
                + (expiration > 0 ? "&expiration=" + expiration : "");
        return HttpRequest.newBuilder(URI.create(url))
                .header("Accept", "application/json")
                .header("User-Agent", Http.USER_AGENT);
    }

    /** Sends a request and returns the "data" object of a successful answer. */
    private static JsonObject send(HttpRequest request, Http.Body body) throws IOException, InterruptedException {
        HttpResponse<String> response = Http.send("ImgBB", request, body);
        int status = response.statusCode();
        JsonObject json = null;
        try {
            JsonElement parsed = JsonParser.parseString(response.body());
            if (parsed.isJsonObject()) json = parsed.getAsJsonObject();
        } catch (RuntimeException ignored) {
            // not JSON (an error page)
        }
        boolean success = json != null && json.has("success") && json.get("success").isJsonPrimitive()
                && json.get("success").getAsBoolean();
        if (status / 100 == 2 && success) {
            JsonElement data = json.get("data");
            if (data != null && data.isJsonObject()) return data.getAsJsonObject();
            throw new UploadException(status, "ImgBB sent an answer without a link");
        }
        String error = null;
        int code = -1;
        if (json != null && json.has("error") && json.get("error").isJsonObject()) {
            JsonObject e = json.getAsJsonObject("error");
            error = string(e, "message");
            try {
                if (e.has("code") && e.get("code").isJsonPrimitive()) code = e.get("code").getAsInt();
            } catch (NumberFormatException ignored) {
                // not a number
            }
        }
        String lower = error == null ? "" : error.toLowerCase();
        if (code == 100 || status == 401 || status == 403 && lower.contains("key")
                || lower.contains("api") && lower.contains("key")) {
            throw new KeyRejected(status);
        }
        if (code == 103 || lower.contains("forbidden")) {
            throw new Blocked(status);
        }
        if (code == 111 || lower.contains("internal upload error")) {
            throw new UploadException(status, "ImgBB could not take the image (internal upload error). "
                    + "Try again later - if it keeps happening, ImgBB may be refusing your connection");
        }
        if (status == 429 || lower.contains("rate limit")) {
            throw new UploadException(status, "ImgBB's upload limit was reached, try again later");
        }
        if (status >= 500) {
            throw new UploadException(status, "ImgBB is having problems right now (error " + status + "), try again later");
        }
        if (error != null && !error.isBlank()) {
            throw new UploadException(status, "ImgBB: " + error);
        }
        throw new UploadException(status, "ImgBB answered with error " + status);
    }

    private static String string(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e != null && e.isJsonPrimitive() ? e.getAsString() : null;
    }
}
