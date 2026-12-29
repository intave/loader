package de.jpx3.intave.loader;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.io.IOException;
import java.net.URL;

final class GitHubReleaseProvider extends ReleaseProvider {
  static final String REPOSITORY = "intave/intave";
  static final String ENDPOINT = "https://api.github.com/repos/" + REPOSITORY + "/releases/latest";

  GitHubReleaseProvider(URL endpoint) {
    super("GitHub", endpoint);
  }

  @Override
  ReleaseAsset parse(JsonElement response) throws IOException {
    JsonObject release = response.getAsJsonObject();
    String tag = stringValue(release, "tag_name");
    if (!ReleaseAsset.isStableTag(tag) || Boolean.parseBoolean(stringValue(release, "prerelease"))
      || Boolean.parseBoolean(stringValue(release, "draft"))) {
      throw new IOException("GitHub did not return a stable release");
    }
    JsonElement assets = release.get("assets");
    if (assets != null && assets.isJsonArray()) {
      for (JsonElement element : assets.getAsJsonArray()) {
        JsonObject asset = element.getAsJsonObject();
        if (!ReleaseAsset.NAME.equals(stringValue(asset, "name"))) {
          continue;
        }
        long size = longValue(asset, "size");
        String digest = stringValue(asset, "digest");
        String sha256 = null;
        String cacheKey = longValue(asset, "id") + ":" + size + ":" + stringValue(asset, "updated_at");
        if (digest != null && !digest.isEmpty()) {
          if (!digest.matches("sha256:[a-fA-F0-9]{64}")) {
            throw new IOException("Invalid GitHub SHA-256 digest");
          }
          sha256 = digest.substring("sha256:".length());
          cacheKey = digest;
        }
        return new ReleaseAsset(tag, stringValue(asset, "browser_download_url"), size, sha256, null, cacheKey);
      }
    }
    throw new IOException("GitHub release " + tag + " does not contain " + ReleaseAsset.NAME);
  }
}
