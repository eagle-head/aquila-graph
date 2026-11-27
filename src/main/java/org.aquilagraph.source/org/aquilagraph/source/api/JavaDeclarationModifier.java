package org.aquilagraph.source.api;

import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Java declaration modifier reported by the compiler for source and attributed declarations. */
public enum JavaDeclarationModifier {
  /** Public access. */
  PUBLIC,
  /** Protected access. */
  PROTECTED,
  /** Private access. */
  PRIVATE,
  /** Abstract declaration. */
  ABSTRACT,
  /** Default interface method. */
  DEFAULT,
  /** Static declaration. */
  STATIC,
  /** Sealed declaration. */
  SEALED,
  /** Explicitly non-sealed declaration. */
  NON_SEALED,
  /** Final declaration. */
  FINAL,
  /** Transient field. */
  TRANSIENT,
  /** Volatile field. */
  VOLATILE,
  /** Synchronized method. */
  SYNCHRONIZED,
  /** Native method. */
  NATIVE,
  /** Strict floating-point declaration. */
  STRICTFP;

  /**
   * Returns the interpreted Java keyword.
   *
   * @return the grammatical spelling
   */
  public String spelling() {
    return name().toLowerCase(Locale.ROOT).replace('_', '-');
  }

  /**
   * Looks up an exact written Java modifier keyword.
   * 
   * @param spelling
   *          interpreted token
   * @return matching grammatical keyword
   */
  public static Optional<JavaDeclarationModifier> fromSpelling(String spelling) {
    return Optional.ofNullable(KEYWORDS.get(spelling));
  }

  private static final Map<String, JavaDeclarationModifier> KEYWORDS = Arrays.stream(values())
      .collect(Collectors.toUnmodifiableMap(JavaDeclarationModifier::spelling, Function.identity()));
}
