package org.aquilagraph.source.admission;

import org.aquilagraph.source.admission.ImportNameTokens.Slot;
import org.aquilagraph.source.admission.ImportNameTokens.NamePosition;
import org.aquilagraph.source.admission.JavaSourceTokens.Token;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;
import org.aquilagraph.identity.api.SourceFile;
import org.aquilagraph.identity.api.SourceSpan;
import org.aquilagraph.source.api.JavaAstAggregate;
import org.aquilagraph.source.api.JavaSourceKind;
import org.aquilagraph.source.api.SourceContext;
import org.aquilagraph.source.api.SourceContext.Partition;
import org.aquilagraph.source.api.SourceOwnerPath;
import org.aquilagraph.source.api.SourceOwnerPath.Role;
import org.aquilagraph.source.api.SyntaxNode;
import org.aquilagraph.source.api.SyntaxRole;
import org.aquilagraph.source.api.SyntaxValue.ImportDeclaration;
import org.aquilagraph.source.api.SyntaxValue.ImportIdentifier;

/** Joins lexical import slots and original parse addresses to admitted grammatical children. */
final class ImportNameAdmission {
  private ImportNameAdmission() {
  }

  static void validate(JavaAstAggregate aggregate, CoverageContextIndex contexts) {
    var sources = aggregate.snapshot().sourceFiles().stream().collect(Collectors.toMap(SourceFile::sourceFileKey, SourceFile::content));
    for (var root : aggregate.roots()) {
      var imports = root.children(SyntaxRole.IMPORT_DECLARATION);
      if (!imports.isEmpty()) {
        var source = Objects.requireNonNull(sources.get(root.sourceFileKey()));
        var tokens = JavaSourceTokens.capture(source);
        int lastOrdinal = -1;
        for (var owner : imports) {
          int ordinal = validateImport(aggregate, contexts, tokens, owner);
          if (ordinal <= lastOrdinal) {
            throw new IllegalArgumentException("Imports must preserve their original declaration order");
          }
          lastOrdinal = ordinal;
        }
      }
    }
  }

  private static int validateImport(JavaAstAggregate aggregate, CoverageContextIndex contexts, JavaSourceTokens fileTokens,
      SyntaxNode owner) {
    var file = owner.sourceFileKey();
    var original = aggregate.writtenSourceAssociation(owner.nodeId())
        .orElseThrow(() -> new IllegalArgumentException("A retained import requires its original parsed owner"));
    var address = original.ownerPath();
    var ordinal = address.lastStep().filter(step -> step.role() == Role.IMPORT).orElseThrow().ordinal();
    if (!address.parent().equals(Optional.of(SourceOwnerPath.root()))) {
      throw new IllegalArgumentException("An import must belong to its original compilation unit");
    }
    var extent = owner.origin().orElseThrow();
    var tokens = fileTokens.forParsedRange(extent);
    var form = owner.value(ImportDeclaration.class);
    var originalOwner = context(contexts, file, address, JavaSourceKind.IMPORT);
    requireOrigin(originalOwner, extent);
    if (!originalOwner.writtenValue().equals(Optional.of(SourceContext.importFormValue(form)))) {
      throw new IllegalArgumentException("Import flags must match the original parsed declaration");
    }
    var position = ImportNameTokens.target(tokens, extent, form);
    var path = address.child(Role.IMPORT_NAME, 0);
    if (form.onDemand()) {
      var wildcard = context(contexts, file, path, JavaSourceKind.MEMBER_SELECT);
      if (!wildcard.isImportWildcard()) {
        throw new IllegalArgumentException("An on-demand import requires its original wildcard");
      }
      path = path.child(Role.TYPE_QUALIFIER, 0);
      var named = nameContext(contexts, file, path);
      var start = position.firstComponent().or(() -> named.origins().stream().findFirst());
      var star = tokens.before(extent.endOffsetExclusive()).filter(token -> ";".equals(token.meaning()))
          .flatMap(terminator -> tokens.before(terminator.start())).filter(token -> "*".equals(token.meaning()));
      if (start.isPresent() && star.isPresent()) {
        requireOrigin(wildcard, new SourceSpan(file, start.orElseThrow().startOffset(), star.orElseThrow().end()));
      }
    }
    validateName(aggregate, contexts, owner, path, tokens, position);
    return ordinal;
  }

  private static void validateName(JavaAstAggregate aggregate, CoverageContextIndex contexts, SyntaxNode owner, SourceOwnerPath path,
      JavaSourceTokens tokens, NamePosition target) {
    var file = owner.sourceFileKey();
    var current = owner.optionalChild(SyntaxRole.IMPORT_TARGET);
    var original = nameContext(contexts, file, path);
    var position = target;
    while (true) {
      var qualified = original.feature().orElseThrow().identifier().equals(JavaSourceKind.MEMBER_SELECT.name());
      var prefixPath = original.address().ownerPath().child(Role.TYPE_QUALIFIER, 0);
      var prefix = qualified ? Optional.of(nameContext(contexts, file, prefixPath)) : Optional.<SourceContext>empty();
      var extent = original.origins().stream().findFirst();
      var qualifier = prefix.flatMap(value -> value.origins().stream().findFirst());
      position = position.within(tokens, extent);
      var slot = position.physicalSlot(tokens, extent, qualified, qualifier);
      if (slot.isPresent()) {
        requireOrigin(original, slot.orElseThrow().extent());
      }
      var observed = position.parsedTerminal(tokens, extent, qualified, qualifier, slot);
      if (observed.isPresent()
          && !original.importComponent().equals(observed.filter(MemberSelectorTokens::isIdentifier).map(Token::meaning))) {
        throw new IllegalArgumentException("The parsed import identifier contradicts the captured source");
      }
      if (current.isPresent()) {
        var node = current.orElseThrow();
        validateSubtree(aggregate, node, original, qualified, slot);
        current = node.optionalChild(SyntaxRole.IMPORT_PREFIX);
      }
      if (prefix.isEmpty()) {
        return;
      }
      original = prefix.orElseThrow();
      position = position.prefix();
    }
  }

  private static void validateSubtree(JavaAstAggregate aggregate, SyntaxNode node, SourceContext original, boolean qualified,
      Optional<Slot> slot) {
    if (slot.isEmpty() || !node.origin().equals(slot.map(Slot::extent)) || qualified == (node.value() instanceof ImportIdentifier)) {
      throw new IllegalArgumentException("A named import subtree must match its original grammatical interval");
    }
    var association = aggregate.writtenSourceAssociation(node.nodeId());
    if (association.filter(
        value -> value.ownerPath().equals(original.address().ownerPath()) && value.origin().stream().toList().equals(original.origins()))
        .isEmpty()) {
      throw new IllegalArgumentException("A named import subtree must occupy its original parsed slot");
    }
    var component = qualified ? node.optionalChild(SyntaxRole.IMPORT_COMPONENT) : Optional.of(node);
    if (component.isPresent()) {
      var leaf = component.orElseThrow();
      var spelling = leaf.value(ImportIdentifier.class).spelling();
      if (!original.importComponent().equals(Optional.of(spelling)) || !slot.orElseThrow().identifierRange(spelling).equals(leaf.origin())
          || (qualified && aggregate.writtenSourceAssociation(leaf.nodeId()).isPresent())) {
        throw new IllegalArgumentException("An import component must identify the original written token");
      }
    }
  }

  private static SourceContext nameContext(CoverageContextIndex contexts, String file, SourceOwnerPath path) {
    var entries = contexts.at(Partition.TREE, file, path);
    if (entries.size() != 1 || entries.getFirst().feature().filter(feature -> feature.identifier().equals(JavaSourceKind.IDENTIFIER.name())
        || feature.identifier().equals(JavaSourceKind.MEMBER_SELECT.name())).isEmpty()) {
      throw new IllegalArgumentException("An import subtree requires its original qualifier or identifier");
    }
    return entries.getFirst();
  }

  private static SourceContext context(CoverageContextIndex contexts, String file, SourceOwnerPath path, JavaSourceKind kind) {
    var entries = contexts.at(Partition.TREE, file, path);
    if (entries.size() != 1 || entries.getFirst().feature().filter(feature -> feature.identifier().equals(kind.name())).isEmpty()) {
      throw new IllegalArgumentException("A retained import must match the expected original import-name grammar");
    }
    return entries.getFirst();
  }

  private static void requireOrigin(SourceContext context, SourceSpan extent) {
    if (!context.origins().isEmpty() && !context.origins().equals(List.of(extent))) {
      throw new IllegalArgumentException("An independent import origin contradicts its physical slot");
    }
  }
}
