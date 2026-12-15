---
title: "Architecture"
description: "Describes the lexer, the rule structure and the tests of the analyzer."
---

# Architecture

## Lexer

`PageLexer` parses a file with a chain of tokenizers and produces a list of `Node` objects:

- `CommentTokenizer`: HTML (`<!-- -->`) and JSP (`<%-- --%>`) comments.
- `DirectiveTokenizer`: XML (`<? ?>`) and JSP (`<%@ %>`) directives.
- `ExpressionTokenizer`: JSP expressions (`<% %>`).
- `NormalElementTokenizer`: HTML and XML tags.
- `TextTokenizer`: everything else. Razor syntax (`@Html.TextBoxFor`, `@if`) is plain text, not an expression. A rule that needs Razor must find the patterns in the text.

The node types are `TagNode`, `TextNode`, `CommentNode`, `DirectiveNode` and `ExpressionNode`. `VueLexer` extracts the `<template>` section of Vue files.

## Rules

A rule extends `AbstractPageCheck` and overrides the visitor methods: `startElement`, `endElement`, `characters`, `comment`, `directive`, `expression`, `startDocument` and `endDocument`. The `@Rule(key = "S1234")` annotation gives the rule key. `CheckClasses` finds the rules by reflection.

Each rule has two generated resource files in `sonar-html-plugin/src/main/resources/org/sonar/l10n/web/rules/Web/`: `<RuleKey>.json` for the metadata and `<RuleKey>.html` for the description.

## Tests

A rule test calls `TestHelper.scan()` on a file in `sonar-html-plugin/src/test/resources/checks/<CheckName>/` and checks the issues with `CheckMessagesVerifierRule`.

## Supported files

[`HtmlConstants`](../sonar-html-plugin/src/main/java/org/sonar/plugins/html/api/HtmlConstants.java) defines the file extensions that the analyzer reads: the HTML and JSP extensions, and the other template extensions (for example PHP and Vue).
