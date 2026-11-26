package org.aquilagraph.source.admission;

import org.aquilagraph.source.api.MemberNameEvidence;
import org.aquilagraph.source.api.JavaSourceKind;
import org.aquilagraph.source.api.SyntaxRole;
import org.aquilagraph.source.api.SyntaxKind;
import org.aquilagraph.source.api.WrittenSourceAssociation;
import org.aquilagraph.source.api.SyntaxNode;
import java.util.Optional;
import org.aquilagraph.identity.api.SourceSpan;
import org.aquilagraph.source.api.SourceOwnerPath.Role;
import org.aquilagraph.source.api.SourceOwnerPath;
import org.aquilagraph.source.api.SyntaxValue.WrittenIdentifier;

/** Identifies the terminal token using the original select and its immediate qualifier. */
public final class MemberSelectorTokens {
  private MemberSelectorTokens() {
  }

  /**
   * Locates a bare resource identifier when its original compiler extent includes a separator.
   *
   * @param tokens
   *          captured source tokens
   * @param extent
   *          independently captured resource extent
   * @param spelling
   *          interpreted identifier
   * @return the identifier interval when both tokens agree with the captured bounds
   */
  public static Optional<SourceSpan> bareResourceIdentifier(JavaSourceTokens tokens, SourceSpan extent, String spelling) {
    var written = tokens.within(extent.startOffset(), extent.endOffsetExclusive());
    if (written.size() != 2 || !";".equals(written.getLast().value()) || written.getLast().end() != extent.endOffsetExclusive()) {
      return Optional.empty();
    }
    var name = written.getFirst();
    return name.start() == extent.startOffset() && isIdentifier(name) && name.meaning().equals(spelling)
        ? Optional.of(new SourceSpan(extent.sourceFileKey(), name.start(), name.end()))
        : Optional.empty();
  }

  /**
   * Verifies the exact correspondence between a bare field and its separated resource encounter.
   *
   * @param node
   *          projected field
   * @param association
   *          original parsed owner
   * @param tokens
   *          original source tokens
   * @return whether the identifier alone fills this field occurrence
   */
  public static boolean matchesBareResource(SyntaxNode node, WrittenSourceAssociation association, JavaSourceTokens tokens) {
    return node.syntaxKind() == SyntaxKind.FIELD_ACCESS && node.sourceKind() == JavaSourceKind.IDENTIFIER
        && association.nodeKey().equals(node.nodeId()) && association.sourceFileKey().equals(node.sourceFileKey())
        && association.sourceKind() == node.sourceKind() && !node.structuralPath().steps().isEmpty()
        && node.structuralPath().steps().getLast().role() == SyntaxRole.RESOURCE
        && association.ownerPath().lastStep().filter(step -> step.role() == Role.RESOURCE).isPresent()
        && association.origin().flatMap(
            extent -> node.memberName().flatMap(MemberNameEvidence::spelling).flatMap(name -> bareResourceIdentifier(tokens, extent, name)))
            .filter(range -> node.origin().equals(Optional.of(range))).isPresent();
  }

  /**
   * Checks whether a parsed selection occupies an expression position.
   *
   * @param path
   *          original parsed path
   * @return whether the terminal identifier is a grammatical member selection
   */
  public static boolean expressionSelection(SourceOwnerPath path) {
    var roles = path.steps().reversed().stream().map(SourceOwnerPath.Step::role).toList();
    var context = roles.stream().dropWhile(role -> role == Role.TYPE_QUALIFIER).findFirst();
    return context.map(role -> switch (role) {
      case DEFAULT_VALUE, INITIALIZER, CONDITION, UPDATE, ITERABLE, LABEL, GUARD, MONITOR, EXPRESSION, DETAIL, ARGUMENT,
          ENCLOSING_EXPRESSION, DIMENSION, ARRAY_INITIALIZER, ASSIGNED_VARIABLE, LEFT_OPERAND, RIGHT_OPERAND, CONSTANT_EXPRESSION, INDEX,
          YIELDED_VALUE, TRUE_EXPRESSION, FALSE_EXPRESSION, RESOURCE, BODY ->
        true;
      case METHOD_SELECT -> roles.getFirst() == Role.TYPE_QUALIFIER;
      default -> false;
    }).orElse(false);
  }

  /**
   * Locates precisely the identifier following the dot after this qualifier.
   *
   * @param tokens
   *          captured source tokens
   * @param selection
   *          full selection
   * @param qualifier
   *          immediate qualifier
   * @param resource
   *          whether the selected expression is a direct try resource whose compiler range may include its separator
   * @return original terminal token if the boundaries corroborate it
   */
  public static Optional<JavaSourceTokens.Token> terminalIdentifier(JavaSourceTokens tokens, SourceSpan selection, SourceSpan qualifier,
      boolean resource) {
    return observedTerminal(tokens, selection, qualifier, resource).filter(MemberSelectorTokens::isIdentifier);
  }

  static boolean isIdentifier(JavaSourceTokens.Token token) {
    return token.kind() == JavaSourceTokens.Kind.IDENTIFIER && WrittenIdentifier.isIdentifier(token.meaning());
  }

  // A terminal dot is positive evidence that the recovered selection has no written identifier.
  static Optional<JavaSourceTokens.Token> observedTerminal(JavaSourceTokens tokens, SourceSpan selection, SourceSpan qualifier,
      boolean resource) {
    if (!selection.sourceFileKey().equals(qualifier.sourceFileKey()) || selection.startOffset() != qualifier.startOffset()
        || qualifier.length() == 0 || qualifier.endOffsetExclusive() >= selection.endOffsetExclusive()) {
      return Optional.empty();
    }
    var suffix = tokens.within(qualifier.endOffsetExclusive(), selection.endOffsetExclusive());
    if (suffix.isEmpty() || !".".equals(suffix.getFirst().value()) || suffix.getLast().end() != selection.endOffsetExclusive()) {
      return Optional.empty();
    }
    var size = suffix.size();
    if (resource && ";".equals(suffix.getLast().value())) {
      size--;
    }
    return size <= 2 ? Optional.of(suffix.get(size - 1)) : Optional.empty();
  }
}
