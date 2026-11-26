package org.aquilagraph.source.admission;

import java.util.stream.Stream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.aquilagraph.source.api.ConstructorContext;
import org.aquilagraph.source.api.JavaAstAggregate;
import org.aquilagraph.source.api.JavaSourceKind;
import org.aquilagraph.source.api.MethodBodyOrigin;
import org.aquilagraph.source.api.MethodSyntax;
import org.aquilagraph.source.api.SourceContext;
import org.aquilagraph.source.api.SourceCoverageInventory;
import org.aquilagraph.source.api.SourceExecutionTraversal;
import org.aquilagraph.source.api.SourceOwnerPath.Role;
import org.aquilagraph.source.api.SyntaxKind;
import org.aquilagraph.source.api.SyntaxNode;
import org.aquilagraph.source.api.SyntaxRole;
import org.aquilagraph.source.api.SourceOwnerPath;

/** Correlates an unpublished execution body with the original method's parsed child slots. */
final class AuxiliaryWrittenSelectors {
  private static final int EXPECTED_OCCURRENCES = 1;

  record Member(SourceContext original, SyntaxNode node) {
  }
  record Index(Map<SourceContext.Address, SyntaxNode> calls, List<Member> members) {
    static final Index EMPTY = new Index(Map.of(), List.of());
  }

  private final CoverageContextIndex contexts;
  private final Map<String, List<SourceContext>> selectorsByMethod;

  private AuxiliaryWrittenSelectors(SourceCoverageInventory inventory, CoverageContextIndex contexts, Set<String> methodKeys) {
    this.contexts = contexts;
    selectorsByMethod = methodKeys.stream().collect(Collectors.toMap(Function.identity(), ignored -> new ArrayList<>()));
    for (var selector : inventory.contexts()) {
      if (selector.address().partition() != SourceContext.Partition.TREE
          || (!methodSelector(selector) && !kind(selector, JavaSourceKind.MEMBER_SELECT) && !kind(selector, JavaSourceKind.IDENTIFIER))) {
        continue;
      }
      contexts.ancestors(selector).stream().filter(context -> kind(context, JavaSourceKind.METHOD))
          .flatMap(context -> contexts.attributedDeclarationOwner(context).stream()).distinct().map(selectorsByMethod::get)
          .filter(Objects::nonNull).forEach(selectors -> selectors.add(selector));
    }
  }

  static Index index(JavaAstAggregate aggregate, SourceCoverageInventory inventory, CoverageContextIndex contexts) {
    var nodesByMethod = new HashMap<String, List<SyntaxNode>>();
    for (var key : aggregate.methodBodyKeys()) {
      if (aggregate.methodBodyOrigin(key).orElseThrow() != MethodBodyOrigin.SOURCE_AST) {
        var body = aggregate.methodSyntax(key).orElseThrow();
        var members = body.root().descendantsAndSelf().stream().filter(MemberSelectorAdmission::owner);
        var calls = SourceExecutionTraversal.nodes(body.root()).stream().filter(node -> node.syntaxKind() == SyntaxKind.INVOCATION)
            .filter(node -> body.constructorEvidence(node.nodeId()).flatMap(value -> value.corroboration().knownValue())
                .flatMap(ConstructorContext::insertedInvocation).isEmpty());
        var nodes = Stream.concat(members, calls).toList();
        if (!nodes.isEmpty()) {
          nodesByMethod.put(key, nodes);
        }
      }
    }
    if (nodesByMethod.isEmpty()) {
      return Index.EMPTY;
    }
    var calls = new HashMap<SourceContext.Address, SyntaxNode>();
    var members = new ArrayList<Member>();
    var auxiliary = new AuxiliaryWrittenSelectors(inventory, contexts, nodesByMethod.keySet());
    nodesByMethod.forEach((key, nodes) -> auxiliary.indexBody(aggregate.methodSyntax(key).orElseThrow(), nodes, calls, members));
    return new Index(Map.copyOf(calls), List.copyOf(members));
  }

  private void indexBody(MethodSyntax body, List<SyntaxNode> nodes, Map<SourceContext.Address, SyntaxNode> calls, List<Member> members) {
    var claimedMembers = new HashSet<SourceContext.Address>();
    var parents = new HashMap<String, SyntaxNode>();
    body.root().descendantsAndSelf().forEach(node -> node.children().forEach(child -> parents.put(child.node().nodeId(), node)));
    var inserted = body.evidence().constructors().stream().flatMap(value -> value.corroboration().knownValue().stream())
        .map(ConstructorContext::insertedInvocation).anyMatch(Optional::isPresent);
    for (var node : nodes) {
      if (node.syntaxKind() != SyntaxKind.INVOCATION) {
        indexMember(body, parents, inserted, node).ifPresent(member -> {
          if (!claimedMembers.add(member.original().address())) {
            throw new IllegalArgumentException("An original member cannot occur twice in the same auxiliary body");
          }
          members.add(member);
        });
        continue;
      }
      if (node.optionalChild(SyntaxRole.METHOD_NAME).isPresent()) {
        throw new IllegalArgumentException("A verified method name requires its published written source occurrence");
      }
      var candidates = selectorsByMethod.getOrDefault(body.methodKey(), List.of()).stream()
          .filter(selector -> methodSelector(selector) && selector.address().ownerPath().parent()
              .filter(path -> contexts.at(SourceContext.Partition.TREE, node.sourceFileKey(), path).stream()
                  .anyMatch(context -> kind(context, JavaSourceKind.METHOD_INVOCATION)))
              .filter(path -> matches(body, parents, inserted, node, selector.address().sourceFileKey(), path)).isPresent())
          .iterator();
      var original = candidates.hasNext() ? candidates.next() : null;
      if (original == null && node.invocationName().knownSpelling().isEmpty()) {
        continue;
      }
      if (original == null || candidates.hasNext()) {
        throw new IllegalArgumentException("A known method name in an auxiliary body requires its exact original parsed invocation");
      }
      if (calls.putIfAbsent(original.address(), node) != null) {
        throw new IllegalArgumentException("An original selector cannot belong to multiple retained auxiliary invocations");
      }
    }
  }

  private Optional<Member> indexMember(MethodSyntax body, Map<String, SyntaxNode> parents, boolean inserted, SyntaxNode node) {
    var candidates = selectorsByMethod.getOrDefault(body.methodKey(), List.of()).stream()
        .filter(context -> kind(context, node.sourceKind()) && !methodSelector(context))
        .filter(context -> matches(body, parents, inserted, node, context.address().sourceFileKey(), context.address().ownerPath()))
        .toList();
    if (candidates.isEmpty() && node.memberName().isEmpty()) {
      return Optional.empty();
    }
    if (candidates.size() != EXPECTED_OCCURRENCES) {
      throw new IllegalArgumentException("An auxiliary member requires its exact original parsed occurrence");
    }
    return Optional.of(new Member(candidates.getFirst(), node));
  }

  private static boolean methodSelector(SourceContext context) {
    return context.address().ownerPath().lastStep().filter(step -> step.role() == Role.METHOD_SELECT && step.ordinal() == 0).isPresent();
  }

  private boolean matches(MethodSyntax body, Map<String, SyntaxNode> parents, boolean inserted, SyntaxNode node, String file,
      SourceOwnerPath original) {
    if (!file.equals(node.sourceFileKey())) {
      return false;
    }
    var current = node;
    var path = original;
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
      var owner = contexts.originalParent(current, path, parents);
      if (owner.isEmpty()) {
        return false;
      }
      path = owner.orElseThrow().original();
      current = owner.orElseThrow().node();
    }
    return current.nodeId().equals(body.root().nodeId())
        && contexts.at(SourceContext.Partition.TREE, file, path).stream().anyMatch(context -> kind(context, body.root().sourceKind()))
        && path.lastStep().filter(step -> step.role() == Role.BODY && step.ordinal() == 0).isPresent()
        && path.parent().stream().flatMap(owner -> contexts.at(SourceContext.Partition.TREE, file, owner).stream())
            .filter(context -> kind(context, JavaSourceKind.METHOD))
            .flatMap(context -> contexts.attributedDeclarationOwner(context).stream()).anyMatch(body.methodKey()::equals);
  }

  private static boolean kind(SourceContext context, JavaSourceKind kind) {
    return context.feature().filter(feature -> feature.identifier().equals(kind.name())).isPresent();
  }
}
