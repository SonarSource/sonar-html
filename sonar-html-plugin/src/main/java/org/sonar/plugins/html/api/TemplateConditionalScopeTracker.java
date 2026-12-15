/*
 * SonarQube HTML
 * Copyright (C) SonarSource Sàrl
 * mailto:info AT sonarsource DOT com
 *
 * You can redistribute and/or modify this program under the terms of
 * the Sonar Source-Available License Version 1, as published by SonarSource Sàrl.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.
 * See the Sonar Source-Available License for more details.
 *
 * You should have received a copy of the Sonar Source-Available License
 * along with this program; if not, see https://sonarsource.com/license/ssal/
 */
package org.sonar.plugins.html.api;

import java.math.BigDecimal;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.annotation.Nullable;
import org.sonar.plugins.html.node.Attribute;
import org.sonar.plugins.html.node.DirectiveNode;
import org.sonar.plugins.html.node.Node;
import org.sonar.plugins.html.node.TagNode;
import org.sonar.plugins.html.node.TextNode;

/**
 * Tracks mutually exclusive template branches across several templating syntaxes
 * without requiring a dedicated parser for each of them.
 */
public final class TemplateConditionalScopeTracker {

  private static final String VUE_IF_ATTRIBUTE = "v-if";
  private static final String VUE_ELSE_IF_ATTRIBUTE = "v-else-if";
  private static final String VUE_ELSE_ATTRIBUTE = "v-else";
  private static final String ANGULAR_IF_ATTRIBUTE = "*ngIf";
  private static final String ANGULAR_SWITCH_CASE_ATTRIBUTE = "*ngSwitchCase";
  private static final String ANGULAR_SWITCH_DEFAULT_ATTRIBUTE = "*ngSwitchDefault";

  private static final Set<String> ANGULAR_IF_ATTRIBUTES = Set.of(
    ANGULAR_IF_ATTRIBUTE, "ngIf", "[ngIf]"
  );
  private static final Set<String> ANGULAR_SWITCH_CASE_ATTRIBUTES = Set.of(
    ANGULAR_SWITCH_CASE_ATTRIBUTE, "ngSwitchCase", "[ngSwitchCase]"
  );
  private static final Set<String> ANGULAR_SWITCH_DEFAULT_ATTRIBUTES = Set.of(
    ANGULAR_SWITCH_DEFAULT_ATTRIBUTE, "ngSwitchDefault", "[ngSwitchDefault]"
  );
  private static final Set<String> ANGULAR_IF_THEN_ATTRIBUTES = Set.of("ngIfThen", "[ngIfThen]");
  private static final Set<String> ANGULAR_IF_ELSE_ATTRIBUTES = Set.of("ngIfElse", "[ngIfElse]");

  private static final Set<String> JSTL_CONDITIONAL_TAGS = Set.of(
    "c:if", "c:when", "c:otherwise", "c:choose"
  );

  private static final Set<String> VUE_CONDITIONAL_ATTRS = Set.of(
    VUE_IF_ATTRIBUTE, VUE_ELSE_IF_ATTRIBUTE, VUE_ELSE_ATTRIBUTE
  );

  private static final Set<String> ANGULAR_CONDITIONAL_ATTRS = Set.of(
    ANGULAR_IF_ATTRIBUTE, "ngIf", "[ngIf]",
    ANGULAR_SWITCH_CASE_ATTRIBUTE, "ngSwitchCase", "[ngSwitchCase]",
    ANGULAR_SWITCH_DEFAULT_ATTRIBUTE, "ngSwitchDefault", "[ngSwitchDefault]"
  );

  private static final Set<String> LOOP_ATTRIBUTES = Set.of("v-for", "*ngFor");
  private static final Set<String> LITERAL_VALUES = Set.of("true", "false", "null", "undefined");

  private static final Pattern NUMERIC_LITERAL_PATTERN = Pattern.compile("-?\\d+(?:\\.\\d+)?");
  private static final Pattern ANGULAR_TEMPLATE_REFERENCE_PATTERN = Pattern.compile(
    "(?:^|;)\\s*(else|then)\\s+([\\p{Alnum}_$-]+)", Pattern.CASE_INSENSITIVE
  );
  private static final Pattern RAZOR_BLOCK_START_PATTERN = Pattern.compile("@(if|switch)\\s*\\(", Pattern.CASE_INSENSITIVE);
  private static final Pattern CSHARP_BLOCK_START_PATTERN = Pattern.compile("(if|switch)\\s*\\(", Pattern.CASE_INSENSITIVE);
  private static final Pattern CSHARP_GENERIC_ARGUMENT_PATTERN = Pattern.compile("<\\s*[\\p{L}_][\\p{L}\\p{N}_.,:?\\[\\]\\s<>]*>");
  private static final int CSHARP_RAW_STRING_MIN_QUOTE_COUNT = 3;
  // Angular block control flow branches: @case (value) { and @default { inside an @switch
  private static final Pattern ANGULAR_BRANCH_START_PATTERN = Pattern.compile("@(case|default)\\s*[({]", Pattern.CASE_INSENSITIVE);
  private static final Pattern PHP_DIRECTIVE_CONDITIONAL_START_PATTERN = Pattern.compile("(if|foreach|for)\\b", Pattern.CASE_INSENSITIVE);
  private static final Pattern TWIG_CONDITIONAL_START_PATTERN = Pattern.compile("\\{%[-\\s]*(if|for)\\b", Pattern.CASE_INSENSITIVE);
  private static final Pattern TWIG_CONDITIONAL_END_PATTERN = Pattern.compile("\\{%[-\\s]*(endif|endfor)\\b", Pattern.CASE_INSENSITIVE);
  private static final Pattern PHP_DIRECTIVE_CONDITIONAL_END_PATTERN = Pattern.compile("(endif|endforeach|endfor)\\b", Pattern.CASE_INSENSITIVE);

  private int textConditionalDepth;
  private int braceBasedTextConditionalDepth;
  private int pendingConditionalBranchOpenings;
  private boolean pendingConditionalBranchRazorBrace;
  private boolean awaitingConditionalHeaderParenthesis;
  private int pendingConditionalHeaderParenthesisDepth;
  private int nestedTextBlockDepth;
  private int tagConditionalDepth;
  private boolean pendingBranchContinuation;
  private int scriptDepth;
  private int styleDepth;
  private int razorCodeBraceDepth;
  private int pendingRenderedClosingBraceDepth;
  private boolean pendingRenderedRazorCodeBlockClosing;
  private final Deque<TagNode> openElements = new ArrayDeque<>();
  private final Deque<Integer> markupBraceDepths = new ArrayDeque<>();
  private final Deque<ConditionalBrace> conditionalBraces = new ArrayDeque<>();
  private final Deque<RazorCodeBlock> razorCodeBlocks = new ArrayDeque<>();
  private final RazorProtectedState razorProtectedState = new RazorProtectedState();
  private final ConditionalAttributeState conditionalAttributeState = new ConditionalAttributeState();

  public void reset() {
    reset(false);
  }

  public void reset(boolean razorCodeEnabled) {
    textConditionalDepth = 0;
    braceBasedTextConditionalDepth = 0;
    pendingConditionalBranchOpenings = 0;
    pendingConditionalBranchRazorBrace = false;
    awaitingConditionalHeaderParenthesis = false;
    pendingConditionalHeaderParenthesisDepth = 0;
    nestedTextBlockDepth = 0;
    tagConditionalDepth = 0;
    pendingBranchContinuation = false;
    scriptDepth = 0;
    styleDepth = 0;
    razorCodeBraceDepth = 0;
    pendingRenderedClosingBraceDepth = -1;
    pendingRenderedRazorCodeBlockClosing = false;
    openElements.clear();
    markupBraceDepths.clear();
    conditionalBraces.clear();
    razorCodeBlocks.clear();
    razorProtectedState.reset(razorCodeEnabled);
    conditionalAttributeState.reset();
  }

  public void reset(boolean razorCodeEnabled, List<Node> nodes) {
    reset(razorCodeEnabled);
    registerAngularTemplateScopes(nodes);
  }

  public void visitText(TextNode textNode) {
    String code = textNode.getCode();
    if (textNode.getParent() == null && !textNode.isBlank()) {
      conditionalAttributeState.rootVueConditionalBranchStartKey = null;
    }
    if (!isInNonRenderedRazorContent()) {
      synchronizeOpenElements(textNode.getParent());
    }
    scanFragment(code, false);
    razorProtectedState.csharpGenericTypeOwnerInitial = isInRazorCodeContext()
      && !razorProtectedState.inRazorExplicitText
      && !isInNonRenderedRazorContent()
      ? trailingCSharpIdentifierInitial(code)
      : '\0';
  }

  public void visitDirective(DirectiveNode directiveNode) {
    razorProtectedState.csharpGenericTypeOwnerInitial = '\0';
    flushPendingBranchContinuation();
    scanFragment(unwrapDirective(directiveNode.getCode()), true);
  }

  public void startElement(TagNode node) {
    boolean csharpGenericTypeArgument = isCSharpGenericTypeArgument(node);
    razorProtectedState.csharpGenericTypeOwnerInitial = '\0';
    if (csharpGenericTypeArgument) {
      return;
    }
    if (isInNonRenderedRazorContent()) {
      return;
    }
    synchronizeOpenElements(node.getParent());
    updateRootVueConditionalBranchStart(node);
    resolvePendingRenderedClosingBrace();
    flushPendingBranchContinuation();
    if (isJstlConditionalTag(node)) {
      tagConditionalDepth++;
      conditionalAttributeState.conditionalBranchGeneration++;
    }
    if (isScriptTag(node)) {
      scriptDepth++;
    } else if (isStyleTag(node)) {
      styleDepth++;
    }
    if (tracksElementDepth(node)) {
      openElements.push(node);
    }
  }

  public void endElement(TagNode node) {
    razorProtectedState.csharpGenericTypeOwnerInitial = '\0';
    if (isInNonRenderedRazorContent()) {
      return;
    }
    closeElement(node);
    discardPendingRenderedClosingBrace();
  }

  private void synchronizeOpenElements(@Nullable TagNode parent) {
    if (parent == null) {
      closeAllOpenElements();
    } else if (openElements.contains(parent)) {
      while (openElements.peek() != parent) {
        closeCurrentElement();
      }
    }
    discardClosedMarkupScopes();
  }

  private void closeElement(TagNode node) {
    if (!openElements.isEmpty() && matchesClosingElement(openElements.peek(), node)) {
      closeCurrentElement();
    }
    discardClosedMarkupScopes();
  }

  private void closeAllOpenElements() {
    while (!openElements.isEmpty()) {
      closeCurrentElement();
    }
  }

  private void closeCurrentElement() {
    TagNode node = openElements.pop();
    if (isJstlConditionalTag(node) && tagConditionalDepth > 0) {
      tagConditionalDepth--;
    }
    if (isScriptTag(node) && scriptDepth > 0) {
      scriptDepth--;
    } else if (isStyleTag(node) && styleDepth > 0) {
      styleDepth--;
    }
  }

  private void discardClosedMarkupScopes() {
    int elementDepth = currentElementDepth();
    while (!markupBraceDepths.isEmpty() && markupBraceDepths.peek() > elementDepth) {
      markupBraceDepths.pop();
    }
    while (!conditionalBraces.isEmpty() && conditionalBraces.peek().elementDepth() > elementDepth) {
      recoverConditionalBrace(conditionalBraces.pop());
    }
  }

  private void resolvePendingRenderedClosingBrace() {
    if (pendingRenderedClosingBraceDepth < 0) {
      return;
    }
    if (currentElementDepth() >= pendingRenderedClosingBraceDepth && !conditionalBraces.isEmpty()) {
      recoverConditionalBrace(conditionalBraces.pop());
    }
    pendingRenderedClosingBraceDepth = -1;
  }

  private void discardPendingRenderedClosingBrace() {
    if (currentElementDepth() < pendingRenderedClosingBraceDepth) {
      pendingRenderedClosingBraceDepth = -1;
    }
  }

  private void recoverConditionalBrace(ConditionalBrace conditionalBrace) {
    closeBraceBasedConditional();
    if (conditionalBrace.razorBraceTracked()) {
      razorCodeBraceDepth--;
    }
  }

  private static boolean matchesClosingElement(TagNode openElement, TagNode closingElement) {
    return closingElement.hasEnd()
      ? (openElement == closingElement)
      : openElement.equalsElementName(closingElement.getNodeName());
  }

  private int currentElementDepth() {
    return openElements.size();
  }

  /**
   * Returns whether the current position is inside a text-based or JSTL conditional scope.
   *
   * @return whether an open conditional scope is active
   */
  public boolean isInOpenConditionalScope() {
    return hasOpenConditionalScope();
  }

  /**
   * Returns an identity for the current conditional branch, equal only between positions guaranteed to render together.
   *
   * @return a branch identity, or {@code null} when none can be reliably determined
   */
  @Nullable
  public Object currentConditionalBranchId() {
    if (!hasOpenConditionalScope()) {
      return null;
    }
    if (textConditionalDepth != braceBasedTextConditionalDepth) {
      // an untracked (Twig/Jinja, PHP colon-style) branch is open somewhere above us
      return null;
    }
    return conditionalAttributeState.conditionalBranchGeneration;
  }

  /**
   * Returns active conditional-attribute scope details from outermost to innermost.
   *
   * @param node the current start tag
   * @return lightweight scope details for the conditional-attribute hosts containing the tag
   */
  public List<ConditionalAttributeScope> conditionalAttributeScopes(TagNode node) {
    List<ConditionalAttributeScope> scopes = new ArrayList<>();
    for (var elements = openElements.descendingIterator(); elements.hasNext();) {
      TagNode element = elements.next();
      ConditionalAttributeScope scope = conditionalAttributeScope(element);
      if (scope != null) {
        scopes.add(scope);
      }
    }
    if ((openElements.isEmpty() || openElements.peek() != node)) {
      ConditionalAttributeScope scope = conditionalAttributeScope(node);
      if (scope != null) {
        scopes.add(scope);
      }
    }
    return scopes;
  }

  /**
   * Returns whether the current element is inside an Angular {@code ngIf} host that delegates its
   * rendered view to a {@code then} template.
   *
   * @return whether the element cannot be rendered because an explicit {@code then} template is used
   */
  public boolean isInsideAngularIfThenHost(TagNode node) {
    return hasAngularThenTemplate(node)
      || openElements.stream().anyMatch(TemplateConditionalScopeTracker::hasAngularThenTemplate);
  }

  /**
   * Returns whether a tag has a conditional or repeating template attribute.
   *
   * @param node the start tag to inspect
   * @return whether the tag carries a conditional or loop attribute
   */
  public static boolean isConditionalAttributeHost(TagNode node) {
    return hasConditionalBranchAttribute(node) || hasAnyAttribute(node, LOOP_ATTRIBUTES);
  }

  /**
   * Returns whether two conditional-attribute hosts cannot render together.
   *
   * @param firstScope the first conditional scope
   * @param secondScope the second conditional scope
   * @return whether the two scopes are mutually exclusive
   */
  public static boolean areMutuallyExclusive(
    ConditionalAttributeScope firstScope,
    ConditionalAttributeScope secondScope) {
    return areOppositeAngularIfBranches(firstScope, secondScope)
      || areVueConditionalBranches(firstScope, secondScope)
      || areAngularSwitchBranches(firstScope, secondScope);
  }

  private static boolean areOppositeAngularIfBranches(
    ConditionalAttributeScope firstScope,
    ConditionalAttributeScope secondScope) {
    return firstScope.angularIfExpression() != null
      && firstScope.angularIfExpression().equals(secondScope.angularIfExpression())
      && firstScope.angularIfNegationCount() % 2 != secondScope.angularIfNegationCount() % 2;
  }

  private static boolean areVueConditionalBranches(ConditionalAttributeScope firstScope, ConditionalAttributeScope secondScope) {
    return firstScope.vueBranchStartKey() != null
      && firstScope.vueBranchStartKey().equals(secondScope.vueBranchStartKey())
      && !firstScope.hostKey().equals(secondScope.hostKey());
  }

  @Nullable
  private String vueConditionalBranchStartKey(TagNode scope) {
    if (!hasVueConditionalAttribute(scope)) {
      return null;
    }
    TagNode parent = scope.getParent();
    if (parent == null) {
      return conditionalAttributeState.rootVueConditionalBranchStartKey;
    }
    List<TagNode> siblings = parent.getChildren();
    int index = siblings.indexOf(scope);
    while (index >= 0 && hasVueElseAttribute(siblings.get(index))) {
      index--;
    }
    return index >= 0 && siblings.get(index).hasAttribute(VUE_IF_ATTRIBUTE) ? scopeKey(siblings.get(index)) : null;
  }

  private static boolean hasVueConditionalAttribute(TagNode node) {
    return node.hasAttribute(VUE_IF_ATTRIBUTE) || node.hasAttribute(VUE_ELSE_IF_ATTRIBUTE) || node.hasAttribute(VUE_ELSE_ATTRIBUTE);
  }

  private static boolean hasVueElseAttribute(TagNode node) {
    return node.hasAttribute(VUE_ELSE_IF_ATTRIBUTE) || node.hasAttribute(VUE_ELSE_ATTRIBUTE);
  }

  private static boolean areAngularSwitchBranches(ConditionalAttributeScope firstScope, ConditionalAttributeScope secondScope) {
    if (firstScope.angularSwitchHostKey() == null
      || !firstScope.angularSwitchHostKey().equals(secondScope.angularSwitchHostKey())
      || firstScope.hostKey().equals(secondScope.hostKey())) {
      return false;
    }
    if (firstScope.angularSwitchDefault()) {
      return !secondScope.angularSwitchDefault() && secondScope.angularSwitchCase() != null;
    }
    if (secondScope.angularSwitchDefault()) {
      return firstScope.angularSwitchCase() != null;
    }
    return firstScope.angularSwitchCase() != null
      && secondScope.angularSwitchCase() != null
      && areDistinctLiteralValues(firstScope.angularSwitchCase(), secondScope.angularSwitchCase());
  }

  private static boolean isAngularSwitchHost(TagNode node) {
    return node.hasAttribute("[ngSwitch]") || node.hasAttribute("ngSwitch");
  }

  @Nullable
  private ConditionalAttributeScope conditionalAttributeScope(TagNode node) {
    String angularIfCondition = angularIfCondition(node);
    if (angularIfCondition != null) {
      Condition condition = Condition.fromAngularIf(angularIfCondition);
      return new ConditionalAttributeScope(
        scopeKey(node), node.getStartLinePosition(), condition.expression(), condition.negationCount(), null, null, false, null);
    }

    String vueBranchStartKey = vueConditionalBranchStartKey(node);
    if (vueBranchStartKey != null) {
      return new ConditionalAttributeScope(
        scopeKey(node), node.getStartLinePosition(), null, 0, vueBranchStartKey, null, false, null);
    }

    String angularSwitchCase = angularSwitchCase(node);
    boolean angularSwitchDefault = hasAngularSwitchDefault(node);
    if (angularSwitchCase != null || angularSwitchDefault) {
      TagNode parent = node.getParent();
      String angularSwitchHostKey = parent != null && isAngularSwitchHost(parent) ? scopeKey(parent) : null;
      return new ConditionalAttributeScope(
        scopeKey(node), node.getStartLinePosition(), null, 0, null,
        angularSwitchHostKey, angularSwitchDefault, angularSwitchCase);
    }

    AngularIfScope templateScope = conditionalAttributeState.angularTemplateScopes.get(angularTemplateReferenceName(node));
    if (templateScope != null) {
      return new ConditionalAttributeScope(
        scopeKey(node), node.getStartLinePosition(), templateScope.expression(),
        templateScope.negationCount(), null, null, false, null);
    }
    return null;
  }

  private void updateRootVueConditionalBranchStart(TagNode node) {
    if (node.getParent() != null) {
      return;
    }
    if (node.hasAttribute(VUE_IF_ATTRIBUTE)) {
      conditionalAttributeState.rootVueConditionalBranchStartKey = scopeKey(node);
    } else if (!hasVueElseAttribute(node)) {
      conditionalAttributeState.rootVueConditionalBranchStartKey = null;
    }
  }

  private void registerAngularTemplateScopes(List<Node> nodes) {
    for (Node node : nodes) {
      if (node instanceof TagNode tagNode && !tagNode.isEndElement()) {
        registerAngularTemplateScopes(tagNode);
      }
    }
  }

  private void registerAngularTemplateScopes(TagNode node) {
    String conditionText = angularIfCondition(node);
    if (conditionText != null) {
      Condition condition = Condition.fromAngularIf(conditionText);
      registerAngularTemplateScope(angularIfTemplateReference(node, conditionText, "then"), condition);
      registerAngularTemplateScope(angularIfTemplateReference(node, conditionText, "else"), condition.opposite());
    }
  }

  private void registerAngularTemplateScope(@Nullable String templateReference, Condition condition) {
    if (templateReference == null) {
      return;
    }
    AngularIfScope existingScope = conditionalAttributeState.angularTemplateScopes.get(templateReference);
    if (existingScope == null) {
      conditionalAttributeState.angularTemplateScopes.put(templateReference, AngularIfScope.from(condition));
    } else if (!existingScope.matches(condition)) {
      conditionalAttributeState.angularTemplateScopes.put(templateReference, AngularIfScope.ambiguous());
    }
  }

  @Nullable
  private static String angularIfCondition(TagNode node) {
    return getAttribute(node, ANGULAR_IF_ATTRIBUTES);
  }

  @Nullable
  private static String angularSwitchCase(TagNode node) {
    return getAttribute(node, ANGULAR_SWITCH_CASE_ATTRIBUTES);
  }

  private static boolean hasAngularSwitchDefault(TagNode node) {
    return hasAnyAttribute(node, ANGULAR_SWITCH_DEFAULT_ATTRIBUTES);
  }

  @Nullable
  private static String angularIfTemplateReference(TagNode node, String condition, String branch) {
    Matcher matcher = ANGULAR_TEMPLATE_REFERENCE_PATTERN.matcher(condition);
    while (matcher.find()) {
      if (branch.equalsIgnoreCase(matcher.group(1))) {
        return matcher.group(2);
      }
    }
    return getAttribute(node, "then".equals(branch) ? ANGULAR_IF_THEN_ATTRIBUTES : ANGULAR_IF_ELSE_ATTRIBUTES);
  }

  private static boolean hasAngularThenTemplate(TagNode node) {
    String condition = angularIfCondition(node);
    return condition != null && angularIfTemplateReference(node, condition, "then") != null;
  }

  @Nullable
  private static String angularTemplateReferenceName(TagNode node) {
    if (!"ng-template".equalsIgnoreCase(node.getNodeName())) {
      return null;
    }
    for (Attribute attribute : node.getAttributes()) {
      String name = attribute.getName();
      if (name.startsWith("#") && name.length() > 1) {
        return name.substring(1);
      }
    }
    return null;
  }

  @Nullable
  private static String getAttribute(TagNode node, Set<String> attributeNames) {
    for (String attributeName : attributeNames) {
      String value = node.getAttribute(attributeName);
      if (value != null) {
        return value;
      }
    }
    return null;
  }

  private static String scopeKey(TagNode node) {
    return node.getStartLinePosition() + ":" + node.getStartColumnPosition();
  }

  private static boolean areDistinctLiteralValues(String firstValue, String secondValue) {
    String firstLiteral = literalValue(firstValue);
    String secondLiteral = literalValue(secondValue);
    return firstLiteral != null && secondLiteral != null && !firstLiteral.equals(secondLiteral);
  }

  @Nullable
  private static String literalValue(String value) {
    String trimmedValue = value.trim();
    if (LITERAL_VALUES.contains(trimmedValue)) {
      return "keyword:" + trimmedValue;
    }
    if (NUMERIC_LITERAL_PATTERN.matcher(trimmedValue).matches()) {
      return "number:" + new BigDecimal(trimmedValue).stripTrailingZeros().toPlainString();
    }
    if (isUnescapedQuotedLiteral(trimmedValue)) {
      String contents = trimmedValue.substring(1, trimmedValue.length() - 1);
      return "string:" + contents;
    }
    return null;
  }

  private static boolean isUnescapedQuotedLiteral(String value) {
    if (value.length() < 2) {
      return false;
    }
    char quote = value.charAt(0);
    if ((quote != '\'' && quote != '"') || value.charAt(value.length() - 1) != quote) {
      return false;
    }
    for (int index = 1; index < value.length() - 1; index++) {
      char character = value.charAt(index);
      if (character == quote || character == '\\') {
        return false;
      }
    }
    return true;
  }

  /**
   * Returns whether the current lexer position is inside Razor or C# content that is not rendered.
   * HTML-like tags in these regions are still emitted by the generic HTML lexer and must be ignored
   * by checks that reason about rendered elements.
   */
  public boolean isInNonRenderedRazorContent() {
    return razorProtectedState.isInNonRenderedContent();
  }

  private boolean hasOpenConditionalScope() {
    return textConditionalDepth > 0 || tagConditionalDepth > 0;
  }

  /**
   * Scans a text or directive fragment and keeps the open conditional scopes in sync
   * with structural braces, explicit template endings, and branch continuations.
   *
   * @param text the fragment to scan
   * @param directive whether the fragment comes from a directive node
   */
  private void scanFragment(String text, boolean directive) {
    FragmentScanState state = new FragmentScanState();
    boolean resolvePendingInThisFragment = pendingBranchContinuation;
    while (state.index < text.length()) {
      if (!directive && resolvePendingInThisFragment && pendingBranchContinuation && !isInPersistentRazorComment()) {
        resolvePendingBranchContinuation(text, state);
        resolvePendingInThisFragment = false;
      }
      if (state.index < text.length() && !consumeFragmentCharacter(text, directive, state)) {
        state.index++;
      }
    }

    if (textConditionalDepth == 0) {
      clearBraceTracking();
    }
  }

  private boolean consumeFragmentCharacter(String text, boolean directive, FragmentScanState state) {
    boolean fullCode = directive || isScanningConditionalHeader();
    boolean slashComments = fullCode || scriptDepth > 0;
    boolean stringsAndBlockComments = fullCode || scriptDepth > 0 || styleDepth > 0 || nestedTextBlockDepth > 0;
    return consumePersistentRazorProtectedCharacter(text, state)
      || consumeRazorExplicitText(text, state)
      || consumePersistentRazorProtectedStart(text, state)
      || consumeProtectedCharacter(text, state)
      || consumeCommentOrStringStart(text, directive, fullCode, slashComments, stringsAndBlockComments, state)
      || consumeConditionalHeaderCharacter(text, state)
      || consumeRazorCodeBlockStart(text, state)
      || consumeCSharpConditionalStart(text, state)
      || consumeConditionalToken(text, directive, state)
      || consumeStructuralToken(text, state);
  }

  private boolean consumeRazorExplicitText(String text, FragmentScanState state) {
    if (razorProtectedState.inRazorExplicitText) {
      if (isLineBreak(text.charAt(state.index))) {
        razorProtectedState.inRazorExplicitText = false;
      }
      state.index++;
      return true;
    }
    if (razorProtectedState.razorCodeEnabled && !isInPersistentRazorComment() && razorProtectedState.csharpStringContexts.isEmpty()
      && isInRazorCodeContext() && startsWith(text, state.index, "@:")) {
      razorProtectedState.inRazorExplicitText = true;
      state.index += 2;
      return true;
    }
    return false;
  }

  /**
   * Continues a Razor comment, C# comment, or C# string across text fragments. The HTML lexer
   * splits such fragments whenever their contents resemble an HTML tag.
   */
  private boolean consumePersistentRazorProtectedCharacter(String text, FragmentScanState state) {
    if (razorProtectedState.inRazorComment) {
      consumeRazorCommentCharacter(text, state);
      return true;
    }
    if (razorProtectedState.inCSharpLineComment) {
      consumeCSharpLineCommentCharacter(text, state);
      return true;
    }
    if (razorProtectedState.inCSharpBlockComment) {
      consumeCSharpBlockCommentCharacter(text, state);
      return true;
    }
    if (!razorProtectedState.csharpStringContexts.isEmpty()) {
      consumeCSharpStringCharacter(text, state);
      return true;
    }
    return false;
  }

  private void consumeRazorCommentCharacter(String text, FragmentScanState state) {
    if (startsWith(text, state.index, "*@")) {
      razorProtectedState.inRazorComment = false;
      state.index += 2;
    } else {
      state.index++;
    }
  }

  private void consumeCSharpLineCommentCharacter(String text, FragmentScanState state) {
    if (isLineBreak(text.charAt(state.index))) {
      razorProtectedState.inCSharpLineComment = false;
    }
    state.index++;
  }

  private void consumeCSharpBlockCommentCharacter(String text, FragmentScanState state) {
    if (startsWith(text, state.index, "*/")) {
      razorProtectedState.inCSharpBlockComment = false;
      state.index += 2;
    } else {
      state.index++;
    }
  }

  private void consumeCSharpStringCharacter(String text, FragmentScanState state) {
    CSharpStringContext context = razorProtectedState.csharpStringContexts.peek();
    if (context.rawQuoteCount > 0) {
      consumeCSharpRawStringCharacter(text, state, context);
      return;
    }
    if (context.interpolationBraceDepth > 0) {
      consumeCSharpInterpolationCharacter(text, state, context);
      return;
    }
    char current = text.charAt(state.index);
    if (context.interpolated && current == '{') {
      if (startsWith(text, state.index, "{{")) {
        state.index += 2;
      } else {
        context.interpolationBraceDepth++;
        state.index++;
      }
      return;
    }
    consumeCSharpStringContent(text, state, context, current);
  }

  private void consumeCSharpInterpolationCharacter(String text, FragmentScanState state, CSharpStringContext context) {
    char current = text.charAt(state.index);
    if (current == '\'' || current == '"') {
      consumeCSharpStringStart(text, state, context);
    } else {
      if (current == '{') {
        context.interpolationBraceDepth++;
      } else if (current == '}') {
        context.interpolationBraceDepth--;
      }
      state.index++;
    }
  }

  private void consumeCSharpStringContent(String text, FragmentScanState state, CSharpStringContext context, char current) {
    int quoteCount = current == '"' ? consecutiveQuoteCount(text, state.index) : 0;
    if (context.verbatim && quoteCount >= 2 * context.delimiterWidth) {
      state.index += 2 * context.delimiterWidth;
      return;
    }
    if (context.escaped) {
      context.escaped = false;
    } else if (!context.verbatim && current == '\\') {
      context.escaped = true;
    } else if (current == context.delimiter && (current != '"' || quoteCount >= context.delimiterWidth)) {
      razorProtectedState.csharpStringContexts.pop();
      state.index += context.delimiterWidth;
      return;
    }
    state.index++;
  }

  private void consumeCSharpRawStringCharacter(String text, FragmentScanState state, CSharpStringContext context) {
    int quoteCount = consecutiveQuoteCount(text, state.index);
    if (quoteCount >= context.rawQuoteCount) {
      state.index += quoteCount;
      razorProtectedState.csharpStringContexts.pop();
    } else {
      state.index += Math.max(quoteCount, 1);
    }
  }

  private boolean consumeCSharpStringStart(String text, FragmentScanState state,
    @Nullable CSharpStringContext enclosingContext) {
    char current = text.charAt(state.index);
    if (current != '\'' && current != '"') {
      return false;
    }
    int quoteCount = consecutiveQuoteCount(text, state.index);
    int delimiterWidth = nestedCSharpStringDelimiterWidth(text, state.index, enclosingContext, current);
    if (delimiterWidth == 1 && isCompleteEmptyRawString(text, state.index, quoteCount)) {
      state.index += quoteCount;
      return true;
    }
    int rawQuoteCount = delimiterWidth == 1 && quoteCount >= CSHARP_RAW_STRING_MIN_QUOTE_COUNT ? quoteCount : 0;
    boolean verbatim = rawQuoteCount == 0 && current == '"' && hasVerbatimPrefix(text, state.index);
    boolean interpolated = rawQuoteCount == 0 && current == '"' && hasInterpolatedPrefix(text, state.index);
    razorProtectedState.csharpStringContexts.push(new CSharpStringContext(current, delimiterWidth, rawQuoteCount, verbatim, interpolated));
    state.index += rawQuoteCount > 0 ? rawQuoteCount : delimiterWidth;
    return true;
  }

  private static int nestedCSharpStringDelimiterWidth(String text, int quoteIndex,
    @Nullable CSharpStringContext enclosingContext, char delimiter) {
    if (enclosingContext == null || !enclosingContext.verbatim || delimiter != '"'
      || !startsWith(text, quoteIndex, "\"\"") || text.indexOf("\"\"", quoteIndex + 2) < 0) {
      return 1;
    }
    return 2;
  }

  /**
   * Starts persistent protected Razor/C# content. C# tokens are recognized only at the markup
   * depth where the active {@code @{ ... }} block began, not in text rendered by a child element.
   */
  private boolean consumePersistentRazorProtectedStart(String text, FragmentScanState state) {
    if (!razorProtectedState.razorCodeEnabled) {
      return false;
    }
    if (startsWith(text, state.index, "@*")) {
      razorProtectedState.inRazorComment = true;
      state.index += 2;
      return true;
    }
    if (!isInRazorCodeContext()) {
      return false;
    }
    if (startsWith(text, state.index, "/*")) {
      razorProtectedState.inCSharpBlockComment = true;
      state.index += 2;
      return true;
    }
    if (startsWith(text, state.index, "//")) {
      razorProtectedState.inCSharpLineComment = true;
      state.index += 2;
      return true;
    }
    return consumeCSharpStringStart(text, state, null);
  }

  private boolean consumeRazorCodeBlockStart(String text, FragmentScanState state) {
    if (!razorProtectedState.razorCodeEnabled || !startsWith(text, state.index, "@{")) {
      return false;
    }
    if (braceBasedTextConditionalDepth > 0) {
      nestedTextBlockDepth++;
    }
    razorCodeBraceDepth++;
    razorCodeBlocks.push(new RazorCodeBlock(razorCodeBraceDepth, currentElementDepth()));
    state.index += 2;
    return true;
  }

  private boolean consumeCSharpConditionalStart(String text, FragmentScanState state) {
    if (!isInRazorCodeContext() || !isWordStart(text, state.index)) {
      return false;
    }
    int conditionalStartLength = matchedPrefixLength(CSHARP_BLOCK_START_PATTERN, text, state.index);
    if (conditionalStartLength == 0) {
      return false;
    }
    textConditionalDepth++;
    openBraceBasedConditionalInsideHeaderParenthesis();
    state.index += conditionalStartLength;
    return true;
  }

  private boolean isInRazorCodeContext() {
    return !razorCodeBlocks.isEmpty() && currentElementDepth() <= razorCodeBlocks.peek().elementDepth();
  }

  private boolean isCSharpGenericTypeArgument(TagNode node) {
    return razorProtectedState.csharpGenericTypeOwnerInitial != '\0'
      && isInRazorCodeContext()
      && (!HtmlConstants.hasKnownHTMLTag(node) || Character.isUpperCase(razorProtectedState.csharpGenericTypeOwnerInitial))
      && CSHARP_GENERIC_ARGUMENT_PATTERN.matcher(node.getCode()).matches();
  }

  private static char trailingCSharpIdentifierInitial(String text) {
    int index = text.length() - 1;
    while (index >= 0 && isHorizontalWhitespace(text.charAt(index))) {
      index--;
    }
    if (index < 0 || !isCSharpIdentifierPart(text.charAt(index))) {
      return '\0';
    }
    while (index > 0 && isCSharpIdentifierPart(text.charAt(index - 1))) {
      index--;
    }
    return text.charAt(index);
  }

  private static boolean isCSharpIdentifierPart(char character) {
    return Character.isLetterOrDigit(character) || character == '_';
  }

  private static boolean isHorizontalWhitespace(char character) {
    return character == ' ' || character == '\t' || character == '\f';
  }

  private static int consecutiveQuoteCount(String text, int index) {
    int quoteCount = 0;
    while (index + quoteCount < text.length() && text.charAt(index + quoteCount) == '"') {
      quoteCount++;
    }
    return quoteCount;
  }

  private static boolean isCompleteEmptyRawString(String text, int index, int quoteCount) {
    if (quoteCount < 2 * CSHARP_RAW_STRING_MIN_QUOTE_COUNT || quoteCount % 2 != 0) {
      return false;
    }
    int nextIndex = index + quoteCount;
    while (nextIndex < text.length() && isHorizontalWhitespace(text.charAt(nextIndex))) {
      nextIndex++;
    }
    return nextIndex >= text.length() || !isLineBreak(text.charAt(nextIndex));
  }

  private static boolean hasVerbatimPrefix(String text, int quoteIndex) {
    int index = quoteIndex - 1;
    while (index >= 0 && isCSharpStringPrefix(text.charAt(index))) {
      if (text.charAt(index) == '@') {
        return true;
      }
      index--;
    }
    return false;
  }

  private static boolean hasInterpolatedPrefix(String text, int quoteIndex) {
    int index = quoteIndex - 1;
    while (index >= 0 && isCSharpStringPrefix(text.charAt(index))) {
      if (text.charAt(index) == '$') {
        return true;
      }
      index--;
    }
    return false;
  }

  private static boolean isCSharpStringPrefix(char character) {
    return character == '@' || character == '$';
  }

  private boolean isInPersistentRazorComment() {
    return razorProtectedState.isInPersistentComment();
  }

  /**
   * Consumes the next character when the scan is already inside a comment or quoted string.
   *
   * @param text the fragment being scanned
   * @param state the mutable scan state
   * @return {@code true} when the current position was consumed
   */
  private static boolean consumeProtectedCharacter(String text, FragmentScanState state) {
    if (state.inLineComment) {
      if (isLineBreak(text.charAt(state.index))) {
        state.inLineComment = false;
      }
      state.index++;
      return true;
    }
    if (state.inBlockComment) {
      if (startsWith(text, state.index, "*/")) {
        state.inBlockComment = false;
        state.index += 2;
      } else {
        state.index++;
      }
      return true;
    }
    if (state.quoteDelimiter != '\0') {
      char current = text.charAt(state.index);
      if (state.escaped) {
        state.escaped = false;
      } else if (current == '\\') {
        state.escaped = true;
      } else if (current == state.quoteDelimiter) {
        state.quoteDelimiter = '\0';
      }
      state.index++;
      return true;
    }
    return false;
  }

  /**
   * Starts scanning a comment or quoted string at the current position when one begins here.
   *
   * @param text the fragment being scanned
   * @param directive whether the fragment comes from a directive node
   * @param hashComments whether {@code #} starts a line comment here (full code only)
   * @param slashComments whether {@code //} starts a line comment here (full code and script bodies)
   * @param stringsAndBlockComments whether quoted strings and block comments are active here (code, script, style and nested code blocks)
   * @param state the mutable scan state
   * @return {@code true} when a comment or string opener was consumed
   */
  private static boolean consumeCommentOrStringStart(String text, boolean directive, boolean hashComments,
    boolean slashComments, boolean stringsAndBlockComments, FragmentScanState state) {
    char current = text.charAt(state.index);
    // Razor comment: only in template markup, may wrap structural braces
    if (!directive && startsWith(text, state.index, "@*")) {
      state.index = skipDelimitedBlock(text, state.index + 2, "*@");
      return true;
    }
    if (stringsAndBlockComments && startsWith(text, state.index, "/*")) {
      state.inBlockComment = true;
      state.index += 2;
      return true;
    }
    if (slashComments && startsWith(text, state.index, "//")) {
      state.inLineComment = true;
      state.index += 2;
      return true;
    }
    if (hashComments && current == '#') {
      state.inLineComment = true;
      state.index++;
      return true;
    }
    if (stringsAndBlockComments && (current == '\'' || current == '"' || current == '`')) {
      state.quoteDelimiter = current;
      state.escaped = false;
      state.index++;
      return true;
    }
    return false;
  }

  /**
   * Consumes a conditional start or end token at the current position when one begins here.
   *
   * @param text the fragment being scanned
   * @param directive whether the fragment comes from a directive node
   * @param state the mutable scan state
   * @return {@code true} when a conditional token was consumed
   */
  private boolean consumeConditionalToken(String text, boolean directive, FragmentScanState state) {
    return directive
      ? consumePhpDirectiveConditional(text, state)
      : consumeTemplateConditional(text, state);
  }

  /**
   * Consumes a PHP directive conditional token at the current position when one begins here.
   *
   * @param text the fragment being scanned
   * @param state the mutable scan state
   * @return {@code true} when a PHP directive conditional token was consumed
   */
  private boolean consumePhpDirectiveConditional(String text, FragmentScanState state) {
    boolean startsAtWordBoundary = state.index == 0
      || (!Character.isLetterOrDigit(text.charAt(state.index - 1)) && text.charAt(state.index - 1) != '_');

    int conditionalEndLength = startsAtWordBoundary
      ? matchedPrefixLength(PHP_DIRECTIVE_CONDITIONAL_END_PATTERN, text, state.index)
      : 0;
    if (conditionalEndLength > 0) {
      applyTextConditionalClosings(1);
      state.index += conditionalEndLength;
      return true;
    }

    int conditionalStartLength = startsAtWordBoundary
      ? matchedPrefixLength(PHP_DIRECTIVE_CONDITIONAL_START_PATTERN, text, state.index)
      : 0;
    if (conditionalStartLength > 0) {
      textConditionalDepth++;
      if (isBraceDelimitedPhpConditional(text, state.index + conditionalStartLength)) {
        openBraceBasedConditionalBeforeHeaderParenthesis();
      }
      state.index += conditionalStartLength;
      return true;
    }
    return false;
  }

  /**
   * Consumes a Twig, Razor, or template-delimited token at the current position when one begins here.
   *
   * @param text the fragment being scanned
   * @param state the mutable scan state
   * @return {@code true} when a template conditional token was consumed
   */
  private boolean consumeTemplateConditional(String text, FragmentScanState state) {
    char current = text.charAt(state.index);
    // Every token handled here starts with '{' (Twig/template blocks) or '@' (Razor/Angular);
    // skip the regex work (and its Matcher allocations) for every other character.
    if (current != '{' && current != '@') {
      return false;
    }

    int twigConditionalEndLength = matchedPrefixLength(TWIG_CONDITIONAL_END_PATTERN, text, state.index);
    if (twigConditionalEndLength > 0) {
      applyTextConditionalClosings(1);
      state.index = skipDelimitedBlock(text, state.index + twigConditionalEndLength, "%}");
      return true;
    }

    int twigConditionalStartLength = matchedPrefixLength(TWIG_CONDITIONAL_START_PATTERN, text, state.index);
    if (twigConditionalStartLength > 0) {
      textConditionalDepth++;
      state.index = skipDelimitedBlock(text, state.index + twigConditionalStartLength, "%}");
      return true;
    }

    int conditionalStartLength = matchedPrefixLength(RAZOR_BLOCK_START_PATTERN, text, state.index);
    if (conditionalStartLength == 0) {
      conditionalStartLength = matchedPrefixLength(ANGULAR_BRANCH_START_PATTERN, text, state.index);
    }
    if (conditionalStartLength > 0) {
      textConditionalDepth++;
      openTemplateBraceBasedConditional(text.charAt(state.index + conditionalStartLength - 1));
      state.index += conditionalStartLength;
      return true;
    }

    int skippedTemplateBlock = skipTemplateBlock(text, state.index);
    if (skippedTemplateBlock > state.index) {
      state.index = skippedTemplateBlock;
      return true;
    }
    return false;
  }

  /**
   * Consumes structural delimiters and brace bookkeeping at the current position when needed.
   *
   * @param text the fragment being scanned
   * @param state the mutable scan state
   * @return {@code true} when a structural token was consumed
   */
  private boolean consumeStructuralToken(String text, FragmentScanState state) {
    if (consumeTemplateBlockClosingDelimiter(text, state)) {
      return true;
    }
    return switch (text.charAt(state.index)) {
      case '{' -> consumeOpeningBrace(state);
      case '}' -> {
        consumeClosingBrace(text, state);
        yield true;
      }
      default -> false;
    };
  }

  /**
   * Consumes a template closing delimiter such as {@code }} or {@code %}}.
   *
   * @param text the fragment being scanned
   * @param state the mutable scan state
   * @return {@code true} when a closing delimiter was consumed
   */
  private static boolean consumeTemplateBlockClosingDelimiter(String text, FragmentScanState state) {
    if (startsWith(text, state.index, "}}") || startsWith(text, state.index, "%}") || startsWith(text, state.index, "#}")) {
      state.index += 2;
      return true;
    }
    return false;
  }

  /**
   * Consumes an opening brace and updates the conditional nesting state.
   *
   * @param state the mutable scan state
   * @return always {@code true}
   */
  private boolean consumeOpeningBrace(FragmentScanState state) {
    boolean inRazorCodeContext = isInRazorCodeContext();
    if (pendingConditionalBranchOpenings > 0) {
      pendingConditionalBranchOpenings--;
      clearConditionalHeaderTracking();
      if (!razorCodeBlocks.isEmpty()) {
        boolean razorBraceTracked = inRazorCodeContext || pendingConditionalBranchRazorBrace;
        conditionalBraces.push(new ConditionalBrace(currentElementDepth(), razorBraceTracked));
        if (pendingConditionalBranchRazorBrace && !inRazorCodeContext) {
          razorCodeBraceDepth++;
        }
      }
      pendingConditionalBranchRazorBrace = false;
    } else if (!razorCodeBlocks.isEmpty() && !inRazorCodeContext) {
      markupBraceDepths.push(currentElementDepth());
    } else if (braceBasedTextConditionalDepth > 0) {
      nestedTextBlockDepth++;
    }
    if (inRazorCodeContext) {
      razorCodeBraceDepth++;
    }
    state.index++;
    return true;
  }

  /**
   * Consumes a closing brace and updates the conditional nesting state.
   *
   * @param text the fragment being scanned
   * @param state the mutable scan state
   */
  private void consumeClosingBrace(String text, FragmentScanState state) {
    boolean inRazorCodeContext = isInRazorCodeContext();
    if (consumeRenderedMarkupClosingBrace(text, state, inRazorCodeContext)) {
      return;
    }
    if (inRazorCodeContext && !conditionalBraces.isEmpty() && nestedTextBlockDepth == 0
      && conditionalBraces.peek().elementDepth() == currentElementDepth()) {
      conditionalBraces.pop();
    }
    if (nestedTextBlockDepth > 0) {
      nestedTextBlockDepth--;
    } else if (continueBraceBasedConditional(text, state)) {
      closeRazorCodeBrace();
      return;
    } else if (!deferBranchContinuation(text, state)) {
      closeBraceBasedConditional();
    }
    closeRazorCodeBrace();
    state.index++;
  }

  private boolean consumeRenderedMarkupClosingBrace(String text, FragmentScanState state, boolean inRazorCodeContext) {
    if (razorCodeBlocks.isEmpty() || inRazorCodeContext) {
      return false;
    }
    if (canClosePendingRenderedRazorCodeBlock(text, state)) {
      pendingRenderedRazorCodeBlockClosing = false;
      closeTrackedRazorCodeBrace();
      state.index++;
      return true;
    }
    int elementDepth = currentElementDepth();
    if (hasMarkupBraceAtDepth(elementDepth)) {
      markupBraceDepths.pop();
      state.index++;
    } else if (hasConditionalBraceAtDepth(elementDepth)) {
      if (continueRenderedConditionalBranch(text, state)) {
        return true;
      }
      closeRenderedConditionalBrace();
      return false;
    } else if (hasConditionalBraceBelowDepth(elementDepth)) {
      if (!continueRenderedConditionalBranch(text, state)) {
        if (skipLeadingTrivia(text, state.index + 1) >= text.length()) {
          pendingRenderedClosingBraceDepth = elementDepth;
        }
        state.index++;
      }
    } else {
      state.index++;
    }
    return true;
  }

  private boolean canClosePendingRenderedRazorCodeBlock(String text, FragmentScanState state) {
    return pendingRenderedRazorCodeBlockClosing && braceBasedTextConditionalDepth == 0
      && markupBraceDepths.isEmpty() && conditionalBraces.isEmpty()
      && skipLeadingTrivia(text, state.index + 1) >= text.length();
  }

  private boolean hasMarkupBraceAtDepth(int elementDepth) {
    return !markupBraceDepths.isEmpty() && markupBraceDepths.peek() == elementDepth;
  }

  private boolean hasConditionalBraceAtDepth(int elementDepth) {
    return !conditionalBraces.isEmpty() && conditionalBraces.peek().elementDepth() == elementDepth;
  }

  private boolean hasConditionalBraceBelowDepth(int elementDepth) {
    return !conditionalBraces.isEmpty() && conditionalBraces.peek().elementDepth() < elementDepth;
  }

  private void closeRenderedConditionalBrace() {
    ConditionalBrace conditionalBrace = conditionalBraces.pop();
    if (conditionalBrace.razorBraceTracked()) {
      razorCodeBraceDepth--;
      pendingRenderedRazorCodeBlockClosing = true;
    }
  }

  private boolean continueRenderedConditionalBranch(String text, FragmentScanState state) {
    int continuationIndex = conditionalContinuationEndIndex(text, state.index);
    if (continuationIndex < 0) {
      return false;
    }
    ConditionalBrace conditionalBrace = conditionalBraces.pop();
    if (conditionalBrace.razorBraceTracked()) {
      razorCodeBraceDepth--;
      pendingConditionalBranchRazorBrace = true;
    }
    pendingConditionalBranchOpenings++;
    conditionalAttributeState.conditionalBranchGeneration++;
    state.index = continuationIndex;
    return true;
  }

  private void closeRazorCodeBrace() {
    if (!isInRazorCodeContext()) {
      return;
    }
    closeTrackedRazorCodeBrace();
  }

  private void closeTrackedRazorCodeBrace() {
    razorCodeBraceDepth--;
    if (razorCodeBraceDepth < razorCodeBlocks.peek().openingBraceDepth()) {
      razorCodeBlocks.pop();
    }
    if (razorCodeBlocks.isEmpty()) {
      markupBraceDepths.clear();
      conditionalBraces.clear();
      pendingRenderedClosingBraceDepth = -1;
      pendingRenderedRazorCodeBlockClosing = false;
      razorCodeBraceDepth = 0;
      razorProtectedState.inRazorExplicitText = false;
      razorProtectedState.resetCSharpState();
    }
  }

  /**
   * Defers the close decision when a branch-closing brace is followed only by trivia to the end of
   * the fragment, so an {@code else} opening the next fragment can still continue the chain.
   *
   * @param text the fragment being scanned
   * @param state the mutable scan state, positioned on the closing brace
   * @return {@code true} when the close was deferred to the next fragment
   */
  private boolean deferBranchContinuation(String text, FragmentScanState state) {
    if (braceBasedTextConditionalDepth == 0 || skipLeadingTrivia(text, state.index + 1) < text.length()) {
      return false;
    }
    pendingBranchContinuation = true;
    return true;
  }

  /**
   * Resolves a deferred close at the start of the next fragment: continues the chain when it begins
   * with an {@code else} branch, otherwise applies the pending close.
   *
   * @param text the fragment being scanned
   * @param state the mutable scan state
   */
  private void resolvePendingBranchContinuation(String text, FragmentScanState state) {
    if (!pendingBranchContinuation) {
      return;
    }
    pendingBranchContinuation = false;
    int continuationIndex = conditionalContinuationEndIndex(text, state.index - 1);
    if (continuationIndex >= 0) {
      pendingConditionalBranchOpenings++;
      conditionalAttributeState.conditionalBranchGeneration++;
      state.index = continuationIndex;
    } else {
      closeBraceBasedConditional();
    }
  }

  /**
   * Applies a deferred close when the next event is not a continuing {@code else} branch.
   */
  private void flushPendingBranchContinuation() {
    if (pendingBranchContinuation) {
      pendingBranchContinuation = false;
      closeBraceBasedConditional();
    }
  }

  /**
   * Continues a brace-delimited conditional chain after a closing brace, for example on
   * {@code } else if (...) { } or {@code } @else { }.
   *
   * @param text the fragment being scanned
   * @param state the mutable scan state
   * @return {@code true} when the closing brace starts a continuation branch
   */
  private boolean continueBraceBasedConditional(String text, FragmentScanState state) {
    int continuationIndex = conditionalContinuationEndIndex(text, state.index);
    if (continuationIndex < 0) {
      return false;
    }
    pendingConditionalBranchOpenings++;
    conditionalAttributeState.conditionalBranchGeneration++;
    state.index = continuationIndex;
    return true;
  }

  /**
   * Closes a brace-delimited conditional when the current brace ends its active branch.
   */
  private void closeBraceBasedConditional() {
    if (braceBasedTextConditionalDepth == 0) {
      return;
    }

    braceBasedTextConditionalDepth--;
    applyTextConditionalClosings(1);
    if (braceBasedTextConditionalDepth == 0) {
      clearBraceTracking();
    }
  }

  /**
   * Marks a brace-delimited conditional as open and waits for its branch opening brace.
   */
  private void openBraceBasedConditional() {
    braceBasedTextConditionalDepth++;
    pendingConditionalBranchOpenings++;
    conditionalAttributeState.conditionalBranchGeneration++;
    clearConditionalHeaderTracking();
  }

  /**
   * Marks a brace-delimited conditional as open when its condition starts after the keyword, as in PHP.
   */
  private void openBraceBasedConditionalBeforeHeaderParenthesis() {
    openBraceBasedConditional();
    awaitingConditionalHeaderParenthesis = true;
  }

  /**
   * Marks a brace-delimited conditional as open when the opening parenthesis was already consumed.
   */
  private void openBraceBasedConditionalInsideHeaderParenthesis() {
    openBraceBasedConditional();
    pendingConditionalHeaderParenthesisDepth = 1;
  }

  /**
   * Marks a brace-delimited conditional as open when the branch opening brace was already consumed.
   */
  private void openConsumedBraceBasedConditional() {
    braceBasedTextConditionalDepth++;
    conditionalAttributeState.conditionalBranchGeneration++;
    clearConditionalHeaderTracking();
  }

  /**
   * Opens a brace-based template conditional according to the delimiter that ended the matched token.
   *
   * @param endingDelimiter the matched {@code (} or {@code {}
   */
  private void openTemplateBraceBasedConditional(char endingDelimiter) {
    if (endingDelimiter == '{') {
      openConsumedBraceBasedConditional();
    } else {
      openBraceBasedConditionalInsideHeaderParenthesis();
    }
  }

  private void applyTextConditionalClosings(int closingCount) {
    if (closingCount > 0) {
      textConditionalDepth = Math.max(0, textConditionalDepth - closingCount);
      if (textConditionalDepth == 0) {
        clearBraceTracking();
      }
    }
  }

  /**
   * Clears the brace-related state once no brace-delimited conditional remains open.
   */
  private void clearBraceTracking() {
    braceBasedTextConditionalDepth = 0;
    pendingConditionalBranchOpenings = 0;
    pendingConditionalBranchRazorBrace = false;
    clearConditionalHeaderTracking();
    nestedTextBlockDepth = 0;
    conditionalBraces.clear();
    pendingRenderedClosingBraceDepth = -1;
  }

  /**
   * Clears the transient state used while scanning a conditional header before its branch opening brace.
   */
  private void clearConditionalHeaderTracking() {
    awaitingConditionalHeaderParenthesis = false;
    pendingConditionalHeaderParenthesisDepth = 0;
  }

  private boolean isScanningConditionalHeader() {
    return awaitingConditionalHeaderParenthesis || pendingConditionalHeaderParenthesisDepth > 0;
  }

  private static boolean isJstlConditionalTag(TagNode node) {
    String nodeName = node.getNodeName();
    return nodeName != null && JSTL_CONDITIONAL_TAGS.contains(nodeName.toLowerCase(Locale.ROOT));
  }

  private static boolean isScriptTag(TagNode node) {
    return "script".equalsIgnoreCase(node.getNodeName());
  }

  private static boolean isStyleTag(TagNode node) {
    return "style".equalsIgnoreCase(node.getNodeName());
  }

  private static boolean hasConditionalBranchAttribute(TagNode node) {
    return hasAnyAttribute(node, VUE_CONDITIONAL_ATTRS)
      || hasAnyAttribute(node, ANGULAR_CONDITIONAL_ATTRS);
  }

  private static boolean hasAnyAttribute(TagNode node, Set<String> attributes) {
    for (String attribute : attributes) {
      if (node.hasAttribute(attribute)) {
        return true;
      }
    }
    return false;
  }

  private static String unwrapDirective(String code) {
    String trimmed = code.trim();
    if (trimmed.length() < 4 || !trimmed.startsWith("<?") || !trimmed.endsWith("?>")) {
      return trimmed;
    }

    String unwrapped = trimmed.substring(2, trimmed.length() - 2).trim();
    return unwrapped.toLowerCase(Locale.ROOT).startsWith("php")
      ? unwrapped.substring(3).trim()
      : unwrapped;
  }

  /**
   * Returns the index immediately after an else-like continuation keyword that follows a closing brace.
   *
   * @param text the scanned fragment
   * @param closingBraceIndex the index of the closing brace to inspect
   * @return the index after the continuation keyword, or {@code -1} when the brace ends the chain
   */
  private int conditionalContinuationEndIndex(String text, int closingBraceIndex) {
    if (braceBasedTextConditionalDepth == 0) {
      return -1;
    }

    int index = skipLeadingTrivia(text, closingBraceIndex + 1);
    if (index < text.length() && text.charAt(index) == '@') {
      index++;
    }

    if (startsWithKeyword(text, index, "elseif")) {
      awaitingConditionalHeaderParenthesis = true;
      pendingConditionalHeaderParenthesisDepth = 0;
      return index + "elseif".length();
    }
    if (startsWithElseIf(text, index)) {
      awaitingConditionalHeaderParenthesis = true;
      pendingConditionalHeaderParenthesisDepth = 0;
      return skipWhitespace(text, index + 4) + "if".length();
    }
    if (startsWithKeyword(text, index, "else")) {
      clearConditionalHeaderTracking();
      return index + "else".length();
    }
    return -1;
  }

  private static boolean startsWithElseIf(String text, int index) {
    if (!startsWithKeyword(text, index, "else")) {
      return false;
    }
    int ifIndex = skipWhitespace(text, index + 4);
    return startsWithKeyword(text, ifIndex, "if");
  }

  private static boolean startsWithKeyword(String text, int index, String keyword) {
    return index >= 0
      && index + keyword.length() <= text.length()
      && text.regionMatches(true, index, keyword, 0, keyword.length())
      && isWordBoundary(text, index + keyword.length());
  }

  /**
   * Returns the length of a pattern matched exactly at the provided index.
   *
   * @param pattern the pattern to test
   * @param text the scanned fragment
   * @param index the current scan index
   * @return the matched length, or {@code 0} when no match starts at {@code index}
   */
  private static int matchedPrefixLength(Pattern pattern, String text, int index) {
    Matcher matcher = pattern.matcher(text);
    matcher.region(index, text.length());
    return matcher.lookingAt() ? (matcher.end() - index) : 0;
  }

  /**
   * Consumes characters that belong to a still-open conditional header before its branch opening brace.
   *
   * @param text the fragment being scanned
   * @param state the mutable scan state
   * @return {@code true} when the current position was consumed as part of the header
   */
  private boolean consumeConditionalHeaderCharacter(String text, FragmentScanState state) {
    if (!isScanningConditionalHeader()) {
      return false;
    }

    if (awaitingConditionalHeaderParenthesis) {
      char awaited = text.charAt(state.index);
      if (awaited == '(') {
        awaitingConditionalHeaderParenthesis = false;
        pendingConditionalHeaderParenthesisDepth = 1;
        state.index++;
        return true;
      }
      if (Character.isWhitespace(awaited)) {
        state.index++;
        return true;
      }
      // Expected '(' never arrived: abandon the malformed header and let this char be scanned
      clearConditionalHeaderTracking();
      return false;
    }

    char current = text.charAt(state.index);
    if (current == '(') {
      pendingConditionalHeaderParenthesisDepth++;
    } else if (current == ')') {
      pendingConditionalHeaderParenthesisDepth--;
    }
    state.index++;
    return true;
  }

  /**
   * Determines whether a PHP conditional uses structural braces rather than alternative syntax.
   *
   * @param text the unwrapped PHP directive body
   * @param index the index immediately after the conditional keyword
   * @return {@code true} when the first structural token after the header is an opening brace
   */
  private static boolean isBraceDelimitedPhpConditional(String text, int index) {
    FragmentScanState state = new FragmentScanState(index);
    int parenthesisDepth = 0;
    while (state.index < text.length()) {
      if (consumeProtectedCharacter(text, state) || consumeCommentOrStringStart(text, true, true, true, true, state)) {
        continue;
      }

      char current = text.charAt(state.index);
      if (current == '(') {
        parenthesisDepth++;
      } else if (current == ')' && parenthesisDepth > 0) {
        parenthesisDepth--;
      } else if (parenthesisDepth == 0 && current == '{') {
        return true;
      } else if (parenthesisDepth == 0 && (current == ':' || current == ';')) {
        return false;
      }
      state.index++;
    }
    return false;
  }

  private static boolean isWordBoundary(String text, int index) {
    return index >= text.length()
      || (!Character.isLetterOrDigit(text.charAt(index)) && text.charAt(index) != '_');
  }

  private static boolean tracksElementDepth(TagNode node) {
    return node.hasEnd() || !HtmlConstants.VOID_ELEMENTS.contains(node.getNodeName().toLowerCase(Locale.ROOT));
  }

  private static boolean isWordStart(String text, int index) {
    return index == 0
      || (!Character.isLetterOrDigit(text.charAt(index - 1)) && text.charAt(index - 1) != '_');
  }

  private static int skipLeadingTrivia(String text, int index) {
    int current = index;
    boolean advanced = true;
    while (advanced && current < text.length()) {
      int afterWhitespace = skipWhitespace(text, current);
      int afterComment = skipComment(text, afterWhitespace);
      advanced = afterComment > current;
      current = afterComment;
    }
    return current;
  }

  private static int skipWhitespace(String text, int index) {
    int current = index;
    while (current < text.length() && Character.isWhitespace(text.charAt(current))) {
      current++;
    }
    return current;
  }

  private static int skipComment(String text, int index) {
    if (index >= text.length()) {
      return index;
    }
    if (startsWith(text, index, "@*")) {
      return skipDelimitedBlock(text, index + 2, "*@");
    }
    if (text.charAt(index) == '#') {
      return skipLineComment(text, index + 1);
    }
    if (startsWith(text, index, "//")) {
      return skipLineComment(text, index + 2);
    }
    if (startsWith(text, index, "/*")) {
      return skipBlockComment(text, index + 2);
    }
    return index;
  }

  private static int skipLineComment(String text, int index) {
    int current = index;
    while (current < text.length() && !isLineBreak(text.charAt(current))) {
      current++;
    }
    return current;
  }

  private static int skipBlockComment(String text, int index) {
    int current = index;
    while (current + 1 < text.length() && !startsWith(text, current, "*/")) {
      current++;
    }
    if (current + 1 < text.length()) {
      return current + 2;
    }
    return text.length();
  }

  /**
   * Skips a template block such as {@code {{ ... }}}, {@code {% ... %}}, or {@code {# ... #}}.
   *
   * @param text the scanned fragment
   * @param index the current scan index
   * @return the index after the skipped block, or the original index when no block starts there
   */
  private static int skipTemplateBlock(String text, int index) {
    if (startsWith(text, index, "{{")) {
      return skipDelimitedBlock(text, index + 2, "}}");
    }
    if (startsWith(text, index, "{%")) {
      return skipDelimitedBlock(text, index + 2, "%}");
    }
    if (startsWith(text, index, "{#")) {
      return skipDelimitedBlock(text, index + 2, "#}");
    }
    return index;
  }

  /**
   * Skips characters until the matching closing delimiter is found.
   *
   * @param text the scanned fragment
   * @param startIndex the index immediately after the opening delimiter
   * @param closingDelimiter the delimiter that ends the skipped block
   * @return the index immediately after the closing delimiter, or {@code text.length()} when it is missing
   */
  private static int skipDelimitedBlock(String text, int startIndex, String closingDelimiter) {
    int closingIndex = text.indexOf(closingDelimiter, startIndex);
    if (closingIndex < 0) {
      return text.length();
    }
    return closingIndex + closingDelimiter.length();
  }

  private static boolean startsWith(String text, int index, String token) {
    return index + token.length() <= text.length()
      && text.regionMatches(index, token, 0, token.length());
  }

  private static final class FragmentScanState {

    private int index;
    private boolean inLineComment;
    private boolean inBlockComment;
    private boolean escaped;
    private char quoteDelimiter = '\0';

    private FragmentScanState() {
    }

    private FragmentScanState(int index) {
      this.index = index;
    }
  }

  private static final class CSharpStringContext {

    private final char delimiter;
    private final int delimiterWidth;
    private final int rawQuoteCount;
    private final boolean verbatim;
    private final boolean interpolated;
    private boolean escaped;
    private int interpolationBraceDepth;

    private CSharpStringContext(char delimiter, int delimiterWidth, int rawQuoteCount,
      boolean verbatim, boolean interpolated) {
      this.delimiter = delimiter;
      this.delimiterWidth = delimiterWidth;
      this.rawQuoteCount = rawQuoteCount;
      this.verbatim = verbatim;
      this.interpolated = interpolated;
    }
  }

  /**
   * Groups the Razor and C# state that persists across text fragments: comments, explicit text
   * lines, open string literals, and the identifier preceding a possible generic type argument.
   */
  private static final class RazorProtectedState {

    private final Deque<CSharpStringContext> csharpStringContexts = new ArrayDeque<>();
    private boolean inRazorComment;
    private boolean inRazorExplicitText;
    private boolean inCSharpLineComment;
    private boolean inCSharpBlockComment;
    private char csharpGenericTypeOwnerInitial;
    private boolean razorCodeEnabled;

    private void reset(boolean razorCodeEnabled) {
      inRazorComment = false;
      inRazorExplicitText = false;
      csharpGenericTypeOwnerInitial = '\0';
      resetCSharpState();
      this.razorCodeEnabled = razorCodeEnabled;
    }

    private void resetCSharpState() {
      inCSharpLineComment = false;
      inCSharpBlockComment = false;
      csharpStringContexts.clear();
    }

    /**
     * Returns whether the scan is inside Razor or C# content that is not rendered as markup.
     */
    private boolean isInNonRenderedContent() {
      return inRazorComment || inCSharpLineComment || inCSharpBlockComment || !csharpStringContexts.isEmpty();
    }

    /**
     * Returns whether the scan is inside a comment that may span several text fragments.
     */
    private boolean isInPersistentComment() {
      return inRazorComment || inCSharpLineComment || inCSharpBlockComment;
    }
  }

  private static final class ConditionalAttributeState {

    private final Map<String, AngularIfScope> angularTemplateScopes = new HashMap<>();
    @Nullable
    private String rootVueConditionalBranchStartKey;
    // Shared bookkeeping, unrelated to conditional attributes: identifies the current text/JSTL branch.
    private long conditionalBranchGeneration;

    private void reset() {
      angularTemplateScopes.clear();
      rootVueConditionalBranchStartKey = null;
      conditionalBranchGeneration = 0;
    }
  }

  public record ConditionalAttributeScope(
    String hostKey,
    int startLine,
    @Nullable String angularIfExpression,
    int angularIfNegationCount,
    @Nullable String vueBranchStartKey,
    @Nullable String angularSwitchHostKey,
    boolean angularSwitchDefault,
    @Nullable String angularSwitchCase) {
  }

  private record AngularIfScope(@Nullable String expression, int negationCount) {

    private static AngularIfScope from(Condition condition) {
      return new AngularIfScope(condition.expression(), condition.negationCount());
    }

    private static AngularIfScope ambiguous() {
      return new AngularIfScope(null, 0);
    }

    private boolean matches(Condition condition) {
      return expression != null
        && expression.equals(condition.expression())
        && negationCount % 2 == condition.negationCount() % 2;
    }
  }

  private record Condition(String expression, int negationCount) {

    private static Condition fromAngularIf(String condition) {
      String expression = angularIfExpression(condition);
      return from(expression);
    }

    private static Condition from(String condition) {
      String expression = stripOuterParentheses(condition.replaceAll("\\s+", ""));
      int negationCount = 0;
      while (expression.startsWith("!")) {
        String negatedExpression = expression.substring(1);
        if (hasTopLevelBooleanOperator(negatedExpression)) {
          return new Condition(expression, 0);
        }
        negationCount++;
        expression = stripOuterParentheses(negatedExpression);
      }
      return new Condition(expression, negationCount);
    }

    private static boolean hasTopLevelBooleanOperator(String expression) {
      int parenthesisDepth = 0;
      for (int index = 0; index < expression.length() - 1; index++) {
        char character = expression.charAt(index);
        if (character == '(') {
          parenthesisDepth++;
        } else if (character == ')') {
          parenthesisDepth--;
        } else if (parenthesisDepth == 0
          && ((character == '&' && expression.charAt(index + 1) == '&')
            || (character == '|' && expression.charAt(index + 1) == '|'))) {
          return true;
        }
      }
      return false;
    }

    private Condition opposite() {
      return new Condition(expression, negationCount + 1);
    }

    private static String angularIfExpression(String condition) {
      int microsyntaxStart = condition.indexOf(';');
      String expression = microsyntaxStart >= 0 ? condition.substring(0, microsyntaxStart) : condition;
      int aliasStart = angularIfAliasStart(expression);
      return (aliasStart >= 0 ? expression.substring(0, aliasStart) : expression).trim();
    }

    private static int angularIfAliasStart(String expression) {
      int aliasStart = expression.indexOf("as");
      while (aliasStart >= 0) {
        int afterAlias = aliasStart + 2;
        if (aliasStart > 0
          && afterAlias < expression.length()
          && Character.isWhitespace(expression.charAt(aliasStart - 1))
          && Character.isWhitespace(expression.charAt(afterAlias))) {
          return aliasStart;
        }
        aliasStart = expression.indexOf("as", afterAlias);
      }
      return -1;
    }

    private static String stripOuterParentheses(String expression) {
      while (expression.startsWith("(") && expression.endsWith(")")) {
        int depth = 0;
        boolean surroundsExpression = true;
        for (int index = 0; index < expression.length() - 1; index++) {
          char character = expression.charAt(index);
          if (character == '(') {
            depth++;
          } else if (character == ')') {
            depth--;
            if (depth == 0) {
              surroundsExpression = false;
              break;
            }
          }
        }
        if (!surroundsExpression) {
          break;
        }
        expression = expression.substring(1, expression.length() - 1);
      }
      return expression;
    }
  }

  private record RazorCodeBlock(int openingBraceDepth, int elementDepth) {
  }

  private record ConditionalBrace(int elementDepth, boolean razorBraceTracked) {
  }

  private static boolean isLineBreak(char character) {
    return character == '\n' || character == '\r';
  }
}
