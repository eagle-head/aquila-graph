package org.aquilagraph.testsupport;

import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;
import org.aquilagraph.frontend.internal.JavaCoverageTestSupport;
import org.aquilagraph.identity.api.SourceSpan;
import org.aquilagraph.source.admission.AstProductionAdmission;
import org.aquilagraph.source.admission.AstValueAdmission;
import org.aquilagraph.source.admission.CopiedAstValues;
import org.aquilagraph.source.api.AstResult;
import org.aquilagraph.source.api.ChildUseEvidence;
import org.aquilagraph.source.api.ConversionEvidence;
import org.aquilagraph.source.api.InvocationApplicability;
import org.aquilagraph.source.api.InvocationApplicabilityMode;
import org.aquilagraph.source.api.InvocationEvidence;
import org.aquilagraph.source.api.SyntaxNode;
import org.aquilagraph.source.api.SyntaxRole;
import org.aquilagraph.source.api.SyntaxSourceContribution;
import org.aquilagraph.source.api.SyntaxValue;
import org.aquilagraph.source.internal.AstResultAdmission;
import org.aquilagraph.source.internal.SourceValueCapture;

/** Supplies independent lexical and executable evidence for public method-call observations. */
public final class InvocationNameFixture {
  private InvocationNameFixture() {
  }

  public static AstResult withoutNameRange(AstResult result, SourceSpan callRange) {
    var values = SourceValueCapture.capture(result.aggregate());
    var source = values.sources().getFirst();
    var call = source.nodes().stream().filter(node -> node.origin().equals(Optional.of(callRange))).findFirst().orElseThrow();
    var invocation = call.value(SyntaxValue.Invocation.class);
    var replacement = SyntaxNode.source(call.sourceFileKey(), call.structuralPath(), call.sourceKind(), call.syntaxKind(), call.type(),
        new SyntaxValue.Invocation(call.invocationName().knownSpelling(), invocation.form(), invocation.semantics()),
        call.children().stream().filter(child -> child.role() != SyntaxRole.METHOD_NAME).toList(), call.semanticReference(), callRange);
    var aggregate = CopiedSourceTree.replacing(result, call, replacement);
    var input = JavaCoverageTestSupport.capture(SourceValueCapture.capture(result), result.profile()).withFacts(result.program(), Optional.of(aggregate));
    return AstProductionAdmission.outcome(input, result.profile(), result.identity().semanticProductionRevision()).result().orElseThrow();
  }

  /** Models a separately supplied fixed-arity target for a recovered call with identity argument conversions in a single-call statement body. */
  public static AstResult withSelectedInvocation(AstResult recovered, String scope, SyntaxNode call, SyntaxNode selected) {
    var range = call.origin().orElseThrow();
    var selection = selected.value(SyntaxValue.Invocation.class);
    var replacement = SyntaxNode.source(call.sourceFileKey(), call.structuralPath(), call.sourceKind(), call.syntaxKind(), selected.type(),
        new SyntaxValue.Invocation(Optional.empty(), selection.form(), selection.semantics()), call.children(), selected.semanticReference(), range);
    var values = SourceValueCapture.capture(recovered.aggregate());
    var source = values.sources().getFirst();
    var root = CopiedSourceTree.replace(source.root(), call, replacement);
    var nodes = root.descendantsAndSelf();
    var previousReference = call.semanticEdges().getFirst();
    var selectedReference = replacement.semanticEdges().getFirst();
    var edges = source.semanticEdges().stream().map(edge -> edge.equals(previousReference) ? selectedReference : edge).toList();
    var copied = new SyntaxSourceContribution(root.sourceFileKey(), root, nodes, source.structuralEdges(), edges);
    var arguments = call.children(SyntaxRole.ARGUMENT);
    var uses = IntStream.range(0, arguments.size()).mapToObj(position -> {
      var type = arguments.get(position).type().knownIdentity().orElseThrow();
      var conversion = new ConversionEvidence(scope, call.nodeId(), SyntaxRole.ARGUMENT, position, type, type,
          Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());
      return ChildUseEvidence.known(conversion, call.syntaxKind(), call.origin());
    }).toList();
    var applicability = InvocationEvidence.known(new InvocationApplicability(scope, call.nodeId(), InvocationApplicabilityMode.FIXED,
        arguments.size(), Optional.empty(), Optional.empty(), Optional.empty()), call.origin());
    var rootKey = recovered.body(scope).orElseThrow().root().nodeId();
    var bodyRoot = nodes.stream().filter(node -> node.nodeId().equals(rootKey)).findFirst().orElseThrow();
    var bodies = values.bodies().stream().map(body -> body.methodKey().equals(scope)
        ? new CopiedAstValues.Body(scope, bodyRoot, body.origin(), uses, List.of(applicability),
            body.staticAccesses(), body.concatenations(), body.constructors(), body.attributedOccurrences())
        : body).toList();
    var aggregate = AstValueAdmission.admit(new CopiedAstValues(values.snapshot(), List.of(copied), bodies, values.memberOrders(),
        values.associations(), values.declarationTypes(), values.scopes()));
    var input = JavaCoverageTestSupport.capture(SourceValueCapture.capture(recovered), recovered.profile()).withFacts(recovered.program(), Optional.of(aggregate));
    return AstResultAdmission.admit(input, recovered.profile(), recovered.identity().semanticProductionRevision());
  }

}
