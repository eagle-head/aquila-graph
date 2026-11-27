package org.aquilagraph.source.internal;

import org.jspecify.annotations.Nullable;

import org.aquilagraph.source.api.SyntaxValue.ImportDeclaration;

import org.aquilagraph.source.api.MemberNameEvidence;
import org.aquilagraph.source.admission.MemberSelectorTokens;
import org.aquilagraph.source.admission.ImportNameTokens;
import org.aquilagraph.source.api.CompilerExpressionAnchor;
import org.aquilagraph.source.api.DecimalMinimumOperand;
import org.aquilagraph.source.api.JavaSourceKind;
import org.aquilagraph.source.api.NormalizedExpressionCorrespondence;
import org.aquilagraph.source.api.SourceOwnerPath;
import org.aquilagraph.source.api.SyntaxKind;
import org.aquilagraph.source.api.SyntaxNode;
import org.aquilagraph.source.api.SyntaxRole;
import org.aquilagraph.source.api.SyntaxValue;
import org.aquilagraph.source.api.WrittenExpressionConstants;
import org.aquilagraph.source.api.WrittenSourceAssociation;
import java.util.HashSet;
import java.util.HashMap;
import org.aquilagraph.source.admission.JavaSourceTokens;
import org.aquilagraph.source.admission.DeclarationNameTokens;
import org.aquilagraph.source.api.SyntaxValue.ExecutableDeclaration;
import org.aquilagraph.source.api.SyntaxValue.ExecutableDeclaration.ExecutableKind;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.aquilagraph.identity.api.SourceFile;
import org.aquilagraph.identity.api.SourceSpan;
import java.util.Collection;
import java.util.List;
import org.aquilagraph.source.admission.ModifierKeywordTokens;
import org.aquilagraph.source.api.ModifierEncounter;
import org.aquilagraph.source.api.SyntaxValue.ModifierKeyword;

/** Proofs linking retained written facts to their exact captured occurrences and ranges. */
final class WrittenSourceValidation {
  private WrittenSourceValidation() {
  }

  static OccurrenceIndex<WrittenSourceAssociation> validate(Map<String, SyntaxNode> nodes, OccurrenceIndex<SyntaxNode> parents,
      Map<String, SourceFile> sources, Map<String, WrittenSourceAssociation> associations) {
    validateWrittenNames(nodes.values(), parents, sources, associations);
    var byOccurrence = validateAssociations(nodes, sources, associations);
    InvocationOwnerPaths.validate(nodes.values(), parents, associations);
    validateRestrictedOperands(nodes.values(), parents, associations);
    validateEmptyDeclarationOwners(nodes.values(), parents, associations);
    validateAnnotationRanges(nodes.values());
    return byOccurrence;
  }

  private static void validateWrittenNames(Collection<SyntaxNode> nodes, OccurrenceIndex<SyntaxNode> parents,
      Map<String, SourceFile> sources, Map<String, WrittenSourceAssociation> associations) {
    var tokenViews = new HashMap<String, JavaSourceTokens>();
    var ownedNames = new HashSet<SourceSpan>();
    for (var node : nodes) {
      var association = associations.get(node.nodeId());
      if (node.value() instanceof ModifierKeyword keyword) {
        var range = node.origin().orElseThrow();
        var tokens = tokenViews.computeIfAbsent(node.sourceFileKey(),
            key -> JavaSourceTokens.capture(Objects.requireNonNull(sources.get(key)).content()));
        if (!ownedNames.add(range) || !isOriginalModifier(node, keyword, tokens, parents.get(node))) {
          throw new IllegalArgumentException("A written modifier must uniquely occupy its complete original keyword");
        }
      } else if (node.value() instanceof ImportDeclaration) {
        var tokens = tokenViews.computeIfAbsent(node.sourceFileKey(),
            key -> JavaSourceTokens.capture(Objects.requireNonNull(sources.get(key)).content()));
        ImportNameTokens.validateProjection(node, tokens);
      } else if (node.syntaxKind() == SyntaxKind.IMPORT_IDENTIFIER || node.syntaxKind() == SyntaxKind.QUALIFIED_IMPORT_NAME) {
        var parent = parents.get(node);
        var role = node.structuralPath().steps().getLast().role();
        if (parent == null || (role == SyntaxRole.IMPORT_TARGET
            ? !(parent.value() instanceof ImportDeclaration)
            : parent.syntaxKind() != SyntaxKind.QUALIFIED_IMPORT_NAME)) {
          throw new IllegalArgumentException("An import name must belong to its grammatical import parent");
        }
      } else if (node.syntaxKind() == SyntaxKind.FIELD_ACCESS && node.sourceKind() == JavaSourceKind.IDENTIFIER) {
        node.origin().ifPresent(range -> {
          var tokens = tokenViews.computeIfAbsent(node.sourceFileKey(),
              key -> JavaSourceTokens.capture(Objects.requireNonNull(sources.get(key)).content()));
          var enclosing = Optional.ofNullable(parents.get(node)).flatMap(SyntaxNode::origin);
          if (enclosing
              .filter(parent -> range.startOffset() < parent.startOffset() || range.endOffsetExclusive() > parent.endOffsetExclusive())
              .isPresent()) {
            throw new IllegalArgumentException("A bare field identifier must be inside its grammatical parent");
          }
          var written = tokens.within(range.startOffset(), range.endOffsetExclusive());
          if (written.size() != 1 || written.getFirst().kind() != JavaSourceTokens.Kind.IDENTIFIER || !written.getFirst().occupies(range)
              || !node.memberName().flatMap(MemberNameEvidence::spelling).equals(Optional.of(written.getFirst().meaning()))
              || !ownedNames.add(range)) {
            throw new IllegalArgumentException("A bare field must identify its one written identifier");
          }
        });
      } else if (node.value() instanceof SyntaxValue.DeclarationName name) {
        var parent = parents.get(node);
        if (association != null || parent == null) {
          throw new IllegalArgumentException("A declaration identifier must be a grammatical child of its parsed declaration");
        }
        var tokens = tokenViews.computeIfAbsent(node.sourceFileKey(),
            key -> JavaSourceTokens.capture(Objects.requireNonNull(sources.get(key)).content()));
        var slot = node.structuralPath().steps().getLast().role();
        var anchor = slot == SyntaxRole.PARAMETER_NAME
            ? parent.requiredChild(SyntaxRole.DECLARED_TYPE).origin()
            : parent.value(ExecutableDeclaration.class).kind() == ExecutableKind.COMPACT_CONSTRUCTOR
                ? parent.requiredChild(SyntaxRole.BODY).origin()
                : Optional.<SourceSpan>empty();
        if (!node.origin().equals(DeclarationNameTokens.locate(tokens, parent.origin().orElseThrow(), slot, anchor, name.spelling()))
            || !ownedNames.add(node.origin().orElseThrow())) {
          throw new IllegalArgumentException("Declaration name contradicts its grammatical identifier range");
        }
      } else if (node.value() instanceof SyntaxValue.MemberName name) {
        var parent = parents.get(node);
        if (parent == null || association != null || !ownedNames.add(node.origin().orElseThrow())) {
          throw new IllegalArgumentException("A selected member requires a unique physical token on its grammatical parent");
        }
        var qualifier = parent.children().stream().filter(child -> child.role() == SyntaxRole.QUALIFIER
            || child.role() == SyntaxRole.RECEIVER || child.role() == SyntaxRole.TYPE_QUALIFIER).findFirst();
        var tokens = tokenViews.computeIfAbsent(node.sourceFileKey(),
            key -> JavaSourceTokens.capture(Objects.requireNonNull(sources.get(key)).content()));
        var resource = parent.structuralPath().steps().getLast().role() == SyntaxRole.RESOURCE;
        if (qualifier.isPresent() && qualifier.orElseThrow().node().origin()
            .flatMap(prefix -> MemberSelectorTokens.terminalIdentifier(tokens, parent.origin().orElseThrow(), prefix, resource))
            .filter(token -> token.meaning().equals(name.spelling())).filter(token -> token.occupies(node.origin().orElseThrow()))
            .isEmpty()) {
          throw new IllegalArgumentException("Selected member does not follow its own qualifier");
        }
      } else if (node.value() instanceof SyntaxValue.MethodName name) {
        var parent = parents.get(node);
        if (association == null || association.methodSelector().isEmpty() || parent == null) {
          throw new IllegalArgumentException("A method name requires its grammar-derived terminal-selector association");
        }
        var call = associations.get(parent.nodeId());
        if (call == null || call.sourceKind() != JavaSourceKind.METHOD_INVOCATION || call.normalizedExpression().isPresent()
            || !association.ownerPath().parent().equals(Optional.of(call.ownerPath()))) {
          throw new IllegalArgumentException("A method name must belong to the original parsed invocation's method-select slot");
        }
        var tokens = tokenViews.computeIfAbsent(node.sourceFileKey(),
            key -> JavaSourceTokens.capture(Objects.requireNonNull(sources.get(key)).content()));
        validateMethodToken(name, association, parent, tokens);
        if (!ownedNames.add(association.origin().orElseThrow())) {
          throw new IllegalArgumentException("A written method identifier token can belong to only one invocation");
        }
      } else if (association != null && association.methodSelector().isPresent()) {
        throw new IllegalArgumentException("Only a written method name can have terminal-selector provenance");
      }
    }
  }

  private static boolean isOriginalModifier(SyntaxNode node, ModifierKeyword keyword, JavaSourceTokens tokens,
      @Nullable SyntaxNode parent) {
    var range = node.origin().orElseThrow();
    var expected = new ModifierEncounter(Optional.of(keyword.keyword()), Optional.of(range));
    return ModifierKeywordTokens.encounters(tokens, range, List.of()).equals(List.of(expected))
        || Optional.ofNullable(parent).flatMap(SyntaxNode::origin).map(tokens::forParsedRange)
            .filter(view -> ModifierKeywordTokens.encounters(view, range, List.of()).equals(List.of(expected))).isPresent();
  }

  private static void validateMethodToken(SyntaxValue.MethodName name, WrittenSourceAssociation association, SyntaxNode call,
      JavaSourceTokens tokens) {
    var range = association.origin().orElseThrow();
    var selector = association.methodSelector().orElseThrow();
    var callRange = call.origin().orElseThrow();
    if (selector.selectorRange().startOffset() != callRange.startOffset() || range.endOffsetExclusive() >= callRange.endOffsetExclusive()
        || tokens.atOrAfter(range.startOffset()).filter(token -> token.kind() == JavaSourceTokens.Kind.IDENTIFIER
            && token.start() == range.startOffset() && token.end() == range.endOffsetExclusive() && token.meaning().equals(name.spelling()))
            .isEmpty()) {
      throw new IllegalArgumentException("A method name must match the physical identifier and its meaning at the original selector");
    }
    var opening = tokens.atOrAfter(range.endOffsetExclusive())
        .filter(token -> token.isOpeningParenthesis() && token.end() <= callRange.endOffsetExclusive());
    if (opening.isEmpty() || tokens.closingParenthesis(opening.orElseThrow()).filter(token -> token.end() <= callRange.endOffsetExclusive())
        .filter(token -> token.end() != callRange.endOffsetExclusive()).isPresent()) {
      throw new IllegalArgumentException("A method name must precede the argument list of its owning invocation");
    }
  }

  private static OccurrenceIndex<WrittenSourceAssociation> validateAssociations(Map<String, SyntaxNode> nodes,
      Map<String, SourceFile> sources, Map<String, WrittenSourceAssociation> associations) {
    for (var node : nodes.values()) {
      if (node.value() instanceof SyntaxValue.CompilationUnit unit && unit.range() == SyntaxValue.CompilationUnitRange.CAPTURED_SOURCE
          && !associations.containsKey(node.nodeId())) {
        throw new IllegalArgumentException("A captured source envelope requires its original compilation unit association");
      }
    }
    var byOccurrence = new OccurrenceIndex.Builder<WrittenSourceAssociation>();
    for (var association : associations.values()) {
      var node = nodes.get(association.nodeKey());
      if (node == null || !node.sourceFileKey().equals(association.sourceFileKey()) || !associationRangeMatches(node, association, sources)
          || (node.sourceKind() != association.sourceKind()
              && !(node.value() instanceof SyntaxValue.Annotation && association.sourceKind() == JavaSourceKind.TYPE_ANNOTATION)
              && !normalizedAnnotationArgument(node, association, associations))) {
        throw new IllegalArgumentException("Written source associations must bind exact actual source nodes, kinds, and ranges");
      }
      if (association.normalizedExpression().isPresent()) {
        WrittenExpressionSemantics.validate(node);
        WrittenExpressionSemantics.validateCorrespondence(node, association.normalizedExpression().orElseThrow(), associations);
        validateDerivedLiteral(node, association.normalizedExpression().orElseThrow(), sources);
      }
      if (association.normalizedExpression().filter(value -> value.occurrencePath().isEmpty()).isPresent()) {
        var normalized = association.normalizedExpression().orElseThrow();
        if (!normalized.region().matches(node) || !node.type().equals(normalized.compilerType())) {
          throw new IllegalArgumentException("A normalized region requires complete written topology and corroborated result type");
        }
      }
      byOccurrence.putIfAbsent(node, association);
    }
    return byOccurrence.freeze();
  }

  private static void validateDerivedLiteral(SyntaxNode node, NormalizedExpressionCorrespondence correspondence,
      Map<String, SourceFile> sources) {
    if (!(node.value() instanceof SyntaxValue.Literal literal)) {
      return;
    }
    var annotation = node.structuralPath().isAnnotationValue();
    var origin = node.origin().orElseThrow();
    var source = Objects.requireNonNull(sources.get(node.sourceFileKey()), "derived literal source");
    var expected = annotation
        ? source.content().substring(Math.toIntExact(origin.startOffset()), Math.toIntExact(origin.endOffsetExclusive()))
        : literal.restrictedDecimal().map(DecimalMinimumOperand::magnitude)
            .orElseGet(() -> correspondence.derivedConstant().flatMap(WrittenExpressionConstants::text).orElse("null"));
    if (!literal.text().equals(expected)) {
      throw new IllegalArgumentException("A derived literal must retain its exact annotation spelling or executable scalar value");
    }
  }

  private static boolean normalizedAnnotationArgument(SyntaxNode node, WrittenSourceAssociation association,
      Map<String, WrittenSourceAssociation> associations) {
    if (!(node.value() instanceof SyntaxValue.AnnotationArgument argument) || argument.explicitName().isPresent()) {
      return false;
    }
    var value = node.requiredChild(SyntaxRole.VALUE);
    return Optional.ofNullable(associations.get(value.nodeId())).flatMap(WrittenSourceAssociation::normalizedExpression)
        .filter(correspondence -> correspondence.occurrencePath().isEmpty()
            && correspondence.compilerAnchor() instanceof CompilerExpressionAnchor.AnnotationSource
            && correspondence.compilerKind() == association.sourceKind()
            && correspondence.region().compilerOwner().equals(association.ownerPath()) && value.sourceKind() == node.sourceKind()
            && value.origin().equals(association.origin()))
        .isPresent();
  }

  private static void validateRestrictedOperands(Collection<SyntaxNode> nodes, OccurrenceIndex<SyntaxNode> parents,
      Map<String, WrittenSourceAssociation> associations) {
    for (var node : nodes) {
      if (node.value() instanceof SyntaxValue.Literal literal && literal.restrictedDecimal().isPresent()) {
        var association = associations.get(node.nodeId());
        if (association == null || association.normalizedExpression().isEmpty()) {
          throw new IllegalArgumentException("A restricted decimal operand requires its explicit grammar-derived correspondence");
        }
        WrittenExpressionSemantics.validateRestrictedParent(node, Optional.ofNullable(parents.get(node)));
      }
    }
  }

  private static void validateEmptyDeclarationOwners(Collection<SyntaxNode> nodes, OccurrenceIndex<SyntaxNode> parents,
      Map<String, WrittenSourceAssociation> associations) {
    for (var root : nodes) {
      if (!(root.value() instanceof SyntaxValue.CompilationUnit unit)) {
        continue;
      }
      var members = root
          .children(unit.form() == SyntaxValue.CompilationUnitForm.COMPACT ? SyntaxRole.COMPACT_MEMBER : SyntaxRole.TYPE_DECLARATION);
      var emptyOrdinal = 0;
      for (var member : members) {
        if (member.syntaxKind() != SyntaxKind.EMPTY) {
          continue;
        }
        var ordinal = emptyOrdinal;
        emptyOrdinal++;
        var association = associations.get(member.nodeId());
        if (unit.range() != SyntaxValue.CompilationUnitRange.CAPTURED_SOURCE || association == null
            || !association.ownerPath().parent().equals(Optional.of(SourceOwnerPath.root()))
            || association.ownerPath().lastStep()
                .filter(step -> (step.role() == SourceOwnerPath.Role.EMPTY_DECLARATION && step.ordinal() == ordinal)
                    || (step.role() == SourceOwnerPath.Role.TYPE_DECLARATION && step.ordinal() == members.indexOf(member)))
                .isEmpty()) {
          throw new IllegalArgumentException("An empty unit declaration requires its exact parsed or captured unit owner and ordinal");
        }
      }
    }
    for (var node : nodes) {
      if (node.syntaxKind() != SyntaxKind.EMPTY || node.structuralPath().steps().getLast().role() != SyntaxRole.MEMBER) {
        continue;
      }
      var association = associations.get(node.nodeId());
      var parent = parents.get(node);
      if (parent == null || parent.syntaxKind() != SyntaxKind.TYPE_DECLARATION) {
        throw new IllegalArgumentException("An empty body declaration requires a source type parent");
      }
      var owner = associations.get(parent.nodeId());
      var ordinal = parent.children(SyntaxRole.MEMBER).stream().filter(member -> member.syntaxKind() == SyntaxKind.EMPTY).toList()
          .indexOf(node);
      if (association == null || owner == null || !association.ownerPath().parent().equals(Optional.of(owner.ownerPath()))
          || association.ownerPath().lastStep()
              .filter(step -> step.role() == SourceOwnerPath.Role.EMPTY_DECLARATION && step.ordinal() == ordinal).isEmpty()) {
        throw new IllegalArgumentException(
            "An empty body declaration requires its exact parsed type owner association and role-local ordinal");
      }
    }
  }

  private static boolean associationRangeMatches(SyntaxNode node, WrittenSourceAssociation association, Map<String, SourceFile> sources) {
    var source = sources.get(node.sourceFileKey());
    if (node.value() instanceof SyntaxValue.CompilationUnit unit && unit.range() == SyntaxValue.CompilationUnitRange.CAPTURED_SOURCE) {
      return source != null && node.sourceKind() == JavaSourceKind.COMPILATION_UNIT
          && association.sourceKind() == JavaSourceKind.COMPILATION_UNIT && association.ownerPath().isEmpty()
          && node.origin().filter(span -> span.startOffset() == 0 && span.endOffsetExclusive() == source.content().length()).isPresent()
          && association.origin().map(span -> span.endOffsetExclusive() <= source.content().length()).orElse(true);
    }
    if (association.origin().isEmpty() && association.ownerPath().isImportName()
        && (node.syntaxKind() == SyntaxKind.IMPORT_IDENTIFIER || node.syntaxKind() == SyntaxKind.QUALIFIED_IMPORT_NAME)) {
      return true;
    }
    if (node.origin().equals(association.origin())) {
      return true;
    }
    if (source != null && node.syntaxKind() == SyntaxKind.FIELD_ACCESS) {
      return MemberSelectorTokens.matchesBareResource(node, association, JavaSourceTokens.capture(source.content()));
    }
    return source != null && node.value() instanceof SyntaxValue.CompilationUnit unit
        && unit.form() == SyntaxValue.CompilationUnitForm.COMPACT && association.sourceKind() == JavaSourceKind.COMPILATION_UNIT
        && association.ownerPath().isEmpty()
        && node.origin().filter(span -> span.startOffset() == 0 && span.endOffsetExclusive() == source.content().length()).isPresent()
        && association.origin().map(span -> span.startOffset() >= 0 && span.endOffsetExclusive() <= source.content().length()).orElse(true);
  }

  private static void validateAnnotationRanges(Collection<SyntaxNode> nodes) {
    var writtenOrigins = new HashSet<SourceSpan>();
    for (var parent : nodes) {
      var parentRange = parent.origin().orElseThrow();
      var previousEnd = parentRange.startOffset();
      for (var child : parent.children()) {
        if (child.role() != SyntaxRole.ANNOTATION || !(child.node().value() instanceof SyntaxValue.Annotation)) {
          continue;
        }
        var annotation = child.node();
        var range = annotation.origin().orElseThrow();
        if (!writtenOrigins.add(range)) {
          throw new IllegalArgumentException("Duplicate AST written annotation range: " + annotation.nodeId());
        }
        if (range.length() == 0 || !range.sourceFileKey().equals(parentRange.sourceFileKey()) || range.startOffset() < previousEnd
            || range.endOffsetExclusive() > parentRange.endOffsetExclusive()) {
          throw new IllegalArgumentException("AST annotation range must be nonempty, contained, and ordered: " + annotation.nodeId());
        }
        previousEnd = range.endOffsetExclusive();
      }
    }
  }

}
