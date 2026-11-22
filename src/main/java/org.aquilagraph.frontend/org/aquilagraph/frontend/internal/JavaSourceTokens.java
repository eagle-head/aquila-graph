package org.aquilagraph.frontend.internal;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Immutable complete-unit lexical view with translated spelling and original UTF-16 offsets. */
final class JavaSourceTokens {
  private static final char CHARACTER_DELIMITER = '\'';
  private static final List<String> COMPOUND_SYMBOLS = List.of(">>>=", "<<=", ">>=", "...", ">>>", "::", "->", "++", "--", "==", "<=", ">=",
      "!=", "&&", "||", "+=", "-=", "*=", "/=", "&=", "|=", "^=", "%=", "<<", ">>");
  private final List<Token> tokens;
  private final Map<Integer, Token> pairedParentheses;
  private final Map<Integer, List<Token>> parenthesizedCommas;
  private final JavaTranslatedSource capturedSource;

  private JavaSourceTokens(List<Token> tokens, JavaTranslatedSource source) {
    this.tokens = List.copyOf(tokens);
    var commas = new HashMap<Integer, List<Token>>();
    pairedParentheses = matchParentheses(tokens, commas);
    commas.replaceAll((start, values) -> List.copyOf(values));
    parenthesizedCommas = Map.copyOf(commas);
    capturedSource = source;
  }

  private static Map<Integer, Token> matchParentheses(List<Token> tokens, Map<Integer, List<Token>> commas) {
    var open = new ArrayDeque<Token>();
    var pairs = new HashMap<Integer, Token>();
    tokens.forEach(token -> {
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

  /** Includes commas in generic types or other unparenthesized constructs at this depth. */
  List<Token> possibleArgumentSeparators(long openingEnd, long listEnd) {
    var candidates = parenthesizedCommas.getOrDefault(Math.toIntExact(openingEnd), List.of());
    return candidates.isEmpty() || candidates.getLast().start() < listEnd
        ? candidates
        : candidates.stream().takeWhile(token -> token.start() < listEnd).toList();
  }

  Optional<Token> closingParenthesis(Token opening) {
    return Optional.ofNullable(pairedParentheses.get(opening.start())).filter(Token::isClosingParenthesis);
  }

  Optional<Token> openingParenthesis(Token closing) {
    return Optional.ofNullable(pairedParentheses.get(closing.start())).filter(Token::isOpeningParenthesis);
  }

  Optional<Token> before(long offset) {
    var index = firstIndexStartingAtOrAfter(offset);
    return index == 0 ? Optional.empty() : Optional.of(tokens.get(index - 1)).filter(token -> token.end() <= offset);
  }

  Optional<Token> atOrAfter(long offset) {
    var index = firstIndexStartingAtOrAfter(offset);
    return index == tokens.size() ? Optional.empty() : Optional.of(tokens.get(index));
  }

  static JavaSourceTokens capture(String source) {
    var decoded = JavaTranslatedSource.capture(source);
    var text = decoded.text();
    var result = new ArrayList<Token>();
    var index = 0;
    while (index < text.length()) {
      index = decoded.triviaEnd(index, text.length()).orElse(text.length());
      if (index == text.length()) {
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
      var spelling = text.substring(start, index);
      var meaning = kind == Kind.IDENTIFIER ? identifierMeaning(spelling) : spelling;
      result.add(new Token(kind, spelling, meaning, decoded.rawStart(start), decoded.rawEnd(index)));
    }
    return new JavaSourceTokens(result, decoded);
  }

  JavaTranslatedSource source() {
    return capturedSource;
  }

  List<Token> all() {
    return tokens;
  }

  int firstIndexStartingAtOrAfter(long offset) {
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

  List<Token> within(long start, long end) {
    return tokens.stream().filter(token -> token.start() >= start && token.end() <= end).toList();
  }

  Optional<Token> closingBrace(long start, long end) {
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

  enum Kind {
    IDENTIFIER, NUMBER, CHARACTER, STRING, TEXT_BLOCK, SYMBOL
  }

  /** Keeps translated spelling and compiler identifier interpretation separate from original offsets. */
  record Token(Kind kind, String value, String meaning, int start, int end) {
    boolean isOpeningParenthesis() {
      return kind == Kind.SYMBOL && "(".equals(value);
    }

    boolean isClosingParenthesis() {
      return kind == Kind.SYMBOL && ")".equals(value);
    }
  }
}
