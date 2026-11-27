package org.aquilagraph.source.api;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.aquilagraph.identity.api.SourceSpan;

/**
 * Exact parsed or explicitly grammar-derived provenance of one written source occurrence.
 *
 * @param nodeKey
 *          exact retained source occurrence identity
 * @param sourceFileKey
 *          captured source that owns the occurrence
 * @param ownerPath
 *          original parsed owner or the distinct derived occurrence address
 * @param sourceKind
 *          exact compiler category or explicitly derived written category
 * @param origin
 *          available original range in the same captured source
 * @param normalizedExpression
 *          explicit grammar-derived correspondence, absent for exact parsed occurrences
 * @param methodSelector
 *          original selector carrying a grammar-derived terminal identifier
 */
public record WrittenSourceAssociation(String nodeKey, String sourceFileKey, SourceOwnerPath ownerPath, JavaSourceKind sourceKind,
    Optional<SourceSpan> origin, Optional<NormalizedExpressionCorrespondence> normalizedExpression,
    Optional<MethodSelectorEvidence> methodSelector) {
  /**
   * Copies an exact parsed occurrence without normalized-region derivation.
   *
   * @param nodeKey
   *          retained occurrence
   * @param sourceFileKey
   *          captured source
   * @param ownerPath
   *          original parsed owner
   * @param sourceKind
   *          original category
   * @param origin
   *          original range
   */
  public WrittenSourceAssociation(String nodeKey, String sourceFileKey, SourceOwnerPath ownerPath, JavaSourceKind sourceKind,
      Optional<SourceSpan> origin) {
    this(nodeKey, sourceFileKey, ownerPath, sourceKind, origin, Optional.empty(), Optional.empty());
  }

  /**
   * Copies the provenance of an expression projected from a normalization region.
   *
   * @param nodeKey
   *          retained occurrence
   * @param sourceFileKey
   *          captured source
   * @param ownerPath
   *          written occurrence address
   * @param sourceKind
   *          written category
   * @param origin
   *          written range
   * @param normalizedExpression
   *          normalization correspondence, if applicable
   */
  public WrittenSourceAssociation(String nodeKey, String sourceFileKey, SourceOwnerPath ownerPath, JavaSourceKind sourceKind,
      Optional<SourceSpan> origin, Optional<NormalizedExpressionCorrespondence> normalizedExpression) {
    this(nodeKey, sourceFileKey, ownerPath, sourceKind, origin, normalizedExpression, Optional.empty());
  }

  /**
   * Creates terminal-identifier provenance at the invocation's original method-select slot.
   *
   * @param leaf
   *          written name occurrence
   * @param callPath
   *          original parsed call path
   * @param selectorKind
   *          original selector category
   * @param selectorRange
   *          full original selector range
   * @return terminal-identifier provenance
   * @throws IllegalArgumentException
   *           if the leaf's written kind or range conflicts with the original selector
   */
  public static WrittenSourceAssociation methodName(SyntaxNode leaf, SourceOwnerPath callPath, JavaSourceKind selectorKind,
      SourceSpan selectorRange) {
    return new WrittenSourceAssociation(leaf.nodeId(), leaf.sourceFileKey(), callPath.child(SourceOwnerPath.Role.METHOD_SELECT, 0),
        leaf.sourceKind(), leaf.origin(), Optional.empty(), Optional.of(new MethodSelectorEvidence(selectorKind, selectorRange)));
  }

  /**
   * Identifies the captured selector tree whose name is supported by this occurrence.
   *
   * @param context
   *          independent parsed tree context
   * @return whether kind, origin and source path match the original selector
   */
  public boolean supportsMethodSelector(SourceContext context) {
    return methodSelector.filter(selector -> context.address().partition() == SourceContext.Partition.TREE
        && context.address().sourceFileKey().equals(sourceFileKey) && context.address().ownerPath().equals(ownerPath)
        && context.feature().filter(feature -> feature.identifier().equals(selector.selectorKind().name())).isPresent()
        && context.origins().equals(List.of(selector.selectorRange()))).isPresent();
  }
  /** Copies source ownership and validates any explicit grammar-derived topology. */
  public WrittenSourceAssociation {
    Objects.requireNonNull(nodeKey, "nodeKey");
    Objects.requireNonNull(sourceFileKey, "sourceFileKey");
    Objects.requireNonNull(ownerPath, "ownerPath");
    Objects.requireNonNull(sourceKind, "sourceKind").requireCompilerTreeKind();
    Objects.requireNonNull(origin, "origin");
    Objects.requireNonNull(normalizedExpression, "normalizedExpression");
    Objects.requireNonNull(methodSelector, "methodSelector");
    if (nodeKey.isBlank() || sourceFileKey.isBlank() || origin.filter(value -> !value.sourceFileKey().equals(sourceFileKey)).isPresent()) {
      throw new IllegalArgumentException("A written source association requires an exact captured source and parsed owner path");
    }
    if (normalizedExpression.isPresent()) {
      var correspondence = normalizedExpression.orElseThrow();
      var occurrence = correspondence.region().occurrences().stream().filter(value -> value.path().equals(correspondence.occurrencePath()))
          .findFirst().orElseThrow();
      if (!ownerPath.equals(correspondence.writtenOwner()) || !sourceFileKey.equals(correspondence.region().origin().sourceFileKey())
          || sourceKind != occurrence.sourceKind() || !origin.equals(Optional.of(occurrence.origin()))) {
        throw new IllegalArgumentException("Derived source ownership requires its exact written occurrence and range");
      }
    }
    if (methodSelector.isPresent()) {
      var selector = methodSelector.orElseThrow();
      if (normalizedExpression.isPresent() || sourceKind != JavaSourceKind.IDENTIFIER
          || ownerPath.lastStep().filter(step -> step.role() == SourceOwnerPath.Role.METHOD_SELECT && step.ordinal() == 0).isEmpty()
          || origin.filter(name -> name.length() > 0 && name.sourceFileKey().equals(selector.selectorRange().sourceFileKey())
              && name.endOffsetExclusive() == selector.selectorRange().endOffsetExclusive()
              && (selector.selectorKind() == JavaSourceKind.IDENTIFIER
                  ? name.equals(selector.selectorRange())
                  : name.startOffset() > selector.selectorRange().startOffset()))
              .isEmpty()) {
        throw new IllegalArgumentException("A written method name requires its exact terminal selector range and method-select slot");
      }
    }
  }
}
