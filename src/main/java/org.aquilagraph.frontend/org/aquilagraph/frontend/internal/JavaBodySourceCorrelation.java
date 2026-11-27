package org.aquilagraph.frontend.internal;

import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.util.TreePath;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import org.aquilagraph.identity.api.SourceFile;
import org.aquilagraph.source.api.JavaMethod;
import org.aquilagraph.source.api.JavaType;
import org.aquilagraph.source.api.MethodBodyOrigin;
import org.aquilagraph.source.api.AttributedBodyOccurrence;
import org.aquilagraph.source.api.LocalBindingEvidence;
import org.aquilagraph.source.api.SyntaxChild;
import org.aquilagraph.source.api.SyntaxKind;
import org.aquilagraph.source.api.SyntaxNode;
import org.aquilagraph.source.api.SyntaxNodeKey;
import org.aquilagraph.source.api.SyntaxRole;
import org.aquilagraph.source.api.SyntaxSemanticEdge;
import org.aquilagraph.source.api.SyntaxStructuralPath;
import org.aquilagraph.source.api.SyntaxValue;
import org.aquilagraph.source.admission.CopiedAstValues;
import org.jspecify.annotations.Nullable;
import com.sun.source.tree.VariableTree;
import org.aquilagraph.source.api.ModifierHeader;
import org.aquilagraph.source.api.SyntaxValue.LocalDeclaration;

/** Owns one unit's body corroboration, canonical copying, and sealed execution contributions. */
final class JavaBodySourceCorrelation {
  private final SemanticResolver semantics;
  private final JavaSourceEvidence sourceEvidence;
  private final ParsedTreeInventory treeInventory;
  private final JavaWrittenSourceAssociations sourceAssociations;
  private final JavaWrittenAttachmentProjector attachments;
  private final JavaSourceCopyCorrespondence sourceCopies;
  private final Optional<JavaBodySourceCorrelation> parent;
  private final List<TranslatedMethodBody> projectedBodies;
  private final Map<SyntaxStructuralPath, TranslatedMethodBody> bodies;
  private final List<CopiedAstValues.Scope> scopes = new ArrayList<>();
  private final Publication rootPublication;

  JavaBodySourceCorrelation(SemanticResolver semantics, JavaSourceEvidence sourceEvidence, ParsedTreeInventory treeInventory,
      JavaWrittenSourceAssociations sourceAssociations, JavaDeclarationScope declarations) {
    parent = Optional.empty();
    sourceCopies = new JavaSourceCopyCorrespondence();
    projectedBodies = new ArrayList<>();
    bodies = new HashMap<>();
    rootPublication = new Publication(Optional.empty());
    this.semantics = semantics;
    this.sourceEvidence = sourceEvidence;
    this.treeInventory = treeInventory;
    this.sourceAssociations = sourceAssociations;
    attachments = new JavaWrittenAttachmentProjector(semantics, sourceEvidence, treeInventory, sourceAssociations,
        declarations::localAnnotations);
  }

  private JavaBodySourceCorrelation(JavaBodySourceCorrelation parent, JavaWrittenSourceAssociations sourceAssociations,
      JavaDeclarationScope declarations) {
    this.parent = Optional.of(parent);
    semantics = parent.semantics;
    sourceEvidence = parent.sourceEvidence;
    treeInventory = parent.treeInventory;
    this.sourceAssociations = sourceAssociations;
    projectedBodies = parent.projectedBodies;
    bodies = parent.bodies;
    sourceCopies = parent.sourceCopies.child();
    rootPublication = parent.rootPublication.child();
    attachments = new JavaWrittenAttachmentProjector(semantics, sourceEvidence, treeInventory, sourceAssociations,
        declarations::localAnnotations);
  }

  JavaBodySourceCorrelation child(JavaWrittenSourceAssociations associations, JavaDeclarationScope scope) {
    return new JavaBodySourceCorrelation(this, associations, scope);
  }

  void accept() {
    var owner = parent.orElseThrow();
    sourceCopies.accept();
    rootPublication.accept();
    owner.scopes.addAll(scopes);
  }

  void refuse() {
    rootPublication.refuse();
  }

  void correlate(CompilationUnitTree unit, SourceFile sourceFile, List<TranslatedMethodBody> supplied, List<JavaType> types) {
    var methodsByKey = new HashMap<String, JavaMethod>();
    for (var type : types) {
      for (var method : type.methods()) {
        if (methodsByKey.putIfAbsent(method.methodKey(), method) != null) {
          throw new IllegalArgumentException("Duplicate canonical executable for body correlation: " + method.methodKey());
        }
      }
    }
    for (var body : supplied) {
      var canonical = Optional.ofNullable(methodsByKey.get(body.methodKey())).orElseThrow(() -> canonicalMismatch(body.methodKey()));
      register(unit, sourceFile, body, canonical);
    }
  }

  static JavaMethod requireCanonicalMethod(@Nullable JavaType owner, String methodKey) {
    return Optional.ofNullable(owner).stream().flatMap(type -> type.methods().stream())
        .filter(method -> method.methodKey().equals(methodKey)).findFirst().orElseThrow(() -> canonicalMismatch(methodKey));
  }

  void register(CompilationUnitTree unit, SourceFile sourceFile, TranslatedMethodBody body, JavaMethod canonical) {
    corroborateBody(unit, sourceFile, body, canonical);
    if (bodies.putIfAbsent(body.root().structuralPath(), body) != null) {
      throw new IllegalArgumentException("Duplicate translated body path: " + body.root().structuralPath());
    }
    projectedBodies.add(body);
    body.projection().evidence().nodes()
        .forEach(projection -> projection.sourceAssociation().ifPresent(value -> sourceAssociations.retain(projection.node(), value)));
  }

  Optional<TranslatedMethodBody> body(SyntaxStructuralPath path) {
    return Optional.ofNullable(bodies.get(path));
  }

  boolean hasBody(String key) {
    return projectedBodies.stream().anyMatch(body -> body.methodKey().equals(key));
  }

  Publication publication() {
    return rootPublication;
  }

  void retainScope(CopiedAstValues.Scope scope) {
    scopes.add(scope);
  }

  List<CopiedAstValues.Scope> sealedScopes() {
    return scopes.stream().map(this::sealScope).toList();
  }

  void retainCopy(SyntaxNode original, SyntaxNode copied) {
    sourceCopies.retain(original, copied);
  }

  JavaBodyDecisions rebind(JavaBodyDecisions decisions, SyntaxNode original, SyntaxNode copied) {
    return decisions.rebind(sourceCopies.scopeCopies(original, true), copied);
  }

  List<SyntaxSemanticEdge> declarationEdges(JavaDeclarationScope scope) {
    return scope.rebind(sourceCopies);
  }

  List<CopiedAstValues.Body> registrations(SourceFile sourceFile) {
    var registrations = new ArrayList<CopiedAstValues.Body>();
    for (var body : projectedBodies) {
      if (!body.root().sourceFileKey().equals(sourceFile.sourceFileKey())) {
        continue;
      }
      var published = rootPublication.published(body.methodKey());
      if (published != null) {
        published = sourceCopies.finalCopy(published);
      }
      if (published != null) {
        var decisions = rebind(body.decisions(), body.root(), published);
        registrations.add(
            new CopiedAstValues.Body(body.methodKey(), published, MethodBodyOrigin.SOURCE_AST, decisions.uses(), decisions.invocations(),
                decisions.staticAccesses(), decisions.concatenations(), decisions.constructors(), attributions(body, true)));
        continue;
      }
      var origin = rootPublication.isUnavailable(body.methodKey())
          ? MethodBodyOrigin.UNAVAILABLE_SOURCE_POSITION
          : MethodBodyOrigin.COMPILER_ATTRIBUTED_BODY;
      registrations.add(new CopiedAstValues.Body(body.methodKey(), body.root(), origin, body.decisions().uses(),
          body.decisions().invocations(), body.decisions().staticAccesses(), body.decisions().concatenations(),
          body.decisions().constructors(), attributions(body, false)));
    }
    return List.copyOf(registrations);
  }

  /** Stages publication at an explicit lexical parent until its declaration is complete. */
  static final class Publication {
    private final Optional<Publication> parent;
    private final Map<String, SyntaxNode> publishedBodies = new HashMap<>();
    private final List<String> unavailableBodies = new ArrayList<>();

    private Publication(Optional<Publication> parent) {
      this.parent = parent;
    }

    Publication child() {
      return new Publication(Optional.of(this));
    }

    void publish(String key, SyntaxNode node) {
      publishedBodies.put(key, node);
    }

    void unavailable(String key) {
      unavailableBodies.add(key);
    }

    private @Nullable SyntaxNode published(String key) {
      return publishedBodies.get(key);
    }

    private boolean isUnavailable(String key) {
      return unavailableBodies.contains(key);
    }

    void accept() {
      var owner = parent.orElseThrow();
      owner.publishedBodies.putAll(publishedBodies);
      owner.unavailableBodies.addAll(unavailableBodies);
    }

    void refuse() {
      parent.orElseThrow().unavailableBodies.addAll(unavailableBodies);
    }
  }

  private void corroborateBody(CompilationUnitTree unit, SourceFile sourceFile, TranslatedMethodBody body, JavaMethod canonical) {
    treeInventory.requireSource(unit, sourceFile);
    var projection = body.projection();
    if (!sourceFile.equals(projection.evidence().source())) {
      throw new IllegalArgumentException("Translated body does not match its producing source: " + body.methodKey());
    }
    var declaration = projection.declaration();
    var methodPath = TreePath.getPath(unit, declaration);
    if (methodPath == null || !JavaProjectionIdentity.sameInstance(methodPath.getLeaf(), declaration) || declaration.getBody() == null
        || !(semantics.element(methodPath) instanceof ExecutableElement executable)
        || !JavaProjectionIdentity.sameInstance(semantics.sourceTree(executable), declaration)) {
      throw new IllegalArgumentException("Translated body has no independently attributed source executable: " + body.methodKey());
    }
    var ownerPath = methodPath.getParentPath();
    var enclosingElement = executable.getEnclosingElement();
    if (ownerPath == null || !(ownerPath.getLeaf() instanceof ClassTree) || !(semantics.element(ownerPath) instanceof TypeElement owner)
        || enclosingElement == null || !enclosingElement.equals(owner)
        || !JavaProjectionIdentity.sameInstance(semantics.sourceTree(owner), ownerPath.getLeaf())) {
      throw new IllegalArgumentException("Translated body has no independently attributed source owner: " + body.methodKey());
    }
    var key = semantics.declarationKey(executable).orElseThrow();
    var ownerKey = semantics.declarationKey(owner).orElseThrow();
    if (!key.equals(body.methodKey()) || !key.equals(projection.evidence().scopeKey()) || !canonical.hasBody()
        || !ownerKey.equals(canonical.ownerTypeKey())) {
      throw canonicalMismatch(body.methodKey());
    }
    var independentDeclaration = new JavaMethodDeclarationTranslator(semantics, sourceEvidence, treeInventory)
        .translate(unit, ownerPath, sourceFile, ownerKey, declaration).value();
    if (!canonical.equals(independentDeclaration)) {
      throw new IllegalArgumentException(
          "Translated body does not match its complete canonical executable declaration: " + body.methodKey());
    }
    var independentBodyPath = new TreePath(methodPath, declaration.getBody());
    if (!JavaProjectionIdentity.sameTreePath(independentBodyPath, projection.evidence().compilerRoot())
        || !JavaProjectionIdentity.sameInstance(body.root(), projection.evidence().translation().value())
        || !body.root().sourceFileKey().equals(sourceFile.sourceFileKey())
        || !body.root().structuralPath().equals(JavaSyntaxStructuralPath.executionRoot(independentBodyPath))) {
      throw new IllegalArgumentException("Translated body does not retain its executable body projection: " + body.methodKey());
    }
    projection.evidence().requireInventory(treeInventory);
    JavaExecutableProjectionProof.corroborate(projection.evidence(), semantics);
  }

  private static IllegalArgumentException canonicalMismatch(String methodKey) {
    return new IllegalArgumentException("Translated body does not match its canonical executable: " + methodKey);
  }

  private CopiedAstValues.Scope sealScope(CopiedAstValues.Scope scope) {
    var copied = sourceCopies.finalCopy(scope.root());
    var nodes = sourceCopies.scopeCopies(scope.root(), false);
    var decisions = new JavaBodyDecisions(scope.uses(), scope.invocations(), scope.staticAccesses(), scope.concatenations(), List.of())
        .rebind(nodes, copied);
    var attributions = scope.attributedOccurrences().stream()
        .map(occurrence -> new AttributedBodyOccurrence(occurrence.scopeKey(),
            Objects.requireNonNull(nodes.get(occurrence.nodeKey()), "canonical scope occurrence").nodeId(), occurrence.sourceFileKey(),
            occurrence.sourceKind(), occurrence.compilerPath()))
        .toList();
    return new CopiedAstValues.Scope(scope.scope(), copied, decisions.uses(), decisions.invocations(), decisions.staticAccesses(),
        decisions.concatenations(), attributions);
  }

  Optional<SyntaxNode> projectExecutable(JavaExecutableSyntaxProjector.Projection projection, SyntaxStructuralPath path,
      DiagnosticEmissionCollector diagnostics) {
    projection.requireSemantics(semantics);
    diagnostics.include(projection.translation().emissions());
    var paths = new HashMap<String, TreePath>();
    projection.nodes().forEach(binding -> {
      if (binding.derivation().isEmpty()) {
        paths.put(binding.node().nodeId(), binding.compilerAnchor());
      }
      binding.sourceAssociation().ifPresent(value -> sourceAssociations.retain(binding.node(), value));
    });
    return project(projection.translation().value(), path, false, true,
        new BodySourceContext(projection.unit(), projection.source(), paths, diagnostics));
  }

  List<AttributedBodyOccurrence> executionAttributions(JavaExecutableSyntaxProjector.Projection projection) {
    projection.requireSemantics(semantics);
    return projection.nodes().stream().filter(binding -> binding.derivation().isEmpty()).map(binding -> {
      var node = sourceCopies.finalCopy(binding.node());
      return new AttributedBodyOccurrence(projection.scopeKey(), node.nodeId(), node.sourceFileKey(), node.sourceKind(),
          binding.compilerPath());
    }).toList();
  }

  Optional<SyntaxNode> sourceBody(TranslatedMethodBody body, SyntaxStructuralPath path, TreePath methodPath, MethodTree declaration,
      CompilationUnitTree unit, SourceFile sourceFile, DiagnosticEmissionCollector diagnostics) {
    var statements = declaration.getBody().getStatements();
    var bodyPath = new TreePath(methodPath, declaration.getBody());
    var omitInsertedCall = !statements.isEmpty()
        && treeInventory.isCompilerInsertedSuperCall(new TreePath(bodyPath, statements.getFirst()));
    var paths = new HashMap<String, TreePath>();
    body.projection().evidence().nodes().stream().filter(projection -> projection.derivation().isEmpty())
        .forEach(projection -> paths.put(projection.node().nodeId(), projection.compilerAnchor()));
    var context = new BodySourceContext(unit, sourceFile, paths, diagnostics);
    return project(body.root(), path, omitInsertedCall, true, context);
  }

  private Optional<SyntaxNode> project(SyntaxNode original, SyntaxStructuralPath path, boolean omitInsertedCall, boolean bodyRoot,
      BodySourceContext context) {
    if (original.syntaxKind() == SyntaxKind.TYPE_DECLARATION) {
      return Optional.of(copyDeclaration(original, path));
    }
    var range = original.origin();
    if (range.isEmpty()) {
      return Optional.empty();
    }
    var children = new ArrayList<SyntaxChild>();
    var positions = new EnumMap<SyntaxRole, Integer>(SyntaxRole.class);
    var unchanged = original.structuralPath().equals(path);
    for (var child : original.children()) {
      if (bodyRoot && omitInsertedCall && child.role() == SyntaxRole.STATEMENT && child.position() == 0) {
        unchanged = false;
        continue;
      }
      var position = child.role() == SyntaxRole.MODIFIER_KEYWORD ? child.position() : positions.getOrDefault(child.role(), 0);
      var projected = project(child.node(), path.child(child.role(), position), omitInsertedCall, false, context);
      if (projected.isEmpty()) {
        return Optional.empty();
      }
      var node = projected.orElseThrow();
      children.add(new SyntaxChild(child.role(), position, node));
      positions.put(child.role(), position + 1);
      unchanged &= child.position() == position && JavaProjectionIdentity.sameInstance(node, child.node());
    }
    var creatingPath = context.paths().get(original.nodeId());
    var previousSize = children.size();
    var projectedAttachments = creatingPath == null
        ? Optional.of(new JavaWrittenAttachmentProjector.Attachments(children, Optional.empty()))
        : attachments.project(original, creatingPath, path, children, context.unit(), context.sourceFile(), context.diagnostics());
    if (projectedAttachments.isEmpty()) {
      return Optional.empty();
    }
    var attached = projectedAttachments.orElseThrow();
    children = new ArrayList<>(attached.children());
    var localHeader = original.value() instanceof LocalDeclaration && creatingPath != null
        && creatingPath.getLeaf() instanceof VariableTree variable
            ? treeInventory.modifierHeaders().project(variable, variable.getModifiers(), path, children)
            : ModifierHeader.EMPTY;
    unchanged &= children.size() == previousSize && localHeader.equals(ModifierHeader.EMPTY);
    if (unchanged) {
      sourceCopies.retain(original, original);
      return Optional.of(original);
    }
    var value = original.value();
    if (value instanceof SyntaxValue.MemberSelection && children.stream().anyMatch(child -> child.role() == SyntaxRole.MEMBER_NAME)) {
      value = value instanceof SyntaxValue.FieldAccess field
          ? new SyntaxValue.FieldAccess(Optional.empty(), field.receiver())
          : new SyntaxValue.SelectedMember(Optional.empty(), false);
    } else if (value instanceof SyntaxValue.Invocation invocation
        && children.stream().anyMatch(child -> child.role() == SyntaxRole.METHOD_NAME)) {
      value = new SyntaxValue.Invocation(Optional.empty(), invocation.form(), invocation.semantics());
    } else if (value instanceof SyntaxValue.LocalDeclaration local && attached.bindingAnnotations().isPresent()) {
      var binding = local.bindingEvidence().orElseThrow();
      var annotations = attached.bindingAnnotations().orElseThrow();
      value = new LocalDeclaration(local.name(), local.writtenType(), localHeader,
          Optional.of(new LocalBindingEvidence(binding.declarationKey(), binding.typeForm(), binding.context(), binding.initialized(),
              annotations.ownedCount(), annotations.sharedKeys())));
    }
    var copied = sourceAssociations.copied(original, SyntaxNode.source(original.sourceFileKey(), path, original.sourceKind(),
        original.syntaxKind(), original.type(), value, children, original.semanticReference(), range.orElseThrow()));
    sourceCopies.retain(original, copied);
    return Optional.of(copied);
  }

  private SyntaxNode copyDeclaration(SyntaxNode original, SyntaxStructuralPath path) {
    var keys = new HashMap<String, String>();
    declarationCopyKeys(original, path, keys);
    return copyDeclaration(original, path, keys);
  }

  private SyntaxNode copyDeclaration(SyntaxNode original, SyntaxStructuralPath path, Map<String, String> keys) {
    var children = original.children().stream().map(child -> new SyntaxChild(child.role(), child.position(),
        copyDeclaration(child.node(), path.child(child.role(), child.position()), keys))).toList();
    var copy = sourceAssociations.copied(original,
        SyntaxNode.source(original.sourceFileKey(), path, original.sourceKind(), original.syntaxKind(), original.type(),
            declarationCopyValue(original.value(), keys), children, original.semanticReference(), original.origin().orElseThrow()));
    sourceCopies.retain(original, copy);
    return copy;
  }

  private void declarationCopyKeys(SyntaxNode original, SyntaxStructuralPath path, Map<String, String> keys) {
    keys.put(original.nodeId(), SyntaxNodeKey.from(original.sourceFileKey(), path, original.sourceKind()).value());
    original.children().forEach(child -> declarationCopyKeys(child.node(), path.child(child.role(), child.position()), keys));
  }

  private static SyntaxValue declarationCopyValue(SyntaxValue value, Map<String, String> keys) {
    if (value instanceof SyntaxValue.SharedTypeAnnotations shared) {
      return new SyntaxValue.SharedTypeAnnotations(shared.annotationNodeKeys().stream().map(key -> keys.getOrDefault(key, key)).toList());
    }
    if (!(value instanceof SyntaxValue.LocalDeclaration local) || local.bindingEvidence().isEmpty()) {
      return value;
    }
    var binding = local.bindingEvidence().orElseThrow();
    var annotations = binding.sharedAnnotationKeys().stream().map(key -> keys.getOrDefault(key, key)).toList();
    return new LocalDeclaration(local.name(), local.writtenType(), local.modifierHeader(),
        Optional.of(new LocalBindingEvidence(binding.declarationKey(), binding.typeForm(), binding.context(), binding.initialized(),
            binding.annotations(), annotations)));
  }

  private List<AttributedBodyOccurrence> attributions(TranslatedMethodBody body, boolean copied) {
    return body.projection().evidence().nodes().stream().filter(projection -> projection.derivation().isEmpty())
        .filter(projection -> !copied || sourceCopies.contains(projection.node())).map(projection -> {
          var original = projection.node();
          var retained = copied ? sourceCopies.finalCopy(original) : original;
          return new AttributedBodyOccurrence(body.methodKey(), retained.nodeId(), retained.sourceFileKey(), retained.sourceKind(),
              projection.compilerPath());
        }).toList();
  }

  private record BodySourceContext(CompilationUnitTree unit, SourceFile sourceFile, Map<String, TreePath> paths,
      DiagnosticEmissionCollector diagnostics) {
  }

}
