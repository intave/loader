package de.jpx3.intave.loader;

import java.io.IOException;
import java.util.Objects;

final class RetryPolicy {
  private static final int DEFAULT_MAX_ATTEMPTS = 2;
  private static final long DEFAULT_INITIAL_DELAY_MS = 500L;
  private static final long DEFAULT_MAX_DELAY_MS = 4_000L;

  private final int maxAttempts;
  private final long initialDelayMs;
  private final long maxDelayMs;
  private final Sleeper sleeper;
  private final RetryListener listener;

  RetryPolicy(int maxAttempts, long initialDelayMs, long maxDelayMs, Sleeper sleeper, RetryListener listener) {
    if (maxAttempts < 1) {
      throw new IllegalArgumentException("maxAttempts must be at least 1");
    }
    if (initialDelayMs < 0 || maxDelayMs < initialDelayMs) {
      throw new IllegalArgumentException("invalid retry delay range");
    }
    this.maxAttempts = maxAttempts;
    this.initialDelayMs = initialDelayMs;
    this.maxDelayMs = maxDelayMs;
    this.sleeper = Objects.requireNonNull(sleeper, "sleeper");
    this.listener = Objects.requireNonNull(listener, "listener");
  }

  static RetryPolicy forReleaseProvider(RetryListener listener) {
    return new RetryPolicy(
      DEFAULT_MAX_ATTEMPTS,
      DEFAULT_INITIAL_DELAY_MS,
      DEFAULT_MAX_DELAY_MS,
      Thread::sleep,
      listener
    );
  }

  <T> T execute(IOOperation<T> operation) throws IOException {
    Objects.requireNonNull(operation, "operation");
    IOException firstFailure = null;
    long delayMs = initialDelayMs;

    for (int attempt = 1; attempt <= maxAttempts; attempt++) {
      try {
        return operation.run();
      } catch (IOException exception) {
        if (firstFailure == null) {
          firstFailure = exception;
        } else if (firstFailure != exception) {
          firstFailure.addSuppressed(exception);
        }

        if (attempt == maxAttempts || !isRetryable(exception)) {
          throw firstFailure;
        }

        listener.onRetry(attempt, maxAttempts, delayMs, exception);
        try {
          sleeper.sleep(delayMs);
        } catch (InterruptedException interruptedException) {
          Thread.currentThread().interrupt();
          IOException interrupted = new IOException("Interrupted while waiting to retry", interruptedException);
          interrupted.addSuppressed(firstFailure);
          throw interrupted;
        }
        delayMs = Math.min(maxDelayMs, delayMs > Long.MAX_VALUE / 2 ? Long.MAX_VALUE : delayMs * 2);
      }
    }

    throw new AssertionError("retry loop terminated unexpectedly");
  }

  private boolean isRetryable(IOException exception) {
    if (!(exception instanceof HttpStatusException)) {
      return true;
    }
    int statusCode = ((HttpStatusException) exception).statusCode();
    return statusCode == 408 || statusCode >= 500;
  }

  interface IOOperation<T> {
    T run() throws IOException;
  }

  interface Sleeper {
    void sleep(long millis) throws InterruptedException;
  }

  interface RetryListener {
    void onRetry(int failedAttempt, int maxAttempts, long delayMs, IOException failure);
  }
}
