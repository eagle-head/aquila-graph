package org.aquilagraph.source.admission;

import java.util.List;
import java.util.Optional;
import org.aquilagraph.identity.api.SourceSpan;
import org.aquilagraph.source.api.SyntaxRole;
import org.aquilagraph.source.admission.JavaSourceTokens.Token;

/** Locates an identifier within the grammatical header of an original parsed declaration. */
public final class DeclarationNameTokens {
  private static final String ANNOTATION_PREFIX = "@";

  private DeclarationNameTokens() {
  }

  /**
   * Selects the name token in a method, constructor or explicit formal parameter.
   *
   * @param tokens
   *          captured translated tokens with original offsets
   * @param range
   *          original range of the parsed declaration
   * @param role
   *          grammatical name slot
   * @param anchor
   *          parsed declared type of a formal, or body of a possible compact constructor
   * @param spelling
   *          independently reported identifier
   * @return original physical token range when the slot agrees
   */
  public static Optional<SourceSpan> locate(JavaSourceTokens tokens, SourceSpan range, SyntaxRole role, Optional<SourceSpan> anchor,
      String spelling) {
    return identifier(tokens, range, role, anchor).filter(token -> token.meaning().equals(spelling))
        .map(token -> new SourceSpan(range.sourceFileKey(), token.start(), token.end()));
  }

  static Optional<Token> identifier(JavaSourceTokens tokens, SourceSpan range, SyntaxRole role, Optional<SourceSpan> anchor) {
    var all = tokens.all();
    var start = tokens.firstIndexStartingAtOrAfter(range.startOffset());
    var end = tokens.firstIndexStartingAtOrAfter(range.endOffsetExclusive());
    if (end > start && all.get(end - 1).end() > range.endOffsetExclusive()) {
      return Optional.empty();
    }
    var header = all.subList(start, end);
    Token previous = null;
    var parameterIndex = -1;
    boolean trailingDimensions = false;

    var index = 0;
    while (index < header.size()) {
      var token = header.get(index);
      if (ANNOTATION_PREFIX.equals(token.value())) {
        var last = annotationEnd(tokens, header, index);
        if (last == header.size()) {
          return Optional.empty();
        }
        index = last + 1;
        continue;
      }
      index++;
      if (role == SyntaxRole.EXECUTABLE_NAME) {
        if (token.isOpeningParenthesis()
            || ("{".equals(token.value()) && anchor.filter(body -> body.startOffset() == token.start()).isPresent())) {
          return Optional.ofNullable(previous).filter(candidate -> candidate.kind() == JavaSourceTokens.Kind.IDENTIFIER);
        }
        if (";".equals(token.value()) || "=".equals(token.value()) || "{".equals(token.value())) {
          return Optional.empty();
        }
      } else if (token.kind() == JavaSourceTokens.Kind.IDENTIFIER) {
        parameterIndex = previous == null ? -1 : index - 1;
        trailingDimensions = false;
      } else if ("[".equals(token.value()) && index < header.size() && "]".equals(header.get(index).value())) {
        index++;
        trailingDimensions = true;
      } else {
        parameterIndex = -1;
      }
      previous = token;
    }
    if (role != SyntaxRole.PARAMETER_NAME || parameterIndex < 0 || anchor.isEmpty()) {
      return Optional.empty();
    }
    var parameter = header.get(parameterIndex);
    var type = anchor.orElseThrow();
    if (type.startOffset() >= parameter.start()
        || (type.endOffsetExclusive() > parameter.start() && !(trailingDimensions && type.endOffsetExclusive() > parameter.end()))) {
      return Optional.empty();
    }
    return Optional.of(parameter);
  }

  private static int annotationEnd(JavaSourceTokens tokens, List<Token> header, int start) {
    var index = start + 1;
    if (index >= header.size() || header.get(index).kind() != JavaSourceTokens.Kind.IDENTIFIER) {
      return header.size();
    }
    while (index + 2 < header.size() && ".".equals(header.get(index + 1).value())
        && header.get(index + 2).kind() == JavaSourceTokens.Kind.IDENTIFIER) {
      index += 2;
    }
    if (index + 1 < header.size() && header.get(index + 1).isOpeningParenthesis()) {
      var closing = tokens.closingParenthesis(header.get(index + 1));
      if (closing.isEmpty() || closing.orElseThrow().end() > header.getLast().end()) {
        return header.size();
      }
      return tokens.firstIndexStartingAtOrAfter(closing.orElseThrow().start())
          - tokens.firstIndexStartingAtOrAfter(header.getFirst().start());
    }
    return index;
  }
}
