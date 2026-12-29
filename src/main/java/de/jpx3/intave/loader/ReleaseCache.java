package de.jpx3.intave.loader;

import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.jar.JarFile;

final class ReleaseCache {
  private final Path jar;
  private final Path stateFile;

  ReleaseCache(Path directory) {
    jar = directory.resolve(ReleaseAsset.NAME);
    stateFile = directory.resolve("IntaveLoader.yml");
  }

  Path jar() {
    return jar;
  }

  String verifiedStableTag() throws IOException {
    YamlConfiguration state = loadState();
    String tag = state.getString("tag");
    if (!ReleaseAsset.isStableTag(tag) || !Files.isRegularFile(jar)) {
      throw new IOException("No cached stable Intave release");
    }
    String expected = state.getString("sha256");
    if (expected == null || verifiedHash(jar, expected, null) == null) {
      throw new IOException("Cached Intave " + tag + " has a missing or mismatched SHA-256");
    }
    return tag.trim();
  }

  boolean reuseIfCurrent(ReleaseProvider provider, ReleaseAsset asset) throws IOException {
    if (!Files.isRegularFile(jar) || (asset.size > 0 && Files.size(jar) != asset.size)) {
      return false;
    }
    YamlConfiguration state = loadState();
    String expected = asset.sha256;
    if (expected == null && asset.sha512 == null) {
      if (!asset.tag.equals(state.getString("tag")) || !asset.cacheKey.equals(state.getString("asset-key"))) {
        return false;
      }
      expected = state.getString("sha256");
      if (expected == null) {
        return false;
      }
    }
    String actual = verifiedHash(jar, expected, asset.sha512);
    if (actual == null) {
      return false;
    }
    if (!asset.tag.equals(state.getString("tag")) || !actual.equalsIgnoreCase(state.getString("sha256"))
      || !asset.cacheKey.equals(state.getString("asset-key"))) {
      saveState(provider, asset, actual, null);
    }
    return true;
  }

  void download(ReleaseProvider provider, ReleaseAsset asset, RetryPolicy retry) throws IOException {
    Files.createDirectories(jar.getParent());
    Path temporary = Files.createTempFile(jar.getParent(), ReleaseAsset.NAME, ".download");
    try {
      String sha256 = retry.execute(() -> {
        provider.download(asset, temporary);
        long size = Files.size(temporary);
        if (asset.size > 0 && size != asset.size) {
          throw new IOException("Downloaded " + size + " bytes, expected " + asset.size);
        }
        String actual = verifiedHash(temporary, asset.sha256, asset.sha512);
        if (actual == null) {
          throw new IOException("Downloaded " + ReleaseAsset.NAME + " failed checksum verification");
        }
        try (JarFile jarFile = new JarFile(temporary.toFile())) {
          if (jarFile.getEntry("plugin.yml") == null && jarFile.getEntry("paper-plugin.yml") == null) {
            throw new IOException("Downloaded " + ReleaseAsset.NAME + " has no plugin descriptor");
          }
        }
        return actual;
      });
      saveState(provider, asset, sha256, temporary);
    } finally {
      Files.deleteIfExists(temporary);
    }
  }

  private void saveState(ReleaseProvider provider, ReleaseAsset asset, String cachedHash, Path downloadedJar) throws IOException {
    YamlConfiguration state = new YamlConfiguration();
    state.set("repository", GitHubReleaseProvider.REPOSITORY);
    state.set("release-source", "latest-stable");
    state.set("provider", provider.name);
    state.set("tag", asset.tag);
    state.set("asset", ReleaseAsset.NAME);
    state.set("asset-key", asset.cacheKey);
    state.set("sha256", cachedHash);
    state.set("download-url", asset.downloadUrl.toString());

    Path temporary = Files.createTempFile(stateFile.getParent(), "IntaveLoader", ".yml");
    try {
      state.save(temporary.toFile());
      if (downloadedJar != null) {
        replace(downloadedJar, jar);
      }
      replace(temporary, stateFile);
    } finally {
      Files.deleteIfExists(temporary);
    }
  }

  private static void replace(Path source, Path destination) throws IOException {
    try {
      Files.move(source, destination, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    } catch (AtomicMoveNotSupportedException exception) {
      Files.move(source, destination, StandardCopyOption.REPLACE_EXISTING);
    }
  }

  private YamlConfiguration loadState() throws IOException {
    YamlConfiguration state = new YamlConfiguration();
    if (Files.isRegularFile(stateFile)) {
      try {
        state.load(stateFile.toFile());
      } catch (InvalidConfigurationException exception) {
        return new YamlConfiguration();
      }
    }
    return state;
  }

  private static String verifiedHash(Path file, String expectedSha256, String expectedSha512) throws IOException {
    MessageDigest sha256 = digest("SHA-256");
    MessageDigest sha512 = expectedSha512 == null ? null : digest("SHA-512");
    try (InputStream input = Files.newInputStream(file)) {
      byte[] buffer = new byte[8192];
      int length;
      while ((length = input.read(buffer)) != -1) {
        sha256.update(buffer, 0, length);
        if (sha512 != null) {
          sha512.update(buffer, 0, length);
        }
      }
    }
    String actual = hex(sha256);
    if (expectedSha256 != null && !expectedSha256.equalsIgnoreCase(actual)) {
      return null;
    }
    if (sha512 != null && !expectedSha512.equalsIgnoreCase(hex(sha512))) {
      return null;
    }
    return actual;
  }

  private static MessageDigest digest(String algorithm) throws IOException {
    try {
      return MessageDigest.getInstance(algorithm);
    } catch (NoSuchAlgorithmException exception) {
      throw new IOException("Unable to calculate " + algorithm + " digest", exception);
    }
  }

  private static String hex(MessageDigest digest) {
    StringBuilder builder = new StringBuilder();
    for (byte value : digest.digest()) {
      builder.append(String.format("%02x", value & 0xff));
    }
    return builder.toString();
  }
}
