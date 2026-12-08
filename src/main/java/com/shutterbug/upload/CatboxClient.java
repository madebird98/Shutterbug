package com.shutterbug.upload;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.function.IntConsumer;
import java.util.regex.Pattern;

/**
 * Catbox (catbox.moe, permanent) and Litterbox (litterbox.catbox.moe, deleted after 1 to 72 hours).
 * Neither needs a key. A Catbox account's user hash ties uploads to that account, which is the only way to
 * delete them again: anonymous Catbox uploads stay online until nobody has looked at them for 2 years.
 * Litterbox has no accounts.
 *
 * Both answer with just the link as plain text. Everything here blocks; call it from a background thread.
 */
public final class CatboxClient {
    public static final String SITE_URL = "https://catbox.moe/";
    public static final String SIGN_IN_URL = "https://catbox.moe/user/login.php";
    public static final String LITTERBOX_URL = "https://litterbox.catbox.moe/";
    public static final long MAX_BYTES = 200L * 1024 * 1024;
    public static final long LITTERBOX_MAX_BYTES = 1024L * 1024 * 1024;
    /** Litterbox's only allowed lifetimes. */
    public static final String[] LITTERBOX_TIMES = {"1h", "12h", "24h", "72h"};
    public static final long[] LITTERBOX_SECONDS = {3600, 43_200, 86_400, 259_200};
    public static final String[] LITTERBOX_TIME_NAMES = {"1 hour", "12 hours", "24 hours", "3 days"};

    private static final String CATBOX_API = "https://catbox.moe/user/api.php";
    private static final String LITTERBOX_API = "https://litterbox.catbox.moe/resources/internals/api.php";
    private static final Pattern USER_HASH = Pattern.compile("[A-Za-z0-9]{8,64}");
    private static final Pattern FILE_NAME = Pattern.compile("[A-Za-z0-9]+\\.[A-Za-z0-9]+");

    private CatboxClient() {}

    public static boolean looksLikeUserHash(String hash) {
        return hash != null && USER_HASH.matcher(hash.trim()).matches();
    }

    /** The file name part of a Catbox link ("abc123.png"), which deleting needs. */
    public static String fileName(String link) {
        if (link == null) return null;
        String name = link.substring(link.lastIndexOf('/') + 1);
        return FILE_NAME.matcher(name).matches() ? name : null;
    }

    /** Uploads to Catbox; with a user hash the file belongs to that account (and can be deleted). */
    public static String upload(String userHash, byte[] image, boolean jpeg, IntConsumer progress)
            throws IOException, InterruptedException {
        if (image.length > MAX_BYTES) {
            throw new UploadException(0, "Too big for Catbox (" + image.length / (1024 * 1024) + " MB, the limit is 200 MB)");
        }
        Multipart form = new Multipart().field("reqtype", "fileupload");
        if (userHash != null && !userHash.isBlank()) {
            if (!looksLikeUserHash(userHash)) throw new UploadException(0, "That Catbox user hash does not look right");
            form.field("userhash", userHash.trim());
        }
        return sendFile("Catbox", CATBOX_API, form, image, jpeg, progress);
    }

    /** Uploads to Litterbox; it deletes the file by itself after timeIndex (see LITTERBOX_TIMES). */
    public static String uploadTemporary(byte[] image, boolean jpeg, int timeIndex, IntConsumer progress)
            throws IOException, InterruptedException {
        if (image.length > LITTERBOX_MAX_BYTES) {
            throw new UploadException(0, "Too big for Litterbox (the limit is 1 GB)");
        }
        int t = Math.max(0, Math.min(LITTERBOX_TIMES.length - 1, timeIndex));
        Multipart form = new Multipart().field("reqtype", "fileupload").field("time", LITTERBOX_TIMES[t]);
        return sendFile("Litterbox", LITTERBOX_API, form, image, jpeg, progress);
    }

    /** Deletes a Catbox upload of the account with this user hash. */
    public static void delete(String userHash, String fileName) throws IOException, InterruptedException {
        if (!looksLikeUserHash(userHash)) throw new UploadException(0, "Deleting from Catbox needs your user hash");
        if (fileName == null || !FILE_NAME.matcher(fileName).matches()) {
            throw new UploadException(0, "This upload has no file name to delete");
        }
        Multipart form = new Multipart().field("reqtype", "deletefiles").field("userhash", userHash.trim())
                .field("files", fileName);
        byte[] body = form.finish();
        HttpRequest request = HttpRequest.newBuilder(URI.create(CATBOX_API))
                .timeout(Duration.ofSeconds(30))
                .header("Content-Type", form.contentType())
                .header("User-Agent", Http.USER_AGENT)
                .POST(HttpRequest.BodyPublishers.ofByteArray(body))
                .build();
        HttpResponse<String> response = Http.send("Catbox", request, null);
        String text = response.body() == null ? "" : response.body().trim();
        if (response.statusCode() / 100 != 2 || !text.toLowerCase().contains("success")) {
            throw new UploadException(response.statusCode(), explain("Catbox", response.statusCode(), text));
        }
    }

    // ================================================================== plumbing

    private static String sendFile(String site, String api, Multipart form, byte[] image, boolean jpeg,
                                   IntConsumer progress) throws IOException, InterruptedException {
        form.file("fileToUpload", jpeg ? "screenshot.jpg" : "screenshot.png", jpeg ? "image/jpeg" : "image/png", image);
        Http.Body body = new Http.Body(form.finish(), progress);
        HttpRequest request = HttpRequest.newBuilder(URI.create(api))
                .timeout(Duration.ofMinutes(5))
                .header("Content-Type", form.contentType())
                .header("User-Agent", Http.USER_AGENT)
                .POST(body.publisher())
                .build();
        HttpResponse<String> response = Http.send(site, request, body);
        String text = response.body() == null ? "" : response.body().trim();
        if (response.statusCode() / 100 == 2 && text.startsWith("https://") && !text.contains(" ")) {
            return text;
        }
        // what came back instead of a link, for the log (the answer never holds the user hash, the request does)
        String start = text.replaceAll("\\s+", " ");
        org.slf4j.LoggerFactory.getLogger("shutterbug").warn("{} upload: HTTP {}, {} characters instead of a link: {}",
                site, response.statusCode(), text.length(), start.length() > 300 ? start.substring(0, 300) + "..." : start);
        throw new UploadException(response.statusCode(), explain(site, response.statusCode(), text));
    }

    private static String explain(String site, int status, String text) {
        if (status == 429) return site + "'s upload limit was reached, try again later";
        if (status >= 500) return site + " is having problems right now (error " + status + "), try again later";
        String lower = text.toLowerCase();
        if (lower.contains("userhash") || lower.contains("user hash")) {
            return site + " did not accept your user hash - check it in the upload settings";
        }
        boolean html = lower.startsWith("<");
        if (!text.isEmpty() && !html) {
            return site + ": " + (text.length() > 120 ? text.substring(0, 120) + "..." : text);
        }
        if (status / 100 == 2) {
            // "OK", but no link: Catbox does this when it fails inside, and a block or sign-in page looks the same
            return html
                    ? site + " sent back a web page instead of a link - it may be down, or blocked on your network. "
                    + "Try again later, or use Litterbox or ImgBB"
                    : site + " sent back an empty answer instead of a link - it may be having problems. "
                    + "Try again later, or use Litterbox or ImgBB";
        }
        return site + " answered with error " + status;
    }
}
