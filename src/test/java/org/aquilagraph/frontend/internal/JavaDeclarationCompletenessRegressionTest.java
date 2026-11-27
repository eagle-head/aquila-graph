package org.aquilagraph.frontend.internal;

import org.aquilagraph.source.api.SyntaxValue.ImportDeclaration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.aquilagraph.source.internal.SourceAnalysisFixture;
import org.aquilagraph.identity.api.CompilerConfiguration;
import org.aquilagraph.identity.api.JavaRelease;
import org.aquilagraph.application.AnalysisCompletion;
import org.aquilagraph.source.api.DiagnosticStage;
import org.aquilagraph.source.api.SyntaxKind;
import org.aquilagraph.source.api.SyntaxValue;
import org.aquilagraph.source.api.SyntaxRole;
import org.aquilagraph.source.api.LanguageFeature;
import org.aquilagraph.source.api.LanguageFeatureCategory;
import org.aquilagraph.source.api.LanguageFeaturePolicy;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.aquilagraph.source.api.JavaDeclarationModifier;

class JavaDeclarationCompletenessRegressionTest {
  private static final CompilerConfiguration JAVA_25_CONFIGURATION = CompilerConfiguration.forRelease(JavaRelease.JAVA_25);
  @TempDir Path temporaryDirectory;

  @TestFactory
  Stream<DynamicTest> givenUnrepresentedDeclarationFacts_whenAnalysisRuns_thenStableDiagnosticsPreventCompletion() {
    return unrepresentedDeclarationFacts().stream().map(sourceCase -> DynamicTest.dynamicTest(sourceCase.description(), () -> {
      // Arrange
      var caseDirectory = temporaryDirectory.resolve(sourceCase.description().replace(' ', '-'));
      writeSource(caseDirectory, sourceCase);
      var frontend = new JavaFrontend(new JavaSourceLoader());

      // Act
      var run = new SourceAnalysisFixture().analyze(new JavaAnalysisPipeline(new AnalysisEnvironmentCapture(new CompilerDependencyCapture())).analyze(new JavaSourceLoader().discover(caseDirectory), JAVA_25_CONFIGURATION, JavaTranslationPolicy.legacyAnalysis()));

      // Assert
      assertNotEquals(AnalysisCompletion.COMPLETE, run.completion(), sourceCase.description());
      assertTrue(run.diagnostics().values().stream().noneMatch(diagnostic -> diagnostic.code().startsWith("compiler.err.")),
          () -> sourceCase + ": " + run.diagnostics().values());
      var matchingDiagnostics = run.diagnostics().values().stream()
          .filter(diagnostic -> diagnostic.code().equals(sourceCase.expectedDiagnosticCode())).toList();
      assertEquals(sourceCase.expectedOccurrences(), matchingDiagnostics.size(), () -> sourceCase + ": " + run.diagnostics().values());
      assertTrue(matchingDiagnostics.stream().allMatch(diagnostic -> diagnostic.stage() == DiagnosticStage.FRONTEND
          && diagnostic.isError() && !diagnostic.origins().isEmpty()), sourceCase.description());
    }));
  }

  @Test
  void givenDeclarationOnlyMarkers_whenAnalysisRuns_thenAnnotationContentPermitsCompletion() throws IOException {
    // Arrange
    Files.writeString(temporaryDirectory.resolve("AnnotatedDeclarations.java"), """
        @interface First { }
        @interface Second { }
        @First @Second final class AnnotatedDeclarations {
          @First int value;
          @First @Second void annotated(@First int input) { }
        }
        """);

    // Act
    var input = new JavaAnalysisPipeline(new AnalysisEnvironmentCapture(new CompilerDependencyCapture())).analyze(new JavaSourceLoader().discover(temporaryDirectory), JAVA_25_CONFIGURATION, JavaTranslationPolicy.legacyAnalysis());
    var run = new SourceAnalysisFixture().analyze(input);

    // Assert
    assertEquals(AnalysisCompletion.COMPLETE, run.completion(), () -> run.diagnostics().values().toString());
    assertEquals(6, input.aggregate().orElseThrow().nodes().stream()
        .filter(node -> node.value() instanceof SyntaxValue.Annotation).count());
  }

  @Test
  void givenImportDeclarations_whenFrontendRuns_thenImportPolicyMatchesRetainedSourceFacts() throws IOException {
    // Arrange
    Files.writeString(temporaryDirectory.resolve("Imported.java"), """
        import java.util.List;
        import java.util.Map;
        final class Imported { List<String> values() { return List.of(); } }
        """);
    var frontend = new JavaFrontend(new JavaSourceLoader());

    // Act
    var result = new JavaAnalysisPipeline(new AnalysisEnvironmentCapture(new CompilerDependencyCapture())).analyze(new JavaSourceLoader().discover(temporaryDirectory), JAVA_25_CONFIGURATION, JavaTranslationPolicy.legacyAnalysis());
    var coverage = JavaDeclarationPropertyCoverage.fromConfiguration(JAVA_25_CONFIGURATION);
    var imports = result.aggregate().orElseThrow().roots().getFirst().children(SyntaxRole.IMPORT_DECLARATION);

    // Assert
    assertEquals(LanguageFeaturePolicy.REPRESENTED,
        coverage.classificationOf(new LanguageFeature(LanguageFeatureCategory.DECLARATION_PROPERTY,
            "CompilationUnitTree::CompilationUnitTree#getImports()")).orElseThrow().policy());
    assertEquals(List.of("java.util.List", "java.util.Map"),
        imports.stream().map(node -> node.qualifiedImportName().orElseThrow()).toList());
    assertEquals(List.of(new ImportDeclaration(false, false, false),
        new ImportDeclaration(false, false, false)),
        imports.stream().map(node -> node.value()).toList());
    assertTrue(result.diagnostics().stream().noneMatch(diagnostic -> diagnostic.code().equals(
        "frontend.unsupported-import-declaration")));
    assertTrue(result.diagnostics().stream().noneMatch(diagnostic -> diagnostic.code().startsWith("compiler.err.")));
  }

  @Test
  void givenModuleSyntax_whenCoverageIsLoaded_thenModuleAndDirectivePoliciesAreRepresented() {
    // Arrange
    var property = JavaDeclarationPropertyCoverage.fromConfiguration(JAVA_25_CONFIGURATION);
    var kinds = JavaCompilerKindCoverage.fromConfiguration(JAVA_25_CONFIGURATION);

    // Act
    var moduleProperty = property.classificationOf(new LanguageFeature(LanguageFeatureCategory.DECLARATION_PROPERTY,
        JavaDeclarationPropertyCoverage.COMPILATION_UNIT_MODULE)).orElseThrow().policy();
    var directivePolicies = List.of("MODULE", "REQUIRES", "EXPORTS", "OPENS", "USES", "PROVIDES").stream()
        .map(identifier -> kinds.classificationOf(new LanguageFeature(LanguageFeatureCategory.COMPILER_TREE_KIND, identifier))
            .orElseThrow().policy()).toList();

    // Assert
    assertEquals(LanguageFeaturePolicy.REPRESENTED, moduleProperty);
    assertEquals(List.of(LanguageFeaturePolicy.REPRESENTED, LanguageFeaturePolicy.REPRESENTED,
        LanguageFeaturePolicy.REPRESENTED, LanguageFeaturePolicy.REPRESENTED, LanguageFeaturePolicy.REPRESENTED,
        LanguageFeaturePolicy.REPRESENTED), directivePolicies);
  }

  @Test
  void givenLocalVariableModifierAndAnnotation_whenAnalysisRuns_thenWrittenFactsAreRetainedAndBoundedQualificationIsPreserved() throws IOException {
    // Arrange
    writeSource(new SourceCase("local properties", "LocalProperties.java", """
        @interface Marker { }
        final class LocalProperties {
          int run() { @Marker final int value = 1; return value; }
        }
        """, "unused", 1));
    var frontend = new JavaFrontend(new JavaSourceLoader());

    // Act
    var input = new JavaAnalysisPipeline(new AnalysisEnvironmentCapture(new CompilerDependencyCapture())).analyze(new JavaSourceLoader().discover(temporaryDirectory), JAVA_25_CONFIGURATION, JavaTranslationPolicy.legacyAnalysis());
    var run = new SourceAnalysisFixture().analyze(input);
    var local = input.aggregate().orElseThrow().nodes().stream().filter(node -> node.syntaxKind() == SyntaxKind.LOCAL_DECLARATION)
        .findFirst().orElseThrow();

    // Assert
    assertNotEquals(AnalysisCompletion.COMPLETE, run.completion());
    assertEquals(List.of(), run.diagnostics().values().stream().map(diagnostic -> diagnostic.code())
        .filter(code -> code.startsWith("frontend.unsupported-local-")).toList());
    assertEquals(List.of("final"), local.writtenModifiers().orElseThrow().stream().map(JavaDeclarationModifier::spelling).toList());
    assertEquals(1, local.children(SyntaxRole.ANNOTATION).size());
    assertTrue(run.diagnostics().values().stream()
        .noneMatch(diagnostic -> diagnostic.code().equals("frontend.unsupported-declaration-annotations")));
    assertTrue(run.diagnostics().values().stream().noneMatch(diagnostic -> diagnostic.code().startsWith("compiler.err.")));
  }

  @Test
  void givenQualifiedReceiver_whenFrontendRuns_thenReceiverAndNameExpressionAreRetained() throws IOException {
    // Arrange
    writeSource(new SourceCase("qualified receiver", "Outer.java", """
        class Outer {
          class Inner { Inner(Outer Outer.this) { } }
        }
        """, "unused", 1));
    var frontend = new JavaFrontend(new JavaSourceLoader());

    // Act
    var result = new JavaAnalysisPipeline(new AnalysisEnvironmentCapture(new CompilerDependencyCapture())).analyze(new JavaSourceLoader().discover(temporaryDirectory), JAVA_25_CONFIGURATION, JavaTranslationPolicy.legacyAnalysis());
    var receiver = result.aggregate().orElseThrow().roots().getFirst().requiredChild(SyntaxRole.TYPE_DECLARATION)
        .requiredChild(SyntaxRole.MEMBER).requiredChild(SyntaxRole.MEMBER).requiredChild(SyntaxRole.RECEIVER_PARAMETER);

    // Assert
    assertEquals("this", receiver.value(SyntaxValue.ReceiverParameter.class).name());
    assertEquals("Outer.this", receiver.requiredChild(SyntaxRole.QUALIFIER).value(SyntaxValue.SourceSymbol.class).name());
    assertTrue(result.diagnostics().stream().noneMatch(diagnostic -> diagnostic.code().equals(
        "frontend.unsupported-receiver-parameter")
        || diagnostic.code().equals("frontend.unsupported-variable-name-expression")));
    assertTrue(result.diagnostics().stream().noneMatch(diagnostic -> diagnostic.code().startsWith("compiler.err.")));
  }

  @Test
  void givenImplicitExecutableModifiers_whenFrontendRuns_thenAttributedModifiersAreRepresented() throws IOException {
    // Arrange
    writeSource(new SourceCase("implicit method modifiers", "Contract.java", "interface Contract { void run(); }", "unused", 1));

    // Act
    var result = new JavaAnalysisPipeline(new AnalysisEnvironmentCapture(new CompilerDependencyCapture())).analyze(new JavaSourceLoader().discover(temporaryDirectory), JAVA_25_CONFIGURATION, JavaTranslationPolicy.legacyAnalysis());

    // Assert
    assertEquals(List.of(), result.diagnostics().stream().map(diagnostic -> diagnostic.code()).toList());
    var method = result.program().methods().stream().filter(candidate -> candidate.name().equals("run")).findFirst().orElseThrow();
    assertEquals(Set.of("abstract", "public"), method.modifiers());
  }

  @Test
  void givenImplicitEnumMembers_whenAnalysisRuns_thenSynthesizedDeclarationsAreRetained() throws IOException {
    // Arrange
    writeSource(new SourceCase("implicit enum members", "Empty.java", "enum Empty { ; }", "unused", 1));

    // Act
    var result = new JavaAnalysisPipeline(new AnalysisEnvironmentCapture(new CompilerDependencyCapture())).analyze(new JavaSourceLoader().discover(temporaryDirectory), JAVA_25_CONFIGURATION, JavaTranslationPolicy.legacyAnalysis());
    var run = new SourceAnalysisFixture().analyze(result);

    // Assert
    assertEquals(AnalysisCompletion.COMPLETE, run.completion(), () -> run.diagnostics().values().toString());
    assertFalse(result.program().types().getFirst().synthesizedDeclarations().isEmpty());
    assertTrue(result.program().types().getFirst().synthesizedDeclarations().stream()
        .allMatch(declaration -> declaration.ownerTypeKey().equals(result.program().types().getFirst().typeKey())));
    assertTrue(run.diagnostics().values().stream().noneMatch(diagnostic -> diagnostic.code().equals("frontend.unsupported-enclosed-declarations")));
    assertTrue(run.diagnostics().values().stream().noneMatch(diagnostic -> diagnostic.code().startsWith("compiler.err.")));
  }

  @Test
  void givenMalformedDeclaration_whenAnalysisRuns_thenCompilerErrorRemainsDistinctFromUnsupportedCapability()
      throws IOException {
    // Arrange
    writeSource(new SourceCase("malformed declaration", "Broken.java", "class Broken { void run( }", "unused", 1));

    // Act
    var run = new SourceAnalysisFixture().analyze(new JavaAnalysisPipeline(new AnalysisEnvironmentCapture(new CompilerDependencyCapture())).analyze(new JavaSourceLoader().discover(temporaryDirectory), JAVA_25_CONFIGURATION, JavaTranslationPolicy.legacyAnalysis()));

    // Assert
    assertEquals(AnalysisCompletion.PARTIAL, run.completion());
    assertTrue(run.diagnostics().values().stream().anyMatch(diagnostic -> diagnostic.code().startsWith("compiler.err.")));
    assertTrue(run.diagnostics().values().stream()
        .noneMatch(diagnostic -> diagnostic.code().equals("frontend.unsupported-declaration-annotations")));
  }

  private static List<SourceCase> unrepresentedDeclarationFacts() {
    return List.of(
        source("field initializer content", "Initialized.java", "class Initialized { int value = 1; }",
            "frontend.unsupported-field-initializer"));
  }

  private static SourceCase source(
      String description, String relativePath, String content, String expectedDiagnosticCode) {
    return source(description, relativePath, content, expectedDiagnosticCode, 1);
  }

  private static SourceCase source(
      String description, String relativePath, String content, String expectedDiagnosticCode, int expectedOccurrences) {
    return new SourceCase(description, relativePath, content, expectedDiagnosticCode, expectedOccurrences);
  }

  private void writeSource(SourceCase sourceCase) throws IOException {
    writeSource(temporaryDirectory, sourceCase);
  }

  private static void writeSource(Path directory, SourceCase sourceCase) throws IOException {
    var path = directory.resolve(sourceCase.relativePath());
    Files.createDirectories(path.getParent());
    Files.writeString(path, sourceCase.content());
  }

  private record SourceCase(
      String description, String relativePath, String content, String expectedDiagnosticCode, int expectedOccurrences) {
    @Override
    public String toString() {
      return description;
    }
  }
}
