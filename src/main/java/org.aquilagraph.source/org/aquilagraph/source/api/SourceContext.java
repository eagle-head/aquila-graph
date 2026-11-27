package org.aquilagraph.source.api;

import org.aquilagraph.source.api.CoveragePropertyValue.Item;
import org.aquilagraph.source.api.CoveragePropertyValue.Provenance;
import org.aquilagraph.source.api.CoveragePropertyValue.State;
import org.aquilagraph.source.api.SourceOwnerPath.Role;
import org.aquilagraph.source.api.SyntaxValue.ImportDeclaration;

import java.util.List;
import java.util.Set;
import java.util.Objects;
import java.util.Optional;
import org.aquilagraph.identity.api.SourceSpan;

/**
 * One input-local source obligation captured independently of emitted outcomes.
 *
 * @param address
 *          exact source owner, partition, role, and position
 * @param feature
 *          known policy feature, when present
 * @param origins
 *          copied source spans belonging to the captured source
 * @param writtenValue
 *          independently copied accessor state, invocation selector, selected keyword, or unlocated identifier spelling, when present
 * @param modifierEncounters
 *          independent keyword slots on an original modifier tree
 * @param memberName
 *          original terminal identifier of an expression selection, if applicable
 * @param declarationName
 *          original parsed declaration slot, if applicable
 * @param requiresAttribution
 *          whether the obligation requires a later semantic projection
 */
public record SourceContext(Address address, Optional<LanguageFeature> feature, List<SourceSpan> origins,
    Optional<CoveragePropertyValue> writtenValue, boolean requiresAttribution, Optional<DeclarationNameEvidence> declarationName,
    Optional<MemberNameEvidence> memberName, List<ModifierEncounter> modifierEncounters) {
  /**
   * Constructs a parsed context without modifier keyword encounters.
   * 
   * @param address
   *          original parsed address
   * @param feature
   *          original feature
   * @param origins
   *          physical owner bounds
   * @param writtenValue
   *          captured accessor value
   * @param requiresAttribution
   *          whether attribution is required
   * @param declarationName
   *          parsed declaration slot
   * @param memberName
   *          parsed member name
   */
  public SourceContext(Address address, Optional<LanguageFeature> feature, List<SourceSpan> origins,
      Optional<CoveragePropertyValue> writtenValue, boolean requiresAttribution, Optional<DeclarationNameEvidence> declarationName,
      Optional<MemberNameEvidence> memberName) {
    this(address, feature, origins, writtenValue, requiresAttribution, declarationName, memberName, List.of());
  }

  /**
   * Creates a context carrying declaration evidence.
   *
   * @param address
   *          original parsed address
   * @param feature
   *          parsed feature
   * @param origins
   *          physical owner bounds
   * @param writtenValue
   *          parsed accessor value
   * @param requiresAttribution
   *          whether attribution is required
   * @param declarationName
   *          captured declaration name slot
   */
  public SourceContext(Address address, Optional<LanguageFeature> feature, List<SourceSpan> origins,
      Optional<CoveragePropertyValue> writtenValue, boolean requiresAttribution, Optional<DeclarationNameEvidence> declarationName) {
    this(address, feature, origins, writtenValue, requiresAttribution, declarationName, Optional.empty());
  }

  /**
   * Creates a context without a written declaration slot.
   *
   * @param address
   *          parsed address
   * @param feature
   *          observed feature
   * @param origins
   *          original source spans
   * @param writtenValue
   *          captured property
   * @param requiresAttribution
   *          whether attribution is required
   */
  public SourceContext(Address address, Optional<LanguageFeature> feature, List<SourceSpan> origins,
      Optional<CoveragePropertyValue> writtenValue, boolean requiresAttribution) {
    this(address, feature, origins, writtenValue, requiresAttribution, Optional.empty());
  }

  private static final String TREE_ROLE = "tree";
  private static final String IMPORT_FORM = "import-form";
  private static final String IMPORT_COMPONENT = "import-component";
  private static final CoveragePropertyValue IMPORT_WILDCARD = new CoveragePropertyValue(State.SCALAR,
      List.of(new Item("import-wildcard", "*", Provenance.WRITTEN)));

  /**
   * Captures the form of an original parsed import independently of its public syntax.
   *
   * @param form
   *          flags of the original compiler import
   * @return its source-owned inventory value
   */
  public static CoveragePropertyValue importFormValue(ImportDeclaration form) {
    var kind = form.moduleImport() ? "module" : form.staticImport() ? "static" : "ordinary";
    var spelling = form.onDemand() ? kind + "-on-demand" : kind;
    return new CoveragePropertyValue(State.SCALAR, List.of(new Item(IMPORT_FORM, spelling, Provenance.WRITTEN)));
  }

  /**
   * Captures the interpreted identifier at an original named import subtree.
   *
   * @param spelling
   *          interpreted terminal returned by the parser
   * @return independent import-name evidence
   */
  public static CoveragePropertyValue importComponentValue(String spelling) {
    SyntaxValueSupport.requireWrittenIdentifier(spelling);
    return new CoveragePropertyValue(State.SCALAR, List.of(new Item(IMPORT_COMPONENT, spelling, Provenance.WRITTEN)));
  }

  /**
   * Returns the structural evidence for the outer selector of an on-demand import.
   *
   * @return the captured wildcard marker
   */
  public static CoveragePropertyValue importWildcardValue() {
    return IMPORT_WILDCARD;
  }

  /**
   * Checks whether this original selector is a wildcard.
   *
   * @return whether the import ends in this wildcard
   */
  public boolean isImportWildcard() {
    return address.partition() == Partition.TREE && writtenValue.equals(Optional.of(IMPORT_WILDCARD));
  }

  Optional<Address> expectedImportWildcard() {
    return treeItem(IMPORT_FORM).filter(form -> "ordinary-on-demand".equals(form) || "static-on-demand".equals(form))
        .map(form -> new Address(address.sourceFileKey(), Partition.TREE, address.ownerPath().child(Role.IMPORT_NAME, 0), TREE_ROLE, 0));
  }

  /**
   * Returns the original import component spelling.
   *
   * @return independently parsed terminal spelling, if known
   */
  public Optional<String> importComponent() {
    return writtenValue.filter(value -> address.partition() == Partition.TREE).map(value -> value.items().getFirst())
        .filter(item -> IMPORT_COMPONENT.equals(item.identity())).map(Item::value);
  }

  private static final String SELECTED_KEYWORD = "selected-keyword";
  private static final String UNLOCATED_IDENTIFIER = "unlocated-identifier";
  private static final String METHOD_IDENTIFIER = "method-identifier";
  private static final String CONSTRUCTOR_SELECTOR = "constructor-selector";
  /** Validates immutable source-owned context evidence. */
  public SourceContext {
    modifierEncounters = List.copyOf(modifierEncounters);
    if (!modifierEncounters.isEmpty() && (address.partition() != Partition.TREE || !"tree".equals(address.role()) || address.ordinal() != 0
        || feature.filter(item -> item.identifier().equals(JavaSourceKind.MODIFIERS.name())).isEmpty()
        || address.ownerPath().lastStep().filter(step -> step.role() == Role.MODIFIERS && step.ordinal() == 0).isEmpty())) {
      throw new IllegalArgumentException("Modifier encounters require their original modifier tree");
    }
    Objects.requireNonNull(address, "address");
    Objects.requireNonNull(feature, "feature");
    origins = List.copyOf(Objects.requireNonNull(origins, "origins"));
    Objects.requireNonNull(writtenValue, "writtenValue");
    if (origins.stream().anyMatch(origin -> !origin.sourceFileKey().equals(address.sourceFileKey()))) {
      throw new IllegalArgumentException("Context origins must belong to the captured source");
    }
    if (Objects.requireNonNull(memberName, "memberName").isPresent() && (address.partition() != Partition.TREE
        || !TREE_ROLE.equals(address.role()) || address.ordinal() != 0 || requiresAttribution || writtenValue.isPresent()
        || feature.filter(tree -> tree.category() == LanguageFeatureCategory.COMPILER_TREE_KIND
            && tree.identifier().equals(JavaSourceKind.MEMBER_SELECT.name())).isEmpty()
        || (memberName.orElseThrow().origin().isPresent() && origins.size() != 1))) {
      throw new IllegalArgumentException("A member identifier requires its original parsed selection");
    }
    Objects.requireNonNull(declarationName, "declarationName");
    if (address.partition() == Partition.TREE
        && (address.ownerPath().isImportName() || address.ownerPath().lastStep().filter(step -> step.role() == Role.IMPORT).isPresent())
        && (memberName.isPresent() || declarationName.isPresent() || requiresAttribution || origins.size() > 1
            || !TREE_ROLE.equals(address.role()) || address.ordinal() != 0)) {
      throw new IllegalArgumentException("An original import name requires source-only import evidence");
    }
    if (declarationName.isPresent()) {
      var name = declarationName.orElseThrow();
      var kind = name.role() == SyntaxRole.PARAMETER_NAME ? JavaSourceKind.VARIABLE : JavaSourceKind.METHOD;
      if (address.partition() != Partition.TREE || !TREE_ROLE.equals(address.role()) || address.ordinal() != 0 || requiresAttribution
          || writtenValue.isPresent()
          || feature
              .filter(value -> value.category() == LanguageFeatureCategory.COMPILER_TREE_KIND && value.identifier().equals(kind.name()))
              .isEmpty()
          || (kind == JavaSourceKind.VARIABLE && address.ownerPath().lastStep().filter(step -> step.role() == Role.PARAMETER).isEmpty())
          || (name.origin().isPresent()
              && (origins.size() != 1 || !name.origin().orElseThrow().sourceFileKey().equals(address.sourceFileKey())
                  || name.origin().orElseThrow().startOffset() < origins.getFirst().startOffset()
                  || name.origin().orElseThrow().endOffsetExclusive() > origins.getFirst().endOffsetExclusive()))) {
        throw new IllegalArgumentException("A declaration name must belong to its original parsed declaration");
      }
    }
    if (address.partition() == Partition.TREE && writtenValue.isPresent()) {
      var value = writtenValue.orElseThrow();
      if (requiresAttribution || !TREE_ROLE.equals(address.role()) || address.ordinal() != 0
          || feature.filter(tree -> tree.category() == LanguageFeatureCategory.COMPILER_TREE_KIND
              && (tree.identifier().equals(JavaSourceKind.IMPORT.name()) || tree.identifier().equals(JavaSourceKind.IDENTIFIER.name())
                  || tree.identifier().equals(JavaSourceKind.MEMBER_SELECT.name())))
              .isEmpty()
          || value.items().size() != 1 || !validTreeValue(address.ownerPath(), feature.orElseThrow(), origins, value)) {
        throw new IllegalArgumentException("A parsed tree value must match its original identifier or invocation selector");
      }
    }
    if (address.partition() == Partition.MODULE_ENDPOINT) {
      var steps = address.ownerPath().steps();
      if (!requiresAttribution || feature.isPresent() || writtenValue.isPresent() || origins.size() > 1 || steps.size() < 2
          || steps.get(steps.size() - 2).role() != Role.DIRECTIVE
          || (steps.getLast().role() != Role.SERVICE_NAME && steps.getLast().role() != Role.IMPLEMENTATION_NAME)
          || !steps.getLast().role().name().equals(address.role()) || steps.getLast().ordinal() != address.ordinal()) {
        throw new IllegalArgumentException("A module endpoint context requires its exact parsed operand role, position and origin");
      }
    }
  }

  /**
   * Captures the interpreted name from an original method-select tree independently of its range.
   *
   * @param spelling
   *          original interpreted identifier
   * @return the named selector's written evidence
   */
  public static CoveragePropertyValue methodSelectorValue(String spelling) {
    SyntaxValueSupport.requireWrittenIdentifier(spelling);
    return new CoveragePropertyValue(State.SCALAR, List.of(new Item(METHOD_IDENTIFIER, spelling, Provenance.WRITTEN)));
  }

  /**
   * Captures an original constructor delegation independently of executable resolution.
   *
   * @param form
   *          original this, super, or qualified super selection
   * @return the constructor selector's written evidence
   */
  public static CoveragePropertyValue constructorSelectorValue(InvocationForm form) {
    if (form != InvocationForm.THIS_CONSTRUCTOR && form != InvocationForm.SUPER_CONSTRUCTOR
        && form != InvocationForm.QUALIFIED_SUPER_CONSTRUCTOR) {
      throw new IllegalArgumentException("An original constructor selector requires a delegation form");
    }
    return new CoveragePropertyValue(State.SCALAR, List.of(new Item(CONSTRUCTOR_SELECTOR, form.name(), Provenance.WRITTEN)));
  }

  /**
   * Captures the interpreted spelling of an original identifier with unavailable physical bounds.
   *
   * @param spelling
   *          original interpreted identifier
   * @return independently known spelling
   */
  public static CoveragePropertyValue unlocatedIdentifierValue(String spelling) {
    SyntaxValueSupport.requireWrittenIdentifier(spelling);
    return new CoveragePropertyValue(State.SCALAR, List.of(new Item(UNLOCATED_IDENTIFIER, spelling, Provenance.WRITTEN)));
  }

  /**
   * Captures the grammatical keyword directly from a parsed member-select tree.
   *
   * @param keyword
   *          original terminal keyword
   * @return original keyword evidence independent of its physical extent
   */
  public static CoveragePropertyValue selectedKeywordValue(SelectedKeyword keyword) {
    return new CoveragePropertyValue(State.SCALAR, List.of(new Item(SELECTED_KEYWORD, keyword.name(), Provenance.WRITTEN)));
  }

  private static boolean validTreeValue(SourceOwnerPath path, LanguageFeature feature, List<SourceSpan> origins,
      CoveragePropertyValue value) {
    var item = value.items().getFirst();
    var selector = path.lastStep().filter(step -> step.role() == Role.METHOD_SELECT);
    if (JavaSourceKind.IMPORT.name().equals(feature.identifier())) {
      return path.steps().size() == 1 && path.steps().getFirst().role() == Role.IMPORT && IMPORT_FORM.equals(item.identity())
          && value.state() == State.SCALAR && item.provenance() == Provenance.WRITTEN
          && Set.of("ordinary", "ordinary-on-demand", "static", "static-on-demand", "module").contains(item.value());
    }
    if (path.isImportName()) {
      if (IMPORT_COMPONENT.equals(item.identity())) {
        return value.equals(importComponentValue(item.value()));
      }
      return path.lastStep().orElseThrow().role() == Role.IMPORT_NAME && JavaSourceKind.MEMBER_SELECT.name().equals(feature.identifier())
          && value.equals(IMPORT_WILDCARD);
    }
    if (SELECTED_KEYWORD.equals(item.identity())) {
      return selector.isEmpty() && JavaSourceKind.MEMBER_SELECT.name().equals(feature.identifier())
          && value.equals(selectedKeywordValue(SelectedKeyword.valueOf(item.value())));
    }
    if (UNLOCATED_IDENTIFIER.equals(item.identity())) {
      return selector.isEmpty() && origins.isEmpty() && JavaSourceKind.IDENTIFIER.name().equals(feature.identifier())
          && value.equals(unlocatedIdentifierValue(item.value()));
    }
    return selector.filter(step -> step.ordinal() == 0).isPresent() && validSelectorValue(value, feature);
  }

  private static boolean validSelectorValue(CoveragePropertyValue value, LanguageFeature feature) {
    var item = value.items().getFirst();
    if (CONSTRUCTOR_SELECTOR.equals(item.identity())) {
      var form = InvocationForm.valueOf(item.value());
      return value.equals(constructorSelectorValue(form))
          && (form == InvocationForm.QUALIFIED_SUPER_CONSTRUCTOR) == JavaSourceKind.MEMBER_SELECT.name().equals(feature.identifier());
    }
    return METHOD_IDENTIFIER.equals(item.identity()) && value.equals(methodSelectorValue(item.value()));
  }

  /**
   * Returns the independently captured interpreted method name on its original tree context.
   *
   * @return the known selector spelling, including when its physical range was unavailable
   */
  public Optional<String> parsedMethodName() {
    return treeItem(METHOD_IDENTIFIER);
  }

  /**
   * Returns the original constructor keyword and its qualification, when present.
   *
   * @return original written constructor delegation
   */
  public Optional<InvocationForm> parsedConstructorForm() {
    return treeItem(CONSTRUCTOR_SELECTOR).map(InvocationForm::valueOf);
  }

  /**
   * Returns the parsed identifier spelling when its original physical bounds were unavailable.
   *
   * @return independently captured interpreted spelling
   */
  public Optional<String> unlocatedIdentifierSpelling() {
    return treeItem(UNLOCATED_IDENTIFIER);
  }

  /**
   * Returns the keyword that distinguishes a class literal or a qualified receiver from an ordinary member name.
   *
   * @return the original grammatical keyword, including when its extent is unavailable
   */
  public Optional<SelectedKeyword> selectedKeyword() {
    return treeItem(SELECTED_KEYWORD).map(SelectedKeyword::valueOf);
  }

  private Optional<String> treeItem(String identity) {
    return address.partition() == Partition.TREE
        ? writtenValue.map(value -> value.items().getFirst()).filter(item -> identity.equals(item.identity())).map(Item::value)
        : Optional.empty();
  }

  /** Independent evidence partitions in retained producer order. */
  public enum Partition {
    /** Parsed tree encounters. */
    TREE,
    /** Written declaration-header type slots. */
    TYPE,
    /** Recursive written type syntax beneath independently captured declaration and body slots. */
    WRITTEN_TYPE_USE,
    /** Translation-owned policy encounters. */
    TRANSLATION,
    /** Written declaration accessors. */
    WRITTEN_PROPERTY,
    /** Attributed declaration accessors. */
    ATTRIBUTED_PROPERTY,
    /** Written standalone body declarations absent from the public compiler tree list. */
    EMPTY_BODY_DECLARATION,
    /** A written empty declaration directly owned by an ordinary or compact unit. */
    EMPTY_UNIT_DECLARATION,
    /** Independently captured written expression topology beneath a normalization anchor. */
    WRITTEN_EXPRESSION,
    /** Independently captured module service/provider operand target. */
    MODULE_ENDPOINT;

    /**
     * Identifies independent expectations for written empty declarations.
     *
     * @return whether this partition describes an empty declaration
     */
    public boolean isEmptyDeclaration() {
      return this == EMPTY_BODY_DECLARATION || this == EMPTY_UNIT_DECLARATION;
    }
  }

  /**
   * Source owner topology and role-local position; this is not a persisted identity.
   *
   * @param sourceFileKey
   *          captured source identity
   * @param partition
   *          independent evidence partition
   * @param ownerPath
   *          original parsed owner topology
   * @param role
   *          exact context role or accessor identity
   * @param ordinal
   *          nonnegative position within the role
   */
  public record Address(String sourceFileKey, Partition partition, SourceOwnerPath ownerPath, String role, int ordinal) {
    /** Validates the input-local address. */
    public Address {
      Objects.requireNonNull(sourceFileKey, "sourceFileKey");
      Objects.requireNonNull(partition, "partition");
      Objects.requireNonNull(ownerPath, "ownerPath");
      Objects.requireNonNull(role, "role");
      if (sourceFileKey.isBlank() || role.isBlank() || ordinal < 0) {
        throw new IllegalArgumentException("Context addresses require source, owner topology, role and nonnegative positions");
      }
    }
  }
}
