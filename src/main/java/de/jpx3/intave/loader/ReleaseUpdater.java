package de.jpx3.intave.loader;

import java.io.IOException;
import java.net.URL;
import java.util.function.BiConsumer;
import java.util.logging.Level;

final class ReleaseUpdater {
  private final ReleaseCache cache;
  private final RetryPolicy retry;
  private final BiConsumer<String, Level> log;

  ReleaseUpdater(ReleaseCache cache, RetryPolicy retry, BiConsumer<String, Level> log) {
    this.cache = cache;
    this.retry = retry;
    this.log = log;
  }

  void update(URL github, URL modrinth) throws IOException {
    ReleaseProvider primary = new GitHubReleaseProvider(github);
    ReleaseAsset githubAsset = null;
    IOException githubFailure;
    try {
      githubAsset = retry.execute(primary::lookup);
      install(primary, githubAsset);
      return;
    } catch (IOException failure) {
      if (Thread.currentThread().isInterrupted()) {
        throw failure;
      }
      githubFailure = failure;
      log.accept("GitHub failed (" + failure.getMessage() + "). Trying Modrinth.", Level.WARNING);
    }

    ReleaseProvider mirror = new ModrinthReleaseProvider(modrinth, githubAsset);
    try {
      install(mirror, retry.execute(mirror::lookup));
    } catch (IOException failure) {
      failure.addSuppressed(githubFailure);
      if (Thread.currentThread().isInterrupted()) {
        throw failure;
      }
      String tag;
      try {
        tag = cache.verifiedStableTag();
      } catch (IOException cacheFailure) {
        cacheFailure.addSuppressed(failure);
        throw new IOException("GitHub and Modrinth failed (" + failure.getMessage() + "). " + cacheFailure.getMessage(), cacheFailure);
      }
      log.accept("Modrinth failed (" + failure.getMessage() + "). Booting verified cached Intave " + tag + ".", Level.WARNING);
    }
  }

  private void install(ReleaseProvider provider, ReleaseAsset asset) throws IOException {
    if (cache.reuseIfCurrent(provider, asset)) {
      log.accept("Intave " + asset.tag + " is already cached.", Level.INFO);
      return;
    }
    log.accept("Downloading Intave " + asset.tag + " from " + provider.name + ".", Level.INFO);
    cache.download(provider, asset, retry);
  }
}
