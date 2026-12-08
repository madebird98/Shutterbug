package com.shutterbug.upload;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;
import java.util.function.IntConsumer;
import java.util.regex.Pattern;

/**
 * Talks to the Imgur API (v3) with the player's own Client ID. Images are uploaded anonymously: they are not
 * added to the Imgur account, but anyone with the link can see them and the returned delete hash removes them.
 *
 * Everything here blocks; call it from a background thread.
 */
public final class ImgurClient {
    /**
     * Where registered apps (and their Client IDs) are listed. Imgur stopped registering new apps in 2025
     * (its registration page just redirects to the homepage), so only players who registered before can use it.
     */
    public static final String APPS_URL = "https://imgur.com/account/settings/apps";
    /** Imgur's size limit for images. */
    public static final long MAX_BYTES = 20L * 1024 * 1024;

    private static final String API = "https://api.imgur.com/3/";
    private static final Pattern CLIENT_ID = Pattern.compile("[A-Za-z0-9]{6,64}");

    private ImgurClient() {}

    public record Uploaded(String link, String deleteHash, String id) {}

    public record Credits(int clientRemaining, int clientLimit, int userRemaining, int userLimit) {}

    /** A failed request, with a message that can be shown to the player as is. */
    public static final class ImgurException extends UploadException {
        ImgurException(int status, String message) {
            super(status, message);
        }
    }

    /** True if the text looks like a Client ID (letters and digits only). */
    public static boolean looksLikeClientId(String id) {
        return id != null && CLIENT_ID.matcher(id.trim()).matches();
    }

    // ================================================================== requests

    /** Uploads an image (PNG or JPEG bytes). The file name sent to Imgur is generic, never the real one. */
    public static Uploaded upload(String clientId, byte[] image, boolean jpeg, IntConsumer progress)
            throws IOException, InterruptedException {
        if (image.length > MAX_BYTES) {
            throw new ImgurException(0, "Too big for Imgur (" + (image.length / (1024 * 1024)) + " MB, the limit is 20 MB)");
        }
        String boundary = "----Shutterbug" + UUID.randomUUID().toString().replace("-", "");
        ByteArrayOutputStream body = new ByteArrayOutputStream(image.length + 1024);
        field(body, boundary, "type", "file");
        String name = jpeg ? "screenshot.jpg" : "screenshot.png";
        body.writeBytes(("--" + boundary + "\r\n"
                + "Content-Disposition: form-data; name=\"image\"; filename=\"" + name + "\"\r\n"
                + "Content-Type: " + (jpeg ? "image/jpeg" : "image/png") + "\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        body.writeBytes(image);
        body.writeBytes(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));

        Http.Body sent = new Http.Body(body.toByteArray(), progress);
        HttpRequest request = base(clientId, "image")
                .timeout(Duration.ofMinutes(3))
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .POST(sent.publisher())
                .build();
        JsonObject data = send(request, sent);
        String link = string(data, "link");
        String deleteHash = string(data, "deletehash");
        if (link == null || deleteHash == null) {
            throw new ImgurException(0, "Imgur sent an answer without a link");
        }
        return new Uploaded(link, deleteHash, string(data, "id"));
    }

    /** Removes an anonymous upload again. */
    public static void delete(String clientId, String deleteHash) throws IOException, InterruptedException {
        if (deleteHash == null || !deleteHash.matches("[A-Za-z0-9]+")) {
            throw new ImgurException(0, "This upload has no valid delete code");
        }
        send(base(clientId, "image/" + deleteHash).timeout(Duration.ofSeconds(30)).DELETE().build(), null);
    }

    /** How many requests the Client ID has left today; a cheap way to check that a Client ID works. */
    public static Credits credits(String clientId) throws IOException, InterruptedException {
        JsonObject data = send(base(clientId, "credits").timeout(Duration.ofSeconds(20)).GET().build(), null);
        return new Credits(integer(data, "ClientRemaining"), integer(data, "ClientLimit"),
                integer(data, "UserRemaining"), integer(data, "UserLimit"));
    }

    // ================================================================== plumbing

    private static HttpRequest.Builder base(String clientId, String path) throws ImgurException {
        if (!looksLikeClientId(clientId)) {
            throw new ImgurException(0, "That Imgur Client ID does not look right (letters and digits only)");
        }
        return HttpRequest.newBuilder(URI.create(API + path))
                .header("Authorization", "Client-ID " + clientId.trim())
                .header("Accept", "application/json")
                .header("User-Agent", Http.USER_AGENT);
    }

    private static void field(ByteArrayOutputStream body, String boundary, String name, String value) {
        body.writeBytes(("--" + boundary + "\r\n"
                + "Content-Disposition: form-data; name=\"" + name + "\"\r\n\r\n"
                + value + "\r\n").getBytes(StandardCharsets.UTF_8));
    }

    /** Sends a request and returns the "data" object of a successful answer. */
    private static JsonObject send(HttpRequest request, Http.Body body) throws IOException, InterruptedException {
        HttpResponse<String> response = Http.send("Imgur", request, body);
        int status = response.statusCode();
        JsonObject json = null;
        try {
            JsonElement parsed = JsonParser.parseString(response.body());
            if (parsed.isJsonObject()) json = parsed.getAsJsonObject();
        } catch (RuntimeException ignored) {
            // not JSON (an error page)
        }
        boolean success = json != null && json.has("success") && json.get("success").getAsBoolean();
        if (status / 100 == 2 && success) {
            JsonElement data = json.get("data");
            return data != null && data.isJsonObject() ? data.getAsJsonObject() : new JsonObject();
        }
        throw new ImgurException(status, explain(status, errorText(json)));
    }

    private static String errorText(JsonObject json) {
        if (json == null || !json.has("data") || !json.get("data").isJsonObject()) return null;
        JsonElement error = json.getAsJsonObject("data").get("error");
        if (error == null || error.isJsonNull()) return null;
        if (error.isJsonPrimitive()) return error.getAsString();
        if (error.isJsonObject() && error.getAsJsonObject().has("message")) {
            return error.getAsJsonObject().get("message").getAsString();
        }
        return null;
    }

    private static String explain(int status, String error) {
        String lower = error == null ? "" : error.toLowerCase();
        if (status == 401 || status == 403 && lower.contains("client")) {
            return "Imgur did not accept your Client ID - check it in the upload settings";
        }
        if (status == 429) {
            return "Imgur's upload limit was reached, try again later";
        }
        if (status == 403) {
            return "Imgur refused the request" + (error != null ? ": " + error : "");
        }
        if (status >= 500) {
            return "Imgur is having problems right now (error " + status + "), try again later";
        }
        if (error != null && !error.isBlank()) {
            return "Imgur: " + error;
        }
        return "Imgur answered with error " + status;
    }

    private static String string(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e != null && e.isJsonPrimitive() ? e.getAsString() : null;
    }

    private static int integer(JsonObject o, String key) {
        JsonElement e = o.get(key);
        try {
            return e != null && e.isJsonPrimitive() ? e.getAsInt() : -1;
        } catch (NumberFormatException ex) {
            return -1;
        }
    }
}
