package org.aquilagraph.source.admission;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import java.util.Map;
import org.aquilagraph.source.api.JavaAstAggregate;
import org.aquilagraph.source.api.SourceCoverageInventory;
import org.aquilagraph.source.api.SourceOwnerPath;
import org.aquilagraph.source.api.SyntaxKind;
import org.aquilagraph.source.api.SyntaxNode;

/** Correlates a retained member occurrence with its enclosing written syntax. */
final class MemberOccurrencePaths {
  private final CoverageContextIndex contexts;
  private final JavaAstAggregate aggregate;
  private final Map<String, SyntaxNode> parents = new HashMap<>();

  private final Map<String, Map<SourceOwnerPath, List<SourceOwnerPath>>> membersByScope = new HashMap<>();

  MemberOccurrencePaths(JavaAstAggregate aggregate, CoverageContextIndex contexts, SourceCoverageInventory inventory) {
    this.aggregate = aggregate;
    this.contexts = contexts;
    aggregate.nodes().forEach(parent -> parent.children().forEach(child -> parents.put(child.node().nodeId(), parent)));
    aggregate.nodes().stream().filter(node -> declaration(node.syntaxKind()))
        .flatMap(node -> aggregate.writtenSourceAssociation(node.nodeId()).stream()).forEach(owner -> membersByScope
            .computeIfAbsent(owner.sourceFileKey(), ignored -> new HashMap<>()).putIfAbsent(owner.ownerPath(), new ArrayList<>()));
    for (var context : inventory.contexts()) {
      if (context.memberName().isPresent()) {
        var address = context.address();
        var scopes = membersByScope.getOrDefault(address.sourceFileKey(), Map.of());
        var scope = Optional.of(address.ownerPath());
        while (scope.isPresent()) {
          var members = scopes.get(scope.orElseThrow());
          if (members != null) {
            members.add(address.ownerPath());
          }
          scope = scope.orElseThrow().parent();
        }
      }
    }
  }

  boolean expectsMember(SyntaxNode node) {
    var scopes = membersByScope.getOrDefault(node.sourceFileKey(), Map.of());
    var parent = parents.get(node.nodeId());
    while (parent != null) {
      var anchor = aggregate.writtenSourceAssociation(parent.nodeId());
      if (declaration(parent.syntaxKind()) && anchor.isPresent()) {
        return scopes.getOrDefault(anchor.orElseThrow().ownerPath(), List.of()).stream()
            .anyMatch(candidate -> matches(node, candidate, false));
      }
      parent = parents.get(parent.nodeId());
    }
    return false;
  }

  boolean matches(SyntaxNode node, SourceOwnerPath original) {
    return matches(node, original, true);
  }

  private boolean matches(SyntaxNode occurrence, SourceOwnerPath original, boolean checkAssociations) {
    var node = occurrence;
    var path = original;
    while (parents.containsKey(node.nodeId())) {
      var matched = contexts.originalParent(node, path, parents);
      if (matched.isEmpty()) {
        return false;
      }
      var parent = matched.orElseThrow().node();
      path = matched.orElseThrow().original();
      var written = aggregate.writtenSourceAssociation(parent.nodeId());
      if (written.isPresent()) {
        if (declaration(parent.syntaxKind())) {
          return written.orElseThrow().ownerPath().equals(path);
        }
        if (checkAssociations && !written.orElseThrow().ownerPath().equals(path)) {
          return false;
        }
      }
      node = parent;
    }
    return false;
  }
  private static boolean declaration(SyntaxKind kind) {
    return switch (kind) {
      case METHOD_DECLARATION, FIELD_DECLARATION, ENUM_CONSTANT_DECLARATION, STATIC_INITIALIZER_BLOCK, INSTANCE_INITIALIZER_BLOCK,
          TYPE_DECLARATION, COMPILATION_UNIT ->
        true;
      default -> false;
    };
  }
}
