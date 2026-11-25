package org.aquilagraph.testsupport;

import java.util.Optional;
import org.aquilagraph.frontend.internal.JavaCoverageTestSupport;
import org.aquilagraph.identity.api.SourceSpan;
import org.aquilagraph.source.admission.AstProductionAdmission;
import org.aquilagraph.source.api.AstOutcome;
import org.aquilagraph.source.api.AstResult;
import org.aquilagraph.source.api.DeclarationNameEvidence;
import org.aquilagraph.source.api.SourceContext;
import org.aquilagraph.source.api.SyntaxRole;
import org.aquilagraph.source.api.SourceCoverageInventory;
import org.aquilagraph.source.api.SyntaxNode;
import org.aquilagraph.source.api.SyntaxValue.ExecutableDeclaration;
import org.aquilagraph.source.api.SyntaxValue.ExecutableDeclaration.ExecutableKind;
import org.aquilagraph.source.internal.SourceValueCapture;

/** Supplies independently controlled projection and original spelling for a formal owner. */
public final class DeclarationNameFixture {
  private DeclarationNameFixture() {}

  public enum SpellingEvidence { PARSED_SLOT, WRITTEN_GETTER, UNAVAILABLE }

  public static AstOutcome missingProjection(AstResult result, SyntaxNode owner, SpellingEvidence remaining) {
    var slot = owner.declarationName().orElseThrow();
    var replacement = SyntaxNode.source(owner.sourceFileKey(), owner.structuralPath(), owner.sourceKind(), owner.syntaxKind(),
        owner.type(), owner.value(),
        owner.children().stream().filter(child -> child.role() != slot.role()).toList(), owner.semanticReference(),
        owner.origin().orElseThrow());
    var copy = CopiedSourceTree.replacing(result, owner, replacement);
    var captured = JavaCoverageTestSupport.capture(SourceValueCapture.capture(result), result.profile());
    var address = result.aggregate().writtenSourceAssociation(owner.nodeId()).orElseThrow();
    if (remaining == SpellingEvidence.UNAVAILABLE) {
      var getter = slot.role() == SyntaxRole.PARAMETER_NAME ? "VariableTree::VariableTree#getName()" : "MethodTree::MethodTree#getName()";
      captured = captured.withoutWrittenAccessor(new SourceContext.Address(address.sourceFileKey(), SourceContext.Partition.WRITTEN_PROPERTY, address.ownerPath(), getter, 0));
      if (owner.value() instanceof ExecutableDeclaration executable && (executable.kind() == ExecutableKind.CONSTRUCTOR
          || executable.kind() == ExecutableKind.COMPACT_CONSTRUCTOR)) {
        captured = captured.withoutWrittenAccessor(new SourceContext.Address(address.sourceFileKey(), SourceContext.Partition.WRITTEN_PROPERTY,
            address.ownerPath().parent().orElseThrow(), "ClassTree::ClassTree#getSimpleName()", 0));
      }
    }
    var inventory = captured.inventory();
    if (remaining != SpellingEvidence.PARSED_SLOT) {
      var contexts = inventory.contexts().stream().map(context -> context.declarationName().isPresent()
          && context.address().sourceFileKey().equals(address.sourceFileKey()) && context.address().ownerPath().equals(address.ownerPath())
              ? new SourceContext(context.address(), context.feature(), context.origins(), context.writtenValue(), context.requiresAttribution(),
                  Optional.of(new DeclarationNameEvidence(slot.role(), Optional.empty(), Optional.empty()))) : context).toList();
      inventory = new SourceCoverageInventory(inventory.snapshot(), inventory.release(), inventory.contractIdentity(), contexts, inventory.writtenExpressions());
    }
    var input = captured.withInventoryFacts(inventory, result.program(), Optional.of(copy));
    return AstProductionAdmission.outcome(input, result.profile(), result.identity().semanticProductionRevision());
  }

  public static SyntaxNode relocated(SyntaxNode leaf, SourceSpan range) {
    return SyntaxNode.source(leaf.sourceFileKey(), leaf.structuralPath(), leaf.sourceKind(), leaf.syntaxKind(), leaf.type(),
        leaf.value(), leaf.children(), leaf.semanticReference(), range);
  }
}
