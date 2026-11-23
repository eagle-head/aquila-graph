package org.aquilagraph.source.internal;

import java.util.Collection;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import org.aquilagraph.source.api.JavaSourceKind;
import org.aquilagraph.source.api.JavaSourcePathRoles;
import org.aquilagraph.source.api.SourceOwnerPath;
import org.aquilagraph.source.api.SourceOwnerPath.Role;
import org.aquilagraph.source.api.SyntaxKind;
import org.aquilagraph.source.api.SyntaxNode;
import org.aquilagraph.source.api.SyntaxRole;
import org.aquilagraph.source.api.SyntaxStructuralPath;
import org.aquilagraph.source.api.WrittenSourceAssociation;

/** Binds named calls to the original Java child slots below their owning execution declarations. */
public final class InvocationOwnerPaths {
  private InvocationOwnerPaths() {
  }

  static void validate(Collection<SyntaxNode> nodes, OccurrenceIndex<SyntaxNode> parents,
      Map<String, WrittenSourceAssociation> associations) {
    var validated = new HashSet<String>();
    for (var node : nodes) {
      if (node.syntaxKind() != SyntaxKind.INVOCATION || (associations.isEmpty() && node.invocationName().knownSpelling().isEmpty())) {
        continue;
      }
      var child = node;
      while (!declaration(child.syntaxKind()) && validated.add(child.nodeId())) {
        var parent = parents.get(child);
        var original = associations.get(child.nodeId());
        var owner = parent == null ? null : associations.get(parent.nodeId());
        if (parent == null || original == null || owner == null || (owner.normalizedExpression().isEmpty()
            && !matches(parent, owner.ownerPath(), child.structuralPath().steps().getLast(), original.ownerPath()))) {
          throw new IllegalArgumentException("A named invocation requires its exact parsed occurrence within the enclosing written syntax");
        }
        child = parent;
      }
    }
  }

  private static boolean declaration(SyntaxKind kind) {
    return switch (kind) {
      case METHOD_DECLARATION, FIELD_DECLARATION, ENUM_CONSTANT_DECLARATION, STATIC_INITIALIZER_BLOCK, INSTANCE_INITIALIZER_BLOCK -> true;
      default -> false;
    };
  }

  /**
   * Checks the exact original Java child slot for a public structural relationship.
   *
   * @param parent
   *          owning public syntax
   * @param parentPath
   *          original parsed parent
   * @param slot
   *          public role and its original role-local position
   * @param parsed
   *          original parsed child
   * @return whether the structural relationship identifies that child
   */
  public static boolean matches(SyntaxNode parent, SourceOwnerPath parentPath, SyntaxStructuralPath.Step slot, SourceOwnerPath parsed) {
    if (parent.syntaxKind() == SyntaxKind.ENUM_CONSTANT_DECLARATION && slot.role() == SyntaxRole.ARGUMENT) {
      return parsed.equals(parentPath.child(Role.INITIALIZER, 0).child(Role.ARGUMENT, slot.position()));
    }
    if (slot.role() == SyntaxRole.RECEIVER || slot.role() == SyntaxRole.QUALIFIER) {
      var selector = parent.sourceKind() == JavaSourceKind.METHOD_INVOCATION ? parentPath.child(Role.METHOD_SELECT, 0) : parentPath;
      return parsed.equals(selector.child(Role.TYPE_QUALIFIER, slot.position()));
    }
    if (parent.sourceKind() == JavaSourceKind.CASE && slot.role() == SyntaxRole.LABEL) {
      var label = parentPath.child(Role.LABEL, slot.position());
      return parsed.equals(label.child(Role.CONSTANT_EXPRESSION, 0)) || parsed.equals(label.child(Role.PATTERN, 0));
    }
    if (!parsed.parent().equals(Optional.of(parentPath))) {
      return false;
    }
    var step = parsed.lastStep().orElseThrow();
    return step.ordinal() == slot.position()
        && JavaSourcePathRoles.syntaxRole(step.role(), Optional.of(parent.sourceKind())) == slot.role();
  }
}
