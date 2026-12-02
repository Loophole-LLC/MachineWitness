package art.machinewitness.generator;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * Production gallery storage: a public-read GCS bucket that visitors load straight from (the
 * bucket must have allUsers granted objectViewer, see README). The generator itself reads and
 * writes through the JSON API with an access token from the Cloud Run Job's attached service
 * account via GcpAuth - no GCS client library dependency.
 */
public final class GcsGalleryStore implements GalleryStore {

    private final String bucket;
    private final HttpClient http = HttpClient.newHttpClient();
    private final GcpAuth auth = new GcpAuth();
    private final Gson gson = new GsonBuilder().setPrettyPrinting().create();

    public GcsGalleryStore(String bucket) {
        this.bucket = bucket;
    }

    @Override
    public Manifest loadManifest() throws IOException, InterruptedException {
        // Through the API, not the public URL: Google's edge can hold the public copy for up to an
        // hour, and starting from a stale manifest would overwrite anything published since.
        String url = "https://storage.googleapis.com/storage/v1/b/" + bucket + "/o/"
                + URLEncoder.encode("manifest.json", StandardCharsets.UTF_8) + "?alt=media";
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .header("Authorization", "Bearer " + auth.accessToken())
                .GET()
                .build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() == 404) {
            return new Manifest();
        }
        if (response.statusCode() != 200) {
            throw new IOException("Failed to load manifest.json: HTTP " + response.statusCode());
        }
        return gson.fromJson(response.body(), Manifest.class);
    }

    @Override
    public void saveManifest(Manifest manifest) throws IOException, InterruptedException {
        // Short-lived cache: manifest.json changes with every new piece, and GCS's public-object
        // default (Cache-Control: public, max-age=3600) would otherwise let Google's edge serve a
        // stale manifest for up to an hour after each publish - the site.js fetch also cache-busts
        // with a query param, but this keeps direct requests fresh too.
        upload("manifest.json", "application/json; charset=utf-8", "no-cache, max-age=60",
                gson.toJson(manifest).getBytes(StandardCharsets.UTF_8));
    }

    @Override
    public void saveFeed(Manifest manifest) throws IOException, InterruptedException {
        upload("feed.xml", "application/rss+xml; charset=utf-8", "no-cache, max-age=60",
                RssFeed.build(manifest).getBytes(StandardCharsets.UTF_8));
    }

    @Override
    public String publishImage(String version, String artistSlug, byte[] pngBytes) throws IOException, InterruptedException {
        String name = "images/" + version + "-" + artistSlug + ".png";
        // Main.java appends a ?v=<generatedAt> cache-buster to every imageUrl it publishes, so
        // the URL a viewer loads is unique per generation even though the underlying object name
        // is reused for a given week - safe to cache this as long as GCS/browsers will hold it.
        upload(name, "image/png", "public, max-age=31536000, immutable", pngBytes);
        return publicUrl(name);
    }

    @Override
    public String publishThumbnail(String version, String artistSlug, byte[] jpegBytes) throws IOException, InterruptedException {
        String name = "thumbs/" + version + "-" + artistSlug + ".jpg";
        // Same cache-busting reasoning as publishImage: the object name is reused per week, but
        // every published URL carries ?v=<generatedAt>.
        upload(name, "image/jpeg", "public, max-age=31536000, immutable", jpegBytes);
        return publicUrl(name);
    }

    private void upload(String objectName, String contentType, String cacheControl, byte[] body)
            throws IOException, InterruptedException {
        // Multipart, so the object's cacheControl is stored as metadata. A Cache-Control header on a
        // plain media upload only describes the request, and GCS ignores it, which left every
        // object on the one-hour public default.
        String uploadUrl = "https://storage.googleapis.com/upload/storage/v1/b/" + bucket
                + "/o?uploadType=multipart";
        JsonObject metadata = new JsonObject();
        metadata.addProperty("name", objectName);
        metadata.addProperty("contentType", contentType);
        metadata.addProperty("cacheControl", cacheControl);
        String boundary = "machinewitness-" + UUID.randomUUID();
        ByteArrayOutputStream multipart = new ByteArrayOutputStream();
        multipart.writeBytes(("--" + boundary + "\r\n"
                + "Content-Type: application/json; charset=UTF-8\r\n\r\n"
                + metadata + "\r\n"
                + "--" + boundary + "\r\n"
                + "Content-Type: " + contentType + "\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        multipart.writeBytes(body);
        multipart.writeBytes(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        HttpRequest request = HttpRequest.newBuilder(URI.create(uploadUrl))
                .header("Authorization", "Bearer " + auth.accessToken())
                .header("Content-Type", "multipart/related; boundary=" + boundary)
                .POST(HttpRequest.BodyPublishers.ofByteArray(multipart.toByteArray()))
                .build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() / 100 != 2) {
            throw new IOException("Failed to upload " + objectName + ": HTTP " + response.statusCode() + " - " + response.body());
        }
    }

    private String publicUrl(String objectName) {
        return "https://storage.googleapis.com/" + bucket + "/" + objectName;
    }

}
