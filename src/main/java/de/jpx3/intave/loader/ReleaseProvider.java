package de.jpx3.intave.loader;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

abstract class ReleaseProvider {
  private static final int CONNECT_TIMEOUT_MS = 10_000;
  private static final int DOWNLOAD_TIMEOUT_MS = 60_000;

  final String name;
  private final URL endpoint;

  ReleaseProvider(String name, URL endpoint) {
    this.name = name;
    this.endpoint = endpoint;
  }

  final ReleaseAsset lookup() throws IOException {
    HttpURLConnection connection = connect(endpoint, CONNECT_TIMEOUT_MS, "application/json");
    try (Reader reader = new InputStreamReader(connection.getInputStream(), StandardCharsets.UTF_8)) {
      ReleaseAsset asset = parse(new JsonParser().parse(reader));
      if (!endpoint.getProtocol().equals(asset.downloadUrl.getProtocol())) {
        throw new IOException("Unexpected download protocol from " + name);
      }
      return asset;
    } catch (JsonParseException | IllegalStateException | NumberFormatException exception) {
      throw new IOException("Invalid " + name + " release metadata", exception);
    } finally {
      connection.disconnect();
    }
  }

  abstract ReleaseAsset parse(JsonElement response) throws IOException;

  final void download(ReleaseAsset asset, Path destination) throws IOException {
    HttpURLConnection connection = connect(asset.downloadUrl, DOWNLOAD_TIMEOUT_MS, "application/octet-stream");
    try (InputStream input = connection.getInputStream()) {
      Files.copy(input, destination, StandardCopyOption.REPLACE_EXISTING);
    } finally {
      connection.disconnect();
    }
  }

  private HttpURLConnection connect(URL url, int readTimeout, String accept) throws IOException {
    HttpURLConnection connection = (HttpURLConnection) url.openConnection();
    connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
    connection.setReadTimeout(readTimeout);
    connection.setUseCaches(false);
    connection.setRequestProperty("Accept", accept);
    connection.setRequestProperty("User-Agent", "intave/IntaveLoader (https://github.com/intave/loader)");
    connection.setRequestProperty("Cache-Control", "no-cache");
    try {
      int status = connection.getResponseCode();
      if (status != HttpURLConnection.HTTP_OK) {
        throw new HttpStatusException(status, name + " returned HTTP " + status + " for " + url.getPath());
      }
      return connection;
    } catch (IOException exception) {
      connection.disconnect();
      throw exception;
    }
  }

  static String stringValue(JsonObject object, String key) {
    JsonElement value = object.get(key);
    if (value == null || !value.isJsonPrimitive()) {
      return null;
    }
    return value.getAsString().trim();
  }

  static long longValue(JsonObject object, String key) {
    String value = stringValue(object, key);
    if (value == null) {
      return 0L;
    }
    return Long.parseLong(value);
  }
}
