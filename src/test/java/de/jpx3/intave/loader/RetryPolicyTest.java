package de.jpx3.intave.loader;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class RetryPolicyTest {
  @Test
  void retriesIoFailuresWithExponentialBackoff() throws IOException {
    List<Long> delays = new ArrayList<>();
    AtomicInteger attempts = new AtomicInteger();
    RetryPolicy policy = new RetryPolicy(4, 100, 250, delays::add, (attempt, maximum, delay, failure) -> { });

    String result = policy.execute(() -> {
      if (attempts.incrementAndGet() < 4) {
        throw new IOException("temporary failure");
      }
      return "ok";
    });

    assertEquals("ok", result);
    assertEquals(4, attempts.get());
    assertEquals(Arrays.asList(100L, 200L, 250L), delays);
  }

  @Test
  void doesNotRetryPermanentHttpFailure() {
    AtomicInteger attempts = new AtomicInteger();
    RetryPolicy policy = new RetryPolicy(4, 0, 0, delay -> { }, (attempt, maximum, delay, failure) -> { });

    assertThrows(HttpStatusException.class, () -> policy.execute(() -> {
      attempts.incrementAndGet();
      throw new HttpStatusException(404, "not found");
    }));

    assertEquals(1, attempts.get());
  }

  @Test
  void immediatelyFallsBackOnRateLimits() {
    AtomicInteger attempts = new AtomicInteger();
    RetryPolicy policy = new RetryPolicy(3, 0, 0, delay -> { }, (attempt, maximum, delay, failure) -> { });

    assertThrows(HttpStatusException.class, () -> policy.execute(() -> {
      attempts.incrementAndGet();
      throw new HttpStatusException(429, "rate limited");
    }));

    assertEquals(1, attempts.get());
  }
}
