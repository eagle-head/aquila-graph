package org.aquilagraph.source.api;

import java.util.List;

/** Checks selected invocation relationships using only independently copied source values. */
final class InvocationSyntaxValidation {
  private InvocationSyntaxValidation() {
  }

  static void validate(SyntaxNode call, SyntaxValue.Invocation invocation) {
    call.optionalChild(SyntaxRole.METHOD_NAME).ifPresent(leaf -> {
      if (leaf.syntaxKind() != SyntaxKind.METHOD_NAME
          || !leaf.structuralPath().equals(call.structuralPath().child(SyntaxRole.METHOD_NAME, 0))
          || !leaf.sourceFileKey().equals(call.sourceFileKey()) || call.origin().isEmpty()
          || leaf.origin().orElseThrow().startOffset() < call.origin().orElseThrow().startOffset()
          || leaf.origin().orElseThrow().endOffsetExclusive() > call.origin().orElseThrow().endOffsetExclusive()) {
        throw new IllegalArgumentException("A method name must belong to its exact written call and range");
      }
      if (invocation.unlocatedName().isPresent()) {
        throw new IllegalArgumentException("A verified method name cannot coexist with an unlocated spelling");
      }
    });
    var reference = call.semanticReference();
    invocation.semantics().ifPresent(semantics -> {
      if (semantics.selection() == InvocationSelection.ARRAY_CLONE) {
        if (call.invocationName().knownSpelling().filter(name -> !"clone".equals(name)).isPresent()) {
          throw new IllegalArgumentException("The array clone operation requires the clone member name");
        }
        validateArrayClone(call.syntaxKind(), call.type(), semantics, call.children());
      } else if (reference.isEmpty() || reference.orElseThrow()
          .referenceKind() != (semantics.mode() == InvocationMode.CONSTRUCTOR ? ReferenceKind.CONSTRUCTOR : ReferenceKind.METHOD)) {
        throw new IllegalArgumentException("A named invocation requires its matching executable reference");
      } else if (selectsNamedArrayClone(call, reference.orElseThrow())) {
        throw new IllegalArgumentException("A resolved array clone cannot select a named executable declaration");
      }
    });
  }

  private static boolean selectsNamedArrayClone(SyntaxNode call, SemanticReference reference) {
    return reference.status() == ResolutionStatus.RESOLVED
        && call.optionalChild(SyntaxRole.RECEIVER).flatMap(receiver -> receiver.type().knownIdentity())
            .filter(type -> type.category() == JavaTypeCategory.ARRAY).isPresent()
        && (reference.symbolKey().orElseThrow().endsWith("#clone()")
            || call.invocationName().knownSpelling().filter("clone"::equals).isPresent());
  }

  private static void validateArrayClone(SyntaxKind kind, SyntaxType result, InvocationSemantics semantics, List<SyntaxChild> children) {
    if (kind != SyntaxKind.INVOCATION || children.stream().anyMatch(child -> child.role() == SyntaxRole.ARGUMENT)) {
      throw new IllegalArgumentException("Array clone requires an invocation with no arguments");
    }
    var receiver = children.stream().filter(child -> child.role() == SyntaxRole.RECEIVER).findFirst()
        .orElseThrow(() -> new IllegalArgumentException("Array clone requires its written receiver"));
    if (!(receiver.node().type() instanceof SyntaxType.Resolved receiverType)
        || !(receiverType.structure().orElse(null) instanceof JavaTypeStructure.Array) || !receiverType.equals(result)
        || !semantics.qualifyingType().identity().equals(receiverType.identity())) {
      throw new IllegalArgumentException("Array clone requires the same exact resolved array receiver, result, and qualification");
    }
  }
}
