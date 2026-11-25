package org.aquilagraph.source.admission;

import org.aquilagraph.source.admission.JavaSourceTokens.Token;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Optional;
import java.util.Map;
import java.util.Set;
import org.aquilagraph.source.api.SyntaxNode;
import org.aquilagraph.source.api.DeclarationNameEvidence;
import org.aquilagraph.source.api.CoveragePropertyValue;
import org.aquilagraph.source.api.CoveragePropertyValue.Provenance;
import org.aquilagraph.source.api.SyntaxRole;
import org.aquilagraph.source.api.SyntaxValue.WrittenIdentifier;
import org.aquilagraph.source.api.SourceContext.Address;
import org.aquilagraph.source.api.SourceOwnerPath.Role;
import org.aquilagraph.identity.api.SourceSpan;
import org.aquilagraph.source.api.JavaAstAggregate;
import org.aquilagraph.source.api.SourceContext;
import org.aquilagraph.source.api.JavaSourceKind;
import org.aquilagraph.source.api.SourceCoverageInventory;
import org.aquilagraph.source.api.LanguageFeature;
import org.aquilagraph.source.api.SyntaxChild;
import org.aquilagraph.source.api.SyntaxSourceContribution;
import org.aquilagraph.source.api.SyntaxValue.NamedDeclaration;
import org.aquilagraph.source.internal.SourceValueCapture;
import org.aquilagraph.source.api.SourceOwnerPath;

/** Corroborates a declaration's projected identifier with the independent parse and captured text. */
public final class DeclarationNameAdmission {
  private static final Set<String> EXECUTABLE_CONTAINERS = Set.of(JavaSourceKind.CLASS.name(), JavaSourceKind.ENUM.name(),
      JavaSourceKind.INTERFACE.name(), JavaSourceKind.RECORD.name());
  private static final String METHOD_GETTER = "MethodTree::MethodTree#getName()";
  private static final String PARAMETER_GETTER = "VariableTree::VariableTree#getName()";
  private static final String RETURN_TYPE_GETTER = "MethodTree::MethodTree#getReturnType()";
  private static final String CONSTRUCTOR_MARKER = "<init>";
  private static final String TYPE_GETTER = "ClassTree::ClassTree#getSimpleName()";
  private final SourceCoverageInventory inventory;
  private final CoverageContextIndex contexts;
  private final Map<String, JavaSourceTokens> tokens = new HashMap<>();
  private final Set<SourceSpan> claimed = new HashSet<>();

  private DeclarationNameAdmission(SourceCoverageInventory inventory, CoverageContextIndex contexts) {
    this.inventory = inventory;
    this.contexts = contexts;
  }

  static void validatePopulation(SourceCoverageInventory inventory, CoverageContextIndex contexts) {
    var admission = new DeclarationNameAdmission(inventory, contexts);
    for (var context : inventory.contexts()) {
      admission.validateParsed(context);
    }
  }

  private void validateParsed(SourceContext owner) {
    var address = owner.address();
    if (address.partition() != SourceContext.Partition.TREE) {
      return;
    }
    var kind = owner.feature().map(LanguageFeature::identifier);
    var method = kind.filter(JavaSourceKind.METHOD.name()::equals).isPresent();
    var formal = kind.filter(JavaSourceKind.VARIABLE.name()::equals).isPresent()
        && address.ownerPath().lastStep().filter(step -> step.role() == Role.PARAMETER).isPresent();
    if (!method && !formal) {
      return;
    }
    var parent = parsedParent(address);
    var role = formal ? SyntaxRole.PARAMETER_NAME : SyntaxRole.EXECUTABLE_NAME;
    if (parent.filter(context -> acceptsName(context, role)).isEmpty()
        || (method && address.ownerPath().lastStep().filter(step -> step.role() == Role.MEMBER).isEmpty())) {
      if (owner.declarationName().isPresent()) {
        throw new IllegalArgumentException("A declaration name cannot belong to this parsed parent");
      }
      return;
    }
    var name = owner.declarationName().orElseThrow(() -> new IllegalArgumentException("Missing parsed declaration name slot"));
    var physical = grammaticalToken(owner, parent.orElseThrow(), role);
    var established = corroboratedSpelling(owner, parent.orElseThrow(), name, physical);
    if (!name.spelling().equals(established)) {
      throw new IllegalArgumentException(name.spelling().isEmpty()
          ? "Parsed declaration name omits its independently captured spelling"
          : "Declaration name contradicts its independently captured spelling");
    }
    name.origin().ifPresent(range -> {
      var located = physical.map(token -> new SourceSpan(address.sourceFileKey(), token.start(), token.end()));
      if (!located.equals(Optional.of(range)) || !claimed.add(range)) {
        throw new IllegalArgumentException("Declaration name requires its unique grammatical identifier range");
      }
    });
  }

  private Optional<SourceContext> parsedParent(Address address) {
    var parents = address.ownerPath().parent().stream()
        .flatMap(path -> contexts.at(SourceContext.Partition.TREE, address.sourceFileKey(), path).stream()).toList();
    return parents.size() == 1 ? Optional.of(parents.getFirst()) : Optional.empty();
  }

  private Optional<Token> grammaticalToken(SourceContext owner, SourceContext parent, SyntaxRole role) {
    var address = owner.address();
    return owner.origins().stream().findFirst().flatMap(range -> {
      var source = tokens.computeIfAbsent(address.sourceFileKey(), key -> JavaSourceTokens.capture(inventory.snapshot().sourceFiles()
          .stream().filter(file -> file.sourceFileKey().equals(key)).findFirst().orElseThrow().content()));
      return DeclarationNameTokens.identifier(source, range, role, parsedAnchor(address, role, parent));
    });
  }

  private Optional<String> corroboratedSpelling(SourceContext owner, SourceContext parent, DeclarationNameEvidence slot,
      Optional<Token> physical) {
    var getter = slot.role() == SyntaxRole.PARAMETER_NAME ? PARAMETER_GETTER : METHOD_GETTER;
    var parsed = accessorSpelling(contexts, owner, getter);
    var token = physical.map(Token::meaning);
    if (slot.role() == SyntaxRole.EXECUTABLE_NAME) {
      var address = owner.address();
      var returnTree = !contexts.at(SourceContext.Partition.TREE, address.sourceFileKey(), address.ownerPath().child(Role.RETURN_TYPE, 0))
          .isEmpty();
      var returnState = writtenAccessor(contexts, owner, RETURN_TYPE_GETTER).map(CoveragePropertyValue::state);
      var absentReturn = returnState.filter(state -> state == CoveragePropertyValue.State.ABSENT).isPresent();
      var writtenReturn = returnTree || returnState.filter(state -> state == CoveragePropertyValue.State.SCALAR).isPresent();
      var markedConstructor = parsed.filter(CONSTRUCTOR_MARKER::equals).isPresent();
      if (markedConstructor || absentReturn) {
        if (writtenReturn || parsed.filter(value -> !CONSTRUCTOR_MARKER.equals(value)).isPresent()) {
          return Optional.empty();
        }
        return accessorSpelling(contexts, parent, TYPE_GETTER).filter(WrittenIdentifier::isIdentifier)
            .filter(value -> token.filter(value::equals).isPresent());
      }
      if (!writtenReturn && parsed.isEmpty()) {
        return Optional.empty();
      }
    }
    var written = parsed.or(() -> token.filter(value -> slot.spelling().isPresent()));
    return written.filter(WrittenIdentifier::isIdentifier).filter(value -> token.map(value::equals).orElse(true));
  }

  private static Optional<String> accessorSpelling(CoverageContextIndex contexts, SourceContext owner, String accessor) {
    return writtenAccessor(contexts, owner, accessor).filter(value -> value.state() == CoveragePropertyValue.State.SCALAR)
        .map(value -> value.items().getFirst()).filter(item -> item.provenance() == Provenance.WRITTEN)
        .map(CoveragePropertyValue.Item::value);
  }

  private static Optional<CoveragePropertyValue> writtenAccessor(CoverageContextIndex contexts, SourceContext owner, String accessor) {
    var address = owner.address();
    var property = new Address(address.sourceFileKey(), SourceContext.Partition.WRITTEN_PROPERTY, address.ownerPath(), accessor, 0);
    return contexts.context(property).flatMap(SourceContext::writtenValue);
  }

  private Optional<SourceSpan> parsedAnchor(SourceContext.Address owner, SyntaxRole role, SourceContext parent) {
    var path = owner.ownerPath();
    var file = owner.sourceFileKey();
    var anchor = Role.DECLARED_TYPE;
    if (role == SyntaxRole.EXECUTABLE_NAME) {
      if (parent.feature().filter(kind -> JavaSourceKind.RECORD.name().equals(kind.identifier())).isEmpty()
          || !contexts.at(SourceContext.Partition.TREE, file, path.child(Role.RETURN_TYPE, 0)).isEmpty()) {
        return Optional.empty();
      }
      anchor = Role.BODY;
    }
    return contexts.at(SourceContext.Partition.TREE, file, path.child(anchor, 0)).stream().flatMap(context -> context.origins().stream())
        .findFirst();
  }

  private static boolean acceptsName(SourceContext parent, SyntaxRole role) {
    if (role == SyntaxRole.PARAMETER_NAME) {
      return parent.declarationName().filter(slot -> slot.role() == SyntaxRole.EXECUTABLE_NAME).isPresent();
    }
    return parent.feature().map(LanguageFeature::identifier).filter(EXECUTABLE_CONTAINERS::contains).isPresent();
  }

  /**
   * Recovers unlocated names from independently captured written getters before producer reconciliation.
   *
   * @param inventory
   *          original parsed obligations
   * @param contexts
   *          indexed original contexts
   * @return revised inventory only when the original written evidence establishes a missing identifier
   */
  public static Optional<SourceCoverageInventory> recoverSpellings(SourceCoverageInventory inventory, CoverageContextIndex contexts) {
    var admission = new DeclarationNameAdmission(inventory, contexts);
    var recovered = new HashMap<Address, SourceContext>();
    for (var owner : inventory.contexts()) {
      admission.recoverSpelling(owner).ifPresent(context -> recovered.put(context.address(), context));
    }
    if (recovered.isEmpty()) {
      return Optional.empty();
    }
    var updated = inventory.contexts().stream().map(owner -> recovered.getOrDefault(owner.address(), owner)).toList();
    return Optional.of(new SourceCoverageInventory(inventory.snapshot(), inventory.release(), inventory.contractIdentity(), updated,
        inventory.writtenExpressions()));
  }

  private Optional<SourceContext> recoverSpelling(SourceContext owner) {
    return owner.declarationName().filter(slot -> slot.spelling().isEmpty()).flatMap(slot -> {
      var spelling = parsedParent(owner.address())
          .flatMap(parent -> corroboratedSpelling(owner, parent, slot, grammaticalToken(owner, parent, slot.role())));
      if (spelling.isEmpty()) {
        return Optional.empty();
      }
      var identified = new DeclarationNameEvidence(slot.role(), spelling, Optional.empty());
      return Optional.of(new SourceContext(owner.address(), owner.feature(), owner.origins(), owner.writtenValue(),
          owner.requiresAttribution(), Optional.of(identified)));
    });
  }

  /**
   * Retains independently known spelling when a producer omitted only the projected name.
   *
   * @param aggregate
   *          actual source projection
   * @param contexts
   *          independently captured parsed contexts
   * @return the projection with any missing fallback spelling reconciled before facts are computed
   */
  public static JavaAstAggregate reconcile(JavaAstAggregate aggregate, CoverageContextIndex contexts) {
    var spellings = new HashMap<String, String>();
    for (var node : aggregate.nodes()) {
      if (node.declarationName().filter(slot -> slot.spelling().isEmpty()).isPresent()) {
        aggregate.writtenSourceAssociation(node.nodeId()).stream()
            .flatMap(source -> contexts.at(SourceContext.Partition.TREE, source.sourceFileKey(), source.ownerPath()).stream())
            .flatMap(context -> context.declarationName().stream()).flatMap(slot -> slot.spelling().stream()).findFirst()
            .ifPresent(spelling -> spellings.put(node.nodeId(), spelling));
      }
    }
    if (spellings.isEmpty()) {
      return aggregate;
    }
    var copies = new HashMap<String, SyntaxNode>();
    var values = SourceValueCapture.capture(aggregate);
    var sources = values.sources().stream().map(source -> {
      var root = reconcileNode(source.root(), spellings, copies);
      return new SyntaxSourceContribution(source.sourceFileKey(), root,
          source.nodes().stream().map(node -> copies.getOrDefault(node.nodeId(), node)).toList(), source.structuralEdges(),
          source.semanticEdges());
    }).toList();
    var bodies = values.bodies().stream()
        .map(body -> new CopiedAstValues.Body(body.methodKey(), copies.getOrDefault(body.root().nodeId(), body.root()), body.origin(),
            body.uses(), body.invocations(), body.staticAccesses(), body.concatenations(), body.constructors(),
            body.attributedOccurrences()))
        .toList();
    var scopes = values.scopes().stream()
        .map(scope -> new CopiedAstValues.Scope(scope.scope(), copies.getOrDefault(scope.root().nodeId(), scope.root()), scope.uses(),
            scope.invocations(), scope.staticAccesses(), scope.concatenations(), scope.attributedOccurrences()))
        .toList();
    return AstValueAdmission.admit(new CopiedAstValues(values.snapshot(), sources, bodies, values.memberOrders(), values.associations(),
        values.declarationTypes(), scopes));
  }

  private static SyntaxNode reconcileNode(SyntaxNode node, Map<String, String> spellings, Map<String, SyntaxNode> copies) {
    var children = node.children().stream()
        .map(child -> new SyntaxChild(child.role(), child.position(), reconcileNode(child.node(), spellings, copies))).toList();
    var spelling = spellings.get(node.nodeId());
    if (spelling == null && node.children().stream().noneMatch(child -> copies.containsKey(child.node().nodeId()))) {
      return node;
    }
    var value = spelling == null ? node.value() : node.value(NamedDeclaration.class).withUnlocatedSpelling(spelling);
    var updated = node.origin()
        .map(origin -> SyntaxNode.source(node.sourceFileKey(), node.structuralPath(), node.sourceKind(), node.syntaxKind(), node.type(),
            value, children, node.semanticReference(), origin))
        .orElseGet(() -> SyntaxNode.withoutDirectSource(node.sourceFileKey(), node.structuralPath(), node.sourceKind(), node.syntaxKind(),
            node.type(), value, children, node.semanticReference()));
    copies.put(node.nodeId(), updated);
    return updated;
  }

  static void validate(JavaAstAggregate aggregate, CoverageContextIndex contexts) {
    for (var owner : aggregate.nodes()) {
      owner.declarationName().ifPresent(name -> validateOwner(aggregate, contexts, owner, name));
    }
  }

  private static void validateOwner(JavaAstAggregate aggregate, CoverageContextIndex contexts, SyntaxNode owner,
      DeclarationNameEvidence name) {
    var association = aggregate.writtenSourceAssociation(owner.nodeId());
    var file = owner.sourceFileKey();
    if (association.isEmpty() && name.origin().isEmpty()
        && contexts.at(SourceContext.Partition.TREE, file, SourceOwnerPath.root()).isEmpty()) {
      return;
    }
    var original = association.orElseThrow(() -> new IllegalArgumentException("A declaration name requires its original parsed owner"));
    var trees = contexts.at(SourceContext.Partition.TREE, file, original.ownerPath());
    if (trees.size() != 1 || !trees.getFirst().origins().equals(owner.origin().stream().toList())) {
      throw new IllegalArgumentException("A declaration name requires its independent parsed owner range");
    }
    var expected = trees.getFirst().declarationName()
        .orElseThrow(() -> new IllegalArgumentException("Missing parsed declaration name slot"));
    if (name.role() != expected.role() || !name.spelling().equals(expected.spelling())
        || (name.origin().isPresent() && !name.origin().equals(expected.origin()))) {
      throw new IllegalArgumentException("Declaration name contradicts its independent parsed slot");
    }
  }
}
