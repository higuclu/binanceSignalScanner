package app.util;

import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SingleInstanceLockTest {
  @TempDir Path tempDir;

  @Test
  void rejectsSecondOwnerAndAllowsAcquireAfterRelease() throws Exception {
    Path path = tempDir.resolve("paper.lock");
    try (SingleInstanceLock first = SingleInstanceLock.acquire(path)) {
      assertThrows(RuntimeException.class, () -> SingleInstanceLock.acquire(path));
    }
    try (SingleInstanceLock ignored = SingleInstanceLock.acquire(path)) {
      // Reacquisition after a clean shutdown must succeed.
    }
  }
}
