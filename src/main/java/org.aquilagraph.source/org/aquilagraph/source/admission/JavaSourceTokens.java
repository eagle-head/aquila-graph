package org.aquilagraph.source.admission;

import org.aquilagraph.identity.api.SourceSpan;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Significant tokens of one captured Java file, in lexical order. Each token retains its physical UTF-16 boundaries and translated
 * spelling. Trivia is available through the underlying {@link JavaTranslatedSource}.
 */
public final class JavaSourceTokens {
  private static final char CHARACTER_DELIMITER = '\'';
  private static final List<String> COMPOUND_SYMBOLS = List.of(">>>=", "<<=", ">>=", "...", ">>>", "::", "->", "++", "--", "==", "<=", ">=",
      "!=", "&&", "||", "+=", "-=", "*=", "/=", "&=", "|=", "^=", "%=", "<<", ">>");
  private final List<Token> tokens;
  private final Map<Integer, Token> pairedParentheses;
  private final Map<Integer, Token> enclosingParentheses;
  private final Map<Integer, List<Token>> parenthesizedCommas;
  private final JavaTranslatedSource capturedSource;
  private final Optional<JavaSourceTokens> recoveredTokens;

  private JavaSourceTokens(List<Token> tokens, JavaTranslatedSource source, Optional<JavaSourceTokens> recovery) {
    this.tokens = List.copyOf(tokens);
    var commas = new HashMap<Integer, List<Token>>();
    var enclosing = new HashMap<Integer, Token>();
    pairedParentheses = matchParentheses(tokens, commas, enclosing);
    enclosingParentheses = Map.copyOf(enclosing);
    commas.replaceAll((start, values) -> List.copyOf(values));
    parenthesizedCommas = Map.copyOf(commas);
    capturedSource = source;
    recoveredTokens = recovery;
  }

  private static Map<Integer, Token> matchParentheses(List<Token> tokens, Map<Integer, List<Token>> commas, Map<Integer, Token> enclosing) {
    var open = new ArrayDeque<Token>();
    var pairs = new HashMap<Integer, Token>();
    tokens.forEach(token -> {
      if (!open.isEmpty()) {
        enclosing.put(token.start(), open.element());
      }
      if (token.isOpeningParenthesis()) {
        open.push(token);
      } else if (token.isClosingParenthesis() && !open.isEmpty()) {
        var opening = open.pop();
        pairs.put(opening.start(), token);
        pairs.put(token.start(), opening);
      } else if (!open.isEmpty() && ",".equals(token.value())) {
        commas.computeIfAbsent(open.element().end(), ignored -> new ArrayList<>()).add(token);
      }
    });
    return Map.copyOf(pairs);
  }

  Optional<Token> enclosingParenthesis(Token token) {
    return Optional.ofNullable(enclosingParentheses.get(token.start()));
  }

  Optional<Token> outermostOpeningSince(Token token, long start) {
    var enclosing = enclosingParenthesis(token);
    var result = Optional.<Token>empty();
    while (enclosing.isPresent() && enclosing.orElseThrow().start() >= start) {
      result = enclosing;
      enclosing = enclosingParenthesis(enclosing.orElseThrow());
    }
    return result;
  }

  /**
   * Selects potential commas in the parenthesized argument list, including generic type separators.
   *
   * @param openingEnd
   *          end of the opening parenthesis
   * @param listEnd
   *          end of the list
   * @return potential separators
   */
  public List<Token> possibleArgumentSeparators(long openingEnd, long listEnd) {
    var candidates = parenthesizedCommas.getOrDefault(Math.toIntExact(openingEnd), List.of());
    return candidates.isEmpty() || candidates.getLast().start() < listEnd
        ? candidates
        : candidates.stream().takeWhile(token -> token.start() < listEnd).toList();
  }

  /**
   * Finds the matching closing parenthesis.
   *
   * @param opening
   *          opening parenthesis from this token view
   * @return matching closing token, empty for an unmatched opening position
   */
  public Optional<Token> closingParenthesis(Token opening) {
    return Optional.ofNullable(pairedParentheses.get(opening.start())).filter(Token::isClosingParenthesis);
  }

  /**
   * Finds the matching opening parenthesis.
   *
   * @param closing
   *          closing parenthesis from this token view
   * @return matching opening token, empty for an unmatched closing position
   */
  public Optional<Token> openingParenthesis(Token closing) {
    return Optional.ofNullable(pairedParentheses.get(closing.start())).filter(Token::isOpeningParenthesis);
  }

  /**
   * Examines the nearest token whose start precedes a physical offset.
   *
   * @param offset
   *          raw UTF-16 offset
   * @return preceding token, empty if the offset falls inside that token or no token starts before the offset
   */
  public Optional<Token> before(long offset) {
    var index = firstIndexStartingAtOrAfter(offset);
    return index == 0 ? Optional.empty() : Optional.of(tokens.get(index - 1)).filter(token -> token.end() <= offset);
  }

  /**
   * Finds the first token starting at or after a physical offset.
   *
   * @param offset
   *          raw UTF-16 offset
   * @return following token, empty when no token starts at or after the offset
   */
  public Optional<Token> atOrAfter(long offset) {
    var index = firstIndexStartingAtOrAfter(offset);
    return index == tokens.size() ? Optional.empty() : Optional.of(tokens.get(index));
  }

  /**
   * Captures the significant tokens of a complete source file.
   *
   * @param source
   *          captured file content
   * @return complete token view
   */
  public static JavaSourceTokens capture(String source) {
    var decoded = JavaTranslatedSource.capture(source);
    var recovered = decoded.hasMalformedEscape() ? Optional.of(captureRecovered(source)) : Optional.<JavaSourceTokens>empty();
    return scan(decoded, 0, decoded.text().length(), recovered);
  }

  private static JavaSourceTokens captureRecovered(String source) {
    var decoded = JavaTranslatedSource.capture(source, true);
    return scan(decoded, 0, decoded.text().length(), Optional.empty());
  }

  Optional<JavaSourceTokens> recovery() {
    return recoveredTokens;
  }

  /**
   * Scans an independently anchored grammatical interval with the original file's Unicode translation and physical offsets. Earlier
   * recovered comment or literal boundaries cannot consume a subsequent parsed declaration.
   *
   * @param extent
   *          original grammatical interval
   * @return complete significant tokens within the interval
   */
  public JavaSourceTokens forParsedRange(SourceSpan extent) {
    var recovered = recoveredTokens.map(view -> view.forParsedRange(extent));
    var next = firstIndexStartingAtOrAfter(extent.startOffset());
    var previous = next == 0 ? Optional.<Token>empty() : Optional.of(tokens.get(next - 1));
    var clippedIdentifier = previous.filter(token -> token.kind() == Kind.IDENTIFIER && token.end() > extent.startOffset()).isPresent();
    var start = capturedSource.translatedOffset(extent.startOffset());
    var end = capturedSource.translatedOffset(extent.endOffsetExclusive());
    if (!clippedIdentifier && start.isPresent() && end.isPresent()) {
      return scan(capturedSource, start.orElseThrow(), end.orElseThrow(), recovered);
    }
    // A clipped boundary cannot start a new token. Complete neighboring tokens retain their original endpoints.
    return new JavaSourceTokens(within(extent.startOffset(), extent.endOffsetExclusive()), capturedSource, recovered);
  }

  private static JavaSourceTokens scan(JavaTranslatedSource decoded, int from, int limit, Optional<JavaSourceTokens> recovered) {
    var text = decoded.text();
    var index = from;
    var result = new ArrayList<Token>();
    while (index < limit) {
      index = decoded.triviaEnd(index, limit).orElse(limit);
      if (index == limit) {
        break;
      }
      var start = index;
      var character = text.charAt(index);
      var identifierEnd = decoded.identifierEnd(index);
      Kind kind;
      if (character == '"' || character == CHARACTER_DELIMITER) {
        kind = character == CHARACTER_DELIMITER ? Kind.CHARACTER : text.startsWith("\"\"\"", index) ? Kind.TEXT_BLOCK : Kind.STRING;
        index = quotedEnd(text, index, kind);
      } else if (identifierEnd.isPresent()) {
        kind = Kind.IDENTIFIER;
        index = identifierEnd.orElseThrow();
      } else if (digit(character) || (character == '.' && index + 1 < text.length() && digit(text.charAt(index + 1)))) {
        kind = Kind.NUMBER;
        index = numberEnd(text, index);
      } else {
        kind = Kind.SYMBOL;
        var symbol = symbol(text, index);
        index += symbol.length();
      }
      if (index > limit) {
        break;
      }
      var spelling = text.substring(start, index);
      var meaning = kind == Kind.IDENTIFIER ? identifierMeaning(spelling) : spelling;
      result.add(new Token(kind, spelling, meaning, decoded.rawStart(start), decoded.rawEnd(index)));
    }
    return new JavaSourceTokens(result, decoded, recovered);
  }

  /**
   * Returns the Unicode translation underlying these tokens.
   *
   * @return translated source
   */
  public JavaTranslatedSource source() {
    return capturedSource;
  }

  /**
   * Returns all significant physical tokens in source order.
   *
   * @return immutable token list
   */
  public List<Token> all() {
    return tokens;
  }

  /**
   * Locates the first token starting at or after a raw offset.
   *
   * @param offset
   *          raw UTF-16 offset
   * @return token index, or the token count at end of file
   */
  public int firstIndexStartingAtOrAfter(long offset) {
    int low = 0;
    int high = tokens.size();
    while (low < high) {
      int middle = low + (high - low) / 2;
      if (tokens.get(middle).start() < offset) {
        low = middle + 1;
      } else {
        high = middle;
      }
    }
    return low;
  }

  /**
   * Selects complete tokens in a physical range.
   *
   * @param start
   *          inclusive start
   * @param end
   *          exclusive end
   * @return tokens in source order
   */
  public List<Token> within(long start, long end) {
    var first = firstIndexStartingAtOrAfter(start);
    var limit = first;
    while (limit < tokens.size() && tokens.get(limit).end() <= end) {
      limit++;
    }
    return tokens.subList(first, limit);
  }

  /**
   * Finds a closing brace ending at the supplied boundary.
   *
   * @param start
   *          inclusive lower bound
   * @param end
   *          exclusive end of the brace
   * @return matching brace
   */
  public Optional<Token> closingBrace(long start, long end) {
    return tokens.stream().filter(token -> token.start() >= start && token.end() == end)
        .filter(token -> token.kind() == Kind.SYMBOL && "}".equals(token.value())).findFirst();
  }

  private static String identifierMeaning(String spelling) {
    return spelling.codePoints().filter(character -> !Character.isIdentifierIgnorable(character))
        .collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append).toString();
  }

  private static String symbol(String text, int index) {
    return COMPOUND_SYMBOLS.stream().filter(value -> text.startsWith(value, index)).findFirst()
        .orElseGet(() -> text.substring(index, index + 1));
  }

  private static int quotedEnd(String text, int start, Kind kind) {
    if (kind == Kind.CHARACTER) {
      return characterEnd(text, start + 1);
    }
    var textBlock = kind == Kind.TEXT_BLOCK;
    var delimiter = textBlock ? "\"\"\"" : "\"";
    var index = start + delimiter.length();
    if (textBlock) {
      while (index < text.length() && " \t\f".indexOf(text.charAt(index)) >= 0) {
        index++;
      }
      if (!atLineEnd(text, index)) {
        return index;
      }
      index = afterLineEnd(text, index);
    }
    var recovery = text.length();
    while (index < text.length()) {
      if (text.startsWith(delimiter, index)) {
        return index + delimiter.length();
      }
      if (atLineEnd(text, index)) {
        if (!textBlock) {
          return index;
        }
        index = afterLineEnd(text, index);
        // An unclosed text block resumes after the first unescaped content line.
        recovery = Math.min(recovery, index);
      } else if (text.charAt(index) == '\\' && index + 1 < text.length()) {
        index++;
        if (!atLineEnd(text, index)) {
          index++;
        } else if (textBlock) {
          index = afterLineEnd(text, index);
        }
      } else {
        index++;
      }
    }
    return recovery;
  }

  private static boolean atLineEnd(String text, int index) {
    return index < text.length() && (text.charAt(index) == '\r' || text.charAt(index) == '\n');
  }

  private static int afterLineEnd(String text, int index) {
    return text.startsWith("\r\n", index) ? index + 2 : index + 1;
  }

  private static int characterEnd(String text, int start) {
    var index = start;
    if (index == text.length() || text.charAt(index) == CHARACTER_DELIMITER) {
      return Math.min(index + 1, text.length());
    }
    var character = text.codePointAt(index);
    if (atLineEnd(text, index) || Character.isSupplementaryCodePoint(character)) {
      return erroneousCharacterEnd(text, index + Character.charCount(character));
    }
    index++;
    if (character == '\\' && index < text.length()) {
      var escape = text.charAt(index);
      if (escape >= '0' && escape <= '7') {
        var limit = Math.min(text.length(), index + (escape <= '3' ? 3 : 2));
        do {
          index++;
        } while (index < limit && text.charAt(index) >= '0' && text.charAt(index) <= '7');
      } else if ("btnfrs'\"\\".indexOf(escape) >= 0) {
        index++;
      } else {
        return erroneousCharacterEnd(text, index);
      }
    }
    return index < text.length() && text.charAt(index) == CHARACTER_DELIMITER ? index + 1 : index;
  }

  private static int erroneousCharacterEnd(String text, int start) {
    var index = start;
    while (index < text.length()) {
      var character = text.charAt(index);
      index++;
      if (character == CHARACTER_DELIMITER) {
        break;
      }
      if (character == '\\' && index < text.length()) {
        index++;
      }
    }
    return index;
  }

  private static int numberEnd(String text, int start) {
    var index = start;
    var hexadecimal = text.startsWith("0x", start) || text.startsWith("0X", start);
    var binary = text.startsWith("0b", start) || text.startsWith("0B", start);
    if (hexadecimal || binary) {
      index += 2;
    }
    while (index < text.length() && (text.charAt(index) == '_' || numericDigit(text.charAt(index), hexadecimal))) {
      index++;
    }
    if (!binary && index < text.length() && text.charAt(index) == '.') {
      index++;
      while (index < text.length() && (text.charAt(index) == '_' || numericDigit(text.charAt(index), hexadecimal))) {
        index++;
      }
    }
    if (!binary && index < text.length() && exponent(text.charAt(index), hexadecimal)) {
      index++;
      if (index < text.length() && (text.charAt(index) == '+' || text.charAt(index) == '-')) {
        index++;
      }
      while (index < text.length() && (text.charAt(index) == '_' || digit(text.charAt(index)))) {
        index++;
      }
    }
    if (index < text.length() && "lLfFdD".indexOf(text.charAt(index)) >= 0) {
      index++;
    }
    return index;
  }

  private static boolean exponent(char character, boolean hexadecimal) {
    return hexadecimal ? character == 'p' || character == 'P' : character == 'e' || character == 'E';
  }

  private static boolean numericDigit(char character, boolean hexadecimal) {
    return digit(character) || (hexadecimal && ((character >= 'a' && character <= 'f') || (character >= 'A' && character <= 'F')));
  }

  private static boolean digit(char character) {
    return character >= '0' && character <= '9';
  }

  /** Lexical categories before grammatical interpretation. */
  public enum Kind {
    /** Identifier-shaped token. */
    IDENTIFIER,
    /** Numeric literal. */
    NUMBER,
    /** Character literal. */
    CHARACTER,
    /** String literal. */
    STRING,
    /** Text block literal. */
    TEXT_BLOCK,
    /** Punctuation or operator. */
    SYMBOL
  }

  /**
   * A significant token in captured source.
   *
   * @param kind
   *          lexical category
   * @param value
   *          translated spelling
   * @param meaning
   *          interpreted spelling with identifier-ignorable characters removed
   * @param start
   *          physical inclusive offset
   * @param end
   *          physical exclusive offset
   */
  public record Token(Kind kind, String value, String meaning, int start, int end) {
    /**
     * Checks the raw offsets of a range within the same captured file.
     *
     * @param range
     *          range in the captured file
     * @return whether both physical bounds match
     */
    public boolean occupies(SourceSpan range) {
      return start == range.startOffset() && end == range.endOffsetExclusive();
    }

    /**
     * Identifies an opening parenthesis.
     *
     * @return whether this token opens a parenthesized list
     */
    public boolean isOpeningParenthesis() {
      return kind == Kind.SYMBOL && "(".equals(value);
    }

    /**
     * Identifies a closing parenthesis.
     *
     * @return whether this token closes a parenthesized list
     */
    public boolean isClosingParenthesis() {
      return kind == Kind.SYMBOL && ")".equals(value);
    }
  }
}
