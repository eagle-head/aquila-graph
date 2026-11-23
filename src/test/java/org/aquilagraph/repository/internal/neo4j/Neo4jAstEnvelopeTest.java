package org.aquilagraph.repository.internal.neo4j;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import org.aquilagraph.identity.api.AstIdentity;
import org.junit.jupiter.api.Test;

class Neo4jAstEnvelopeTest {
  private static final AstIdentity IDENTITY = AstIdentity.fromContent("software", "source/1", "profile/1", "production/1", "content");

  @Test
  void givenPayloadsAtChunkBoundaries_whenWritingAndReadingUnorderedRows_thenBoundedPropertiesRestoreEveryByte() {
    // Arrange
    int chunkSize = Neo4jAstEnvelope.CHUNK_BYTES;
    for (int length : List.of(1, chunkSize - 1, chunkSize, chunkSize + 1, 2 * chunkSize + 2)) {
      var input = new byte[length];
      Arrays.fill(input, 0, Math.min(chunkSize, length), (byte) 7);
      input[length - 1] = 57;

      // Act
      var stored = write(input);
      var unordered = new Neo4jAstProjection(IDENTITY, stored.nodes().reversed(), stored.relationships().reversed());
      var decoded = Neo4jAstEnvelope.read(unordered);

      // Assert
      int chunks = Math.ceilDiv(length, chunkSize);
      assertEquals((long) length, stored.root().properties().get("payloadLength"));
      assertEquals(chunks + 1, stored.nodes().size());
      assertEquals(chunks, stored.relationships().size());
      for (int position = 0; position < chunks; position++) {
        var chunk = stored.nodes().get(position + 1);
        var edge = stored.relationships().get(position);
        assertEquals("AstPayloadChunk", chunk.label());
        assertEquals((long) position, chunk.properties().get("position"));
        assertEquals("HAS_AST_PAYLOAD", edge.type());
        assertEquals((long) position, edge.properties().get("position"));
        assertEquals(IDENTITY.astResultKey(), edge.sourceKey());
        assertEquals(chunk.key(), edge.targetKey());
        int from = position * chunkSize;
        var bytes = Arrays.copyOfRange(input, from, Math.min(length, from + chunkSize));
        assertEquals(Base64.getEncoder().encodeToString(bytes), chunk.properties().get("data"));
      }
      assertArrayEquals(input, decoded);
    }
  }

  @Test
  void givenMissingMisplacedOrContradictoryPayloadParts_whenReading_thenEveryContradictionRefusesTheEnvelope() {
    // Arrange
    var stored = write(new byte[Neo4jAstEnvelope.CHUNK_BYTES + 2]);
    var chunks = stored.nodes().stream().filter(node -> node.label().equals("AstPayloadChunk")).toList();
    var first = chunks.getFirst();
    var last = chunks.getLast();
    var lastLink = stored.relationships().getLast();
    var incomplete = new Neo4jAstProjection(IDENTITY, List.of(stored.root(), first), List.of(stored.relationships().getFirst()));
    var missingLink = new Neo4jAstProjection(IDENTITY, stored.nodes(), List.of(stored.relationships().getFirst()));
    var displacedLink = new Neo4jRelationship(lastLink.key(), lastLink.type(), lastLink.sourceKey(), first.key(), lastLink.properties());
    var redirected = new Neo4jAstProjection(IDENTITY, stored.nodes(), List.of(stored.relationships().getFirst(), displacedLink));
    var malformed = List.of(incomplete, missingLink, redirected, withProperty(stored, last, "position", 0L),
        withProperty(stored, stored.root(), "payloadLength", (long) Integer.MAX_VALUE),
        withProperty(stored, stored.root(), "payloadLength", -1L), withProperty(stored, last, "data", "AA=="),
        withProperty(stored, last, "data", "AAAAAAA="));

    // Act
    var refusals = malformed.stream().map(projection -> assertThrows(IllegalArgumentException.class,
        () -> Neo4jAstEnvelope.read(projection))).toList();
    var badAlphabet = withProperty(stored, last, "data", "%%%=");
    var invalidBase64 = assertThrows(IllegalArgumentException.class, () -> Neo4jAstEnvelope.read(badAlphabet));

    // Assert
    refusals.forEach(failure -> assertEquals("Stored AST envelope requires complete ordered payload chunks", failure.getMessage()));
    assertTrue(invalidBase64.getMessage().contains("Illegal base64 character"), invalidBase64.toString());
  }

  private static Neo4jAstProjection write(byte[] input) {
    var nodes = new ArrayList<Neo4jNode>();
    var links = new ArrayList<Neo4jRelationship>();
    Neo4jAstEnvelope.write(IDENTITY, input, nodes::add, links::add);
    return new Neo4jAstProjection(IDENTITY, nodes, links);
  }

  private static Neo4jAstProjection withProperty(Neo4jAstProjection projection, Neo4jNode node, String property, Object value) {
    var properties = new HashMap<>(node.properties());
    properties.put(property, value);
    var replacement = new Neo4jNode(node.key(), node.label(), properties);
    var nodes = new ArrayList<>(projection.nodes());
    nodes.set(nodes.indexOf(node), replacement);
    return new Neo4jAstProjection(IDENTITY, nodes, projection.relationships());
  }
}
