package de.jpx3.intave.loader;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.io.IOException;
import java.net.URL;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;

final class ModrinthReleaseProvider extends ReleaseProvider {
  static final String ENDPOINT = "https://api.modrinth.com/v2/project/4zi91sqi/version?include_changelog=false";

  private final ReleaseAsset githubAsset;

  ModrinthReleaseProvider(URL endpoint, ReleaseAsset githubAsset) {
    super("Modrinth", endpoint);
    this.githubAsset = githubAsset;
  }

  @Override
  ReleaseAsset parse(JsonElement response) throws IOException {
    JsonObject selectedFile = null;
    String selectedTag = null;
    Instant latestPublished = null;
    for (JsonElement element : response.getAsJsonArray()) {
      if (!element.isJsonObject()) {
        continue;
      }
      JsonObject version = element.getAsJsonObject();
      String tag = stringValue(version, "version_number");
      String status = stringValue(version, "status");
      if (!"release".equals(stringValue(version, "version_type")) || !ReleaseAsset.isStableTag(tag)
        || (status != null && !"listed".equals(status)) || (githubAsset != null && !githubAsset.tag.equals(tag))) {
        continue;
      }

      JsonObject file = bundledFile(version);
      if (file == null) {
        continue;
      }
      if (githubAsset != null) {
        return asset(tag, file);
      }

      String date = stringValue(version, "date_published");
      if (date == null) {
        continue;
      }
      try {
        Instant published = OffsetDateTime.parse(date).toInstant();
        if (latestPublished == null || published.isAfter(latestPublished)) {
          latestPublished = published;
          selectedFile = file;
          selectedTag = tag;
        }
      } catch (DateTimeParseException ignored) {
        // A release without a valid publication date cannot be ordered.
      }
    }
    if (selectedFile == null) {
      String version = githubAsset == null ? "a stable release" : githubAsset.tag;
      throw new IOException("Modrinth has no " + ReleaseAsset.NAME + " for " + version);
    }
    return asset(selectedTag, selectedFile);
  }

  private ReleaseAsset asset(String tag, JsonObject file) throws IOException {
    JsonElement hashes = file.get("hashes");
    String sha512 = hashes != null && hashes.isJsonObject() ? stringValue(hashes.getAsJsonObject(), "sha512") : null;
    long size = longValue(file, "size");
    if (sha512 == null || !sha512.matches("[a-fA-F0-9]{128}") || size <= 0) {
      throw new IOException("Invalid Modrinth file metadata for " + tag);
    }
    if (githubAsset != null && githubAsset.size > 0 && githubAsset.size != size) {
      throw new IOException("Modrinth file size differs from GitHub for " + tag);
    }
    String sha256 = githubAsset == null ? null : githubAsset.sha256;
    return new ReleaseAsset(tag, stringValue(file, "url"), size, sha256, sha512, "sha512:" + sha512);
  }

  private JsonObject bundledFile(JsonObject version) {
    JsonElement files = version.get("files");
    if (files == null || !files.isJsonArray()) {
      return null;
    }
    for (JsonElement element : files.getAsJsonArray()) {
      if (element.isJsonObject() && ReleaseAsset.NAME.equals(stringValue(element.getAsJsonObject(), "filename"))) {
        return element.getAsJsonObject();
      }
    }
    return null;
  }
}
