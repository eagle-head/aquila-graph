package org.aquilagraph.source.admission;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.aquilagraph.source.api.JavaAstAggregate;
import org.aquilagraph.source.api.JavaSourceKind;
import org.aquilagraph.source.api.SourceContext;
import org.aquilagraph.source.api.SourceCoverageInventory;
import org.aquilagraph.source.api.SourceOwnerPath;
import org.aquilagraph.source.api.SyntaxKind;
import org.aquilagraph.source.api.SyntaxNode;

/** Corroborates a bare field's existing source occurrence even when its written association is missing. */
final class BareFieldAdmission {
  private static final int REQUIRED_IDENTIFIER_COUNT = 1;

  private BareFieldAdmission() {
  }

  static void validate(JavaAstAggregate aggregate, CoverageContextIndex contexts, SourceCoverageInventory inventory,
      MemberOccurrencePaths paths) {
    var tokenViews = new HashMap<String, JavaSourceTokens>();
    var unassociated = new ArrayList<SyntaxNode>();
    for (var field : aggregate.nodes()) {
      if (field.syntaxKind() != SyntaxKind.FIELD_ACCESS || field.sourceKind() != JavaSourceKind.IDENTIFIER) {
        continue;
      }
      var written = aggregate.writtenSourceAssociation(field.nodeId());
      if (written.isEmpty()) {
        unassociated.add(field);
      } else {
        var owner = written.orElseThrow();
        var original = contexts.at(SourceContext.Partition.TREE, field.sourceFileKey(), owner.ownerPath());
        if (original.size() != REQUIRED_IDENTIFIER_COUNT || !identifier(original.getFirst())
            || !original.getFirst().origins().equals(owner.origin().stream().toList()) || !paths.matches(field, owner.ownerPath())
            || !matchesIdentifier(field, original.getFirst(), tokens(field, inventory, tokenViews))) {
          throw new IllegalArgumentException("A bare field must match its original parsed identifier");
        }
      }
    }
    if (unassociated.isEmpty()) {
      return;
    }
    var byFile = inventory.contexts().stream().filter(BareFieldAdmission::identifier)
        .filter(context -> MemberSelectorTokens.expressionSelection(context.address().ownerPath()))
        .collect(Collectors.groupingBy(context -> context.address().sourceFileKey()));
    for (var field : unassociated) {
      var candidates = byFile.getOrDefault(field.sourceFileKey(), List.of()).stream()
          .filter(context -> field.origin()
              .map(range -> context.origins().stream().anyMatch(extent -> extent.startOffset() == range.startOffset())).orElse(true))
          .filter(context -> paths.matches(field, context.address().ownerPath()));
      var matches = candidates.filter(context -> matchesIdentifier(field, context, tokens(field, inventory, tokenViews))).count();
      if (matches != REQUIRED_IDENTIFIER_COUNT) {
        throw new IllegalArgumentException("An unassociated bare field must match its original identifier in its grammatical slot");
      }
    }
  }

  static boolean matchesIdentifier(SyntaxNode field, SourceContext original, JavaSourceTokens tokens) {
    var extent = original.origins().stream().findFirst();
    var name = field.memberName().orElseThrow();
    var resource = original.address().ownerPath().lastStep().filter(step -> step.role() == SourceOwnerPath.Role.RESOURCE).isPresent();
    var written = extent.flatMap(
        span -> tokens.atOrAfter(span.startOffset()).filter(MemberSelectorTokens::isIdentifier).filter(token -> token.occupies(span)
            || (resource && MemberSelectorTokens.bareResourceIdentifier(tokens, span, token.meaning()).isPresent())));
    return MemberSelectorTokens.expressionSelection(original.address().ownerPath())
        && name.spelling().equals(written.map(JavaSourceTokens.Token::meaning).or(original::unlocatedIdentifierSpelling))
        && field.origin().filter(range -> written.filter(token -> token.occupies(range)).isEmpty()).isEmpty();
  }

  private static boolean identifier(SourceContext context) {
    return context.address().partition() == SourceContext.Partition.TREE
        && context.feature().filter(feature -> JavaSourceKind.IDENTIFIER.name().equals(feature.identifier())).isPresent();
  }

  private static JavaSourceTokens tokens(SyntaxNode field, SourceCoverageInventory inventory, Map<String, JavaSourceTokens> tokenViews) {
    return tokenViews.computeIfAbsent(field.sourceFileKey(), key -> JavaSourceTokens.capture(inventory.snapshot().sourceFiles().stream()
        .filter(source -> source.sourceFileKey().equals(key)).findFirst().orElseThrow().content()));
  }
}
