package org.aquilagraph.source.admission;

import org.aquilagraph.source.api.SourceOwnerPath.Role;
import org.aquilagraph.source.api.SyntaxValue.ArrayCreation;
import java.util.Objects;
import org.aquilagraph.source.api.JavaSourceKind;
import org.aquilagraph.source.api.SyntaxStructuralPath;
import org.aquilagraph.source.internal.InvocationOwnerPaths;
import java.util.stream.Stream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.stream.Collectors;
import org.aquilagraph.source.api.AttributedCoverageExpectations;
import org.aquilagraph.identity.api.SourceSpan;
import org.aquilagraph.source.api.AttributedCoverageExpectations.Projection;
import org.aquilagraph.source.api.CoverageFactReference;
import org.aquilagraph.source.api.JavaAstAggregate;
import org.aquilagraph.source.api.SourceContext;
import org.aquilagraph.source.api.SourceContext.Partition;
import org.aquilagraph.source.api.SourceCoverageInventory;
import org.aquilagraph.source.api.SourceOwnerPath;
import org.aquilagraph.source.api.SyntaxKind;
import org.aquilagraph.source.api.SyntaxNode;
import org.aquilagraph.source.api.SyntaxRole;
import org.aquilagraph.source.api.SyntaxValue.MethodName;
import org.aquilagraph.source.api.WrittenExpressionRegion;

/** Analysis-local lookup of frozen compiler obligations, separate from actual fact indexes. */
public final class CoverageContextIndex {
  private final Map<SourceContext.Address, SourceContext> addresses;
  private final Map<Partition, Map<String, Map<SourceOwnerPath, List<SourceContext>>>> positions;
  private final Map<SourceContext.Address, Projection> projections;
  private final Map<String, Map<SourceOwnerPath, String>> declarationOwners;
  private final Map<String, Map<SourceOwnerPath, String>> attributedOwners;
  private final Map<String, Map<SourceOwnerPath, WrittenExpressionRegion>> regions;
  private final Map<String, Map<SourceOwnerPath, List<SyntaxNode>>> normalizedRootCandidates;
  private final WrittenOperandPaths writtenOperands;
  private final AuxiliaryWrittenSelectors.Index auxiliaryOccurrences;

  /**
   * Indexes immutable obligations and optional normalized root candidates for one input.
   * 
   * @param inventory
   *          independent written obligations
   * @param attributed
   *          independently captured projections
   * @param aggregate
   *          actual source aggregate, when root lookup is needed
   */
  public CoverageContextIndex(SourceCoverageInventory inventory, AttributedCoverageExpectations attributed,
      Optional<JavaAstAggregate> aggregate) {
    var addressEntries = new HashMap<SourceContext.Address, SourceContext>();
    var positionEntries = inventory.contexts().stream().collect(Collectors.groupingBy(context -> context.address().partition(), Collectors
        .groupingBy(context -> context.address().sourceFileKey(), Collectors.groupingBy(context -> context.address().ownerPath()))));
    for (var context : inventory.contexts()) {
      if (addressEntries.putIfAbsent(context.address(), context) != null) {
        throw new IllegalArgumentException("Independent coverage contexts require unique addresses");
      }

    }
    addresses = Map.copyOf(addressEntries);
    positionEntries.replaceAll((partition, sources) -> {
      sources.replaceAll((source, values) -> freeze(values));
      return Map.copyOf(sources);
    });
    positions = Map.copyOf(positionEntries);
    var projectionEntries = new HashMap<SourceContext.Address, Projection>();
    var ownerEntries = new HashMap<String, Map<SourceOwnerPath, String>>();
    var attributedEntries = new HashMap<String, Map<SourceOwnerPath, String>>();
    for (var projection : attributed.projections()) {
      if (projectionEntries.putIfAbsent(projection.address(), projection) != null) {
        throw new IllegalArgumentException("Independent coverage projections require unique addresses");
      }
      var source = projection.address().sourceFileKey();
      var path = projection.address().ownerPath();
      projection.ownerIdentity().ifPresent(identity -> addFirst(ownerEntries, source, path, identity));
      if (projection.address().partition() == Partition.ATTRIBUTED_PROPERTY) {
        projection.ownerIdentity().ifPresent(identity -> addFirst(attributedEntries, source, path, identity));
      }
    }
    projections = Map.copyOf(projectionEntries);
    declarationOwners = freezeSources(ownerEntries);
    attributedOwners = freezeSources(attributedEntries);
    var regionEntries = new HashMap<String, Map<SourceOwnerPath, WrittenExpressionRegion>>();
    inventory.writtenExpressions().stream().flatMap(List::stream)
        .forEach(region -> addFirst(regionEntries, region.origin().sourceFileKey(), region.compilerOwner(), region));
    regions = freezeSources(regionEntries);
    writtenOperands = new WrittenOperandPaths(inventory);
    var roots = new HashMap<String, Map<SourceOwnerPath, List<SyntaxNode>>>();
    aggregate.ifPresent(value -> value.nodes()
        .forEach(node -> value.writtenSourceAssociation(node.nodeId()).flatMap(association -> association.normalizedExpression())
            .filter(normalized -> normalized.occurrencePath().isEmpty())
            .ifPresent(normalized -> roots.computeIfAbsent(node.sourceFileKey(), ignored -> new HashMap<>())
                .computeIfAbsent(normalized.region().compilerOwner(), ignored -> new ArrayList<>()).add(node))));
    roots.replaceAll((source, values) -> freeze(values));
    normalizedRootCandidates = Map.copyOf(roots);
    auxiliaryOccurrences = aggregate.map(value -> AuxiliaryWrittenSelectors.index(value, inventory, this))
        .orElse(AuxiliaryWrittenSelectors.Index.EMPTY);
  }

  /**
   * Resolves the independent name obligation of a retained call at its original selector slot.
   *
   * @param selector
   *          original captured context
   * @param facts
   *          actual retained syntax and its attachments
   * @return empty when inapplicable, otherwise the exact supporting name facts (empty when missing)
   */
  public Optional<List<CoverageFactReference>> requiredMethodNameFacts(SourceContext selector, CoverageActualFactView facts) {
    var address = selector.address();
    if (address.partition() != Partition.TREE || selector.parsedConstructorForm().isPresent() || address.ownerPath().lastStep()
        .filter(step -> step.role() == SourceOwnerPath.Role.METHOD_SELECT && step.ordinal() == 0).isEmpty()) {
      return Optional.empty();
    }
    if (auxiliaryOccurrences.calls().containsKey(address)) {
      return Optional.of(List.of());
    }
    var callPath = address.ownerPath().parent().orElseThrow();
    var owner = facts.atOwner(address.sourceFileKey(), callPath).stream()
        .filter(call -> facts.isSource(call, syntax -> syntax.syntaxKind() == SyntaxKind.INVOCATION)).findFirst();
    if (owner.isEmpty()) {
      return Optional.empty();
    }
    var leaf = facts.child(owner.orElseThrow(), SyntaxRole.METHOD_NAME, 0)
        .filter(reference -> facts.isSource(reference,
            syntax -> syntax.value() instanceof MethodName name && selector.parsedMethodName().filter(name.spelling()::equals).isPresent()
                && syntax.sourceAssociation().filter(association -> association.supportsMethodSelector(selector)).isPresent()));
    return Optional.of(leaf.stream().toList());
  }

  AuxiliaryWrittenSelectors.Index auxiliaryWrittenSelectors() {
    return auxiliaryOccurrences;
  }

  /**
   * Finds the exact independent context.
   * 
   * @param address
   *          complete context address
   * @return matching context, if present
   */
  public Optional<SourceContext> context(SourceContext.Address address) {
    return Optional.ofNullable(addresses.get(address));
  }

  /**
   * Selects same-position contexts without concealing multiple obligations.
   * 
   * @param partition
   *          evidence partition
   * @param source
   *          exact source key
   * @param path
   *          exact owner path
   * @return immutable contexts in inventory order
   */
  public List<SourceContext> at(Partition partition, String source, SourceOwnerPath path) {
    return positions.getOrDefault(partition, Map.of()).getOrDefault(source, Map.of()).getOrDefault(path, List.of());
  }

  Optional<WrittenOperandPaths.Parent> originalParent(SyntaxNode node, SourceOwnerPath child, Map<String, SyntaxNode> parents) {
    return writtenOperands.enclosing(node, child, parents).or(() -> {
      var parent = Objects.requireNonNull(parents.get(node.nodeId()));
      return parsedParent(parent, node.structuralPath().steps().getLast(), child)
          .map(original -> new WrittenOperandPaths.Parent(parent, original));
    });
  }

  private Optional<SourceOwnerPath> parsedParent(SyntaxNode parent, SyntaxStructuralPath.Step slot, SourceOwnerPath child) {
    var direct = child.parent();
    return Stream.of(Optional.of(child), direct, direct.flatMap(SourceOwnerPath::parent)).flatMap(Optional::stream)
        .filter(
            path -> at(Partition.TREE, parent.sourceFileKey(), path).stream()
                .anyMatch(context -> context.feature().filter(feature -> feature.identifier().equals(parent.sourceKind().name())
                    || (parent.syntaxKind() == SyntaxKind.ANNOTATION && feature.identifier().equals(JavaSourceKind.TYPE_ANNOTATION.name())))
                    .isPresent()))
        .filter(path -> matchesWrittenSlot(parent, path, slot, child)).findFirst();
  }

  private boolean matchesWrittenSlot(SyntaxNode parent, SourceOwnerPath owner, SyntaxStructuralPath.Step slot, SourceOwnerPath child) {
    if (slot.role() != SyntaxRole.ANNOTATION || !(parent.value() instanceof ArrayCreation array) || array.initializer()) {
      return InvocationOwnerPaths.matches(parent, owner, slot, child);
    }
    var position = slot.position();
    var groups = array.dimensionAnnotationCounts();
    for (var dimension = 0; dimension < groups.size(); dimension++) {
      var group = owner.child(Role.DIMENSION_ANNOTATION_GROUP, dimension);
      var count = 0;
      while (!at(Partition.TREE, parent.sourceFileKey(), group.child(Role.ANNOTATION, count)).isEmpty()) {
        count++;
      }
      if (count != groups.get(dimension)) {
        return false;
      }
      if (position < count) {
        return child.equals(group.child(Role.ANNOTATION, position));
      }
      position -= count;
    }
    return false;
  }

  OptionalLong firstTreeStart(String source, SourceOwnerPath subtree) {
    return positions.getOrDefault(Partition.TREE, Map.of()).getOrDefault(source, Map.of()).entrySet().stream()
        .filter(entry -> subtree.isAncestorOf(entry.getKey())).flatMap(entry -> entry.getValue().stream())
        .flatMap(context -> context.origins().stream()).mapToLong(SourceSpan::startOffset).min();
  }

  /**
   * Returns the first independently captured tree at an obligation's position.
   * 
   * @param context
   *          captured obligation
   * @return exact tree owner
   */
  public SourceContext tree(SourceContext context) {
    return at(Partition.TREE, context.address().sourceFileKey(), context.address().ownerPath()).stream().findFirst().orElseThrow();
  }

  /**
   * Walks typed parent paths from the current owner to the source root.
   * 
   * @param context
   *          captured obligation
   * @return tree contexts, nearest first and in inventory order at each depth
   */
  public List<SourceContext> ancestors(SourceContext context) {
    var result = new ArrayList<SourceContext>();
    var path = Optional.of(context.address().ownerPath());
    while (path.isPresent()) {
      result.addAll(at(Partition.TREE, context.address().sourceFileKey(), path.orElseThrow()));
      path = path.orElseThrow().parent();
    }
    return List.copyOf(result);
  }

  /**
   * Returns the independently captured projection at an exact address.
   * 
   * @param context
   *          captured obligation
   * @return exact projection
   */
  public Projection projection(SourceContext context) {
    return Optional.ofNullable(projections.get(context.address())).orElseThrow();
  }

  /**
   * Looks up an optional projection without inferring unavailable attribution.
   * 
   * @param address
   *          exact captured address
   * @return the independently supplied projection, if present
   */
  public Optional<Projection> findProjection(SourceContext.Address address) {
    return Optional.ofNullable(projections.get(address));
  }

  /**
   * Finds the first available owner identity across projection partitions.
   * 
   * @param context
   *          captured obligation
   * @return independent owner identity
   */
  public Optional<String> declarationOwner(SourceContext context) {
    return Optional
        .ofNullable(declarationOwners.getOrDefault(context.address().sourceFileKey(), Map.of()).get(context.address().ownerPath()));
  }

  /**
   * Finds the first owner identity captured for a semantic declaration property.
   * 
   * @param context
   *          captured obligation
   * @return independent attributed declaration identity
   */
  public Optional<String> attributedDeclarationOwner(SourceContext context) {
    return Optional
        .ofNullable(attributedOwners.getOrDefault(context.address().sourceFileKey(), Map.of()).get(context.address().ownerPath()));
  }

  /**
   * Returns the written expression region at an exact source owner.
   * 
   * @param context
   *          captured obligation
   * @return independent written region
   */
  public WrittenExpressionRegion region(SourceContext context) {
    return Optional.ofNullable(regions.getOrDefault(context.address().sourceFileKey(), Map.of()).get(context.address().ownerPath()))
        .orElseThrow();
  }

  /**
   * Selects root candidates without certifying their complete region correspondence.
   * 
   * @param context
   *          captured obligation
   * @return immutable actual candidates in aggregate order
   */
  public List<SyntaxNode> normalizedRoots(SourceContext context) {
    return normalizedRootCandidates.getOrDefault(context.address().sourceFileKey(), Map.of()).getOrDefault(context.address().ownerPath(),
        List.of());
  }

  private static <V> void addFirst(Map<String, Map<SourceOwnerPath, V>> values, String source, SourceOwnerPath path, V value) {
    values.computeIfAbsent(source, ignored -> new HashMap<>()).putIfAbsent(path, value);
  }

  private static <V> Map<String, Map<SourceOwnerPath, V>> freezeSources(Map<String, Map<SourceOwnerPath, V>> values) {
    values.replaceAll((source, entries) -> Map.copyOf(entries));
    return Map.copyOf(values);
  }

  private static <K, V> Map<K, List<V>> freeze(Map<K, List<V>> entries) {
    entries.replaceAll((key, values) -> List.copyOf(values));
    return Map.copyOf(entries);
  }

}
