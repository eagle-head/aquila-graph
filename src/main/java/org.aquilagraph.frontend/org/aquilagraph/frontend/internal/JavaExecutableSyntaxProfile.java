package org.aquilagraph.frontend.internal;

import org.aquilagraph.source.api.MemberNameEvidence;
import com.sun.source.tree.ArrayAccessTree;
import com.sun.source.tree.AssignmentTree;
import com.sun.source.tree.AssertTree;
import com.sun.source.tree.SynchronizedTree;
import com.sun.source.tree.BinaryTree;
import com.sun.source.tree.BlockTree;
import com.sun.source.tree.BreakTree;
import com.sun.source.tree.ContinueTree;
import com.sun.source.tree.DoWhileLoopTree;
import com.sun.source.tree.EnhancedForLoopTree;
import com.sun.source.tree.ForLoopTree;
import com.sun.source.tree.LabeledStatementTree;
import com.sun.source.tree.WhileLoopTree;
import com.sun.source.tree.CaseTree;
import com.sun.source.tree.CatchTree;
import com.sun.source.tree.CompoundAssignmentTree;
import com.sun.source.tree.ConditionalExpressionTree;
import com.sun.source.tree.ConstantCaseLabelTree;
import com.sun.source.tree.DefaultCaseLabelTree;
import com.sun.source.tree.EmptyStatementTree;
import com.sun.source.tree.ExpressionStatementTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.IfTree;
import com.sun.source.tree.LiteralTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.NewClassTree;
import com.sun.source.tree.NewArrayTree;
import com.sun.source.tree.ParenthesizedTree;
import com.sun.source.tree.ReturnTree;
import com.sun.source.tree.SwitchExpressionTree;
import com.sun.source.tree.SwitchTree;
import com.sun.source.tree.PatternCaseLabelTree;
import com.sun.source.tree.ThrowTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.TryTree;
import com.sun.source.tree.TypeCastTree;
import com.sun.source.tree.UnaryTree;
import com.sun.source.tree.VariableTree;
import com.sun.source.tree.LambdaExpressionTree;
import com.sun.source.tree.MemberReferenceTree;
import com.sun.source.tree.InstanceOfTree;
import com.sun.source.tree.BindingPatternTree;
import com.sun.source.tree.DeconstructionPatternTree;
import com.sun.source.tree.AnyPatternTree;
import com.sun.source.tree.ArrayTypeTree;
import com.sun.source.tree.AnnotatedTypeTree;
import com.sun.source.tree.YieldTree;
import com.sun.source.util.SimpleTreeVisitor;
import com.sun.source.util.TreePath;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import org.aquilagraph.frontend.internal.ParsedInvocationSelector.Form;
import org.aquilagraph.source.api.InvocationForm;
import org.aquilagraph.source.api.InvocationSemantics;
import org.aquilagraph.source.api.InvocationSelection;
import org.aquilagraph.source.api.JavaTypeCategory;
import org.aquilagraph.source.api.ReferenceKind;
import org.aquilagraph.source.api.SemanticReference;
import org.aquilagraph.source.api.SyntaxKind;
import org.aquilagraph.source.api.SyntaxOperator;
import org.aquilagraph.source.api.SyntaxRole;
import org.aquilagraph.source.api.SyntaxStructuralPath;
import org.aquilagraph.source.api.SyntaxType;
import org.aquilagraph.source.api.SyntaxValue;
import org.jspecify.annotations.Nullable;
import org.aquilagraph.source.api.ModifierHeader;
import org.aquilagraph.source.api.SyntaxValue.LocalDeclaration;

final class JavaExecutableSyntaxProfile extends SimpleTreeVisitor<SyntaxNodeMapping, JavaExecutableSyntaxProfile.MappingContext> {
  private static final String THIS_NAME = "this";
  private static final String SUPER_NAME = "super";
  private final SemanticResolver semantics;
  private final ParsedTreeInventory inventory;
  private final JavaExecutableProjectionContext context;

  JavaExecutableSyntaxProfile(SemanticResolver semantics, ParsedTreeInventory inventory, JavaExecutableProjectionContext context) {
    this.semantics = Objects.requireNonNull(semantics, "semantics");
    this.inventory = Objects.requireNonNull(inventory, "inventory");
    this.context = Objects.requireNonNull(context, "context");
  }

  SyntaxNodeMapping describe(Tree tree, TreePath treePath, SyntaxStructuralPath structuralPath) {
    context.requireProjection();
    Objects.requireNonNull(tree, "tree");
    Objects.requireNonNull(treePath, "treePath");
    Objects.requireNonNull(structuralPath, "structuralPath");
    return tree.accept(this, new MappingContext(treePath, structuralPath));
  }

  Map<Tree, CompilerOperand> compilerOperands(TreePath root, SyntaxStructuralPath address) {
    var operands = new IdentityHashMap<Tree, CompilerOperand>();
    collectCompilerOperands(root, address, operands);
    return operands;
  }

  private void collectCompilerOperands(TreePath path, SyntaxStructuralPath address, Map<Tree, CompilerOperand> operands) {
    var tree = path.getLeaf();
    operands.put(tree, new CompilerOperand(path, address));
    if (tree.getKind() == Tree.Kind.PLUS || tree.getKind() == Tree.Kind.MINUS) {
      for (var child : describe(tree, path, address).children()) {
        collectCompilerOperands(child.treePath(), child.structuralPath(), operands);
      }
    }
  }

  record CompilerOperand(TreePath path, SyntaxStructuralPath address) {
  }

  @Override
  public SyntaxNodeMapping visitBlock(BlockTree block, MappingContext context) {
    var children = new ChildMappings(context);
    children.addSequence(SyntaxRole.STATEMENT, block.getStatements());
    return accepted(SyntaxKind.BLOCK, children);
  }

  @Override
  public SyntaxNodeMapping visitVariable(VariableTree variable, MappingContext context) {
    var children = new ChildMappings(context);
    children.add(SyntaxRole.INITIALIZER, variable.getInitializer());
    var unnamed = variable.getName().length() == 0;
    return accepted(SyntaxKind.LOCAL_DECLARATION,
        new LocalDeclaration(unnamed ? "_" : variable.getName().toString(), Optional.empty(), ModifierHeader.EMPTY, Optional.empty()),
        children, unnamed ? Optional.empty() : semantics.reference(context.treePath(), ReferenceKind.LOCAL));
  }

  @Override
  public SyntaxNodeMapping visitExpressionStatement(ExpressionStatementTree statement, MappingContext context) {
    return acceptedWithChild(SyntaxKind.EXPRESSION_STATEMENT, context, SyntaxRole.EXPRESSION, statement.getExpression());
  }

  @Override
  public SyntaxNodeMapping visitLambdaExpression(LambdaExpressionTree lambda, MappingContext context) {
    var children = new ChildMappings(context);
    children.addSequence(SyntaxRole.PARAMETER, lambda.getParameters());
    children.add(SyntaxRole.BODY, lambda.getBody());
    return accepted(SyntaxKind.LAMBDA_EXPRESSION, children);
  }

  @Override
  public SyntaxNodeMapping visitInstanceOf(InstanceOfTree test, MappingContext context) {
    var children = new ChildMappings(context);
    children.add(SyntaxRole.EXPRESSION, test.getExpression());
    children.add(SyntaxRole.PATTERN, test.getPattern());
    return accepted(SyntaxKind.INSTANCE_OF, children);
  }

  @Override
  public SyntaxNodeMapping visitBindingPattern(BindingPatternTree pattern, MappingContext context) {
    var children = new ChildMappings(context);
    children.add(SyntaxRole.PARAMETER, pattern.getVariable());
    return accepted(SyntaxKind.BINDING_PATTERN, new SyntaxValue.PatternBinding(Optional.empty()), children);
  }

  @Override
  public SyntaxNodeMapping visitDeconstructionPattern(DeconstructionPatternTree pattern, MappingContext context) {
    var children = new ChildMappings(context);
    children.addSequence(SyntaxRole.PATTERN_COMPONENT, pattern.getNestedPatterns());
    return accepted(SyntaxKind.DECONSTRUCTION_PATTERN, children);
  }

  @Override
  public SyntaxNodeMapping visitAnyPattern(AnyPatternTree pattern, MappingContext context) {
    return accepted(SyntaxKind.ANY_PATTERN, new ChildMappings(context));
  }

  @Override
  public SyntaxNodeMapping visitMemberReference(MemberReferenceTree reference, MappingContext context) {
    var children = new ChildMappings(context);
    var qualifier = reference.getQualifierExpression();
    var qualifierPath = new TreePath(context.treePath(), qualifier);
    var constructor = reference.getMode() == MemberReferenceTree.ReferenceMode.NEW;
    var form = constructor
        ? isArrayType(qualifier) ? SyntaxValue.ReferenceQualifier.ARRAY_TYPE : SyntaxValue.ReferenceQualifier.TYPE
        : isSuper(qualifier)
            ? SyntaxValue.ReferenceQualifier.SUPER
            : isQualifiedSuper(qualifier)
                ? SyntaxValue.ReferenceQualifier.QUALIFIED_SUPER
                : isArrayType(qualifier) || semantics.isTypeOrPackage(qualifierPath)
                    ? SyntaxValue.ReferenceQualifier.TYPE
                    : SyntaxValue.ReferenceQualifier.EXPRESSION;
    if (form != SyntaxValue.ReferenceQualifier.TYPE && form != SyntaxValue.ReferenceQualifier.ARRAY_TYPE) {
      children.add(SyntaxRole.QUALIFIER, qualifier);
    }
    var array = form == SyntaxValue.ReferenceQualifier.ARRAY_TYPE;
    var selected = array ? null : semantics.element(context.treePath());
    var executable = selected instanceof ExecutableElement candidate ? candidate : null;
    var selection = array
        ? semantics.explicitType(qualifierPath)
        : executable == null ? SyntaxType.Unresolved.INSTANCE : semantics.declarationType(executable.asType());
    var selectedKind = SyntaxValue.ReferenceSelection.EXECUTABLE;
    if (array) {
      selectedKind = SyntaxValue.ReferenceSelection.ARRAY_CONSTRUCTOR;
    } else if (!constructor && reference.getName().contentEquals("clone") && (isArrayType(qualifier) || semantics
        .explicitType(qualifierPath).knownIdentity().filter(identity -> identity.category() == JavaTypeCategory.ARRAY).isPresent())) {
      selectedKind = SyntaxValue.ReferenceSelection.ARRAY_CLONE;
    }
    var mode = constructor ? SyntaxValue.ReferenceMode.CONSTRUCTOR : SyntaxValue.ReferenceMode.METHOD;
    return accepted(SyntaxKind.MEMBER_REFERENCE,
        new SyntaxValue.MemberReference(constructor ? "new" : reference.getName().toString(), mode, form, selection, selectedKind,
            executable != null && semantics.isStatic(executable)),
        children,
        selectedKind != SyntaxValue.ReferenceSelection.EXECUTABLE
            ? Optional.empty()
            : semantics.reference(context.treePath(), constructor ? ReferenceKind.CONSTRUCTOR : ReferenceKind.METHOD));
  }

  @Override
  public SyntaxNodeMapping visitReturn(ReturnTree statement, MappingContext context) {
    return acceptedWithChild(SyntaxKind.RETURN, context, SyntaxRole.EXPRESSION, statement.getExpression());
  }

  private static boolean isArrayType(Tree tree) {
    return tree instanceof ArrayTypeTree || (tree instanceof AnnotatedTypeTree annotated && isArrayType(annotated.getUnderlyingType()));
  }

  @Override
  public SyntaxNodeMapping visitThrow(ThrowTree statement, MappingContext context) {
    return acceptedWithChild(SyntaxKind.THROW, context, SyntaxRole.EXPRESSION, statement.getExpression());
  }

  @Override
  public SyntaxNodeMapping visitYield(YieldTree statement, MappingContext context) {
    return acceptedWithChild(SyntaxKind.YIELD, context, SyntaxRole.VALUE, statement.getValue());
  }

  @Override
  public SyntaxNodeMapping visitIf(IfTree statement, MappingContext context) {
    var children = new ChildMappings(context);
    children.add(SyntaxRole.CONDITION, statement.getCondition());
    children.add(SyntaxRole.THEN_BRANCH, statement.getThenStatement());
    children.add(SyntaxRole.ELSE_BRANCH, statement.getElseStatement());
    return accepted(SyntaxKind.IF, children);
  }

  @Override
  public SyntaxNodeMapping visitTry(TryTree statement, MappingContext context) {
    var children = new ChildMappings(context);
    children.addAll(SyntaxRole.RESOURCE, statement.getResources());
    children.add(SyntaxRole.TRY_BLOCK, statement.getBlock());
    children.addAll(SyntaxRole.CATCH_CLAUSE, statement.getCatches());
    children.add(SyntaxRole.FINALLY_BLOCK, statement.getFinallyBlock());
    return accepted(SyntaxKind.TRY, children);
  }

  @Override
  public SyntaxNodeMapping visitAssert(AssertTree statement, MappingContext context) {
    var children = new ChildMappings(context);
    children.add(SyntaxRole.CONDITION, statement.getCondition());
    children.add(SyntaxRole.DETAIL, statement.getDetail());
    return accepted(SyntaxKind.ASSERT, children);
  }

  @Override
  public SyntaxNodeMapping visitSynchronized(SynchronizedTree statement, MappingContext context) {
    var children = new ChildMappings(context);
    children.add(SyntaxRole.MONITOR, statement.getExpression());
    children.add(SyntaxRole.BODY, statement.getBlock());
    return accepted(SyntaxKind.SYNCHRONIZED, children);
  }

  @Override
  public SyntaxNodeMapping visitWhileLoop(WhileLoopTree loop, MappingContext context) {
    var children = new ChildMappings(context);
    children.add(SyntaxRole.CONDITION, loop.getCondition());
    children.add(SyntaxRole.BODY, loop.getStatement());
    return accepted(SyntaxKind.WHILE_LOOP, children);
  }

  @Override
  public SyntaxNodeMapping visitDoWhileLoop(DoWhileLoopTree loop, MappingContext context) {
    var children = new ChildMappings(context);
    children.add(SyntaxRole.BODY, loop.getStatement());
    children.add(SyntaxRole.CONDITION, loop.getCondition());
    return accepted(SyntaxKind.DO_WHILE_LOOP, children);
  }

  @Override
  public SyntaxNodeMapping visitForLoop(ForLoopTree loop, MappingContext context) {
    var children = new ChildMappings(context);
    children.addAll(SyntaxRole.INITIALIZER, loop.getInitializer());
    children.add(SyntaxRole.CONDITION, loop.getCondition());
    children.addAll(SyntaxRole.UPDATE, loop.getUpdate());
    children.add(SyntaxRole.BODY, loop.getStatement());
    return accepted(SyntaxKind.FOR_LOOP, children);
  }

  @Override
  public SyntaxNodeMapping visitEnhancedForLoop(EnhancedForLoopTree loop, MappingContext context) {
    var children = new ChildMappings(context);
    children.add(SyntaxRole.PARAMETER, loop.getVariable());
    children.add(SyntaxRole.ITERABLE, loop.getExpression());
    children.add(SyntaxRole.BODY, loop.getStatement());
    return accepted(SyntaxKind.ENHANCED_FOR_LOOP, children);
  }

  @Override
  public SyntaxNodeMapping visitLabeledStatement(LabeledStatementTree statement, MappingContext context) {
    var children = new ChildMappings(context);
    children.add(SyntaxRole.BODY, statement.getStatement());
    return accepted(SyntaxKind.LABELED_STATEMENT, new SyntaxValue.StatementLabel(Optional.of(statement.getLabel().toString())), children);
  }

  @Override
  public SyntaxNodeMapping visitBreak(BreakTree statement, MappingContext context) {
    return accepted(SyntaxKind.BREAK, new SyntaxValue.StatementLabel(Optional.ofNullable(statement.getLabel()).map(Object::toString)),
        new ChildMappings(context));
  }

  @Override
  public SyntaxNodeMapping visitContinue(ContinueTree statement, MappingContext context) {
    return accepted(SyntaxKind.CONTINUE, new SyntaxValue.StatementLabel(Optional.ofNullable(statement.getLabel()).map(Object::toString)),
        new ChildMappings(context));
  }

  @Override
  public SyntaxNodeMapping visitCatch(CatchTree statement, MappingContext context) {
    var children = new ChildMappings(context);
    children.add(SyntaxRole.PARAMETER, statement.getParameter());
    children.add(SyntaxRole.BODY, statement.getBlock());
    return accepted(SyntaxKind.CATCH, children);
  }

  @Override
  public SyntaxNodeMapping visitSwitch(SwitchTree statement, MappingContext context) {
    var children = new ChildMappings(context);
    children.add(SyntaxRole.SELECTOR, statement.getExpression());
    children.addAll(SyntaxRole.CASE, statement.getCases());
    return accepted(SyntaxKind.SWITCH_STATEMENT, children);
  }

  @Override
  public SyntaxNodeMapping visitSwitchExpression(SwitchExpressionTree expression, MappingContext context) {
    var children = new ChildMappings(context);
    children.add(SyntaxRole.SELECTOR, expression.getExpression());
    children.addAll(SyntaxRole.CASE, expression.getCases());
    return accepted(SyntaxKind.SWITCH_EXPRESSION, children);
  }

  @Override
  public SyntaxNodeMapping visitCase(CaseTree caseTree, MappingContext context) {
    var children = new ChildMappings(context);
    var labels = new ArrayList<SyntaxValue.SwitchLabel>();
    var supported = !caseTree.getLabels().isEmpty();
    for (var label : caseTree.getLabels()) {
      supported &= addCaseLabel(label, context, children, labels);
    }
    children.add(SyntaxRole.GUARD, caseTree.getGuard());
    var form = switch (caseTree.getCaseKind()) {
      case RULE -> {
        children.add(SyntaxRole.BODY, caseTree.getBody());
        yield SyntaxValue.SwitchCaseForm.RULE;
      }
      case STATEMENT -> {
        children.addAll(SyntaxRole.STATEMENT, caseTree.getStatements());
        yield SyntaxValue.SwitchCaseForm.STATEMENT_GROUP;
      }
    };
    var defaults = labels.stream().filter(SyntaxValue.SwitchLabel.Default.class::isInstance).count();
    var patterns = labels.stream().filter(SyntaxValue.SwitchLabel.Pattern.class::isInstance).count();
    supported &= defaults <= 1 && (defaults == 0 || labels.size() == 1
        || (labels.size() == 2 && labels.getLast() instanceof SyntaxValue.SwitchLabel.Default
            && caseTree.getLabels().getFirst() instanceof ConstantCaseLabelTree constant
            && constant.getConstantExpression().getKind() == Tree.Kind.NULL_LITERAL));
    supported &= patterns == 0 || patterns == labels.size();
    supported &= caseTree.getGuard() == null || patterns > 0;
    return supported ? accepted(SyntaxKind.CASE, new SyntaxValue.SwitchCase(form, labels), children) : unsupported(caseTree, children);
  }

  private boolean addCaseLabel(Tree label, MappingContext context, ChildMappings children, List<SyntaxValue.SwitchLabel> labels) {
    if (label instanceof DefaultCaseLabelTree) {
      labels.add(SyntaxValue.SwitchLabel.Default.INSTANCE);
      return true;
    }
    if (label instanceof PatternCaseLabelTree patternLabel) {
      var labelPath = new TreePath(context.treePath(), label);
      var pattern = patternLabel.getPattern();
      var childPosition = children.addMultiple(SyntaxRole.LABEL, pattern, new TreePath(labelPath, pattern));
      labels.add(new SyntaxValue.SwitchLabel.Pattern(childPosition));
      return true;
    }
    if (!(label instanceof ConstantCaseLabelTree constantLabel)) {
      return false;
    }
    var labelPath = new TreePath(context.treePath(), label);
    var expression = constantLabel.getConstantExpression();
    var expressionPath = new TreePath(labelPath, expression);
    var childPosition = children.addMultiple(SyntaxRole.LABEL, expression, expressionPath);
    labels.add(new SyntaxValue.SwitchLabel.Expression(childPosition));
    return true;
  }

  @Override
  public SyntaxNodeMapping visitMethodInvocation(MethodInvocationTree invocation, MappingContext context) {
    if (!JavaProjectionIdentity.sameInstance(invocation, context.treePath().getLeaf())) {
      throw new IllegalArgumentException("Method invocation requires its exact compiler tree path");
    }
    var selector = invocation.getMethodSelect();
    var parsed = inventory.invocationSelector(context.treePath());
    var children = new ChildMappings(context);
    if (parsed.isPresent()) {
      var original = parsed.orElseThrow();
      if (!original.representsSelector(selector)) {
        children.addAll(SyntaxRole.ARGUMENT, original.corroboratedArguments(invocation));
        return unsupported(invocation, children);
      }
    }
    var label = ParsedInvocationSelector.selectorLabel(selector).orElseThrow(
        () -> new IllegalArgumentException("Method invocation requires an identifier or member selector: " + selector.getKind()));
    if (parsed.isEmpty() && !inventory.corroboratesCompilerPath(context.treePath())) {
      throw new IllegalArgumentException("Method invocation requires its actual compiler occurrence");
    }
    var grammar = parsed.map(ParsedInvocationSelector::form).orElseGet(() -> ParsedInvocationSelector.classify(selector, label));
    var expectedReference = grammar == Form.NAMED ? ReferenceKind.METHOD : ReferenceKind.CONSTRUCTOR;
    var element = semantics.element(context.treePath());
    var executable = element instanceof ExecutableElement candidate ? candidate : null;
    var form = invocationForm(invocation, grammar, context, executable, children);
    var description = invocationValue(parsed.flatMap(ParsedInvocationSelector::name), form, context, executable);
    children.addAll(SyntaxRole.ARGUMENT, invocation.getArguments());
    var intrinsic = description.semantics().filter(value -> value.selection() == InvocationSelection.ARRAY_CLONE).isPresent();
    return accepted(SyntaxKind.INVOCATION, description, children,
        intrinsic ? Optional.empty() : semantics.reference(context.treePath(), expectedReference));
  }

  private InvocationForm invocationForm(MethodInvocationTree invocation, Form grammar, MappingContext context,
      @Nullable ExecutableElement executable, ChildMappings children) {
    if (grammar == Form.THIS_CONSTRUCTOR) {
      return InvocationForm.THIS_CONSTRUCTOR;
    }
    if (grammar == Form.SUPER_CONSTRUCTOR) {
      return InvocationForm.SUPER_CONSTRUCTOR;
    }
    var selector = invocation.getMethodSelect();
    if (selector instanceof IdentifierTree) {
      return executable != null && semantics.isStatic(executable) ? InvocationForm.STATIC_UNQUALIFIED : InvocationForm.INSTANCE_IMPLICIT;
    }
    var qualifier = ((MemberSelectTree) selector).getExpression();
    var qualifierPath = new TreePath(new TreePath(context.treePath(), selector), qualifier);
    var form = grammar == Form.QUALIFIED_SUPER_CONSTRUCTOR
        ? InvocationForm.QUALIFIED_SUPER_CONSTRUCTOR
        : namedMemberForm(qualifierPath, executable);
    if (form.hasReceiverExpression()) {
      children.add(SyntaxRole.RECEIVER, qualifier, qualifierPath);
    } else if (form != InvocationForm.STATIC_TYPE) {
      children.add(SyntaxRole.QUALIFIER, qualifier, qualifierPath);
    }
    return form;
  }

  private InvocationForm namedMemberForm(TreePath qualifierPath, @Nullable ExecutableElement executable) {
    var qualifier = qualifierPath.getLeaf();
    if (isSuper(qualifier)) {
      return InvocationForm.SUPER;
    }
    if (isQualifiedSuper(qualifier)) {
      return InvocationForm.QUALIFIED_SUPER;
    }
    if (executable != null && semantics.isStatic(executable)) {
      return semantics.isTypeOrPackage(qualifierPath) ? InvocationForm.STATIC_TYPE : InvocationForm.STATIC_EXPRESSION;
    }
    if (isThis(qualifier)) {
      return InvocationForm.INSTANCE_THIS;
    }
    return isQualifiedThis(qualifier) ? InvocationForm.INSTANCE_QUALIFIED_THIS : InvocationForm.INSTANCE_EXPRESSION;
  }

  private SyntaxValue.Invocation invocationValue(Optional<String> unlocatedName, InvocationForm form, MappingContext context,
      @Nullable ExecutableElement executable) {
    var invocationSemantics = executable == null
        ? Optional.<InvocationSemantics>empty()
        : semantics.invocationSemantics(context.treePath(), executable, form);
    return new SyntaxValue.Invocation(unlocatedName, form, invocationSemantics);
  }

  @Override
  public SyntaxNodeMapping visitNewClass(NewClassTree creation, MappingContext context) {
    var children = new ChildMappings(context);
    children.add(SyntaxRole.ENCLOSING_INSTANCE, creation.getEnclosingExpression());
    children.addAll(SyntaxRole.ARGUMENT, creation.getArguments());
    var element = semantics.element(context.treePath());
    var executable = element instanceof ExecutableElement candidate ? candidate : null;
    var form = creation.getEnclosingExpression() == null ? InvocationForm.OBJECT_CREATION : InvocationForm.QUALIFIED_OBJECT_CREATION;
    if (this.context.supportsNestedDeclarations()) {
      children.add(SyntaxRole.CLASS_BODY, creation.getClassBody());
    }
    return creation.getClassBody() == null || this.context.supportsNestedDeclarations()
        ? accepted(SyntaxKind.OBJECT_CREATION, invocationValue(Optional.empty(), form, context, executable), children,
            semantics.reference(context.treePath(), ReferenceKind.CONSTRUCTOR))
        : unsupported(creation, children);
  }

  @Override
  public SyntaxNodeMapping visitMemberSelect(MemberSelectTree selection, MappingContext context) {
    if (selection.getIdentifier().contentEquals("class")) {
      return accepted(SyntaxKind.CLASS_LITERAL);
    }
    if (semantics.isArrayLength(selection, context.treePath())) {
      var children = new ChildMappings(context);
      children.add(SyntaxRole.QUALIFIER, selection.getExpression());
      return accepted(SyntaxKind.ARRAY_LENGTH,
          new SyntaxValue.SelectedMember(inventory.memberName(selection).flatMap(MemberNameEvidence::spelling), false), children);
    }
    if (selection.getIdentifier().contentEquals(THIS_NAME) || selection.getIdentifier().contentEquals(SUPER_NAME)) {
      var receiver = selection.getIdentifier().contentEquals(THIS_NAME)
          ? SyntaxValue.ReceiverKind.QUALIFIED_THIS
          : SyntaxValue.ReceiverKind.QUALIFIED_SUPER;
      return accepted(SyntaxKind.RECEIVER, new SyntaxValue.Receiver(receiver));
    }
    return fieldSelection(selection, context);
  }

  private SyntaxNodeMapping fieldSelection(MemberSelectTree selection, MappingContext context) {
    var children = new ChildMappings(context);
    var element = semantics.element(context.treePath());
    var qualifier = selection.getExpression();
    var qualifierPath = new TreePath(context.treePath(), qualifier);
    SyntaxValue.FieldReceiver receiver;
    if (element != null && semantics.isStatic(element)) {
      if (semantics.isTypeOrPackage(qualifierPath)) {
        receiver = SyntaxValue.FieldReceiver.STATIC_TYPE;
      } else {
        receiver = SyntaxValue.FieldReceiver.STATIC_EXPRESSION;
        children.add(SyntaxRole.RECEIVER, qualifier, qualifierPath);
      }
    } else if (isThis(qualifier)) {
      receiver = SyntaxValue.FieldReceiver.INSTANCE_THIS;
      children.add(SyntaxRole.QUALIFIER, qualifier, qualifierPath);
    } else if (isQualifiedThis(qualifier)) {
      receiver = SyntaxValue.FieldReceiver.INSTANCE_QUALIFIED_THIS;
      children.add(SyntaxRole.QUALIFIER, qualifier, qualifierPath);
    } else if (isSuper(qualifier)) {
      receiver = SyntaxValue.FieldReceiver.SUPER;
      children.add(SyntaxRole.QUALIFIER, qualifier, qualifierPath);
    } else if (isQualifiedSuper(qualifier)) {
      receiver = SyntaxValue.FieldReceiver.QUALIFIED_SUPER;
      children.add(SyntaxRole.QUALIFIER, qualifier, qualifierPath);
    } else {
      receiver = SyntaxValue.FieldReceiver.INSTANCE_EXPRESSION;
      children.add(SyntaxRole.RECEIVER, qualifier, qualifierPath);
    }
    var kind = SyntaxKind.FIELD_ACCESS;
    var referenceKind = element != null && element.getKind() == ElementKind.ENUM_CONSTANT
        ? ReferenceKind.ENUM_CONSTANT
        : ReferenceKind.FIELD;
    return accepted(kind, new SyntaxValue.FieldAccess(inventory.memberName(selection).flatMap(MemberNameEvidence::spelling), receiver),
        children, semantics.reference(context.treePath(), referenceKind));
  }

  @Override
  public SyntaxNodeMapping visitUnary(UnaryTree unary, MappingContext context) {
    var children = new ChildMappings(context);
    children.add(SyntaxRole.OPERAND, unary.getExpression());
    return switch (unary.getKind()) {
      case UNARY_PLUS, UNARY_MINUS, BITWISE_COMPLEMENT, LOGICAL_COMPLEMENT ->
        accepted(SyntaxKind.UNARY, new SyntaxValue.Operator(operator(unary.getKind())), children);
      case PREFIX_INCREMENT, PREFIX_DECREMENT, POSTFIX_INCREMENT, POSTFIX_DECREMENT ->
        accepted(SyntaxKind.UPDATE, new SyntaxValue.Operator(SyntaxOperator.valueOf(unary.getKind().name())), children);
      default -> unsupported(unary, children);
    };
  }

  @Override
  public SyntaxNodeMapping visitBinary(BinaryTree binary, MappingContext context) {
    var children = new ChildMappings(context);
    children.add(SyntaxRole.LEFT_OPERAND, binary.getLeftOperand());
    children.add(SyntaxRole.RIGHT_OPERAND, binary.getRightOperand());
    var kind = switch (binary.getKind()) {
      case CONDITIONAL_AND -> SyntaxKind.CONDITIONAL_AND;
      case CONDITIONAL_OR -> SyntaxKind.CONDITIONAL_OR;
      default -> SyntaxKind.BINARY;
    };
    return accepted(kind, new SyntaxValue.Operator(operator(binary.getKind())), children);
  }

  @Override
  public SyntaxNodeMapping visitAssignment(AssignmentTree assignment, MappingContext context) {
    var children = new ChildMappings(context);
    children.add(SyntaxRole.LOCATION, assignment.getVariable());
    children.add(SyntaxRole.VALUE, assignment.getExpression());
    return accepted(SyntaxKind.ASSIGNMENT, children);
  }

  @Override
  public SyntaxNodeMapping visitCompoundAssignment(CompoundAssignmentTree assignment, MappingContext context) {
    var children = new ChildMappings(context);
    children.add(SyntaxRole.LOCATION, assignment.getVariable());
    children.add(SyntaxRole.RIGHT_OPERAND, assignment.getExpression());
    return accepted(SyntaxKind.COMPOUND_ASSIGNMENT, new SyntaxValue.Operator(SyntaxOperator.valueOf(assignment.getKind().name())),
        children);
  }

  @Override
  public SyntaxNodeMapping visitArrayAccess(ArrayAccessTree access, MappingContext context) {
    var children = new ChildMappings(context);
    children.add(SyntaxRole.ARRAY, access.getExpression());
    children.add(SyntaxRole.INDEX, access.getIndex());
    var kind = SyntaxKind.ARRAY_ACCESS;
    return accepted(kind, children);
  }

  @Override
  public SyntaxNodeMapping visitNewArray(NewArrayTree array, MappingContext context) {
    var children = new ChildMappings(context);
    children.addAll(SyntaxRole.DIMENSION, array.getDimensions());
    if (array.getInitializers() != null) {
      children.addAll(SyntaxRole.ARRAY_ELEMENT, array.getInitializers());
    }
    if ((array.getInitializers() != null && !array.getDimensions().isEmpty())
        || (array.getInitializers() == null && array.getDimensions().isEmpty())) {
      return unsupported(array, children);
    }
    var groups = array.getInitializers() != null && array.getType() != null
        ? List.of(array.getAnnotations().size())
        : array.getDimAnnotations().stream().map(List::size).toList();
    return accepted(SyntaxKind.ARRAY_CREATION,
        new SyntaxValue.ArrayCreation(array.getType() != null, array.getInitializers() != null, groups), children);
  }

  @Override
  public SyntaxNodeMapping visitParenthesized(ParenthesizedTree expression, MappingContext context) {
    return acceptedWithChild(SyntaxKind.PARENTHESIZED, context, SyntaxRole.EXPRESSION, expression.getExpression());
  }

  @Override
  public SyntaxNodeMapping visitTypeCast(TypeCastTree expression, MappingContext context) {
    var children = new ChildMappings(context);
    children.add(SyntaxRole.EXPRESSION, expression.getExpression());
    var typePath = new TreePath(context.treePath(), expression.getType());
    var displayName = semantics.explicitType(typePath) instanceof SyntaxType.Resolved resolved
        ? resolved.identity().displayName()
        : "unresolved";
    return accepted(SyntaxKind.TYPE_CAST, new SyntaxValue.TypeName(displayName), children, semantics.typeReference(typePath));
  }

  @Override
  public SyntaxNodeMapping visitConditionalExpression(ConditionalExpressionTree expression, MappingContext context) {
    var children = new ChildMappings(context);
    children.add(SyntaxRole.CONDITION, expression.getCondition());
    children.add(SyntaxRole.TRUE_EXPRESSION, expression.getTrueExpression());
    children.add(SyntaxRole.FALSE_EXPRESSION, expression.getFalseExpression());
    return accepted(SyntaxKind.CONDITIONAL_EXPRESSION, children);
  }

  @Override
  public SyntaxNodeMapping visitIdentifier(IdentifierTree identifier, MappingContext context) {
    if (identifier.getName().contentEquals(THIS_NAME) || identifier.getName().contentEquals(SUPER_NAME)) {
      var kind = identifier.getName().contentEquals(THIS_NAME) ? SyntaxValue.ReceiverKind.THIS : SyntaxValue.ReceiverKind.SUPER;
      return accepted(SyntaxKind.RECEIVER, new SyntaxValue.Receiver(kind));
    }
    var element = semantics.element(context.treePath());
    if (element != null && (element.getKind() == ElementKind.FIELD || element.getKind() == ElementKind.ENUM_CONSTANT)) {
      var receiver = semantics.isStatic(element)
          ? SyntaxValue.FieldReceiver.STATIC_UNQUALIFIED
          : SyntaxValue.FieldReceiver.INSTANCE_IMPLICIT;
      var kind = SyntaxKind.FIELD_ACCESS;
      var referenceKind = element.getKind() == ElementKind.ENUM_CONSTANT ? ReferenceKind.ENUM_CONSTANT : ReferenceKind.FIELD;
      return accepted(kind, new SyntaxValue.FieldAccess(Optional.of(identifier.getName().toString()), receiver), List.of(),
          semantics.reference(context.treePath(), referenceKind));
    }
    var kind = SyntaxKind.VARIABLE_ACCESS;
    var referenceKind = element != null && element.getKind() == ElementKind.PARAMETER && !semantics.isLambdaParameter(element)
        ? ReferenceKind.PARAMETER
        : ReferenceKind.LOCAL;
    return accepted(kind, new SyntaxValue.SourceSymbol(identifier.getName().toString()), List.of(),
        semantics.reference(context.treePath(), referenceKind));
  }

  @Override
  public SyntaxNodeMapping visitLiteral(LiteralTree literal, MappingContext context) {
    return accepted(SyntaxKind.LITERAL, new SyntaxValue.Literal(String.valueOf(literal.getValue())));
  }

  @Override
  public SyntaxNodeMapping visitEmptyStatement(EmptyStatementTree statement, MappingContext context) {
    return accepted(SyntaxKind.EMPTY);
  }

  @Override
  protected SyntaxNodeMapping defaultAction(Tree tree, MappingContext context) {
    return unsupported(tree, new ChildMappings(context));
  }

  private SyntaxNodeMapping acceptedWithChild(SyntaxKind kind, MappingContext context, SyntaxRole role, @Nullable Tree child) {
    var children = new ChildMappings(context);
    children.add(role, child);
    return accepted(kind, children);
  }

  private static SyntaxNodeMapping accepted(SyntaxKind kind) {
    return accepted(kind, SyntaxValue.None.INSTANCE, List.of(), Optional.empty());
  }

  private static SyntaxNodeMapping accepted(SyntaxKind kind, SyntaxValue value) {
    return accepted(kind, value, List.of(), Optional.empty());
  }

  private static SyntaxNodeMapping accepted(SyntaxKind kind, ChildMappings children) {
    return accepted(kind, SyntaxValue.None.INSTANCE, children.value(), Optional.empty());
  }

  private static SyntaxNodeMapping accepted(SyntaxKind kind, SyntaxValue value, ChildMappings children) {
    return accepted(kind, value, children.value(), Optional.empty());
  }

  private static SyntaxNodeMapping accepted(SyntaxKind kind, SyntaxValue value, ChildMappings children,
      Optional<SemanticReference> reference) {
    return accepted(kind, value, children.value(), reference);
  }

  private static SyntaxNodeMapping accepted(SyntaxKind kind, SyntaxValue value, List<SyntaxChildMapping> children,
      Optional<SemanticReference> reference) {
    return new SyntaxNodeMapping(kind, value, children, reference);
  }

  private static SyntaxNodeMapping unsupported(Tree tree, ChildMappings children) {
    return new SyntaxNodeMapping(SyntaxKind.UNSUPPORTED, new SyntaxValue.Unsupported(tree.getKind().name()), children.value(),
        Optional.empty());
  }

  private static SyntaxOperator operator(Tree.Kind kind) {
    return switch (kind) {
      case UNARY_PLUS -> SyntaxOperator.UNARY_PLUS;
      case UNARY_MINUS -> SyntaxOperator.UNARY_MINUS;
      case BITWISE_COMPLEMENT -> SyntaxOperator.BITWISE_COMPLEMENT;
      case LOGICAL_COMPLEMENT -> SyntaxOperator.LOGICAL_COMPLEMENT;
      case MULTIPLY -> SyntaxOperator.MULTIPLY;
      case DIVIDE -> SyntaxOperator.DIVIDE;
      case REMAINDER -> SyntaxOperator.REMAINDER;
      case PLUS -> SyntaxOperator.PLUS;
      case MINUS -> SyntaxOperator.MINUS;
      case LEFT_SHIFT -> SyntaxOperator.LEFT_SHIFT;
      case RIGHT_SHIFT -> SyntaxOperator.RIGHT_SHIFT;
      case UNSIGNED_RIGHT_SHIFT -> SyntaxOperator.UNSIGNED_RIGHT_SHIFT;
      case LESS_THAN -> SyntaxOperator.LESS_THAN;
      case GREATER_THAN -> SyntaxOperator.GREATER_THAN;
      case LESS_THAN_EQUAL -> SyntaxOperator.LESS_THAN_EQUAL;
      case GREATER_THAN_EQUAL -> SyntaxOperator.GREATER_THAN_EQUAL;
      case EQUAL_TO -> SyntaxOperator.EQUAL_TO;
      case NOT_EQUAL_TO -> SyntaxOperator.NOT_EQUAL_TO;
      case AND -> SyntaxOperator.AND;
      case XOR -> SyntaxOperator.XOR;
      case OR -> SyntaxOperator.OR;
      case CONDITIONAL_AND -> SyntaxOperator.CONDITIONAL_AND;
      case CONDITIONAL_OR -> SyntaxOperator.CONDITIONAL_OR;
      default -> throw new IllegalArgumentException("Not a supported operator: " + kind);
    };
  }

  private static boolean isThis(Tree tree) {
    return tree instanceof IdentifierTree identifier && identifier.getName().contentEquals(THIS_NAME);
  }

  private static boolean isSuper(Tree tree) {
    return tree instanceof IdentifierTree identifier && identifier.getName().contentEquals(SUPER_NAME);
  }

  private static boolean isQualifiedThis(Tree tree) {
    return tree instanceof MemberSelectTree selection && selection.getIdentifier().contentEquals(THIS_NAME);
  }

  private static boolean isQualifiedSuper(Tree tree) {
    return tree instanceof MemberSelectTree selection && selection.getIdentifier().contentEquals(SUPER_NAME);
  }

  record MappingContext(TreePath treePath, SyntaxStructuralPath structuralPath) {
    MappingContext {
      Objects.requireNonNull(treePath, "treePath");
      Objects.requireNonNull(structuralPath, "structuralPath");
    }
  }

  private static final class ChildMappings {
    private final SyntaxStructuralPath parentPath;
    private final TreePath parentTreePath;
    private final List<SyntaxChildMapping> children = new ArrayList<>();

    private ChildMappings(MappingContext context) {
      Objects.requireNonNull(context, "context");
      parentPath = context.structuralPath();
      parentTreePath = context.treePath();
    }

    private void add(SyntaxRole role, @Nullable Tree tree) {
      if (tree != null) {
        add(role, tree, new TreePath(parentTreePath, tree));
      }
    }

    private void add(SyntaxRole role, Tree tree, TreePath treePath) {
      children.add(new SyntaxChildMapping(role, 0, tree, treePath, parentPath.child(role, 0)));
    }

    private int addMultiple(SyntaxRole role, Tree tree, TreePath treePath) {
      var position = (int) children.stream().filter(child -> child.role() == role).count();
      children.add(new SyntaxChildMapping(role, position, tree, treePath, parentPath.child(role, position)));
      return position;
    }

    private void addSequence(SyntaxRole role, List<? extends Tree> trees) {
      Objects.requireNonNull(trees, "trees");
      for (var index = 0; index < trees.size(); index++) {
        var tree = trees.get(index);
        children.add(new SyntaxChildMapping(role, index, tree, new TreePath(parentTreePath, tree), parentPath.child(role, index)));
      }
    }

    private void addAll(SyntaxRole role, List<? extends Tree> trees) {
      Objects.requireNonNull(trees, "trees");
      for (var index = 0; index < trees.size(); index++) {
        var tree = trees.get(index);
        children.add(new SyntaxChildMapping(role, index, tree, new TreePath(parentTreePath, tree), parentPath.child(role, index)));
      }
    }

    private List<SyntaxChildMapping> value() {
      return List.copyOf(children);
    }
  }
}
