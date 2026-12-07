---
title: "Documentation conventions"
description: "Rules for the format, frontmatter, index and paths of the documents in docs."
---

# Documentation conventions

These rules apply to the files under `docs/`. They do not apply to the generated rule descriptions.

## Format

- Write documents in Markdown (`*.md`).
- Write each paragraph and each list item on one line. Do not wrap lines.

## Frontmatter

Start each document with YAML frontmatter:

```yaml
---
title: "<Document title>"
description: "<One sentence that tells a reader what the document contains.>"
---
```

- Make `title` the same text as the first `#` heading.
- Write `description` as a summary of the content. Do not repeat the title.

## Index

- Link each document from `docs/index.md`.
- Use the document title as the link text.

## Paths

- In a link, use a path relative to the current file.
- In code text, write a repository path from the repository root.
- Make sure that each path points to a file or directory that exists.
