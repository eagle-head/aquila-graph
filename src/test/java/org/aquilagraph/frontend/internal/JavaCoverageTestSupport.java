package org.aquilagraph.frontend.internal;

import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.Tree.Kind;
import com.sun.source.util.SourcePositions;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import javax.tools.Diagnostic;
import javax.tools.ToolProvider;
import org.aquilagraph.frontend.internal.JavaSourceCoverageReconciler.ReconciledCoverage;
import org.aquilagraph.frontend.internal.JavaTypeKindObserver.ObservedTypeKinds;
import org.aquilagraph.identity.api.InputSnapshot;
import org.aquilagraph.identity.api.CompilerConfiguration;
import org.aquilagraph.identity.api.JavaRelease;
import org.aquilagraph.identity.api.SourceSpan;
import org.aquilagraph.source.admission.CoverageAdmission;
import org.aquilagraph.source.admission.AstProductionAdmission;
import org.aquilagraph.source.admission.SyntaxAnalysisInput;
import org.aquilagraph.source.api.AnalysisDiagnostic;
import org.aquilagraph.source.api.AstProfile;
import org.aquilagraph.source.api.AstResult;
import org.aquilagraph.source.internal.AstResultAdmission;
import org.aquilagraph.source.internal.SourceValueCapture;
import org.aquilagraph.source.api.AttributedCoverageExpectations;
import org.aquilagraph.source.api.DiagnosticEmission;
import org.aquilagraph.source.api.FeatureContextOutcome;
import org.aquilagraph.source.api.JavaAstAggregate;
import org.aquilagraph.source.api.JavaProgram;
import org.aquilagraph.source.api.LanguageFeatureCoverage;
import org.aquilagraph.source.api.LanguageFeatureCoverageResult;
import org.aquilagraph.source.api.LanguageFeatureObservation;
import org.aquilagraph.source.api.LanguageFeatureOccurrence;
import org.aquilagraph.source.api.SourceContext;
import org.aquilagraph.source.api.CoveragePropertyValue;
import org.aquilagraph.source.api.CoveragePropertyValue.State;
import org.aquilagraph.source.api.SourceCoverageInventory;
import org.aquilagraph.source.api.SourceOwnerPath;

/** Supplies altered actual evidence while retaining the independently captured expectation stages. */
public final class JavaCoverageTestSupport {
  private JavaCoverageTestSupport() {
  }

  public static AstResult withUnavailableBody(InputSnapshot snapshot, AstProfile profile, String methodName) throws IOException {
    var configuration = CompilerConfiguration.forRelease(JavaRelease.JAVA_25);
    var policy = JavaTranslationPolicy.forProfile(profile);
    var baseline = new JavaAnalysisPipeline(new AnalysisEnvironmentCapture(new CompilerDependencyCapture())).analyze(snapshot, configuration, policy);
    var sources = new SnapshotSourceCatalog(snapshot);
    try (var session = CompilerSessionAcquisition.open(ToolProvider.getSystemJavaCompiler(), JavaCompilerInvocation.from(configuration), sources)) {
      var compilation = session.analyze(session.parse(), policy);
      var declaration = (ClassTree) compilation.units().getFirst().getTypeDecls().getFirst();
      var missing = declaration.getMembers().stream().filter(MethodTree.class::isInstance).map(MethodTree.class::cast)
          .filter(method -> method.getName().contentEquals(methodName)).findFirst().orElseThrow().getBody();
      var positions = new JavaSourceEvidence(new SourcePositions() {
        @Override public long getStartPosition(CompilationUnitTree unit, Tree tree) {
          return tree == missing ? Diagnostic.NOPOS : compilation.sourceEvidence().rawStart(unit, tree);
        }

        @Override public long getEndPosition(CompilationUnitTree unit, Tree tree) {
          return compilation.sourceEvidence().rawEnd(unit, tree);
        }
      });
      var translated = new JavaProgramTranslator(sources, compilation.semantics(), positions, compilation.treeInventory(), policy)
          .translate(snapshot, compilation.units());
      var input = capture(baseline, profile).withFacts(translated.value().program(), translated.value().aggregate(), translated.emissions());
      return AstResultAdmission.admit(input, profile, policy.semanticRevision());
    }
  }

  static LanguageFeatureCoverageResult emptyResult(LanguageFeatureCoverage coverage, InputSnapshot snapshot) {
    var written = new SourceCoverageInventory(snapshot, coverage.release(), coverage.contractIdentity(), List.of(), Optional.empty());
    return CoverageAdmission.fromEvidence(coverage, written, new AttributedCoverageExpectations(written, List.of()),
        List.of(), List.of(), List.of());
  }

  static LanguageFeatureCoverageResult alteredResult(SyntaxAnalysisInput original, List<LanguageFeatureOccurrence> occurrences,
      List<LanguageFeatureObservation> observations, List<AnalysisDiagnostic> capabilityDiagnostics) {
    var evidence = original.languageFeatureCoverageResult().validationEvidence();
    var outcomes = new ArrayList<FeatureContextOutcome>();
    for (var outcome : evidence.outcomes()) {
      if (outcome.occurrence().isEmpty() || observations.contains(outcome.observation().orElseThrow())
          && occurrences.contains(outcome.occurrence().orElseThrow())) {
        outcomes.add(outcome);
      }
    }
    for (var observation : observations) {
      if (original.languageFeatureCoverageResult().observations().contains(observation)) {
        continue;
      }
      var address = new SourceContext.Address(observation.sourceFileKey(), SourceContext.Partition.TREE, SourceOwnerPath.root(), "extra-tree", outcomes.size());
      outcomes.add(new FeatureContextOutcome(address, Optional.of(new LanguageFeatureOccurrence(observation.sourceFileKey(), observation.classification(), observation.origins())),
          Optional.of(observation), Optional.empty(), new FeatureContextOutcome.Support(FeatureContextOutcome.Mode.NOT_REQUIRED, List.of(), Optional.empty(), Optional.empty(), Optional.empty()), List.of()));
    }
    var events = new ArrayList<DiagnosticEmission>();
    for (var event : evidence.diagnosticEmissions()) {
      if (!original.languageFeatureCoverageResult().isCapabilityDiagnostic(event.diagnostic()) || capabilityDiagnostics.contains(event.diagnostic())) {
        events.add(event.atSlot(events.size()));
      }
    }
    return CoverageAdmission.fromEvidence(original.languageFeatureCoverage(), evidence.writtenInventory(), evidence.attributedExpectations(),
        outcomes, evidence.unmatchedFacts(), events);
  }

  public static Captured capture(SyntaxAnalysisInput original, AstProfile profile) {
    return observe(original, profile, Optional.empty()).evidence();
  }

  public static AstResult withMissingTypeArgumentEndpoint(AstResult result, SourceSpan typeArgument, boolean missingEnd) {
    return withMissingEndpoint(result, new TreeEndpointGap(Kind.PARAMETERIZED_TYPE, typeArgument, missingEnd));
  }

  public static AstResult withMissingIdentifierEndpoint(AstResult result, SourceSpan identifier, boolean missingEnd) {
    return withMissingEndpoint(result, new TreeEndpointGap(Kind.IDENTIFIER, identifier, missingEnd));
  }

  public static AstResult withMissingInvocationEndpoint(AstResult result, SourceSpan invocation, boolean missingEnd) {
    return withMissingEndpoint(result, new TreeEndpointGap(Kind.METHOD_INVOCATION, invocation, missingEnd));
  }

  public static AstResult withMissingMemberSelectorEndpoint(AstResult result, SourceSpan selector, boolean missingEnd) {
    return withMissingEndpoint(result, new TreeEndpointGap(Kind.MEMBER_SELECT, selector, missingEnd));
  }

  private static AstResult withMissingEndpoint(AstResult result, TreeEndpointGap gap) {
    var observed = observe(SourceValueCapture.capture(result), result.profile(), Optional.of(gap));
    var translated = observed.translated();
    var input = observed.evidence().withFacts(translated.program(), translated.aggregate());
    return AstProductionAdmission.outcome(input, result.profile(), result.identity().semanticProductionRevision()).result().orElseThrow();
  }

  private record CompilerCapture(Captured evidence, TranslatedProgram translated) {}

  private record TreeEndpointGap(Kind kind, SourceSpan range, boolean end) {
    ParsedJavaSource apply(ParsedJavaSource parsed, SnapshotSourceCatalog sources) {
      var actual = parsed.sourceEvidence();
      var positions = new JavaSourceEvidence(new SourcePositions() {
        private boolean selected(CompilationUnitTree unit, Tree tree) {
          return tree.getKind() == kind && actual.rawStart(unit, tree) == range.startOffset()
              && actual.rawEnd(unit, tree) == range.endOffsetExclusive()
              && sources.find(unit).filter(file -> file.sourceFileKey().equals(range.sourceFileKey())).isPresent();
        }

        @Override public long getStartPosition(CompilationUnitTree unit, Tree tree) {
          return !end && selected(unit, tree) ? Diagnostic.NOPOS : actual.rawStart(unit, tree);
        }

        @Override public long getEndPosition(CompilationUnitTree unit, Tree tree) {
          return end && selected(unit, tree) ? Diagnostic.NOPOS : actual.rawEnd(unit, tree);
        }
      });
      return new ParsedJavaSource(parsed.units(), positions, ParsedTreeInventory.capture(parsed.units(), sources::find, positions));
    }
  }

  private static CompilerCapture observe(SyntaxAnalysisInput original, AstProfile profile, Optional<TreeEndpointGap> gap) {
    var configuration = original.environmentSnapshot().compilerConfiguration();
    var policy = JavaTranslationPolicy.forProfile(profile);
    var coverage = JavaLanguageFeatureCoverage.fromConfiguration(configuration);
    var sources = new SnapshotSourceCatalog(original.snapshot());
    try (var session = CompilerSessionAcquisition.open(ToolProvider.getSystemJavaCompiler(), JavaCompilerInvocation.from(configuration), sources)) {
      var complete = session.parse();
      var parsed = gap.map(missing -> missing.apply(complete, sources)).orElse(complete);
      var capture = JavaSourceCoverageCapture.capture(original.snapshot(), parsed, sources, coverage, policy);
      var properties = new JavaDeclarationPropertyEncounterProducer(parsed.units(), sources, parsed.sourceEvidence(), coverage, policy);
      var written = properties.observeWritten();
      var annotations = JavaAnnotationSourceInventory.capture(parsed, sources);
      var trees = new JavaCompilerKindDiagnostics(sources, parsed.sourceEvidence(), coverage, policy).observe(parsed.units());
      var compilation = session.analyze(parsed, policy);
      var attributed = capture.captureAttributed(compilation.semantics());
      var attributedProperties = properties.observeAttributed(compilation.semantics());
      var types = new JavaTypeKindObserver(sources, compilation.semantics(), compilation.sourceEvidence(), compilation.treeInventory(), coverage, policy)
          .observe(compilation.units());
      var translated = new JavaProgramTranslator(sources, compilation.semantics(), compilation.sourceEvidence(), compilation.treeInventory(), policy)
          .translate(original.snapshot(), compilation.units(), compilation.diagnostics().stream().anyMatch(diagnostic -> diagnostic.getKind() == Diagnostic.Kind.ERROR));
      var completeness = new JavaAnnotationCompleteness(annotations, compilation.semantics(), translated.diagnostics());
      var emissions = DiagnosticEmissions.combine(new CompilerDiagnosticTranslator(sources).translate(compilation.diagnostics()), trees.emissions(),
          types.emissions(), translated.emissions(), JavaTypeUseCompleteness.reconcile(original.snapshot(), trees.observations(), translated.value().aggregate()),
          completeness.reconcile(translated.value().aggregate()));
      return new CompilerCapture(new Captured(original, capture.inventory(), attributed, trees, types, written, attributedProperties, emissions), translated.value());
    } catch (IOException failure) {
      throw new UncheckedIOException("Cannot capture compiler evidence for supplied-fact reconciliation", failure);
    }
  }

  public record Captured(SyntaxAnalysisInput original, SourceCoverageInventory inventory, AttributedCoverageExpectations attributed,
      ObservedLanguageFeatures trees, ObservedTypeKinds types, ObservedPropertyEncounters writtenProperties,
      ObservedPropertyEncounters attributedProperties, DiagnosticEmissions emissions) {

    ReconciledCoverage reconcile(JavaProgram program, Optional<JavaAstAggregate> aggregate, DiagnosticEmissions creating) {
      return reconcile(inventory, attributed, program, aggregate, creating);
    }

    ReconciledCoverage reconcile(SourceCoverageInventory written, AttributedCoverageExpectations expectations,
        JavaProgram program, Optional<JavaAstAggregate> aggregate, DiagnosticEmissions creating) {
      return new JavaSourceCoverageReconciler(written, expectations, program, aggregate, creating)
          .reconcile(original.languageFeatureCoverage(), trees, types, writtenProperties, attributedProperties);
    }

    public SyntaxAnalysisInput withFacts(JavaProgram program, Optional<JavaAstAggregate> aggregate) {
      return withFacts(program, aggregate, emissions);
    }

    public Captured withoutWrittenAccessor(SourceContext.Address address) {
      var unavailable = new CoveragePropertyValue(State.UNAVAILABLE, List.of());
      var property = inventory.contexts().stream().filter(context -> context.address().equals(address)).findFirst().orElseThrow();
      var omitted = new SourceContext(address, property.feature(), property.origins(), Optional.of(unavailable), property.requiresAttribution());
      var updated = new SourceCoverageInventory(inventory.snapshot(), inventory.release(), inventory.contractIdentity(),
          inventory.contexts().stream().map(context -> context.equals(property) ? omitted : context).toList(), inventory.writtenExpressions());
      var observations = writtenProperties.encounters().stream().map(encounter -> encounter.address().equals(address)
          ? new ObservedPropertyEncounters.Encounter(address, encounter.occurrence(), encounter.observation(), unavailable) : encounter).toList();
      return new Captured(original, updated, new AttributedCoverageExpectations(updated, attributed.projections()), trees, types, new ObservedPropertyEncounters(observations), attributedProperties, emissions);
    }

    public SyntaxAnalysisInput withInventoryFacts(SourceCoverageInventory suppliedInventory, JavaProgram program, Optional<JavaAstAggregate> aggregate) {
      var expectations = new AttributedCoverageExpectations(suppliedInventory, attributed.projections());
      var reconciled = reconcile(suppliedInventory, expectations, program, aggregate, emissions);
      return new SyntaxAnalysisInput(original.snapshot(), original.environmentSnapshot(), program, reconciled.aggregate(), reconciled.diagnostics(), reconciled.coverageResult());
    }

    SyntaxAnalysisInput withFacts(JavaProgram program, Optional<JavaAstAggregate> aggregate, DiagnosticEmissions creating) {
      var reconciled = reconcile(program, aggregate, creating);
      return new SyntaxAnalysisInput(original.snapshot(), original.environmentSnapshot(), program, reconciled.aggregate(), reconciled.diagnostics(), reconciled.coverageResult());
    }
  }
}
