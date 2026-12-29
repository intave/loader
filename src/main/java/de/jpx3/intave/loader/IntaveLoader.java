package de.jpx3.intave.loader;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.InvalidDescriptionException;
import org.bukkit.plugin.InvalidPluginException;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.logging.Level;

public final class IntaveLoader extends JavaPlugin {
  private static final String PREFIX = "[Intave/Loader]";
  private static final String REPOSITORY = "intave/intave";
  private static final String ASSET_NAME = "Intave-bundled.jar";
  private static final int CONNECT_TIMEOUT_MS = 10_000;
  private static final int READ_TIMEOUT_MS = 60_000;

  private Plugin intavePlugin;

  @Override
  public void onEnable() {
    try {
      enableLoader();
    } catch (Exception exception) {
      log("Unable to boot Intave: " + exception.getMessage(), Level.SEVERE);
      throw new IllegalStateException("Unable to boot Intave", exception);
    }
  }

  private void enableLoader() throws IOException {
    if (getServer().getPluginManager().getPlugin("Intave") != null) {
      throw new IllegalStateException("Intave is already installed. IntaveLoader must be the only Intave jar in your plugins directory.");
    }

    prepareCacheFolder();

    ReleaseAsset releaseAsset;
    try {
      releaseAsset = lookupLatestReleaseAsset();
    } catch (IOException exception) {
      String cachedTag = cachedStableReleaseTag();
      if (cachedJar().exists() && cachedTag != null) {
        log("Could not check GitHub for the latest stable release; booting cached Intave " + cachedTag + ".");
        boot();
        return;
      }
      throw exception;
    }

    String tag = releaseAsset.releaseTag;
    if (updateNeeded(tag, releaseAsset)) {
      log("Downloading latest stable Intave release " + tag + " from " + REPOSITORY + ".");
      String downloadedHash = download(releaseAsset);
      saveState(tag, releaseAsset, downloadedHash);
    } else {
      log("Intave " + tag + " is already cached.");
      saveState(tag, releaseAsset, sha256(cachedJar()));
    }

    boot();
  }

  private boolean prepareCacheFolder() {
    File cacheFolder = cacheFolder();
    if (cacheFolder.exists()) {
      return true;
    }
    if (cacheFolder.mkdirs()) {
      return true;
    }
    log("Unable to create Intave loader cache folder at " + cacheFolder.getAbsolutePath(), Level.WARNING);
    return false;
  }

  private String cachedStableReleaseTag() {
    String tag = loadState().getString("tag");
    if (tag == null || tag.trim().isEmpty() || "nightly".equalsIgnoreCase(tag.trim())) {
      return null;
    }
    return tag.trim();
  }

  private boolean updateNeeded(String tag, ReleaseAsset releaseAsset) throws IOException {
    if (!cachedJar().exists()) {
      return true;
    }

    String expectedHash = releaseAsset.sha256();
    if (expectedHash != null) {
      String cachedHash = sha256(cachedJar());
      return !expectedHash.equalsIgnoreCase(cachedHash);
    }

    YamlConfiguration state = loadState();
    String cachedTag = state.getString("tag", "");
    String cachedAsset = state.getString("asset-key", "");
    return !tag.equalsIgnoreCase(cachedTag) || !releaseAsset.cacheKey().equals(cachedAsset);
  }

  private ReleaseAsset lookupLatestReleaseAsset() throws IOException {
    URL url = new URL("https://api.github.com/repos/" + REPOSITORY + "/releases/latest");
    HttpURLConnection connection = (HttpURLConnection) url.openConnection();
    connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
    connection.setReadTimeout(CONNECT_TIMEOUT_MS);
    connection.setUseCaches(false);
    connection.addRequestProperty("Accept", "application/vnd.github+json");
    connection.addRequestProperty("Cache-Control", "no-cache");
    connection.addRequestProperty("Pragma", "no-cache");
    connection.addRequestProperty("User-Agent", "IntaveLoader");

    int responseCode = connection.getResponseCode();
    if (responseCode >= 400) {
      throw new IOException("GitHub returned HTTP " + responseCode + " for the latest release: " + readResponse(connection));
    }

    try (BufferedReader reader = new BufferedReader(new InputStreamReader(connection.getInputStream(), StandardCharsets.UTF_8))) {
      JsonObject release = new JsonParser().parse(reader).getAsJsonObject();
      String tag = stringValue(release, "tag_name");
      if (tag == null || tag.trim().isEmpty()) {
        throw new IOException("GitHub's latest release is missing a tag");
      }
      if ("nightly".equalsIgnoreCase(tag.trim()) || booleanValue(release, "prerelease")) {
        throw new IOException("GitHub's latest release resolved to disallowed prerelease " + tag);
      }
      JsonArray assets = release.getAsJsonArray("assets");
      if (assets != null) {
        for (JsonElement element : assets) {
          JsonObject asset = element.getAsJsonObject();
          if (ASSET_NAME.equals(stringValue(asset, "name"))) {
            return new ReleaseAsset(
              tag.trim(),
              stringValue(asset, "name"),
              stringValue(asset, "browser_download_url"),
              stringValue(asset, "digest"),
              stringValue(asset, "updated_at"),
              longValue(asset, "id"),
              longValue(asset, "size")
            );
          }
        }
      }
    }

    throw new IOException("The latest stable release does not contain an " + ASSET_NAME + " asset");
  }

  private String download(ReleaseAsset releaseAsset) throws IOException {
    if (!prepareCacheFolder()) {
      throw new IOException("Failed to create cache folder at " + cacheFolder().getAbsolutePath());
    }

    File temporaryFile = new File(cacheFolder(), ASSET_NAME + ".download");
    URL url = new URL(releaseAsset.downloadUrl);
    HttpURLConnection connection = (HttpURLConnection) url.openConnection();
    connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
    connection.setReadTimeout(READ_TIMEOUT_MS);
    connection.setUseCaches(false);
    connection.addRequestProperty("Cache-Control", "no-cache");
    connection.addRequestProperty("Pragma", "no-cache");
    connection.addRequestProperty("User-Agent", "IntaveLoader");

    int responseCode = connection.getResponseCode();
    if (responseCode >= 400) {
      throw new IOException("GitHub returned HTTP " + responseCode + " while downloading " + ASSET_NAME + ": " + readResponse(connection));
    }

    try (InputStream inputStream = new BufferedInputStream(connection.getInputStream());
         OutputStream outputStream = new FileOutputStream(temporaryFile)) {
      copy(inputStream, outputStream);
    }

    if (releaseAsset.size > 0 && temporaryFile.length() != releaseAsset.size) {
      temporaryFile.delete();
      throw new IOException("Downloaded " + temporaryFile.length() + " bytes, expected " + releaseAsset.size);
    }
    String actualHash = sha256(temporaryFile);
    String expectedHash = releaseAsset.sha256();
    if (expectedHash != null) {
      if (!expectedHash.equalsIgnoreCase(actualHash)) {
        temporaryFile.delete();
        throw new IOException("Downloaded jar failed SHA-256 verification");
      }
    }

    Files.move(temporaryFile.toPath(), cachedJar().toPath(), StandardCopyOption.REPLACE_EXISTING);
    return actualHash;
  }

  private void saveState(String tag, ReleaseAsset releaseAsset, String cachedHash) throws IOException {
    YamlConfiguration state = new YamlConfiguration();
    state.set("repository", REPOSITORY);
    state.set("release-source", "latest-stable");
    state.set("tag", tag);
    state.set("asset", releaseAsset.name);
    state.set("asset-key", releaseAsset.cacheKey());
    state.set("sha256", cachedHash);
    state.set("download-url", releaseAsset.downloadUrl);
    state.save(stateFile());
  }

  private YamlConfiguration loadState() {
    File stateFile = stateFile();
    if (!stateFile.exists()) {
      return new YamlConfiguration();
    }
    return YamlConfiguration.loadConfiguration(stateFile);
  }

  private void boot() {
    log("Booting Intave.");
    try {
      File runtimeFolder = runtimeFolder();
      if (!runtimeFolder.exists() && !runtimeFolder.mkdirs()) {
        throw new IOException("Failed to create runtime folder");
      }
      hideOnWindows(runtimeFolder);

      File runtimeJar = new File(runtimeFolder, ASSET_NAME);
      copy(cachedJar(), runtimeJar);

      intavePlugin = getServer().getPluginManager().loadPlugin(runtimeJar);
      intavePlugin.onLoad();
      getServer().getPluginManager().enablePlugin(intavePlugin);
      if (intavePlugin == null || !intavePlugin.isEnabled()) {
        throw new IllegalStateException("Intave did not enable successfully");
      }
    } catch (InvalidPluginException | InvalidDescriptionException | IOException exception) {
      throw new IllegalStateException("Failed to load cached Intave jar", exception);
    }
  }

  @Override
  public void onDisable() {
    if (intavePlugin != null) {
      getServer().getPluginManager().disablePlugin(intavePlugin);
      intavePlugin = null;
    }
  }

  private File cacheFolder() {
    String operatingSystem = System.getProperty("os.name").toLowerCase(Locale.ROOT);
    return new File(intaveFolder(), operatingSystem.contains("win") ? "Loader" : "loader");
  }

  private File cachedJar() {
    return new File(cacheFolder(), ASSET_NAME);
  }

  private File stateFile() {
    return new File(cacheFolder(), "IntaveLoader.yml");
  }

  private File runtimeFolder() {
    return new File(getDataFolder(), ".runtime");
  }

  private File intaveFolder() {
    String operatingSystem = System.getProperty("os.name").toLowerCase(Locale.ROOT);
    String filePath;
    if (operatingSystem.contains("win")) {
      filePath = System.getenv("APPDATA") + "/Intave/";
    } else {
      filePath = System.getProperty("user.home") + "/.intave/";
    }
    return new File(filePath);
  }

  private void copy(File source, File destination) throws IOException {
    try (InputStream inputStream = new FileInputStream(source);
         OutputStream outputStream = new FileOutputStream(destination)) {
      copy(inputStream, outputStream);
    }
  }

  private void copy(InputStream inputStream, OutputStream outputStream) throws IOException {
    byte[] buffer = new byte[8192];
    int length;
    while ((length = inputStream.read(buffer)) != -1) {
      outputStream.write(buffer, 0, length);
    }
  }

  private void hideOnWindows(File folder) {
    if (!System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win")) {
      return;
    }
    try {
      Files.setAttribute(folder.toPath(), "dos:hidden", true);
    } catch (IOException ignored) {
      // Hiding the runtime folder is cosmetic; loading still works without it.
    }
  }

  private String sha256(File file) throws IOException {
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      try (InputStream inputStream = new FileInputStream(file)) {
        byte[] buffer = new byte[8192];
        int length;
        while ((length = inputStream.read(buffer)) != -1) {
          digest.update(buffer, 0, length);
        }
      }
      byte[] bytes = digest.digest();
      StringBuilder builder = new StringBuilder(bytes.length * 2);
      for (byte value : bytes) {
        builder.append(String.format("%02x", value & 0xff));
      }
      return builder.toString();
    } catch (Exception exception) {
      throw new IOException("Unable to calculate SHA-256 digest", exception);
    }
  }

  private String readResponse(HttpURLConnection connection) throws IOException {
    InputStream inputStream = connection.getErrorStream();
    if (inputStream == null) {
      inputStream = connection.getInputStream();
    }
    try (BufferedReader reader = new BufferedReader(new InputStreamReader(inputStream, StandardCharsets.UTF_8))) {
      StringBuilder builder = new StringBuilder();
      String line;
      while ((line = reader.readLine()) != null) {
        if (builder.length() > 0) {
          builder.append(' ');
        }
        builder.append(line);
      }
      return builder.toString();
    }
  }

  private static String stringValue(JsonObject object, String key) {
    JsonElement value = object.get(key);
    return value == null || value.isJsonNull() ? null : value.getAsString();
  }

  private static boolean booleanValue(JsonObject object, String key) {
    JsonElement value = object.get(key);
    return value != null && !value.isJsonNull() && value.getAsBoolean();
  }

  private static long longValue(JsonObject object, String key) {
    JsonElement value = object.get(key);
    return value == null || value.isJsonNull() ? 0L : value.getAsLong();
  }

  private void log(String message) {
    log(message, Level.INFO);
  }

  private void log(String message, Level level) {
    Bukkit.getLogger().log(level, PREFIX + " " + message);
  }

  private static final class ReleaseAsset {
    private final String releaseTag;
    private final String name;
    private final String downloadUrl;
    private final String digest;
    private final String updatedAt;
    private final long id;
    private final long size;

    private ReleaseAsset(String releaseTag, String name, String downloadUrl, String digest, String updatedAt, long id, long size) {
      if (downloadUrl == null || downloadUrl.trim().isEmpty()) {
        throw new IllegalStateException("Release asset is missing a download URL");
      }
      this.releaseTag = releaseTag;
      this.name = name;
      this.downloadUrl = downloadUrl;
      this.digest = digest;
      this.updatedAt = updatedAt;
      this.id = id;
      this.size = size;
    }

    private String cacheKey() {
      if (digest != null && !digest.trim().isEmpty()) {
        return digest;
      }
      return id + ":" + size + ":" + updatedAt;
    }

    private String sha256() {
      if (digest == null || !digest.startsWith("sha256:")) {
        return null;
      }
      return digest.substring("sha256:".length());
    }
  }
}
