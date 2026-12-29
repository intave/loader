package de.jpx3.intave.loader;

import com.sun.net.httpserver.HttpServer;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReleaseUpdaterTest {
  @TempDir
  Path directory;

  private final List<String> requests = new CopyOnWriteArrayList<>();
  private final List<String> messages = new ArrayList<>();
  private HttpServer server;
  private URL github;
  private URL modrinth;
  private ReleaseCache cache;
  private ReleaseUpdater updater;
  private byte[] jar;
  private Path state;

  @BeforeEach
  void setUp() throws Exception {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.start();
    github = new URL("http://127.0.0.1:" + server.getAddress().getPort() + "/github");
    modrinth = new URL(github, "/modrinth");
    cache = new ReleaseCache(directory);
    state = directory.resolve("IntaveLoader.yml");
    RetryPolicy retry = new RetryPolicy(1, 0, 0, delay -> { }, (attempt, max, delay, failure) -> { });
    updater = new ReleaseUpdater(cache, retry, (message, level) -> messages.add(message));
    jar = pluginJar("2");
  }

  @AfterEach
  void stopServer() {
    server.stop(0);
  }

  @Test
  void usesGitHubWithoutRequestingModrinthAndReusesVerifiedJar() throws Exception {
    respond("/github", githubRelease(jar));
    respond("/primary.jar", 200, jar);

    updater.update(github, modrinth);
    updater.update(github, modrinth);

    assertEquals(Arrays.asList("/github", "/primary.jar", "/github"), requests);
    assertInstalled("GitHub", "2", jar);
  }

  @Test
  void rateLimitImmediatelyUsesNewestListedReleaseAndSupplementaryFile() throws Exception {
    respond("/github", 429, new byte[0]);
    respond("/modrinth", "[" +
      version("1", "release", 1, "/old.jar", jar) + "," +
      version("dev-123", "alpha", 8, "/dev.jar", jar) + "," +
      version("3", "beta", 7, "/beta.jar", jar) + "," +
      version("nightly", "release", 6, "/nightly.jar", jar) + "," +
      version("4", "release", 5, "/archived.jar", jar).replace("listed", "archived") + "," +
      version("2", "release", 4, "/mirror.jar", jar) + "," +
      version("0", "release", 2, "/older.jar", jar) + "]");
    respond("/mirror.jar", 200, jar);
    RetryPolicy retry = RetryPolicy.forReleaseProvider((attempt, max, delay, failure) -> { });
    ReleaseUpdater withRetries = new ReleaseUpdater(cache, retry, (message, level) -> messages.add(message));

    withRetries.update(github, modrinth);
    withRetries.update(github, modrinth);

    assertEquals(Arrays.asList("/github", "/modrinth", "/mirror.jar", "/github", "/modrinth"), requests);
    assertInstalled("Modrinth", "2", jar);
  }

  @Test
  void pinsMirrorToGitHubTagAfterDownloadFailure() throws Exception {
    respond("/github", githubRelease(jar));
    respond("/primary.jar", 503, new byte[0]);
    respond("/modrinth", "[" + version("3", "release", 3, "/new.jar", jar) + ","
      + version("2", "release", 2, "/mirror.jar", jar) + "]");
    respond("/mirror.jar", 200, jar);

    updater.update(github, modrinth);

    assertEquals(Arrays.asList("/github", "/primary.jar", "/modrinth", "/mirror.jar"), requests);
    assertInstalled("Modrinth", "2", jar);
  }

  @Test
  void fallsBackToPreviousCacheWhenBothDownloadsFailVerification() throws Exception {
    byte[] previous = pluginJar("1");
    byte[] corrupt = jar.clone();
    corrupt[0] ^= 1;
    seedCache("1", previous);
    byte[] previousState = Files.readAllBytes(state);
    respond("/github", githubRelease(jar));
    respond("/primary.jar", 200, Arrays.copyOf(jar, jar.length - 1));
    respond("/modrinth", "[" + version("2", "release", 2, "/mirror.jar", jar) + "]");
    respond("/mirror.jar", 200, corrupt);

    updater.update(github, modrinth);

    assertEquals(Arrays.asList("/github", "/primary.jar", "/modrinth", "/mirror.jar"), requests);
    assertArrayEquals(previous, Files.readAllBytes(cache.jar()));
    assertArrayEquals(previousState, Files.readAllBytes(state));
    assertTrue(messages.stream().anyMatch(message -> message.contains("verified cached Intave 1")));
    try (Stream<Path> files = Files.list(directory)) {
      assertEquals(2, files.count());
    }
  }

  @Test
  void rejectsMirrorThatMatchesItsOwnChecksumButDiffersFromGitHub() throws Exception {
    byte[] other = jar.clone();
    other[0] ^= 1;
    respond("/github", githubRelease(jar));
    respond("/primary.jar", 404, new byte[0]);
    respond("/modrinth", "[" + version("2", "release", 2, "/mirror.jar", other) + "]");
    respond("/mirror.jar", 200, other);

    IOException failure = assertThrows(IOException.class, () -> updater.update(github, modrinth));

    assertTrue(failure.getMessage().contains("No cached stable"));
    assertTrue(Files.notExists(cache.jar()));
  }

  @Test
  void rejectsWrongModrinthChecksumWhenGitHubIsUnavailable() throws Exception {
    byte[] corrupt = jar.clone();
    corrupt[0] ^= 1;
    respond("/github", 403, new byte[0]);
    respond("/modrinth", "[" + version("2", "release", 2, "/mirror.jar", jar) + "]");
    respond("/mirror.jar", 200, corrupt);

    assertThrows(IOException.class, () -> updater.update(github, modrinth));

    assertTrue(Files.notExists(cache.jar()));
    assertTrue(Files.notExists(state));
  }

  @Test
  void neverSubstitutesAnotherTagOrAlphaForMissingMirrorVersion() throws Exception {
    seedCache("1", pluginJar("1"));
    respond("/github", githubRelease(jar));
    respond("/primary.jar", 503, new byte[0]);
    respond("/modrinth", "[" + version("3", "release", 3, "/new.jar", jar) + ","
      + version("2", "alpha", 2, "/dev.jar", jar) + "]");
    respond("/new.jar", 200, jar);
    respond("/dev.jar", 200, jar);

    updater.update(github, modrinth);

    assertEquals(Arrays.asList("/github", "/primary.jar", "/modrinth"), requests);
    assertEquals("1", cache.verifiedStableTag());
  }

  @Test
  void verifiesStoredHashAfterFailedLookupsAndRejectsTamperedCache() throws Exception {
    seedCache("2", jar);
    respond("/github", "invalid json");
    respond("/modrinth", 503, new byte[0]);

    updater.update(github, modrinth);
    assertEquals("2", cache.verifiedStableTag());

    Files.write(cache.jar(), new byte[] {1, 2, 3});
    IOException failure = assertThrows(IOException.class, () -> updater.update(github, modrinth));
    assertTrue(failure.getMessage().contains("SHA-256"));
    assertEquals(Arrays.asList("/github", "/modrinth", "/github", "/modrinth"), requests);
  }

  @Test
  void refusesUnverifiedOrNightlyCacheWhenOffline() throws Exception {
    respond("/github", 503, new byte[0]);
    respond("/modrinth", 503, new byte[0]);
    seedCache("nightly", jar);
    assertThrows(IOException.class, () -> updater.update(github, modrinth));

    Files.write(state, "tag: stable\n".getBytes(StandardCharsets.UTF_8));
    assertThrows(IOException.class, () -> updater.update(github, modrinth));

    Files.write(state, "tag: [".getBytes(StandardCharsets.UTF_8));
    assertThrows(IOException.class, () -> updater.update(github, modrinth));
  }

  @Test
  void ignoresMalformedOlderFilesWhenSelectingLatestStableMirror() throws Exception {
    respond("/github", 503, new byte[0]);
    respond("/modrinth", "[" + version("2", "release", 2, "/mirror.jar", jar) + ","
      + version("1", "release", 1, "/old.jar", jar).replace("sha512", "sha1") + "]");
    respond("/mirror.jar", 200, jar);

    updater.update(github, modrinth);

    assertInstalled("Modrinth", "2", jar);
  }

  @Test
  void refusesUnverifiedMirrorAndPreservesPreviousJar() throws Exception {
    byte[] previous = pluginJar("1");
    seedCache("1", previous);
    respond("/github", "{\"tag_name\":\"2\",\"assets\":[]}");
    respond("/modrinth", "[" + version("2", "release", 2, "/mirror.jar", jar).replace("sha512", "sha1") + "]");
    respond("/mirror.jar", 200, jar);

    updater.update(github, modrinth);

    assertEquals(Arrays.asList("/github", "/modrinth"), requests);
    assertArrayEquals(previous, Files.readAllBytes(cache.jar()));
    assertEquals("1", cache.verifiedStableTag());
  }

  @Test
  void rejectsNonPluginEvenWhenChecksumsMatch() throws Exception {
    byte[] invalid = "not a jar".getBytes(StandardCharsets.UTF_8);
    respond("/github", githubRelease(invalid));
    respond("/primary.jar", 200, invalid);
    respond("/modrinth", 503, new byte[0]);

    assertThrows(IOException.class, () -> updater.update(github, modrinth));

    assertTrue(Files.notExists(cache.jar()));
    assertTrue(Files.notExists(state));
  }

  @Test
  void repairsCorruptCacheWhenGitHubHasNoDigestEvenIfAssetKeyMatches() throws Exception {
    respond("/github", githubRelease(jar).replace("\"sha256:" + hash(jar, "SHA-256") + "\"", "null"));
    respond("/primary.jar", 200, jar);
    updater.update(github, modrinth);
    updater.update(github, modrinth);
    Files.write(cache.jar(), new byte[jar.length]);

    updater.update(github, modrinth);

    assertEquals(Arrays.asList("/github", "/primary.jar", "/github", "/github", "/primary.jar"), requests);
    assertInstalled("GitHub", "2", jar);
  }

  private void seedCache(String tag, byte[] bytes) throws Exception {
    Files.write(cache.jar(), bytes);
    String yaml = "tag: '" + tag + "'\nsha256: " + hash(bytes, "SHA-256") + "\n";
    Files.write(state, yaml.getBytes(StandardCharsets.UTF_8));
  }

  private void assertInstalled(String provider, String tag, byte[] expected) throws Exception {
    assertEquals(tag, cache.verifiedStableTag());
    assertArrayEquals(expected, Files.readAllBytes(cache.jar()));
    YamlConfiguration saved = YamlConfiguration.loadConfiguration(state.toFile());
    assertEquals(provider, saved.getString("provider"));
    assertEquals(hash(expected, "SHA-256"), saved.getString("sha256"));
  }

  private String githubRelease(byte[] bytes) throws Exception {
    return "{\"tag_name\":\"2\",\"prerelease\":false,\"assets\":[{\"name\":\"Intave-bundled.jar\","
      + "\"id\":1,\"browser_download_url\":\"" + new URL(github, "/primary.jar") + "\","
      + "\"size\":" + bytes.length + ",\"digest\":\"sha256:" + hash(bytes, "SHA-256") + "\"}]}";
  }

  private String version(String tag, String type, int day, String path, byte[] bytes) throws Exception {
    return "{\"version_number\":\"" + tag + "\",\"version_type\":\"" + type + "\",\"status\":\"listed\","
      + "\"date_published\":\"2026-03-0" + day + "T12:00:00Z\",\"files\":["
      + "{\"filename\":\"Intave.jar\",\"primary\":true},"
      + "{\"filename\":\"Intave-bundled.jar\",\"primary\":false,\"url\":\"" + new URL(modrinth, path) + "\","
      + "\"size\":" + bytes.length + ",\"hashes\":{\"sha512\":\"" + hash(bytes, "SHA-512") + "\"}}]}";
  }

  private void respond(String path, String json) {
    respond(path, 200, json.getBytes(StandardCharsets.UTF_8));
  }

  private void respond(String path, int status, byte[] body) {
    server.createContext(path, exchange -> {
      requests.add(path);
      exchange.sendResponseHeaders(status, body.length);
      exchange.getResponseBody().write(body);
      exchange.close();
    });
  }

  private static String hash(byte[] bytes, String algorithm) throws Exception {
    StringBuilder digest = new StringBuilder();
    for (byte value : MessageDigest.getInstance(algorithm).digest(bytes)) {
      digest.append(String.format("%02x", value & 0xff));
    }
    return digest.toString();
  }

  private static byte[] pluginJar(String version) throws IOException {
    ByteArrayOutputStream output = new ByteArrayOutputStream();
    try (JarOutputStream jar = new JarOutputStream(output)) {
      jar.putNextEntry(new JarEntry("plugin.yml"));
      jar.write(("name: Intave\nversion: " + version + "\n").getBytes(StandardCharsets.UTF_8));
      jar.closeEntry();
    }
    return output.toByteArray();
  }
}
