package org.aquilagraph.build;

import java.io.IOException;
import java.time.Instant;
import java.time.DateTimeException;
import java.util.Objects;
import java.util.Optional;
import java.util.Properties;

/** Exact process birth identity, retaining the observed wall-clock time as metadata. */
record ProcessIdentity(long pid, Instant started) {
  ProcessIdentity {
    Objects.requireNonNull(started, "started");
  }

  static ProcessIdentity read(Properties record, String prefix) throws IOException {
    try {
      var pid = Long.parseLong(BuildFiles.required(record, prefix + "pid"));
      var started = Instant.parse(BuildFiles.required(record, prefix + "started"));
      return new ProcessIdentity(pid, started);
    } catch (IllegalArgumentException | DateTimeException exception) {
      throw new IOException("Recorded process identity is malformed: " + prefix, exception);
    }
  }

  void write(Properties record, String prefix) {
    record.setProperty(prefix + "pid", Long.toString(pid));
    record.setProperty(prefix + "started", started.toString());
  }

  static String namespace() {
    return System.getProperty("os.name");
  }

  static ProcessIdentity observe(ProcessHandle process) throws IOException {
    return observeAvailable(process)
        .orElseThrow(() -> new IOException("Process start time is unavailable for owned process " + process.pid()));
  }

  static Optional<ProcessIdentity> observeAvailable(ProcessHandle process) throws IOException {
    var started = process.info().startInstant();
    if (started.isPresent()) {
      return Optional.of(new ProcessIdentity(process.pid(), started.orElseThrow()));
    }
    if (process.isAlive()) {
      throw new IOException("Process start time is unavailable for owned process " + process.pid());
    }
    return Optional.empty();
  }

  Optional<ProcessHandle> liveProcess() throws IOException {
    var process = ProcessHandle.of(pid);
    if (process.isEmpty() || !process.orElseThrow().isAlive()) {
      return Optional.empty();
    }
    return observeAvailable(process.orElseThrow()).filter(this::equals).isPresent() ? process : Optional.empty();
  }
}
