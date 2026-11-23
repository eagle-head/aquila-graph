package org.aquilagraph.repository.internal.neo4j;

import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.function.Consumer;
import org.aquilagraph.identity.api.AstIdentity;
import org.aquilagraph.identity.api.StableId;
import org.aquilagraph.source.api.AstCompletion;

/** Stores one retained envelope in position-addressed, bounded graph properties. */
final class Neo4jAstEnvelope {
  static final int CHUNK_BYTES = 48 * 1024;
  static final String CHUNK_LABEL = "AstPayloadChunk";
  static final String LINK_TYPE = "HAS_AST_PAYLOAD";

  private Neo4jAstEnvelope() {
  }

  static void write(AstIdentity identity, byte[] bytes, Consumer<Neo4jNode> nodes, Consumer<Neo4jRelationship> relationships) {
    nodes.accept(root(identity, bytes.length));
    int count = Math.ceilDiv(bytes.length, CHUNK_BYTES);
    for (int position = 0; position < count; position++) {
      int offset = position * CHUNK_BYTES;
      int end = offset + Math.min(CHUNK_BYTES, bytes.length - offset);
      var key = chunkKey(identity, position);
      nodes.accept(chunk(identity, key, position, Arrays.copyOfRange(bytes, offset, end)));
      relationships.accept(link(identity, position, key));
    }
  }

  static byte[] read(Neo4jAstProjection stored) {
    if (!(stored.root().properties().get("payloadLength") instanceof Long length) || length < 0 || length > Integer.MAX_VALUE) {
      throw invalidEnvelope();
    }
    var identity = stored.identity();
    int count = Math.ceilDiv(length.intValue(), CHUNK_BYTES);
    var parts = new HashMap<Integer, String>();
    for (var node : stored.nodes()) {
      if (CHUNK_LABEL.equals(node.label())) {
        if (!(node.properties().get("position") instanceof Long slot) || slot < 0 || slot >= count
            || !node.key().equals(chunkKey(identity, slot.intValue())) || !(node.properties().get("data") instanceof String data)) {
          throw invalidEnvelope();
        }
        int size = Math.min(CHUNK_BYTES, length.intValue() - slot.intValue() * CHUNK_BYTES);
        if (data.length() != 4 * Math.ceilDiv(size, 3) || parts.put(slot.intValue(), data) != null) {
          throw invalidEnvelope();
        }
      }
    }
    int links = 0;
    for (var edge : stored.relationships()) {
      if (LINK_TYPE.equals(edge.type())) {
        if (!(edge.properties().get("position") instanceof Long slot) || slot < 0 || slot >= count
            || !edge.equals(link(identity, slot.intValue(), chunkKey(identity, slot.intValue())))) {
          throw invalidEnvelope();
        }
        links++;
      }
    }
    if (parts.size() != count || links != count) {
      throw invalidEnvelope();
    }
    // Every ordered slot has a correspondingly sized property before the complete array is allocated.
    var bytes = new byte[length.intValue()];
    for (var part : parts.entrySet()) {
      int offset = part.getKey() * CHUNK_BYTES;
      var chunk = Base64.getDecoder().decode(part.getValue());
      if (chunk.length != Math.min(CHUNK_BYTES, bytes.length - offset)) {
        throw invalidEnvelope();
      }
      System.arraycopy(chunk, 0, bytes, offset, chunk.length);
    }
    return bytes;
  }

  private static Neo4jNode chunk(AstIdentity identity, String key, int position, byte[] bytes) {
    var properties = Neo4jAstSchema.scoped(identity, key);
    properties.put("position", (long) position);
    properties.put("data", Base64.getEncoder().encodeToString(bytes));
    return new Neo4jNode(key, CHUNK_LABEL, properties);
  }

  private static String chunkKey(AstIdentity identity, int position) {
    return StableId.sha256("ast-payload-chunk", identity.astResultKey(), Integer.toString(position));
  }

  private static Neo4jRelationship link(AstIdentity identity, int position, String key) {
    return Neo4jAstSchema.link(identity, identity.astResultKey(), key, LINK_TYPE, "payload", position);
  }

  private static IllegalArgumentException invalidEnvelope() {
    return new IllegalArgumentException("Stored AST envelope requires complete ordered payload chunks");
  }

  private static Neo4jNode root(AstIdentity identity, int length) {
    var properties = Neo4jAstSchema.scoped(identity, identity.astResultKey());
    properties.put("formatVersion", identity.sourceModelVersion());
    properties.put("softwareSignature", identity.softwareSignature());
    properties.put("sourceModelVersion", identity.sourceModelVersion());
    properties.put("astProfileVersion", identity.astProfileVersion());
    properties.put("semanticProductionRevision", identity.semanticProductionRevision());
    properties.put("canonicalContentDigest", identity.canonicalContentDigest());
    properties.put("completion", AstCompletion.COMPLETE.name());
    properties.put("payloadLength", (long) length);
    return new Neo4jNode(identity.astResultKey(), "AstResult", properties);
  }
}
