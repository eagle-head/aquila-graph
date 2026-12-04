package org.aquilagraph.build;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

/** Reconciles an unacknowledged reservation using observable same-account launch tokens. */
final class ProcessInventory {
  private ProcessInventory() {
  }

  static List<ProcessHandle> reservation(Path directory) throws IOException {
    var intent = BuildFiles.read(directory.resolve("intent.properties"));
    return WindowsProcessInventory.reservation(intent);
  }
}
