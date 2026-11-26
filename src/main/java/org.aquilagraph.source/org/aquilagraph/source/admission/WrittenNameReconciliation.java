package org.aquilagraph.source.admission;

import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Optional;
import org.aquilagraph.source.api.DeclarationNameEvidence;
import org.aquilagraph.source.api.JavaAstAggregate;
import org.aquilagraph.source.api.MemberNameEvidence;
import org.aquilagraph.source.api.SourceContext;
import org.aquilagraph.source.api.SyntaxChild;
import org.aquilagraph.source.api.SyntaxNode;
import org.aquilagraph.source.api.SyntaxSourceContribution;
import org.aquilagraph.source.api.SyntaxValue;
import org.aquilagraph.source.internal.SourceValueCapture;

/** Reconciles absent projected identifiers with independently known parsed spellings. */
public final class WrittenNameReconciliation {
  private WrittenNameReconciliation() {
  }

  /**
   * Retains independently known spelling when a producer omitted only the projected name.
   *
   * @param aggregate
   *          actual source projection
   * @param contexts
   *          independently captured parsed contexts
   * @return the projection with any missing fallback spelling reconciled before facts are computed
   */
  public static JavaAstAggregate reconcile(JavaAstAggregate aggregate, CoverageContextIndex contexts) {
    var spellings = new HashMap<String, String>();
    for (var node : aggregate.nodes()) {
      var missingDeclaration = node.declarationName().filter(slot -> slot.spelling().isEmpty()).isPresent();
      var missingMember = node.memberName().filter(slot -> slot.spelling().isEmpty()).isPresent();
      if (missingDeclaration || missingMember) {
        aggregate.writtenSourceAssociation(node.nodeId()).stream()
            .flatMap(source -> contexts.at(SourceContext.Partition.TREE, source.sourceFileKey(), source.ownerPath()).stream())
            .flatMap(context -> (missingDeclaration
                ? context.declarationName().flatMap(DeclarationNameEvidence::spelling)
                : context.memberName().flatMap(MemberNameEvidence::spelling)).stream())
            .findFirst().ifPresent(spelling -> spellings.put(node.nodeId(), spelling));
      }
    }
    if (spellings.isEmpty()) {
      return aggregate;
    }
    var copies = new IdentityHashMap<SyntaxNode, SyntaxNode>();
    var values = SourceValueCapture.capture(aggregate);
    var sources = values.sources().stream().map(source -> {
      var root = reconcileNode(source.root(), spellings, copies);
      return new SyntaxSourceContribution(source.sourceFileKey(), root,
          source.nodes().stream().map(node -> copies.getOrDefault(node, node)).toList(), source.structuralEdges(), source.semanticEdges());
    }).toList();
    var bodies = values.bodies().stream()
        .map(body -> new CopiedAstValues.Body(body.methodKey(), copies.getOrDefault(body.root(), body.root()), body.origin(), body.uses(),
            body.invocations(), body.staticAccesses(), body.concatenations(), body.constructors(), body.attributedOccurrences()))
        .toList();
    var scopes = values.scopes().stream()
        .map(scope -> new CopiedAstValues.Scope(scope.scope(), copies.getOrDefault(scope.root(), scope.root()), scope.uses(),
            scope.invocations(), scope.staticAccesses(), scope.concatenations(), scope.attributedOccurrences()))
        .toList();
    return AstValueAdmission.admit(new CopiedAstValues(values.snapshot(), sources, bodies, values.memberOrders(), values.associations(),
        values.declarationTypes(), scopes));
  }

  private static SyntaxNode reconcileNode(SyntaxNode node, Map<String, String> spellings, Map<SyntaxNode, SyntaxNode> copies) {
    var children = node.children().stream()
        .map(child -> new SyntaxChild(child.role(), child.position(), reconcileNode(child.node(), spellings, copies))).toList();
    var spelling = spellings.get(node.nodeId());
    if (spelling == null && node.children().stream().noneMatch(child -> copies.containsKey(child.node()))) {
      return node;
    }
    var value = spelling == null ? node.value() : switch (node.value()) {
      case SyntaxValue.NamedDeclaration header -> header.withUnlocatedSpelling(spelling);
      case SyntaxValue.FieldAccess field -> new SyntaxValue.FieldAccess(Optional.of(spelling), field.receiver());
      case SyntaxValue.SelectedMember member -> new SyntaxValue.SelectedMember(Optional.of(spelling), member.packageQualifier());
      default -> throw new IllegalArgumentException("Unexpected written name owner");
    };
    var updated = node.origin()
        .map(origin -> SyntaxNode.source(node.sourceFileKey(), node.structuralPath(), node.sourceKind(), node.syntaxKind(), node.type(),
            value, children, node.semanticReference(), origin))
        .orElseGet(() -> SyntaxNode.withoutDirectSource(node.sourceFileKey(), node.structuralPath(), node.sourceKind(), node.syntaxKind(),
            node.type(), value, children, node.semanticReference()));
    copies.put(node, updated);
    return updated;
  }

}
