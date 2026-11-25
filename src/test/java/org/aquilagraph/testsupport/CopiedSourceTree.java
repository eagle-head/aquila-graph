package org.aquilagraph.testsupport;

import java.util.List;
import java.util.stream.Collectors;
import org.aquilagraph.source.admission.AstValueAdmission;
import org.aquilagraph.source.admission.CopiedAstValues;
import org.aquilagraph.source.api.AstResult;
import org.aquilagraph.source.api.JavaAstAggregate;
import org.aquilagraph.source.api.MethodBodyOrigin;
import org.aquilagraph.source.api.SyntaxChild;
import org.aquilagraph.source.api.SyntaxNode;
import org.aquilagraph.source.api.SyntaxSourceContribution;
import org.aquilagraph.source.internal.SourceValueCapture;

/** Rebuilds shared source and execution views after substituting an immutable source occurrence in a single-file capture. */
public final class CopiedSourceTree {
  private CopiedSourceTree() {}

  public static JavaAstAggregate replacing(AstResult result, SyntaxNode original, SyntaxNode replacement) {
    return AstValueAdmission.admit(replacingValues(result, original, replacement));
  }

  public static CopiedAstValues replacingValues(AstResult result, SyntaxNode original, SyntaxNode replacement) {
    var values = SourceValueCapture.capture(result.aggregate());
    var source = values.sources().getFirst();
    var root = replace(source.root(), original, replacement);
    var nodes = root.descendantsAndSelf();
    var copied = new SyntaxSourceContribution(root.sourceFileKey(), root, nodes,
        nodes.stream().flatMap(node -> node.structuralEdges().stream()).toList(), source.semanticEdges());
    var bodies = values.bodies().stream().map(body -> {
      if (body.origin() != MethodBodyOrigin.SOURCE_AST) {
        return body;
      }
      var bodyRoot = nodes.stream().filter(node -> node.nodeId().equals(body.root().nodeId())).findFirst().orElseThrow();
      return new CopiedAstValues.Body(body.methodKey(), bodyRoot, body.origin(), body.uses(), body.invocations(), body.staticAccesses(),
          body.concatenations(), body.constructors(), body.attributedOccurrences());
    }).toList();
    var scopes = values.scopes().stream().map(scope -> {
      var scopeRoot = nodes.stream().filter(node -> node.nodeId().equals(scope.root().nodeId())).findFirst().orElseThrow();
      return new CopiedAstValues.Scope(scope.scope(), scopeRoot, scope.uses(), scope.invocations(), scope.staticAccesses(),
          scope.concatenations(), scope.attributedOccurrences());
    }).toList();
    var retainedKeys = nodes.stream().map(SyntaxNode::nodeId).collect(Collectors.toSet());
    var associations = values.associations().stream().filter(value -> retainedKeys.contains(value.nodeKey())).toList();
    return new CopiedAstValues(values.snapshot(), List.of(copied), bodies, values.memberOrders(),
        associations, values.declarationTypes(), scopes);
  }

  static SyntaxNode replace(SyntaxNode node, SyntaxNode original, SyntaxNode replacement) {
    if (node.nodeId().equals(original.nodeId())) {
      return replacement;
    }
    var children = node.children().stream().map(child -> new SyntaxChild(child.role(), child.position(), replace(child.node(), original, replacement))).toList();
    if (children.equals(node.children())) {
      return node;
    }
    return SyntaxNode.source(node.sourceFileKey(), node.structuralPath(), node.sourceKind(), node.syntaxKind(), node.type(), node.value(),
        children, node.semanticReference(), node.origin().orElseThrow());
  }
}
