package org.aquilagraph.source.admission;

import org.aquilagraph.identity.api.SourceSpan;
import org.aquilagraph.source.api.SelectedKeyword;
import org.aquilagraph.source.api.SyntaxNode;
import java.util.HashMap;
import java.util.Optional;
import org.aquilagraph.source.api.JavaAstAggregate;
import org.aquilagraph.source.api.JavaSourceKind;
import org.aquilagraph.source.api.LanguageFeature;
import org.aquilagraph.source.api.MemberNameEvidence;
import org.aquilagraph.source.api.SourceContext.Partition;
import org.aquilagraph.source.api.SourceContext;
import org.aquilagraph.source.api.SourceCoverageInventory;
import org.aquilagraph.source.api.SourceOwnerPath.Role;
import org.aquilagraph.source.api.SourceOwnerPath;
import org.aquilagraph.source.api.SyntaxKind;

/** Corroborates selected identifiers at the independent parse, snapshot and published owner boundaries. */
final class MemberSelectorAdmission {
  private MemberSelectorAdmission() {
  }

  static void validatePopulation(SourceCoverageInventory inventory, CoverageContextIndex contexts) {
    var sources = new HashMap<String, JavaSourceTokens>();
    var files = inventory.snapshot().sourceFiles();
    for (var owner : inventory.contexts()) {
      var address = owner.address();
      if (address.partition() != Partition.TREE
          || owner.feature().map(LanguageFeature::identifier).filter(JavaSourceKind.MEMBER_SELECT.name()::equals).isEmpty()) {
        continue;
      }
      var slot = owner.memberName();
      var expression = MemberSelectorTokens.expressionSelection(address.ownerPath());
      var originalKeyword = owner.selectedKeyword();
      if (!expression) {
        if (slot.isPresent()) {
          throw new IllegalArgumentException("Unexpected member identifier outside an expression selection");
        }
        if (originalKeyword.isEmpty()) {
          continue;
        }
      }
      var file = address.sourceFileKey();
      var tokens = sources.computeIfAbsent(file, key -> JavaSourceTokens
          .capture(files.stream().filter(source -> source.sourceFileKey().equals(key)).findFirst().orElseThrow().content()));
      var prefixes = contexts.at(Partition.TREE, file, address.ownerPath().child(Role.TYPE_QUALIFIER, 0));
      var prefixExtent = prefixes.stream().findFirst().flatMap(prefix -> prefix.origins().stream().findFirst());
      var extent = owner.origins().stream().findFirst();
      var resource = address.ownerPath().lastStep().filter(step -> step.role() == Role.RESOURCE).isPresent();
      var terminal = extent
          .flatMap(range -> prefixExtent.flatMap(prefix -> MemberSelectorTokens.observedTerminal(tokens, range, prefix, resource)));
      var observed = terminal.or(() -> remainingTerminal(tokens, extent, prefixExtent, resource));
      var observedKeyword = observed.flatMap(token -> SelectedKeyword.fromSpelling(token.meaning()));
      var typeOnly = expression && withinTypeOnlyQualifier(owner, contexts);
      if (slot.isPresent() && (typeOnly || originalKeyword.isPresent() || observedKeyword.isPresent())) {
        throw new IllegalArgumentException("A selected keyword or type-only qualifier cannot claim an expression member name");
      }
      if (observed.isPresent() && !originalKeyword.equals(observedKeyword)) {
        throw new IllegalArgumentException("An original selected keyword must agree with the written terminal");
      }
      if (!expression || originalKeyword.isPresent() || typeOnly) {
        continue;
      }
      var spelling = observed.filter(MemberSelectorTokens::isIdentifier).map(JavaSourceTokens.Token::meaning);
      if (observed.isPresent() && (slot.isEmpty() || !slot.orElseThrow().spelling().equals(spelling))) {
        throw new IllegalArgumentException("A parsed selection must retain its grammatical terminal spelling");
      }
      var physical = terminal.filter(MemberSelectorTokens::isIdentifier);
      slot.flatMap(MemberNameEvidence::origin).ifPresent(origin -> {
        if (!file.equals(origin.sourceFileKey()) || physical.filter(token -> token.occupies(origin)).isEmpty()) {
          throw new IllegalArgumentException("Member name contradicts the original qualifier and terminal boundaries");
        }
      });
    }
  }

  private static Optional<JavaSourceTokens.Token> remainingTerminal(JavaSourceTokens tokens, Optional<SourceSpan> extent,
      Optional<SourceSpan> qualifier, boolean resource) {
    if (extent.isEmpty()) {
      return qualifier.flatMap(prefix -> tokens.atOrAfter(prefix.endOffsetExclusive())).filter(dot -> ".".equals(dot.value()))
          .map(dot -> tokens.atOrAfter(dot.end()).orElse(dot));
    }
    var range = extent.orElseThrow();
    return tokens.before(range.endOffsetExclusive()).filter(last -> last.start() >= range.startOffset())
        .flatMap(last -> resource && ";".equals(last.value()) ? tokens.before(last.start()) : Optional.of(last))
        .filter(token -> token.start() >= range.startOffset());
  }

  private static boolean withinTypeOnlyQualifier(SourceContext owner, CoverageContextIndex contexts) {
    var path = owner.address().ownerPath();
    while (path.lastStep().filter(step -> step.role() == Role.TYPE_QUALIFIER).isPresent()) {
      path = path.parent().orElseThrow();
      var parent = contexts.at(Partition.TREE, owner.address().sourceFileKey(), path).stream()
          .filter(
              context -> context.feature().map(LanguageFeature::identifier).filter(JavaSourceKind.MEMBER_SELECT.name()::equals).isPresent())
          .findFirst();
      if (parent.isEmpty()) {
        return false;
      }
      var referenceQualifier = path.lastStep().filter(step -> step.role() == Role.TYPE_QUALIFIER).isPresent()
          && contexts.at(Partition.TREE, owner.address().sourceFileKey(), path.parent().orElseThrow()).stream().anyMatch(context -> context
              .feature().map(LanguageFeature::identifier).filter(JavaSourceKind.MEMBER_REFERENCE.name()::equals).isPresent());
      if (parent.orElseThrow().selectedKeyword().filter(keyword -> keyword.hasTypeOnlyQualifier(referenceQualifier)).isPresent()) {
        return true;
      }
    }
    return false;
  }

  static boolean owner(SyntaxNode node) {
    return switch (node.syntaxKind()) {
      case FIELD_ACCESS -> node.sourceKind() == JavaSourceKind.IDENTIFIER || node.sourceKind() == JavaSourceKind.MEMBER_SELECT;
      case ARRAY_LENGTH, ANNOTATION_NAME_REFERENCE, TYPE_USE -> node.sourceKind() == JavaSourceKind.MEMBER_SELECT;
      default -> false;
    };
  }

  static void validate(JavaAstAggregate aggregate, CoverageContextIndex contexts, SourceCoverageInventory inventory) {
    var sources = new HashMap<String, JavaSourceTokens>();
    contexts.auxiliaryWrittenSelectors().members().forEach(member -> {
      var node = member.node();
      var original = member.original();
      if (node.sourceKind() == JavaSourceKind.IDENTIFIER) {
        var tokens = sources.computeIfAbsent(node.sourceFileKey(), file -> JavaSourceTokens.capture(inventory.snapshot().sourceFiles()
            .stream().filter(source -> file.equals(source.sourceFileKey())).findFirst().orElseThrow().content()));
        if (!BareFieldAdmission.matchesIdentifier(node, original, tokens)) {
          throw new IllegalArgumentException("An auxiliary bare field must match its original written identifier");
        }
      } else {
        var actual = node.memberName();
        var expected = original.memberName();
        if (!matchesName(actual, expected) || node.origin().filter(range -> !original.origins().contains(range)).isPresent()
            || (actual.flatMap(MemberNameEvidence::origin).isPresent() && node.origin().isEmpty())) {
          throw new IllegalArgumentException("An auxiliary member must match its original parsed selection");
        }
      }
    });
    var paths = new MemberOccurrencePaths(aggregate, contexts, inventory);
    BareFieldAdmission.validate(aggregate, contexts, inventory, paths);
    for (var node : aggregate.nodes()) {
      if (node.sourceKind() != JavaSourceKind.MEMBER_SELECT || !owner(node)) {
        continue;
      }
      var actual = node.memberName();
      var association = aggregate.writtenSourceAssociation(node.nodeId());
      if (actual.isEmpty() && paths.expectsMember(node)) {
        throw new IllegalArgumentException("A retained type qualifier must preserve its original member selection");
      }
      if (association.isEmpty() && actual.isEmpty() && node.syntaxKind() == SyntaxKind.TYPE_USE) {
        continue;
      }
      if (association.isEmpty() && actual.flatMap(MemberNameEvidence::origin).isEmpty()
          && contexts.at(Partition.TREE, node.sourceFileKey(), SourceOwnerPath.root()).isEmpty()) {
        continue;
      }
      if (association.isEmpty()) {
        throw new IllegalArgumentException("A located member name requires its original owner");
      }
      var written = association.orElseThrow();
      var owners = contexts.at(Partition.TREE, node.sourceFileKey(), written.ownerPath());
      if (actual.isPresent() && !paths.matches(node, written.ownerPath())) {
        throw new IllegalArgumentException("A selected member must occupy its original grammatical slot");
      }
      var expected = owners.stream().findFirst().flatMap(SourceContext::memberName);
      if (!matchesName(actual, expected)
          || (actual.isPresent() && (owners.size() != 1 || !owners.getFirst().origins().equals(node.origin().stream().toList())))) {
        throw new IllegalArgumentException("Member name contradicts the original parsed selection");
      }
    }
  }
  private static boolean matchesName(Optional<MemberNameEvidence> actual, Optional<MemberNameEvidence> expected) {
    return actual.isPresent() == expected.isPresent()
        && actual.flatMap(MemberNameEvidence::spelling).equals(expected.flatMap(MemberNameEvidence::spelling))
        && actual.flatMap(MemberNameEvidence::origin)
            .filter(range -> !expected.flatMap(MemberNameEvidence::origin).equals(Optional.of(range))).isEmpty();
  }
}
