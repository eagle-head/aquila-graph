package org.aquilagraph.source.admission;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.aquilagraph.source.api.ConstructorContext;
import org.aquilagraph.source.api.JavaAstAggregate;
import org.aquilagraph.source.api.JavaSourceKind;
import org.aquilagraph.source.api.MethodBodyOrigin;
import org.aquilagraph.source.api.MethodSyntax;
import org.aquilagraph.source.api.SourceContext;
import org.aquilagraph.source.api.SourceCoverageInventory;
import org.aquilagraph.source.api.SourceExecutionTraversal;
import org.aquilagraph.source.api.SourceOwnerPath;
import org.aquilagraph.source.api.SourceOwnerPath.Role;
import org.aquilagraph.source.api.SyntaxKind;
import org.aquilagraph.source.api.SyntaxNode;
import org.aquilagraph.source.api.SyntaxRole;
import org.aquilagraph.source.api.SyntaxStructuralPath;
import org.aquilagraph.source.internal.InvocationOwnerPaths;

/** Correlates an unpublished execution body with the original method's parsed child slots. */
final class AuxiliaryMethodSelectors {
  private final CoverageContextIndex contexts;
  private final Map<String, List<SourceContext>> selectorsByMethod;

  private AuxiliaryMethodSelectors(SourceCoverageInventory inventory, CoverageContextIndex contexts, Set<String> methodKeys) {
    this.contexts = contexts;
    selectorsByMethod = methodKeys.stream().collect(Collectors.toMap(Function.identity(), ignored -> new ArrayList<>()));
    for (var selector : inventory.contexts()) {
      if (selector.address().partition() != SourceContext.Partition.TREE
          || selector.address().ownerPath().lastStep().filter(step -> step.role() == Role.METHOD_SELECT && step.ordinal() == 0).isEmpty()) {
        continue;
      }
      contexts.ancestors(selector).stream().filter(context -> kind(context, JavaSourceKind.METHOD)).findFirst()
          .flatMap(contexts::attributedDeclarationOwner).map(selectorsByMethod::get).ifPresent(selectors -> selectors.add(selector));
    }
  }

  static Map<SourceContext.Address, SyntaxNode> index(JavaAstAggregate aggregate, SourceCoverageInventory inventory,
      CoverageContextIndex contexts) {
    var callsByMethod = new HashMap<String, List<SyntaxNode>>();
    for (var key : aggregate.methodBodyKeys()) {
      if (aggregate.methodBodyOrigin(key).orElseThrow() != MethodBodyOrigin.SOURCE_AST) {
        var body = aggregate.methodSyntax(key).orElseThrow();
        var calls = SourceExecutionTraversal.nodes(body.root()).stream().filter(node -> node.syntaxKind() == SyntaxKind.INVOCATION)
            .filter(node -> body.constructorEvidence(node.nodeId()).flatMap(value -> value.corroboration().knownValue())
                .flatMap(ConstructorContext::insertedInvocation).isEmpty())
            .toList();
        if (!calls.isEmpty()) {
          callsByMethod.put(key, calls);
        }
      }
    }
    if (callsByMethod.isEmpty()) {
      return Map.of();
    }
    var result = new HashMap<SourceContext.Address, SyntaxNode>();
    var auxiliary = new AuxiliaryMethodSelectors(inventory, contexts, callsByMethod.keySet());
    callsByMethod.forEach((key, calls) -> auxiliary.indexBody(aggregate.methodSyntax(key).orElseThrow(), calls, result));
    return Map.copyOf(result);
  }

  private void indexBody(MethodSyntax body, List<SyntaxNode> calls, Map<SourceContext.Address, SyntaxNode> result) {
    var parents = new HashMap<String, SyntaxNode>();
    SourceExecutionTraversal.nodes(body.root()).forEach(node -> node.children().forEach(child -> parents.put(child.node().nodeId(), node)));
    var inserted = body.evidence().constructors().stream().flatMap(value -> value.corroboration().knownValue().stream())
        .map(ConstructorContext::insertedInvocation).anyMatch(Optional::isPresent);
    for (var call : calls) {
      if (call.optionalChild(SyntaxRole.METHOD_NAME).isPresent()) {
        throw new IllegalArgumentException("A verified method name requires its published written source occurrence");
      }
      var candidates = selectorsByMethod.getOrDefault(body.methodKey(), List.of()).stream()
          .filter(selector -> matches(body, parents, inserted, call, selector)).iterator();
      var original = candidates.hasNext() ? candidates.next() : null;
      if (original == null && call.invocationName().knownSpelling().isEmpty()) {
        continue;
      }
      if (original == null || candidates.hasNext()) {
        throw new IllegalArgumentException("A known method name in an auxiliary body requires its exact original parsed invocation");
      }
      if (result.putIfAbsent(original.address(), call) != null) {
        throw new IllegalArgumentException("An original selector cannot belong to multiple retained auxiliary invocations");
      }
    }
  }

  private boolean matches(MethodSyntax body, Map<String, SyntaxNode> parents, boolean inserted, SyntaxNode call, SourceContext selector) {
    var file = call.sourceFileKey();
    var path = selector.address().ownerPath().parent().orElseThrow();
    var original = contexts.at(SourceContext.Partition.TREE, file, path);
    if (!file.equals(selector.address().sourceFileKey()) || original.size() != 1
        || !kind(original.getFirst(), JavaSourceKind.METHOD_INVOCATION)) {
      return false;
    }
    var current = call;
    while (parents.containsKey(current.nodeId())) {
      var parent = Objects.requireNonNull(parents.get(current.nodeId()));
      var slot = current.structuralPath().steps().getLast();
      if (inserted && parent.nodeId().equals(body.root().nodeId()) && slot.role() == SyntaxRole.STATEMENT) {
        var statement = path.lastStep();
        if (statement.isEmpty() || statement.orElseThrow().role() != Role.STATEMENT
            || statement.orElseThrow().ordinal() != slot.position() - 1) {
          return false;
        }
        path = path.parent().orElseThrow();
        current = parent;
        break;
      }
      var owner = originalParent(file, parent, slot, path);
      if (owner.isEmpty()) {
        return false;
      }
      path = owner.orElseThrow();
      current = parent;
    }
    return current.nodeId().equals(body.root().nodeId())
        && contexts.at(SourceContext.Partition.TREE, file, path).stream().anyMatch(context -> kind(context, body.root().sourceKind()))
        && path.lastStep().filter(step -> step.role() == Role.BODY && step.ordinal() == 0).isPresent()
        && path.parent().stream().flatMap(owner -> contexts.at(SourceContext.Partition.TREE, file, owner).stream())
            .filter(context -> kind(context, JavaSourceKind.METHOD))
            .flatMap(context -> contexts.attributedDeclarationOwner(context).stream()).anyMatch(body.methodKey()::equals);
  }

  private Optional<SourceOwnerPath> originalParent(String file, SyntaxNode parent, SyntaxStructuralPath.Step slot, SourceOwnerPath child) {
    var direct = child.parent();
    return Stream.concat(direct.stream(), direct.flatMap(SourceOwnerPath::parent).stream())
        .filter(
            path -> contexts.at(SourceContext.Partition.TREE, file, path).stream().anyMatch(context -> kind(context, parent.sourceKind())))
        .filter(path -> InvocationOwnerPaths.matches(parent, path, slot, child)).findFirst();
  }

  private static boolean kind(SourceContext context, JavaSourceKind kind) {
    return context.feature().filter(feature -> feature.identifier().equals(kind.name())).isPresent();
  }
}
