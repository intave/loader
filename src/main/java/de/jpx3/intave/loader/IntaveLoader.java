package de.jpx3.intave.loader;

import org.bukkit.Bukkit;
import org.bukkit.plugin.InvalidDescriptionException;
import org.bukkit.plugin.InvalidPluginException;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Locale;
import java.util.logging.Level;

public final class IntaveLoader extends JavaPlugin {
  private static final String PREFIX = "[Intave/Loader]";

  private final RetryPolicy.RetryListener retryListener = (failedAttempt, maxAttempts, delayMs, failure) ->
    log("Request failed (attempt " + failedAttempt + "/" + maxAttempts + "): " + failure.getMessage()
      + ". Retrying in " + delayMs + " ms.", Level.WARNING);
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

    ReleaseCache cache = new ReleaseCache(cacheFolder().toPath());
    ReleaseUpdater updater = new ReleaseUpdater(cache, RetryPolicy.forReleaseProvider(retryListener), this::log);
    updater.update(new URL(GitHubReleaseProvider.ENDPOINT), new URL(ModrinthReleaseProvider.ENDPOINT));
    boot(cache.jar());
  }

  private void boot(Path cachedJar) {
    log("Booting Intave.");
    try {
      File runtimeFolder = runtimeFolder();
      if (!runtimeFolder.exists() && !runtimeFolder.mkdirs()) {
        throw new IOException("Failed to create runtime folder");
      }
      hideOnWindows(runtimeFolder);

      File runtimeJar = new File(runtimeFolder, ReleaseAsset.NAME);
      Files.copy(cachedJar, runtimeJar.toPath(), StandardCopyOption.REPLACE_EXISTING);

      intavePlugin = getServer().getPluginManager().loadPlugin(runtimeJar);
      if (intavePlugin == null) {
        throw new IllegalStateException("Paper did not return a loaded Intave plugin");
      }
      intavePlugin.onLoad();
      getServer().getPluginManager().enablePlugin(intavePlugin);
      if (!intavePlugin.isEnabled()) {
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

  private void log(String message) {
    log(message, Level.INFO);
  }

  private void log(String message, Level level) {
    Bukkit.getLogger().log(level, PREFIX + " " + message);
  }
}
