package org.aquilagraph.repository.internal.neo4j;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Base64;
import org.neo4j.driver.Session;
import org.neo4j.driver.Values;

final class StoredAstEnvelopeFixture {
  private StoredAstEnvelopeFixture() {
  }

  static Neo4jAstProjection replaceBytes(Neo4jAstProjection original, byte[] bytes) {
    var nodes = new ArrayList<Neo4jNode>();
    var links = new ArrayList<Neo4jRelationship>();
    Neo4jAstEnvelope.write(original.identity(), bytes, nodes::add, links::add);
    original.nodes().stream().filter(node -> !node.label().equals("AstResult") && !node.label().equals("AstPayloadChunk"))
        .forEach(nodes::add);
    original.relationships().stream().filter(link -> !link.type().equals("HAS_AST_PAYLOAD")).forEach(links::add);
    return new Neo4jAstProjection(original.identity(), nodes, links);
  }

  static byte[] readBytes(Session session, String scope) {
    var records = session.run("MATCH (:AstEntity:AstResult {astResultKey: $scope})-[link:HAS_AST_PAYLOAD]->(chunk:AstPayloadChunk) "
        + "RETURN chunk.data AS data ORDER BY link.position", Values.parameters("scope", scope));
    var bytes = new ByteArrayOutputStream();
    records.forEachRemaining(record -> bytes.writeBytes(Base64.getDecoder().decode(record.get("data").asString())));
    return bytes.toByteArray();
  }
}
