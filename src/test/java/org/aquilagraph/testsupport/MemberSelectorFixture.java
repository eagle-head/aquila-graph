package org.aquilagraph.testsupport;

import java.util.Optional;
import org.aquilagraph.frontend.internal.JavaCoverageTestSupport;
import org.aquilagraph.source.admission.AstProductionAdmission;
import org.aquilagraph.source.api.AstOutcome;
import org.aquilagraph.source.api.AstResult;
import org.aquilagraph.source.api.MemberNameEvidence;
import org.aquilagraph.source.api.SourceContext;
import org.aquilagraph.source.api.SourceCoverageInventory;
import org.aquilagraph.source.api.SyntaxNode;
import org.aquilagraph.source.api.SyntaxRole;
import org.aquilagraph.source.internal.SourceValueCapture;

/** Withholds a projected terminal while independently controlling the original range. */
public final class MemberSelectorFixture {
  private MemberSelectorFixture() {}

  public static AstOutcome withoutProjectedName(AstResult result, SyntaxNode owner, boolean retainParsedRange) {
    var without = SyntaxNode.source(owner.sourceFileKey(), owner.structuralPath(), owner.sourceKind(), owner.syntaxKind(), owner.type(),
        owner.value(), owner.children().stream().filter(child -> child.role() != SyntaxRole.MEMBER_NAME).toList(), owner.semanticReference(), owner.origin().orElseThrow());
    var aggregate = CopiedSourceTree.replacing(result, owner, without);
    var captured = JavaCoverageTestSupport.capture(SourceValueCapture.capture(result), result.profile());
    var inventory = captured.inventory();
    if (!retainParsedRange) {
      var address = result.aggregate().writtenSourceAssociation(owner.nodeId()).orElseThrow();
      var contexts = inventory.contexts().stream().map(context -> {
        if (context.memberName().isEmpty() || !context.address().sourceFileKey().equals(address.sourceFileKey())
            || !context.address().ownerPath().equals(address.ownerPath())) {
          return context;
        }
        var unlocated = new MemberNameEvidence(context.memberName().orElseThrow().spelling(), Optional.empty());
        return new SourceContext(context.address(), context.feature(), context.origins(), context.writtenValue(), context.requiresAttribution(),
            context.declarationName(), Optional.of(unlocated));
      }).toList();
      inventory = new SourceCoverageInventory(inventory.snapshot(), inventory.release(), inventory.contractIdentity(), contexts, inventory.writtenExpressions());
    }
    var input = captured.withInventoryFacts(inventory, result.program(), Optional.of(aggregate));
    return AstProductionAdmission.outcome(input, result.profile(), result.identity().semanticProductionRevision());
  }
}
