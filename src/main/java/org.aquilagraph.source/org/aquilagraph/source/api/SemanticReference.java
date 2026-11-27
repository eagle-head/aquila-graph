package org.aquilagraph.source.api;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Compiler-derived reference from syntax to a Java symbol or type.
 *
 * @param referenceKind
 *          referenced symbol category
 * @param status
 *          resolution outcome
 * @param symbolKey
 *          optional stable symbol identifier
 * @param typeName
 *          optional compiler-reported type
 * @param typeAlternativeNames
 *          compiler-reported alternatives of a union type, or the single declared type
 * @param assignableToTypeNames
 *          compiler-reported type and its transitive supertypes
 * @param declarationIdentity
 *          copied canonical type target under the module-qualified policy
 */
public record SemanticReference(ReferenceKind referenceKind, ResolutionStatus status, Optional<String> symbolKey, Optional<String> typeName,
    List<String> typeAlternativeNames, List<String> assignableToTypeNames, Optional<JavaTypeDeclarationIdentity> declarationIdentity) {
  /** Validates resolution consistency and optional semantic attributes. */
  public SemanticReference {
    Objects.requireNonNull(referenceKind, "referenceKind");
    Objects.requireNonNull(status, "status");
    Objects.requireNonNull(symbolKey, "symbolKey");
    Objects.requireNonNull(typeName, "typeName");
    Objects.requireNonNull(declarationIdentity, "declarationIdentity");
    if (declarationIdentity.isPresent() && (referenceKind != ReferenceKind.TYPE
        || !symbolKey.equals(declarationIdentity.map(JavaTypeDeclarationIdentity::declarationKey)))) {
      throw new IllegalArgumentException("A typed target must agree with its TYPE reference declaration key");
    }
    typeAlternativeNames = List.copyOf(Objects.requireNonNull(typeAlternativeNames, "typeAlternativeNames"));
    assignableToTypeNames = List.copyOf(Objects.requireNonNull(assignableToTypeNames, "assignableToTypeNames"));
    symbolKey.ifPresent(key -> {
      if (key.isBlank()) {
        throw new IllegalArgumentException("A semantic reference identity cannot be blank");
      }
    });
    if (status == ResolutionStatus.RESOLVED && symbolKey.isEmpty()) {
      throw new IllegalArgumentException("A resolved semantic reference requires a declaration identity");
    }
    if (typeName.isEmpty() && (!typeAlternativeNames.isEmpty() || !assignableToTypeNames.isEmpty())) {
      throw new IllegalArgumentException("Type alternatives and assignability require a compiler-reported type");
    }
  }

  /**
   * Reads the simple method name when the selected key carries an executable signature. A declaration owner may itself include an enclosing
   * method's signature.
   *
   * @return the interpreted method name, or empty for an opaque key or a reference without a resolved method
   */
  public Optional<String> resolvedMethodName() {
    if (referenceKind != ReferenceKind.METHOD || status != ResolutionStatus.RESOLVED) {
      return Optional.empty();
    }
    var key = symbolKey.orElseThrow();
    var ownerEnd = key.lastIndexOf('#');
    var parameters = key.indexOf('(', ownerEnd + 1);
    if (ownerEnd <= 0 || parameters <= ownerEnd + 1 || !key.endsWith(")")) {
      return Optional.empty();
    }
    var name = key.substring(ownerEnd + 1, parameters);
    return SyntaxValueSupport.isWrittenIdentifier(name) ? Optional.of(name) : Optional.empty();
  }
}
