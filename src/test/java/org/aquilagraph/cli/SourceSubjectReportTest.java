package org.aquilagraph.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.aquilagraph.cli.NativeReportAssertions.assertNativeReport;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;
import org.aquilagraph.frontend.internal.JavaCoverageTestSupport;
import org.aquilagraph.source.admission.AstProductionAdmission;
import org.aquilagraph.source.admission.AstValueAdmission;
import org.aquilagraph.source.admission.CopiedAstValues;
import org.aquilagraph.source.admission.SyntaxAnalysisInput;
import org.aquilagraph.source.api.AstCompletion;
import org.aquilagraph.source.api.AstProfile;
import org.aquilagraph.source.api.DeclarationMemberOrder;
import org.aquilagraph.source.api.InvocationName;
import org.aquilagraph.source.api.SourceQualificationReason;
import org.aquilagraph.source.api.SyntaxKind;
import org.aquilagraph.source.internal.SourceValueCapture;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SourceSubjectReportTest {
  @TempDir Path directory;

  @Test
  void givenMissingMethodIdentifier_whenCommandAnalyzesSource_thenIncompleteExitIdentifiesTheCallInItsFile() throws IOException {
    // Arrange
    Files.writeString(directory.resolve("Example.java"), "class Example { void run() { this.(); known(); } void known() {} }");
    var command = new AnalyzeCommand(CliTestFixtures.service(CliTestFixtures.runner(), CliTestFixtures.repositoriesMustNotOpen()));
    var streams = new CliStreams();

    // Act
    var invocation = new CommandRunner(command).run(new String[] {directory.toString()}, CommandDestination.printStream(streams.output()),
        CommandDestination.printStream(streams.error()));
    var run = assertInstanceOf(AnalyzeCommandOutcome.Executed.class, invocation.outcome()).execution().run();
    var ast = run.representation().ast().result().orElseThrow();

    // Assert
    assertEquals(CommandExitPolicy.EXIT_INCOMPLETE, invocation.exitCode());
    assertEquals(AstProfile.JAVA_SOURCE_BOUNDED, ast.profile());
    assertEquals(AstCompletion.INCOMPLETE, ast.completion());
    var calls = ast.aggregate().nodes().stream().filter(node -> node.syntaxKind() == SyntaxKind.INVOCATION
        && node.invocationName() == InvocationName.Unknown.INSTANCE).toList();
    assertEquals(1, calls.size());
    var call = calls.getFirst();
    var expected = List.of("Qualification: SOURCE STRUCTURAL_COVERAGE_GAP", "  Profile: \"java-source-bounded/5\"",
        "  Role: SOURCE_FORM", "  Subject: \"" + call.nodeId() + "\"", "  Subject kind: NODE",
        "  Subject source file: \"" + call.sourceFileKey() + "\"");
    assertTrue(Collections.indexOfSubList(streams.errorLines(), expected) >= 0, streams::errorText);
    assertTrue(streams.outputLines().contains("AST: INCOMPLETE"));
  }

  @Test
  void givenAnnotatedSharedDeclarationsAcrossUnits_whenCommandRuns_thenNativeEvidenceAndIncompleteExitRemainFaithful()
      throws IOException {
    // Arrange
    Files.writeString(directory.resolve("Fields.java"), """
        interface Fields {
          @Deprecated int first = 1, second = 2;
          static int read() { @Deprecated int left = 1, right = 2; return left + right; }
        }
        """);
    Files.writeString(directory.resolve("Neighbor.java"), "interface Neighbor { static int read() { return Fields.first; } }");
    var command = new AnalyzeCommand(CliTestFixtures.service(CliTestFixtures.runner(), CliTestFixtures.repositoriesMustNotOpen()));
    var streams = new CliStreams();

    // Act
    var invocation = new CommandRunner(command).run(new String[] {directory.toString(), "--persist"},
        CommandDestination.printStream(streams.output()), CommandDestination.printStream(streams.error()));
    var execution = assertInstanceOf(AnalyzeCommandOutcome.Executed.class, invocation.outcome()).execution();
    var run = execution.run();
    var report = CliTestFixtures.report(run);

    // Assert
    assertEquals(CommandExitPolicy.EXIT_INCOMPLETE, invocation.exitCode());
    var ast = run.representation().ast();
    assertEquals(AstCompletion.INCOMPLETE, ast.completion());
    assertEquals(List.of("Fields.java", "Neighbor.java"), ast.result().orElseThrow().snapshot().sourceFiles().stream()
        .map(source -> source.canonicalRelativePath()).toList());
    assertFalse(ast.diagnostics().isEmpty());
    var sourceEvents = report.diagnostics().stream().filter(event -> event.owner() instanceof ReportDiagnostic.Owner.Source).toList();
    assertEquals(IntStream.range(0, ast.diagnostics().size()).boxed().toList(),
        sourceEvents.stream().map(ReportDiagnostic::nativePosition).toList());
    assertEquals(ast.diagnostics().stream().map(diagnostic -> diagnostic.diagnosticKey()).toList(),
        sourceEvents.stream().map(event -> event.value().key()).toList());
    assertTrue(sourceEvents.stream().flatMap(event -> event.value().origins().stream())
        .anyMatch(origin -> origin.relativePath().equals(Optional.of("Fields.java"))));
    assertTrue(streams.outputLines().contains("Completion: PARTIAL"));
    assertTrue(streams.outputLines().contains("Repository: NOT_ELIGIBLE"));
    assertTrue(streams.outputLines().contains("Publication intent: SAVE_COMPLETED"));
    assertNativeReport(run, streams);
  }

  @Test
  void givenReconciledCopiedMemberContradiction_whenActualSourceOutcomeIsProjected_thenContextsAndFactIdentitiesRemainDetachedAndQualified()
      throws IOException {
    // Arrange
    var original = CliTestFixtures.produce("class First {} class Second { int first; void value() {} int second; }").result().orElseThrow();
    var copied = SourceValueCapture.capture(original.aggregate());
    var orders = copied.memberOrders().stream().map(order -> order.ownerTypeKey().equals("type:Second")
        ? new DeclarationMemberOrder(order.sourceFileKey(), order.ownerTypeKey(), order.members().stream().map(member ->
            member.declarationKey().equals("type:Second#field:first")
                ? new DeclarationMemberOrder.Member(member.declarationKey(), member.kind(), "FIELD:altered", member.provenance(), member.writtenOrdinal())
                : member).toList(), Optional.empty()) : order).toList();
    var aggregate = AstValueAdmission.admit(new CopiedAstValues(copied.snapshot(), copied.sources(), copied.bodies(), orders,
        copied.associations(), copied.declarationTypes(), copied.scopes()));
    var input = new SyntaxAnalysisInput(original.snapshot(), original.environment(), original.program(), Optional.of(original.aggregate()),
        original.diagnostics(), original.coverage());
    var reconciled = JavaCoverageTestSupport.capture(input, original.profile()).withFacts(input.program(), Optional.of(aggregate));
    var ast = AstProductionAdmission.outcome(reconciled, original.profile(), original.identity().semanticProductionRevision());
    var run = CliTestFixtures.analyze(ast);

    // Act
    var report = CliTestFixtures.report(run);
    var prepared = CliTestFixtures.prepared(new AnalyzeCommandOutcome.Executed(CliTestFixtures.withoutRepositoryRequest(run)));

    // Assert
    assertEquals(AstCompletion.INCOMPLETE, ast.completion());
    assertEquals(ast.completion(), report.analysis().sourceState());
    var subjects = report.qualifications().stream().filter(ReportQualification.Source.class::isInstance)
        .map(ReportQualification.Source.class::cast).map(ReportQualification.Source::subject).toList();
    var facts = subjects.stream().filter(ReportQualification.Subject.Fact.class::isInstance)
        .map(ReportQualification.Subject.Fact.class::cast).toList();
    var contexts = subjects.stream().filter(ReportQualification.Subject.Context.class::isInstance)
        .map(ReportQualification.Subject.Context.class::cast).toList();
    assertFalse(facts.isEmpty());
    assertFalse(contexts.isEmpty());
    var nativeFacts = ast.qualification().reasons().stream()
        .filter(reason -> reason.subject() instanceof SourceQualificationReason.Fact)
        .map(reason -> ((SourceQualificationReason.Fact) reason.subject()).reference()).toList();
    assertEquals(nativeFacts.stream().map(fact -> fact.identity()).toList(), facts.stream().map(ReportQualification.Subject.Fact::identity).toList());
    assertEquals(nativeFacts.stream().map(fact -> fact.kind()).toList(), facts.stream().map(ReportQualification.Subject.Fact::kind).toList());
    assertEquals(nativeFacts.stream().map(fact -> fact.sourceFileKey()).toList(), facts.stream().map(ReportQualification.Subject.Fact::sourceFileKey).toList());
    assertEquals(nativeFacts.stream().map(fact -> fact.origin()).toList(), facts.stream().map(ReportQualification.Subject.Fact::origin).toList());
    assertTrue(facts.stream().anyMatch(fact -> fact.origin().isEmpty()));
    assertTrue(prepared.error().lines().anyMatch(line -> line.equals("  Subject kind: FACT")));
    assertTrue(prepared.error().lines().anyMatch(line -> line.equals("  Subject fact origin: unavailable")));
    assertTrue(prepared.error().lines().anyMatch(line -> line.startsWith("  Subject owner step: TYPE_DECLARATION 1")));
    assertTrue(contexts.stream().allMatch(context -> !context.address().ownerPath().steps().isEmpty()));
  }

}
