package org.aquilagraph.source.admission;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.OptionalInt;

/**
 * Unicode translation of a complete captured file for producer and admission checks. Physical offsets index the captured UTF-16 text.
 * Translated offsets index {@link #text()} after eligible Unicode escapes are interpreted.
 */
public final class JavaTranslatedSource {
  private static final int UNICODE_ESCAPE_DIGITS = 4;
  private final String translatedText;
  private final List<Integer> starts;
  private final List<Integer> ends;
  private final int rawLength;
  private final boolean malformedEscape;

  private JavaTranslatedSource(String text, List<Integer> starts, List<Integer> ends, int rawLength, boolean malformedEscape) {
    translatedText = text;
    this.starts = List.copyOf(starts);
    this.ends = List.copyOf(ends);
    this.rawLength = rawLength;
    this.malformedEscape = malformedEscape;
  }

  /**
   * Translates Unicode escapes in their original lexical context.
   *
   * @param source
   *          complete captured input
   * @return translated view
   */
  public static JavaTranslatedSource capture(String source) {
    return capture(source, false);
  }

  boolean hasMalformedEscape() {
    return malformedEscape;
  }

  static JavaTranslatedSource capture(String source, boolean recover) {
    Objects.requireNonNull(source, "source");
    var text = new StringBuilder(source.length());
    var starts = new ArrayList<Integer>();
    var ends = new ArrayList<Integer>();
    var index = 0;
    var previousWasEscape = false;
    var malformed = false;
    var trailingBackslashes = 0;
    while (index < source.length()) {
      var end = index + 1;
      var character = source.charAt(index);
      var escaped = false;
      if (character == '\\' && (previousWasEscape || trailingBackslashes % 2 == 0) && end < source.length() && source.charAt(end) == 'u') {
        var hex = end;
        while (hex < source.length() && source.charAt(hex) == 'u') {
          hex++;
        }
        var cursor = hex;
        var value = 0;
        while (cursor < source.length() && cursor - hex < UNICODE_ESCAPE_DIGITS) {
          var digit = Character.digit(source.charAt(cursor), 16);
          if (digit < 0 || (!recover && source.charAt(cursor) > 127)) {
            break;
          }
          value = value * 16 + digit;
          cursor++;
        }
        if (cursor - hex == UNICODE_ESCAPE_DIGITS) {
          character = (char) value;
          end = cursor;
          escaped = true;
        } else {
          malformed = true;
          if (recover) {
            // Javac advances the preceding translated character's end across the skipped escape before resuming.
            if (!ends.isEmpty()) {
              ends.set(ends.size() - 1, cursor);
            }
            index = cursor;
            continue;
          }
        }
      }
      text.append(character);
      starts.add(index);
      ends.add(end);
      trailingBackslashes = character == '\\' ? trailingBackslashes + 1 : 0;
      previousWasEscape = escaped;
      index = end;
    }
    return new JavaTranslatedSource(text.toString(), starts, ends, source.length(), malformed);
  }

  /**
   * Returns the translated characters.
   *
   * @return translated file text
   */
  public String text() {
    return translatedText;
  }

  /**
   * Maps a translated character to its physical start.
   *
   * @param index
   *          translated character offset
   * @return inclusive physical offset
   * @throws IndexOutOfBoundsException
   *           if the offset does not identify a translated character
   */
  public int rawStart(int index) {
    return starts.get(index);
  }

  /**
   * Maps a translated character boundary to its physical end.
   *
   * @param exclusiveIndex
   *          exclusive translated end after at least one character
   * @return exclusive physical offset
   * @throws IndexOutOfBoundsException
   *           if the supplied boundary does not follow a translated character
   */
  public int rawEnd(int exclusiveIndex) {
    return ends.get(exclusiveIndex - 1);
  }

  /**
   * Maps exact physical boundaries, excluding interior escape and surrogate positions.
   *
   * @param rawOffset
   *          physical UTF-16 offset
   * @return translated boundary, if exact
   */
  public OptionalInt translatedOffset(long rawOffset) {
    if (rawOffset == rawLength) {
      return OptionalInt.of(translatedText.length());
    }
    if (rawOffset < 0 || rawOffset > rawLength) {
      return OptionalInt.empty();
    }
    var index = Collections.binarySearch(starts, Math.toIntExact(rawOffset));
    if (index < 0 || (index > 0 && Character.isHighSurrogate(translatedText.charAt(index - 1))
        && Character.isLowSurrogate(translatedText.charAt(index)))) {
      return OptionalInt.empty();
    }
    return OptionalInt.of(index);
  }

  /**
   * Scans an identifier beginning at the translated offset.
   *
   * @param start
   *          nonnegative translated starting offset
   * @return exclusive translated end if the first code point starts an identifier, or empty at end of input
   * @throws IndexOutOfBoundsException
   *           if the starting offset is negative
   */
  public OptionalInt identifierEnd(int start) {
    if (start >= translatedText.length() || !Character.isJavaIdentifierStart(translatedText.codePointAt(start))) {
      return OptionalInt.empty();
    }
    var index = start + Character.charCount(translatedText.codePointAt(start));
    while (index < translatedText.length() && Character.isJavaIdentifierPart(translatedText.codePointAt(index))) {
      index += Character.charCount(translatedText.codePointAt(index));
    }
    return OptionalInt.of(index);
  }

  /**
   * Matches the complete interval, allowing trivia before, between and after the expected punctuation.
   *
   * @param leftEnd
   *          physical end of preceding token
   * @param punctuation
   *          expected punctuation
   * @param rightStart
   *          physical start of following token
   * @return whether the interval matches
   */
  public boolean separatedBy(long leftEnd, String punctuation, long rightStart) {
    var start = translatedOffset(leftEnd);
    var end = translatedOffset(rightStart);
    if (start.isEmpty() || end.isEmpty() || start.orElseThrow() > end.orElseThrow()) {
      return false;
    }
    var limit = end.orElseThrow();
    var cursor = start.orElseThrow();
    for (var index = 0; index < punctuation.length(); index++) {
      cursor = triviaEnd(cursor, limit).orElse(limit);
      if (cursor == limit || translatedText.charAt(cursor) != punctuation.charAt(index)) {
        return false;
      }
      cursor++;
    }
    return triviaEnd(cursor, limit).orElse(-1) == limit;
  }

  /**
   * Skips complete lexical trivia within a translated interval.
   *
   * @param start
   *          inclusive offset in the translated text
   * @param end
   *          exclusive translated limit at or after the starting offset and within the text
   * @return offset of the first significant character or the limit, empty if a block comment continues beyond the limit
   */
  public OptionalInt triviaEnd(int start, int end) {
    var index = start;
    while (index < end) {
      var character = translatedText.charAt(index);
      if (character == ' ' || character == '\t' || character == '\f' || character == '\r' || character == '\n') {
        index++;
      } else if (index + 1 < end && translatedText.startsWith("//", index)) {
        index += 2;
        while (index < end && translatedText.charAt(index) != '\n' && translatedText.charAt(index) != '\r') {
          index++;
        }
      } else if (index + 1 < end && translatedText.startsWith("/*", index)) {
        var close = translatedText.indexOf("*/", index + 2);
        if (close < 0 || close + 2 > end) {
          return OptionalInt.empty();
        }
        index = close + 2;
      } else {
        break;
      }
    }
    return OptionalInt.of(index);
  }
}
