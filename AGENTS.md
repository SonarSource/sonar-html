# SonarHTML agent guide

## Scope

This repository holds the SonarQube analyzer for HTML, JSP and the template languages that are based on HTML (for example Razor, Vue, PHP and Twig). The analyzer code is in `sonar-html-plugin/`. The integration tests are in `its/`: `plugin`, `sonarlint-tests` and `ruling`. A change can affect SonarQube Server, SonarQube Cloud and SonarQube for IDE.

## Commands

Run `mise install` to install Java, Maven and the dependencies. Use `mise run doctor` to check the tools for all task groups. Use `mise run doctor:test:plugin` to check just one group.

Run the smallest `mise` check that covers the files you changed. CI runs the same tasks. List them with `mise tasks`.

- `mise run test:plugin`: the unit tests. Add a Surefire selector to run one class or method, for example `mise run test:plugin LabelHasAssociatedControlCheckTest#razor`.
- `mise run build:plugin`: the full build with the unit tests and the source header check. Run it before the integration tests, which use the installed plugin.
- `mise run test:its`: the integration tests (`--runtime DEV` selects the SonarQube runtime).
- `mise run test:ruling`: the ruling tests. `mise run diff:ruling` shows the differences from the expected results.

The integration tests and the ruling tests need `GITHUB_TOKEN`. Maven gets the dependencies from Repox. Export `ARTIFACTORY_ACCESS_TOKEN` before `mise install`.

## Constraints

- This repository is public. Do not write secrets, customer data or internal plans in it.
- Do not edit the generated rule files in `sonar-html-plugin/src/main/resources/org/sonar/l10n/web/rules/Web/`. Change the rule in the [rspec](https://github.com/SonarSource/rspec) repository, then regenerate the files with `rule-api`. Give `rule-api` the key from the `@Rule` annotation of the check. Some rules use an S-key (for example `S1134`), others use a legacy name (for example `ImgWithoutAltCheck`).
- Rule keys, the rule repository key `Web`, the language keys `web` and `jsp` and the plugin key `web` are public API. Do not change them.
- Keep the plugin JAR in the size limits of `enforce-plugin-size` in `sonar-html-plugin/pom.xml`.
- Start each new source file with the same header as the existing source files. The Maven `validate` phase checks it.
- Tests must work on Linux and Windows. Do not assume path separators or line endings.
- Do not edit the `README.md` block between the `sonar-marketing` markers. It belongs to Marketing.
- Start the PR title with the Jira key. A title without a key makes `.github/workflows/PullRequestCreated.yml` create a ticket.

## Documentation

- [Documentation index](docs/index.md) and its [conventions](docs/documentation-conventions.md)
- [Architecture](docs/architecture.md): read before you change the lexer or a rule.
- [Repository guide](README.md)

Update existing documentation in the same change when the documented behavior changes.
