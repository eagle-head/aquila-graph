package org.aquilagraph.repository.internal.neo4j;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Function;
import org.aquilagraph.identity.api.AstIdentity;
import org.aquilagraph.identity.api.StableId;
import org.aquilagraph.source.retention.AstCodec;
import org.aquilagraph.source.retention.AstValueProjection.Node;
import org.aquilagraph.source.api.AstCompletion;
import org.aquilagraph.source.api.AstOutcome;
import org.jspecify.annotations.Nullable;

/** Complete AST envelope and every ordered materialized field, independent of CFG. */
final class Neo4jAstResultCodec {
  Neo4jAstProjection map(AstOutcome outcome) {
    var nodes = new ArrayList<Neo4jNode>();
    var relationships = new ArrayList<Neo4jRelationship>();
    project(outcome, nodes::add, relationships::add);
    return new Neo4jAstProjection(outcome.result().orElseThrow().identity(), nodes, relationships);
  }

  private static void project(AstOutcome outcome, Consumer<Neo4jNode> nodes, Consumer<Neo4jRelationship> relationships) {
    Objects.requireNonNull(outcome, "outcome");
    if (outcome.completion() != AstCompletion.COMPLETE) {
      throw new IllegalArgumentException("AST retention requires complete admitted source");
    }
    var result = outcome.result().orElseThrow();
    var identity = result.identity();
    Neo4jAstEnvelope.write(identity, AstCodec.encode(result), nodes, relationships);
    var values = AstCodec.materialize(result);
    var valueKeys = values.nodes().stream().map(value -> valueKey(identity, value.ordinal())).toList();
    for (var value : values.nodes()) {
      nodes.accept(node(identity, value, valueKeys.get(value.ordinal())));
    }
    relationships.accept(Neo4jAstSchema.link(identity, identity.astResultKey(), valueKeys.getFirst(), "HAS_AST_VALUES", "values", 0));
    for (var component : values.links()) {
      relationships.accept(Neo4jAstSchema.link(identity, valueKeys.get(component.sourceOrdinal()), valueKeys.get(component.targetOrdinal()),
          Neo4jAstSchema.relationship(component.field()), component.field(), component.position()));
    }
  }

  private static Neo4jNode node(AstIdentity identity, Node value, String key) {
    var properties = Neo4jAstSchema.scoped(identity, key);
    properties.put("ordinal", (long) value.ordinal());
    properties.put("tag", value.tag());
    value.scalarEncoding().ifPresent(encoding -> properties.put("scalarEncoding", encoding));
    value.sourceNodeKey().ifPresent(sourceKey -> properties.put("sourceNodeKey", sourceKey));
    return new Neo4jNode(key, Neo4jAstSchema.label(value.tag()), properties);
  }

  AstOutcome decode(Neo4jAstProjection stored, AstIdentity expected) {
    if (!stored.identity().equals(expected)) {
      throw new IllegalArgumentException("Stored AST projection belongs to another requested identity");
    }
    var outcome = AstOutcome.available(AstCodec.decode(Neo4jAstEnvelope.read(stored), expected));
    var nodes = byKey(stored.nodes(), Neo4jNode::key);
    var relationships = byKey(stored.relationships(), Neo4jRelationship::key);
    project(outcome, node -> requireEqual(nodes.remove(node.key()), node),
        relationship -> requireEqual(relationships.remove(relationship.key()), relationship));
    if (!nodes.isEmpty() || !relationships.isEmpty()) {
      throw materializationMismatch();
    }
    return outcome;
  }

  private static <T> void requireEqual(@Nullable T actual, T expected) {
    if (!expected.equals(actual)) {
      throw materializationMismatch();
    }
  }

  private static IllegalArgumentException materializationMismatch() {
    return new IllegalArgumentException("Materialized AST fields, order, labels, or correlations differ from the admitted envelope");
  }

  private static String valueKey(AstIdentity identity, int ordinal) {
    return StableId.sha256("ast-value", identity.astResultKey(), Integer.toString(ordinal));
  }

  private static <T> Map<String, T> byKey(List<T> values, Function<T, String> key) {
    var indexed = new HashMap<String, T>();
    values.forEach(value -> indexed.put(key.apply(value), value));
    return indexed;
  }
}
