package org.aquilagraph;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.stream.Collectors;
import org.aquilagraph.application.AnalysisCompletion;
import org.aquilagraph.application.AnalysisRun;
import org.aquilagraph.cfg.api.ControlFlowGraph;
import org.aquilagraph.cfg.api.OperationKind;
import org.aquilagraph.cfg.api.TransferKind;
import org.aquilagraph.frontend.internal.JavaFrontend;
import org.aquilagraph.frontend.internal.JavaSourceLoader;
import org.aquilagraph.identity.api.CompilerConfiguration;
import org.aquilagraph.identity.api.JavaRelease;
import org.aquilagraph.source.api.AstProductionRequest;
import org.aquilagraph.source.api.AstProfile;
import org.aquilagraph.source.internal.SourceAnalysisFixture;
import org.junit.jupiter.api.Test;

class MethodFlowAnalysisTest {
  private static final Path SOURCES = Path.of("src/test/resources/method-flow").toAbsolutePath().normalize();

  @Test
  void givenUnsupportedInitializers_whenAnalyzed_thenDiagnosticsPreventCompletionWithoutDroppingMethods() throws IOException {
    // Arrange
    var classFilesBefore = classFilesUnder(SOURCES);

    // Act
    var run = analyze(SOURCES);

    // Assert
    assertEquals(AnalysisCompletion.PARTIAL, run.completion());
    assertTrue(run.diagnostics().values().stream()
        .anyMatch(diagnostic -> diagnostic.code().equals("frontend.unsupported-field-initializer")));
    assertTrue(run.diagnostics().values().stream()
        .anyMatch(diagnostic -> diagnostic.code().equals("frontend.unsupported-enum-constant-initialization")));
    var representation = run.representation();
    assertEquals(3, representation.ast().capturedInput().orElseThrow().sourceFileCount());
    var program = representation.ast().result().orElseThrow().program();
    assertEquals(3, program.types().size());
    var bodies = program.methods().stream().filter(method -> method.hasBody()).map(method -> method.methodKey()).toList();
    var graphs = representation.cfg().orElseThrow().methods();
    assertEquals(bodies.size(), graphs.size());
    assertEquals(Set.copyOf(bodies), graphs.stream().map(analysis -> analysis.methodKey()).collect(Collectors.toSet()));
    for (var analysis : graphs) {
      var graph = analysis.graph().orElseThrow();
      assertTrue(!graph.operationNodes().isEmpty() && !graph.edges().isEmpty(), analysis.methodKey());
    }
    assertEquals(classFilesBefore, classFilesUnder(SOURCES));
  }

  @Test
  void givenSwitchAndTryCatch_whenAnalyzed_thenAlternativeAndExceptionalFlowsAreExplicit() {
    // Arrange
    var sourceRoot = SOURCES;

    // Act
    var run = analyze(sourceRoot);

    // Assert
    var selection = graphFor(run, "type:routing.Router", "select");
    assertTrue(selection.operationNodes().stream().anyMatch(node -> node.kind() == OperationKind.SWITCH_SELECTOR));
    assertTrue(selection.edges().stream().filter(edge -> edge.transferKind() == TransferKind.SWITCH_ALTERNATIVE).count() >= 4);
    var parsing = graphFor(run, "type:parsing.PortParser", "parse");
    assertTrue(parsing.operationNodes().stream().anyMatch(node -> node.kind() == OperationKind.CATCH));
    assertTrue(parsing.edges().stream().anyMatch(edge -> edge.transferKind() == TransferKind.EXCEPTIONAL));
  }

  @Test
  void givenParserSourceAlone_whenAnalyzed_thenTheDocumentedExampleCompletes() {
    // Arrange
    var sourceRoot = SOURCES.resolve("parsing");

    // Act
    var run = analyze(sourceRoot);

    // Assert
    assertEquals(AnalysisCompletion.COMPLETE, run.completion());
    assertEquals(1, run.representation().ast().capturedInput().orElseThrow().sourceFileCount());
  }

  private static AnalysisRun analyze(Path root) {
    var request = new AstProductionRequest(root, CompilerConfiguration.forRelease(JavaRelease.JAVA_25), AstProfile.JAVA_SOURCE_BOUNDED);
    var ast = new JavaFrontend(new JavaSourceLoader()).produce(request);
    return new SourceAnalysisFixture().analyze(ast);
  }

  private static ControlFlowGraph graphFor(AnalysisRun run, String owner, String name) {
    var representation = run.representation();
    var ast = representation.ast().result().orElseThrow();
    return representation.cfg().orElseThrow().methods().stream()
        .filter(analysis -> {
          var method = ast.method(analysis.methodKey()).orElseThrow();
          return method.ownerTypeKey().equals(owner) && method.name().equals(name);
        })
        .findFirst().orElseThrow().graph().orElseThrow();
  }

  private static Set<Path> classFilesUnder(Path root) throws IOException {
    try (var files = Files.walk(root)) {
      return files.filter(Files::isRegularFile)
          .filter(path -> path.getFileName().toString().endsWith(".class"))
          .collect(Collectors.toSet());
    }
  }
}
