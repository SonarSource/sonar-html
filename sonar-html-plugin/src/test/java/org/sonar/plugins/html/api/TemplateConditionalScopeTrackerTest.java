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

import static org.assertj.core.api.Assertions.assertThat;

import java.io.StringReader;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.sonar.plugins.html.lex.PageLexer;
import org.sonar.plugins.html.node.DirectiveNode;
import org.sonar.plugins.html.node.Node;
import org.sonar.plugins.html.node.TagNode;
import org.sonar.plugins.html.node.TextNode;

class TemplateConditionalScopeTrackerTest {

  @Test
  void ignores_directive_with_overlapping_delimiters() {
    List<Node> nodes = parse("<?>\n<div></div>");

    assertThat(isConditionalAtLine(nodes, "div", 2)).isFalse();
  }

  @Test
  void tracks_php_conditionals_without_leaking_on_literal_braces() {
    List<Node> nodes = parse("""
      <?php if (random_int(0, 1)) { ?>
        <div id="first">Shown</div>
      <?php } /* } */ else { ?>
        <div id="second">Fallback</div>
      <?php } ?>
      <?php if (random_int(0, 1)) { echo "}"; } ?>
      <div id="footer">Footer</div>
      """);

    assertThat(isConditionalAtLine(nodes, "div", 2)).isTrue();
    assertThat(isConditionalAtLine(nodes, "div", 4)).isTrue();
    assertThat(isConditionalAtLine(nodes, "div", 7)).isFalse();
  }

  @Test
  void tracks_php_else_if_branches_without_leaking_past_the_chain() {
    List<Node> nodes = parse("""
      <?php if (random_int(0, 2) == 0) { ?>
        <div id="choice">First</div>
      <?php } else if (random_int(0, 1)) { ?>
        <div id="choice">Second</div>
      <?php } ?>
      <div id="footer">Footer</div>
      """);

    assertThat(isConditionalAtLine(nodes, "div", 2)).isTrue();
    assertThat(isConditionalAtLine(nodes, "div", 4)).isTrue();
    assertThat(isConditionalAtLine(nodes, "div", 6)).isFalse();
  }

  @Test
  void tracks_angular_brace_based_conditionals() {
    List<Node> nodes = parse("""
      @if (gridOptions) {
        <div id="conditional">Table</div>
      } @else {
        <div id="conditional">Fallback</div>
      }
      <div id="footer">Footer</div>
      """);

    assertThat(isConditionalAtLine(nodes, "div", 2)).isTrue();
    assertThat(isConditionalAtLine(nodes, "div", 4)).isTrue();
    assertThat(isConditionalAtLine(nodes, "div", 6)).isFalse();
  }

  /**
   * Keeps Razor if/else branches conditional when nested C# blocks close before the else branch.
   */
  @Test
  void tracks_razor_conditionals_across_nested_csharp_blocks() {
    List<Node> nodes = parse("""
      @if (Model.HasData && Model.HasValidRows)
      {
        using (Html.BeginForm("ConfirmImportAllValidTrainingRecords", "TrainingImport", null, FormMethod.Post, new { onsubmit = "renderOverlay(this.action); return false;" }))
        {
          <button id="submit-valid-training-records" type="submit">Import</button>
        }
      }
      else
      {
        <button id="submit-valid-training-records" type="submit" disabled="disabled">Import</button>
      }
      <div id="footer">Footer</div>
      """);

    assertThat(isConditionalAtLine(nodes, "button", 5)).isTrue();
    assertThat(isConditionalAtLine(nodes, "button", 10)).isTrue();
    assertThat(isConditionalAtLine(nodes, "div", 12)).isFalse();
  }

  @Test
  void tracks_razor_conditionals_when_condition_contains_braces() {
    List<Node> nodes = parse("""
      @if (Model.Items.Any(item => new { Value = item }.Value != null))
      {
        <div id="choice">First</div>
      }
      else
      {
        <div id="choice">Second</div>
      }
      <div id="footer">Footer</div>
      """);

    assertThat(isConditionalAtLine(nodes, "div", 3)).isTrue();
    assertThat(isConditionalAtLine(nodes, "div", 7)).isTrue();
    assertThat(isConditionalAtLine(nodes, "div", 9)).isFalse();
  }

  @Test
  void tracks_plain_csharp_conditionals_inside_razor_code_blocks() {
    List<Node> nodes = parse("""
      @{
        if (Model.ShowPrimary)
        {
          <div id="choice">First</div>
        }
        else if (Model.ShowSecondary)
        {
          <div id="choice">Second</div>
        }
        else
        {
          <div id="choice">Fallback</div>
        }
      }
      <div id="footer">Footer</div>
      """);

    assertThat(isConditionalAtLine(nodes, "div", 4)).isTrue();
    assertThat(isConditionalAtLine(nodes, "div", 8)).isTrue();
    assertThat(isConditionalAtLine(nodes, "div", 12)).isTrue();
    assertThat(isConditionalAtLine(nodes, "div", 15)).isFalse();
  }

  @Test
  void tracks_plain_csharp_conditionals_after_void_elements() {
    List<Node> nodes = parse("""
      @{
        <input id="filter" type="text">
        if (Model.ShowPrimary) {
          <div id="choice">First</div>
        } else {
          <div id="choice">Second</div>
        }
      }
      <div id="footer">Footer</div>
      """);

    assertThat(isConditionalAtLine(nodes, "div", 4)).isTrue();
    assertThat(isConditionalAtLine(nodes, "div", 6)).isTrue();
    assertThat(isConditionalAtLine(nodes, "div", 9)).isFalse();
  }

  @Test
  void tracks_plain_csharp_conditionals_after_omitted_end_tags() {
    List<Node> nodes = parse("""
      @{
        <ul>
          <li>First
          <li>Second
        </ul>
        if (Model.ShowPrimary) {
          <div id="choice">First</div>
        } else {
          <div id="choice">Second</div>
        }
      }
      <div id="footer">Footer</div>
      """);

    assertThat(isConditionalAtLine(nodes, "div", 7)).isTrue();
    assertThat(isConditionalAtLine(nodes, "div", 9)).isTrue();
    assertThat(isConditionalAtLine(nodes, "div", 12)).isFalse();
  }

  @Test
  void does_not_parse_csharp_after_orphan_closing_tags_in_markup() {
    List<Node> nodes = parse("""
      <section>
        @{
          <article>
          </div>
          if (rendered) {
            <div id="duplicate">First</div>
            <div id="duplicate">Second</div>
          }
          </article>
        }
      </section>
      """);

    assertThat(isConditionalAtLine(nodes, "div", 6)).isFalse();
    assertThat(isConditionalAtLine(nodes, "div", 7)).isFalse();
  }

  @Test
  void follows_lexer_hierarchy_when_malformed_markup_contains_custom_elements() {
    List<Node> nodes = parse("""
      @{
        <div>
          <my-widget>
        </div>
        if (rendered) {
          <span id="duplicate">First</span>
          <span id="duplicate">Second</span>
        }
      }
      """);

    assertThat(isConditionalAtLine(nodes, "span", 6)).isFalse();
    assertThat(isConditionalAtLine(nodes, "span", 7)).isFalse();
  }

  @Test
  void tracks_plain_csharp_conditionals_after_unmatched_comment_tags() {
    List<Node> nodes = parse("""
      <section>
        @{
          // <div id="not-rendered">
          </div>
          if (Model.ShowPrimary) {
            <div id="choice">First</div>
          } else {
            <div id="choice">Second</div>
          }
        }
      </section>
      """);

    assertThat(isConditionalAtLine(nodes, "div", 6)).isTrue();
    assertThat(isConditionalAtLine(nodes, "div", 8)).isTrue();
  }

  @Test
  void ignores_unbalanced_braces_in_rendered_razor_markup() {
    List<Node> nodes = parse("""
      @{
        if (Model.ShowPrimary) {
          <code>if (x) {</code>
          <div id="choice">First</div>
        }
      }
      Ordinary "quoted text
      <div id="footer">Footer</div>
      """);

    assertThat(isConditionalAtLine(nodes, "div", 4)).isTrue();
    assertThat(isConditionalAtLine(nodes, "div", 8)).isFalse();
    assertThat(scan(nodes).isInNonRenderedRazorContent()).isFalse();
  }

  @Test
  void ignores_balanced_braces_in_rendered_razor_markup() {
    List<Node> nodes = parse("""
      @{
        if (Model.ShowPrimary) {
          <script>function value() { return 1; }</script>
          <div id="choice">First</div>
        } else {
          <div id="choice">Second</div>
        }
      }
      <div id="footer">Footer</div>
      """);

    assertThat(isConditionalAtLine(nodes, "div", 4)).isTrue();
    assertThat(isConditionalAtLine(nodes, "div", 6)).isTrue();
    assertThat(isConditionalAtLine(nodes, "div", 9)).isFalse();
  }

  @Test
  void ignores_unmatched_closing_braces_in_rendered_razor_markup() {
    List<Node> nodes = parse("""
      @{
        if (Model.ShowPrimary) {
          <code>}</code>
          <div id="choice">First</div>
        } else {
          <div id="choice">Second</div>
        }
      }
      <div id="footer">Footer</div>
      """);

    assertThat(isConditionalAtLine(nodes, "div", 4)).isTrue();
    assertThat(isConditionalAtLine(nodes, "div", 6)).isTrue();
    assertThat(isConditionalAtLine(nodes, "div", 9)).isFalse();
  }

  @Test
  void ignores_literal_closing_braces_before_child_elements_in_rendered_razor_markup() {
    List<Node> nodes = parse("""
      @{
        @if (Model.ShowPrimary) {
          <div>Total is 100} percent
            <span id="choice">First</span>
          </div>
        } else {
          <span id="choice">Second</span>
        }
      }
      <div id="footer">Footer</div>
      """);

    assertThat(isConditionalAtLine(nodes, "span", 4)).isTrue();
    assertThat(isConditionalAtLine(nodes, "span", 7)).isTrue();
    assertThat(isConditionalAtLine(nodes, "div", 10)).isFalse();
  }

  @Test
  void closes_rendered_csharp_branches_before_trailing_else_content() {
    List<Node> nodes = parse("""
      @{
        if (Model.ShowPrimary) {
          <div id="choice">First
        } else {
          <div id="choice">Second</div>
        }
      }
      </div>
      Ordinary "quoted text
      <div id="footer">Footer</div>
      """);

    assertThat(isConditionalAtLine(nodes, "div", 3)).isTrue();
    assertThat(isConditionalAtLine(nodes, "div", 5)).isTrue();
    assertThat(isConditionalAtLine(nodes, "div", 10)).isFalse();
    assertThat(scan(nodes).isInNonRenderedRazorContent()).isFalse();
  }

  @Test
  void does_not_use_literal_markup_braces_as_pending_razor_code_block_closings() {
    List<Node> nodes = parse("""
      @{
        if (Model.ShowPrimary) {
          <div>First
        } else {
          <div>Second</div>
        }
        </div>
        <p>literal { brace }</p>
        if (Model.ShowDetails) {
          <div id="choice">Details</div>
        } else {
          <div id="choice">Summary</div>
        }
      }
      <div id="footer">Footer</div>
      """);

    assertThat(isConditionalAtLine(nodes, "div", 10)).isTrue();
    assertThat(isConditionalAtLine(nodes, "div", 12)).isTrue();
    assertThat(isConditionalAtLine(nodes, "div", 15)).isFalse();
  }

  @Test
  void tracks_nested_razor_conditionals_in_rendered_markup() {
    List<Node> nodes = parse("""
      @{
        <section>
          @if (Model.ShowPrimary) {
            <div id="choice">First</div>
          } else {
            <div id="choice">Second</div>
          }
        </section>
      }
      <div id="footer">Footer</div>
      """);

    assertThat(isConditionalAtLine(nodes, "div", 4)).isTrue();
    assertThat(isConditionalAtLine(nodes, "div", 6)).isTrue();
    assertThat(isConditionalAtLine(nodes, "div", 10)).isFalse();
  }

  @Test
  void tracks_plain_csharp_conditionals_after_interpolated_verbatim_strings() {
    List<Node> nodes = parse("""
      @{
        var message = @$"He said ""hi"" }";
        if (Model.ShowPrimary) {
          <div id="choice">First</div>
        } else {
          <div id="choice">Second</div>
        }
      }
      <div id="footer">Footer</div>
      """);

    assertThat(isConditionalAtLine(nodes, "div", 4)).isTrue();
    assertThat(isConditionalAtLine(nodes, "div", 6)).isTrue();
    assertThat(isConditionalAtLine(nodes, "div", 9)).isFalse();
  }

  @Test
  void tracks_plain_csharp_conditionals_after_interpolated_strings_with_nested_strings() {
    List<Node> nodes = parse("""
      @{
        var marker = $"{(true ? "}" : "{")}";
        if (Model.ShowPrimary) {
          <div id="choice">First</div>
        } else {
          <div id="choice">Second</div>
        }
      }
      <div id="footer">Footer</div>
      """);

    assertThat(isConditionalAtLine(nodes, "div", 4)).isTrue();
    assertThat(isConditionalAtLine(nodes, "div", 6)).isTrue();
    assertThat(isConditionalAtLine(nodes, "div", 9)).isFalse();
  }

  @Test
  void tracks_plain_csharp_conditionals_after_nested_interpolated_strings() {
    List<Node> nodes = parse("""
      @{
        var marker = $"{$"{(true ? "}" : "")}"}";
        if (Model.ShowPrimary) {
          <div id="choice">First</div>
        } else {
          <div id="choice">Second</div>
        }
      }
      <div id="footer">Footer</div>
      """);

    assertThat(isConditionalAtLine(nodes, "div", 4)).isTrue();
    assertThat(isConditionalAtLine(nodes, "div", 6)).isTrue();
    assertThat(isConditionalAtLine(nodes, "div", 9)).isFalse();
  }

  @Test
  void tracks_plain_csharp_conditionals_after_nested_strings_in_verbatim_interpolation_holes() {
    List<Node> nodes = parse("""
      @{
        var marker = $@"{(true ? ""}"" : "")}";
        if (Model.ShowPrimary) {
          <div id="choice">First</div>
        } else {
          <div id="choice">Second</div>
        }
      }
      <div id="footer">Footer</div>
      """);

    assertThat(isConditionalAtLine(nodes, "div", 4)).isTrue();
    assertThat(isConditionalAtLine(nodes, "div", 6)).isTrue();
    assertThat(isConditionalAtLine(nodes, "div", 9)).isFalse();
  }

  @Test
  void tracks_plain_csharp_conditionals_after_generic_type_arguments() {
    List<Node> nodes = parse("""
      @{
        var items = new List<string>();
        var objects = new List<object>();
        if (Model.ShowPrimary) {
          <div id="choice">First</div>
        } else {
          <div id="choice">Second</div>
        }
      }
      <div id="footer">Footer</div>
      """);

    assertThat(isConditionalAtLine(nodes, "div", 5)).isTrue();
    assertThat(isConditionalAtLine(nodes, "div", 7)).isTrue();
    assertThat(isConditionalAtLine(nodes, "div", 10)).isFalse();
  }

  @Test
  void does_not_treat_known_html_elements_as_generic_type_arguments() {
    List<Node> nodes = parse("""
      @{
        label<div>
          if (rendered) {
            <span id="duplicate">First</span>
            <span id="duplicate">Second</span>
          }
        </div>
      }
      """);

    assertThat(isConditionalAtLine(nodes, "span", 4)).isFalse();
    assertThat(isConditionalAtLine(nodes, "span", 5)).isFalse();
  }

  @ParameterizedTest
  @ValueSource(strings = {
    "var markup = \"\"\"a \" <div id=\"not-rendered\">Text</div>\"\"\";",
    "var message = \"\"\"He said \"hi\"\"\"\";",
    "var value = \"\"\"\"\"\";",
    "var longerValue = \"\"\"\"\"\"\"\";",
    "var length = \"\"\"\"\"\".Length;"
  })
  void tracks_plain_csharp_conditionals_after_raw_strings(String declaration) {
    List<Node> nodes = parse("""
      @{
        %s
        if (Model.ShowPrimary) {
          <div id="choice">First</div>
        } else {
          <div id="choice">Second</div>
        }
      }
      <div id="footer">Footer</div>
      """.formatted(declaration));

    assertThat(isConditionalAtLine(nodes, "div", 4)).isTrue();
    assertThat(isConditionalAtLine(nodes, "div", 6)).isTrue();
    assertThat(isConditionalAtLine(nodes, "div", 9)).isFalse();
    assertThat(scan(nodes).isInNonRenderedRazorContent()).isFalse();
  }

  @Test
  void protects_multiline_raw_string_content_starting_with_an_operator() {
    List<Node> nodes = parse("""
      @{
        var value = \"\"\"\"\"\"
        - if (ignored) {
        \"\"\"\"\"\";
        if (Model.ShowPrimary) {
          <div id="choice">First</div>
        } else {
          <div id="choice">Second</div>
        }
      }
      <div id="footer">Footer</div>
      """);

    assertThat(isConditionalAtLine(nodes, "div", 6)).isTrue();
    assertThat(isConditionalAtLine(nodes, "div", 8)).isTrue();
    assertThat(isConditionalAtLine(nodes, "div", 11)).isFalse();
    assertThat(scan(nodes).isInNonRenderedRazorContent()).isFalse();
  }

  @Test
  void treats_explicit_razor_text_as_rendered_content() {
    List<Node> nodes = parse("""
      @{
        @:if (rendered) {
        <div id="duplicate">First</div>
        <div id="duplicate">Second</div>
      }
      """);

    assertThat(isConditionalAtLine(nodes, "div", 3)).isFalse();
    assertThat(isConditionalAtLine(nodes, "div", 4)).isFalse();
  }

  @Test
  void does_not_start_explicit_razor_text_inside_csharp_line_comments() {
    List<Node> nodes = parse("""
      @{
        // Use @: for explicit Razor text.
        if (Model.ShowPrimary) {
          <div id="choice">First</div>
        } else {
          <div id="choice">Second</div>
        }
      }
      <div id="footer">Footer</div>
      """);

    assertThat(isConditionalAtLine(nodes, "div", 4)).isTrue();
    assertThat(isConditionalAtLine(nodes, "div", 6)).isTrue();
    assertThat(isConditionalAtLine(nodes, "div", 9)).isFalse();
  }

  @Test
  void does_not_start_explicit_razor_text_inside_csharp_strings() {
    List<Node> nodes = parse("""
      @{
        var marker = "a@:b";
        if (Model.ShowPrimary) {
          <div id="choice">First</div>
        } else {
          <div id="choice">Second</div>
        }
      }
      <div id="footer">Footer</div>
      """);

    assertThat(isConditionalAtLine(nodes, "div", 4)).isTrue();
    assertThat(isConditionalAtLine(nodes, "div", 6)).isTrue();
    assertThat(isConditionalAtLine(nodes, "div", 9)).isFalse();
  }

  @Test
  void closes_csharp_conditionals_when_branch_markup_is_left_open() {
    List<Node> nodes = parse("""
      @{
        if (Model.ShowPrimary) {
          <div id="choice">First }
      }
      <div id="duplicate">First</div>
      <div id="duplicate">Second</div>
      """);

    assertThat(isConditionalAtLine(nodes, "div", 3)).isTrue();
    assertThat(isConditionalAtLine(nodes, "div", 5)).isFalse();
    assertThat(isConditionalAtLine(nodes, "div", 6)).isFalse();
  }

  @Test
  void requires_razor_code_tracking_to_be_enabled_explicitly() {
    List<Node> nodes = parse("""
      @{
        if (Model.ShowPrimary) {
          <div id="choice">First</div>
        }
      }
      """);
    TemplateConditionalScopeTracker tracker = new TemplateConditionalScopeTracker();
    tracker.reset();

    assertThat(isConditional(nodes, findTag(nodes, "div", 3), tracker)).isFalse();
  }

  @Test
  void tracks_jstl_conditional_tags() {
    List<Node> nodes = parse("""
      <c:if test="${cond}">
        <div id="conditional">Inside</div>
      </c:if>
      <div id="footer">Outside</div>
      """);

    assertThat(isConditionalAtLine(nodes, "div", 2)).isTrue();
    assertThat(isConditionalAtLine(nodes, "div", 4)).isFalse();
  }

  @Test
  void reports_same_branch_id_within_one_uncontinued_conditional() {
    List<Node> nodes = parse("""
      @if (Model.ShowPrimary)
      {
        <div id="first">First</div>
        <div id="second">Second</div>
      }
      """);

    assertThat(branchIdAtLine(nodes, "div", 3)).isEqualTo(branchIdAtLine(nodes, "div", 4));
  }

  @Test
  void reports_different_branch_ids_across_if_else() {
    List<Node> nodes = parse("""
      @if (Model.ShowPrimary)
      {
        <div id="choice">First</div>
      }
      else
      {
        <div id="choice">Second</div>
      }
      """);

    assertThat(branchIdAtLine(nodes, "div", 3)).isNotEqualTo(branchIdAtLine(nodes, "div", 7));
  }

  @Test
  void reports_different_branch_ids_across_if_else_in_rendered_markup_inside_a_razor_code_block() {
    List<Node> nodes = parse("""
      @{
        <section>
          @if (Model.ShowPrimary) {
            <div id="choice">First</div>
          } else {
            <div id="choice">Second</div>
          }
        </section>
      }
      """);

    assertThat(branchIdAtLine(nodes, "div", 4)).isNotEqualTo(branchIdAtLine(nodes, "div", 6));
  }

  @Test
  void reports_different_branch_ids_for_jstl_siblings() {
    List<Node> nodes = parse("""
      <c:choose>
        <c:when test="${a}">
          <div id="choice">First</div>
        </c:when>
        <c:when test="${b}">
          <div id="choice">Second</div>
        </c:when>
      </c:choose>
      """);

    assertThat(branchIdAtLine(nodes, "div", 3)).isNotEqualTo(branchIdAtLine(nodes, "div", 6));
  }

  @Test
  void reports_no_branch_id_for_twig_and_php_colon_conditionals() {
    List<Node> twigNodes = parse("""
      {% if condition %}
        <div id="choice">First</div>
      {% else %}
        <div id="choice">Second</div>
      {% endif %}
      """);
    List<Node> phpColonNodes = parse("""
      <?php if (random_int(0, 1)): ?>
        <div id="choice">First</div>
      <?php else: ?>
        <div id="choice">Second</div>
      <?php endif; ?>
      """);

    assertThat(branchIdAtLine(twigNodes, "div", 2)).isNull();
    assertThat(branchIdAtLine(phpColonNodes, "div", 2)).isNull();
  }

  @Test
  void identifies_conditional_attribute_hosts() {
    List<Node> nodes = parse("""
      <div v-if="flag" id="vue">Inside</div>
      <div *ngIf="flag" id="angular">Inside</div>
      <div id="plain">Outside</div>
      """);

    assertThat(TemplateConditionalScopeTracker.isConditionalAttributeHost(findTag(nodes, "div", 1))).isTrue();
    assertThat(TemplateConditionalScopeTracker.isConditionalAttributeHost(findTag(nodes, "div", 2))).isTrue();
    assertThat(TemplateConditionalScopeTracker.isConditionalAttributeHost(findTag(nodes, "div", 3))).isFalse();
  }

  @Test
  void tracks_nested_conditional_attribute_scopes() {
    List<Node> nodes = parse("""
      <div *ngIf="parent">
        <section v-if="child">
          <span id="nested">Inside</span>
        </section>
      </div>
      """);

    assertThat(conditionalAttributeScopesAtLine(nodes, "span", 3))
      .extracting(TemplateConditionalScopeTracker.ConditionalAttributeScope::startLine)
      .containsExactly(1, 2);
  }

  @Test
  void tracks_unclosed_void_conditional_attribute_hosts() {
    List<Node> nodes = parse("<input *ngIf=\"enabled\" id=\"conditional-input\">");

    assertThat(conditionalAttributeScopesAtLine(nodes, "input", 1))
      .extracting(TemplateConditionalScopeTracker.ConditionalAttributeScope::startLine)
      .containsExactly(1);
  }

  private static List<Node> parse(String content) {
    return new PageLexer().parse(new StringReader(content));
  }

  private static boolean isConditionalAtLine(List<Node> nodes, String tagName, int startLine) {
    return isConditional(nodes, findTag(nodes, tagName, startLine));
  }

  private static boolean isConditional(List<Node> nodes, TagNode target) {
    TemplateConditionalScopeTracker tracker = new TemplateConditionalScopeTracker();
    tracker.reset(true, nodes);
    return isConditional(nodes, target, tracker);
  }

  private static boolean isConditional(List<Node> nodes, TagNode target, TemplateConditionalScopeTracker tracker) {
    for (Node node : nodes) {
      if (node instanceof TextNode textNode) {
        tracker.visitText(textNode);
      } else if (node instanceof DirectiveNode directiveNode) {
        tracker.visitDirective(directiveNode);
      } else if (node instanceof TagNode tagNode) {
        if (tagNode.isEndElement()) {
          tracker.endElement(tagNode);
        } else {
          tracker.startElement(tagNode);
          if (tagNode == target) {
            return tracker.isInOpenConditionalScope();
          }
          if (tagNode.hasEnd()) {
            tracker.endElement(tagNode);
          }
        }
      }
    }
    throw new IllegalArgumentException("Target tag was not encountered during scan");
  }

  private static Object branchIdAtLine(List<Node> nodes, String tagName, int startLine) {
    TagNode target = findTag(nodes, tagName, startLine);
    TemplateConditionalScopeTracker tracker = new TemplateConditionalScopeTracker();
    tracker.reset(true, nodes);
    for (Node node : nodes) {
      if (node instanceof TextNode textNode) {
        tracker.visitText(textNode);
      } else if (node instanceof DirectiveNode directiveNode) {
        tracker.visitDirective(directiveNode);
      } else if (node instanceof TagNode tagNode) {
        if (tagNode.isEndElement()) {
          tracker.endElement(tagNode);
        } else {
          tracker.startElement(tagNode);
          if (tagNode == target) {
            return tracker.currentConditionalBranchId();
          }
          if (tagNode.hasEnd()) {
            tracker.endElement(tagNode);
          }
        }
      }
    }
    throw new IllegalArgumentException("Target tag was not encountered during scan");
  }

  private static List<TemplateConditionalScopeTracker.ConditionalAttributeScope> conditionalAttributeScopesAtLine(
    List<Node> nodes,
    String tagName,
    int startLine) {
    TagNode target = findTag(nodes, tagName, startLine);
    TemplateConditionalScopeTracker tracker = new TemplateConditionalScopeTracker();
    tracker.reset(true, nodes);
    for (Node node : nodes) {
      if (node instanceof TextNode textNode) {
        tracker.visitText(textNode);
      } else if (node instanceof DirectiveNode directiveNode) {
        tracker.visitDirective(directiveNode);
      } else if (node instanceof TagNode tagNode) {
        if (tagNode.isEndElement()) {
          tracker.endElement(tagNode);
        } else {
          tracker.startElement(tagNode);
          if (tagNode == target) {
            return tracker.conditionalAttributeScopes(tagNode);
          }
          if (tagNode.hasEnd()) {
            tracker.endElement(tagNode);
          }
        }
      }
    }
    throw new IllegalArgumentException("Target tag was not encountered during scan");
  }

  private static TemplateConditionalScopeTracker scan(List<Node> nodes) {
    TemplateConditionalScopeTracker tracker = new TemplateConditionalScopeTracker();
    tracker.reset(true, nodes);
    for (Node node : nodes) {
      if (node instanceof TextNode textNode) {
        tracker.visitText(textNode);
      } else if (node instanceof DirectiveNode directiveNode) {
        tracker.visitDirective(directiveNode);
      } else if (node instanceof TagNode tagNode) {
        if (tagNode.isEndElement()) {
          tracker.endElement(tagNode);
        } else {
          tracker.startElement(tagNode);
          if (tagNode.hasEnd()) {
            tracker.endElement(tagNode);
          }
        }
      }
    }
    return tracker;
  }

  private static TagNode findTag(List<Node> nodes, String tagName, int startLine) {
    return nodes.stream()
      .filter(TagNode.class::isInstance)
      .map(TagNode.class::cast)
      .filter(tag -> !tag.isEndElement())
      .filter(tag -> tagName.equalsIgnoreCase(tag.getNodeName()))
      .filter(tag -> tag.getStartLinePosition() == startLine)
      .findFirst()
      .orElseThrow(() -> new IllegalArgumentException("No <" + tagName + "> tag at line " + startLine));
  }
}
