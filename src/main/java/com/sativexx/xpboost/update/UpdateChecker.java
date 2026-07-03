package com.sativexx.xpboost.update;

import com.sativexx.xpboost.XPBoostPlugin;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/**
 * Checks Modrinth once on enable for a newer release than what's currently running.
 * Runs entirely async (network I/O must never touch the main thread) and caches
 * whatever it finds - nothing re-checks this per player join; PlayerJoinListener
 * just reads the cached result via isUpdateAvailable()/getLatestVersion()/getDownloadUrl().
 */
public class UpdateChecker {

    private static final String MODRINTH_PROJECT_ID = "xpbooster";
    private static final String VERSIONS_URL =
            "https://api.modrinth.com/v2/project/" + MODRINTH_PROJECT_ID + "/version";

    private final XPBoostPlugin plugin;

    private volatile boolean checked = false;
    private volatile boolean updateAvailable = false;
    private volatile String latestVersion;
    private volatile String downloadUrl;

    public UpdateChecker(XPBoostPlugin plugin) {
        this.plugin = plugin;
    }

    /** Kicks off the check asynchronously. Safe to call once from onEnable(). */
    public void checkAsync() {
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                HttpClient client = HttpClient.newBuilder()
                        .connectTimeout(Duration.ofSeconds(5))
                        .build();

                HttpRequest request = HttpRequest.newBuilder()
                        .uri(URI.create(VERSIONS_URL))
                        .header("User-Agent", "sativexx/XPBoost/" + plugin.getDescription().getVersion())
                        .timeout(Duration.ofSeconds(10))
                        .GET()
                        .build();

                HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

                if (response.statusCode() != 200) {
                    plugin.getLogger().warning("Update check failed - Modrinth returned HTTP "
                            + response.statusCode() + ". Skipping for this session.");
                    return;
                }

                JsonArray versions = JsonParser.parseString(response.body()).getAsJsonArray();
                if (versions.isEmpty()) {
                    plugin.getLogger().info("Update check: no published versions found on Modrinth yet.");
                    return;
                }

                // Modrinth returns newest-first.
                JsonObject newest = versions.get(0).getAsJsonObject();
                String remoteVersion = newest.get("version_number").getAsString();

                String fileUrl = findPrimaryFileUrl(newest);
                if (fileUrl == null) {
                    plugin.getLogger().info("Update check: newest version on Modrinth has no downloadable file.");
                    return;
                }

                String currentVersion = plugin.getDescription().getVersion();

                if (isNewer(remoteVersion, currentVersion)) {
                    this.latestVersion = remoteVersion;
                    this.downloadUrl = fileUrl;
                    this.updateAvailable = true;

                    plugin.getServer().getScheduler().runTask(plugin, () ->
                            plugin.getLogger().warning("A new version of XPBoost is available: v" + remoteVersion
                                    + " (you're running v" + currentVersion + "). Download: " + fileUrl));
                } else {
                    plugin.getLogger().info("XPBoost is up to date (v" + currentVersion + ").");
                }
            } catch (Exception ex) {
                plugin.getLogger().warning("Could not check for updates: " + ex.getMessage());
            } finally {
                this.checked = true;
            }
        });
    }

    /** Picks the file flagged "primary": true - Modrinth versions can have multiple files
     *  (e.g. main jar + sources jar), and index 0 isn't guaranteed to be the right one.
     *  Falls back to index 0 only if nothing is explicitly flagged primary. */
    private String findPrimaryFileUrl(JsonObject versionObj) {
        JsonArray files = versionObj.getAsJsonArray("files");
        if (files == null || files.isEmpty()) return null;

        for (int i = 0; i < files.size(); i++) {
            JsonObject file = files.get(i).getAsJsonObject();
            if (file.has("primary") && file.get("primary").getAsBoolean()) {
                return file.get("url").getAsString();
            }
        }
        return files.get(0).getAsJsonObject().get("url").getAsString();
    }

    /** Whether the async check has finished (successfully or not) - not the result itself. */
    public boolean hasChecked() {
        return checked;
    }

    /** Cached result. False both when up to date AND when the check hasn't finished/failed. */
    public boolean isUpdateAvailable() {
        return updateAvailable;
    }

    public String getLatestVersion() {
        return latestVersion;
    }

    public String getDownloadUrl() {
        return downloadUrl;
    }

    /** Simple numeric segment comparison (1.2.10 > 1.2.9), tolerant of a leading "v"/"V" and
     *  any trailing qualifier text (e.g. "1.2.0-beta"). */
    private boolean isNewer(String remote, String current) {
        String[] r = stripToNumeric(remote).split("\\.");
        String[] c = stripToNumeric(current).split("\\.");
        int len = Math.max(r.length, c.length);

        for (int i = 0; i < len; i++) {
            int rv = i < r.length ? parseIntSafe(r[i]) : 0;
            int cv = i < c.length ? parseIntSafe(c[i]) : 0;
            if (rv != cv) return rv > cv;
        }
        return false;
    }

    private String stripToNumeric(String version) {
        String noPrefix = (version.startsWith("v") || version.startsWith("V"))
                ? version.substring(1) : version;
        return noPrefix.replaceAll("[^0-9.].*$", "");
    }

    private int parseIntSafe(String s) {
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}