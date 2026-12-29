package de.jpx3.intave.loader;

import java.io.IOException;

final class HttpStatusException extends IOException {
  private final int statusCode;

  HttpStatusException(int statusCode, String message) {
    super(message);
    this.statusCode = statusCode;
  }

  int statusCode() {
    return statusCode;
  }
}
