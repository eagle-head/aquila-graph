package org.aquilagraph.build;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import java.io.IOException;
import java.lang.ProcessHandle.Info;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Properties;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ProcessIdentityTest {
  @TempDir Path directory;

  @Test
  void givenProcessIdentity_whenPidOrStartChanges_thenTheProcessIsDistinct() {
    var started = Instant.parse("2026-01-01T00:00:00Z");
    var original = new ProcessIdentity(42, started);
    assertNotEquals(original, new ProcessIdentity(43, started));
    assertNotEquals(original, new ProcessIdentity(42, started.plusSeconds(1)));
  }

  @Test
  void givenNativeProcessOwnership_whenWrittenAndRead_thenPidAndStartTimeRoundTrip() throws Exception {
    // Arrange
    var identity = new ProcessIdentity(42, Instant.parse("2026-01-01T00:00:00Z"));
    var record = new Properties();
    record.setProperty("unrelated", "retained");

    // Act
    identity.write(record, "owner.");
    var restored = ProcessIdentity.read(record, "owner.");

    // Assert
    assertEquals(identity, restored);
    assertEquals(identity.started(), restored.started());
    assertEquals("retained", record.getProperty("unrelated"));
  }

  @Test
  void givenMalformedRecordedStart_whenRead_thenIdentityIsRejected() {
    var record = new Properties();
    new ProcessIdentity(42, Instant.EPOCH).write(record, "");
    record.setProperty("started", "unknown");
    assertThrows(IOException.class, () -> ProcessIdentity.read(record, ""));
  }

  @Test
  void givenNativeInvocationOwnership_whenOneRecordedIdentityFieldChanges_thenExactOwnerAdmissionRejectsIt() throws Exception {
    // Arrange
    var root = directory.toRealPath();
    var owner = new ProcessIdentity(42, Instant.parse("2026-01-01T00:00:00Z"));
    var context = new InvocationContext(root, root, root, "owned", owner, ProcessIdentity.namespace());
    var expected = context.properties();
    context.requireIdentity(expected);

    // Act
    for (var field : List.of("owner.pid", "owner.started", "nonce")) {
      var changed = new Properties();
      changed.putAll(expected);
      changed.setProperty(field, "foreign");
      var failure = assertThrows(IOException.class, () -> context.requireIdentity(changed));

      // Assert
      assertTrue(failure.getMessage().contains(field), failure.getMessage());
    }
  }

  @Test
  void givenReusedProperties_whenWritten_thenTheNewOwnerReplacesTheOldIdentity() throws Exception {
    // Arrange
    var record = new Properties();
    new ProcessIdentity(42, Instant.EPOCH).write(record, "");
    var replacement = new ProcessIdentity(43, Instant.parse("2026-01-01T00:00:00Z"));

    // Act
    replacement.write(record, "");
    var restored = ProcessIdentity.read(record, "");

    // Assert
    assertEquals(replacement, restored);
    assertEquals(2, record.size());
  }

  @Test
  void givenAProcessThatExitsWhileMetadataIsRead_whenTheJournalObservesIt_thenTheCompletedProcessDoesNotBecomeAnUnknownLiveIdentity() throws Exception {
    // Arrange
    var request = request();
    var process = metadataTransition(true);
    try (var lease = BuildLease.acquire(request)) {
      var journal = BuildJournal.reserve(lease.context(), "process-observation");
      try {
        // Act
        journal.observe(process);

        // Assert
        assertTrue(journal.identities().isEmpty());
        assertTrue(ProcessIdentity.observeAvailable(process).isEmpty());
      } finally {
        journal.closeWithoutLaunch();
      }
    }
  }

  @Test
  void givenALiveProcessWithoutStartMetadata_whenTheJournalObservesIt_thenTheMissingIdentityStillFailsClosed() throws Exception {
    // Arrange
    var request = request();
    var process = metadataTransition(false);
    try (var lease = BuildLease.acquire(request)) {
      var journal = BuildJournal.reserve(lease.context(), "process-observation");
      try {
        // Act
        var failure = assertThrows(IOException.class, () -> journal.observe(process));

        // Assert
        assertTrue(failure.getMessage().contains("Process start time is unavailable"));
        assertTrue(journal.identities().isEmpty());
      } finally {
        journal.closeWithoutLaunch();
      }
    }
  }

  private BuildRequest request() throws IOException {
    var root = directory.toRealPath();
    return new BuildRequest(root, Path.of("").toRealPath(), root.resolve("mvnw.cmd"), BuildOperation.COMPILE, List.of());
  }

  private static ProcessHandle metadataTransition(boolean exitsDuringRead) {
    var live = new AtomicBoolean(true);
    var info = (Info) Proxy.newProxyInstance(Info.class.getClassLoader(), new Class<?>[] {Info.class}, (proxy, method, arguments) -> {
      if ("startInstant".equals(method.getName())) {
        if (exitsDuringRead) {
          live.set(false);
        }
        return Optional.empty();
      }
      throw new UnsupportedOperationException(method.getName());
    });
    return (ProcessHandle) Proxy.newProxyInstance(ProcessHandle.class.getClassLoader(), new Class<?>[] {ProcessHandle.class},
        (proxy, method, arguments) -> switch (method.getName()) {
          case "info" -> info;
          case "isAlive" -> live.get();
          case "pid" -> Long.MAX_VALUE;
          default -> throw new UnsupportedOperationException(method.getName());
        });
  }
}
