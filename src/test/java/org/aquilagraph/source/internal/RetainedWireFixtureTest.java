package org.aquilagraph.source.internal;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import org.aquilagraph.identity.api.CanonicalValueWriter;
import org.aquilagraph.source.api.AstContractException;
import org.aquilagraph.source.retention.AstCodec;
import org.aquilagraph.testsupport.SourceCompositionFixture;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RetainedWireFixtureTest {
  @Test
  void givenSharedSourceLocations_whenReadingCompactAndLiteralFrames_thenOnlyAnUnknownSlotIsRefused(@TempDir Path directory) {
    // Arrange
    var original = SourceCompositionFixture.produce(directory, false);
    var compact = AstCodec.encode(original);
    var expanded = RetainedWireFixture.expandedPayload(compact);
    var corrupted = compact.clone();
    var marker = new CanonicalValueWriter("source-location-reference").toByteArray();
    int slot = firstSlotOffset(compact, marker);
    ByteBuffer.wrap(corrupted).putInt(slot, Integer.MAX_VALUE);

    // Act
    var failure = assertThrows(AstContractException.class, () -> AstCodec.decode(corrupted, original.identity()));
    var results = List.of(AstCodec.decode(compact, original.identity()), AstCodec.decode(expanded, original.identity()));

    // Assert
    assertEquals("Source location reference requires an earlier complete location",
        assertInstanceOf(IllegalArgumentException.class, failure.getCause()).getMessage());
    assertTrue(expanded.length > compact.length);
    for (var restored : results) {
      assertEquals(original.identity(), restored.identity());
      assertEquals(original.qualification(), restored.qualification());
      assertEquals(original.coverage(), restored.coverage());
      assertArrayEquals(compact, AstCodec.encode(restored));
      var member = restored.aggregate().roots().getFirst().children().getFirst().node();
      assertSame(member, restored.aggregate().node(member.nodeId()).orElseThrow());
    }
  }

  private static int firstSlotOffset(byte[] bytes, byte[] marker) {
    for (int start = 0; start <= bytes.length - marker.length - Integer.BYTES; start++) {
      if (Arrays.equals(bytes, start, start + marker.length, marker, 0, marker.length)) {
        return start + marker.length;
      }
    }
    throw new AssertionError("Expected a compact location reference in the captured result");
  }
}
