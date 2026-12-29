package de.jpx3.intave.loader;

import java.io.IOException;
import java.net.URL;
import java.util.Locale;

final class ReleaseAsset {
  static final String NAME = "Intave-bundled.jar";

  final String tag;
  final URL downloadUrl;
  final long size;
  final String sha256;
  final String sha512;
  final String cacheKey;

  ReleaseAsset(String tag, String downloadUrl, long size, String sha256, String sha512, String cacheKey) throws IOException {
    if (downloadUrl == null || downloadUrl.trim().isEmpty()) {
      throw new IOException("Missing download URL for " + NAME);
    }
    this.tag = tag;
    this.downloadUrl = new URL(downloadUrl);
    this.size = size;
    this.sha256 = sha256;
    this.sha512 = sha512;
    this.cacheKey = cacheKey;
  }

  static boolean isStableTag(String tag) {
    return tag != null && !tag.trim().isEmpty() && !"nightly".equalsIgnoreCase(tag.trim())
      && !tag.trim().toLowerCase(Locale.ROOT).startsWith("dev-");
  }
}
