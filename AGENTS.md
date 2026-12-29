# OpenComputers Reimagined

These instructions apply to all modules, resources, tests, and build scripts in this project.

## Architecture

- Keep `core` a pure Java library. Its code, tests, and build must work without Minecraft, Architectury, Loom, Fabric, NeoForge, or any host. Keep dependencies pointing from hosts to `core`.
- Put reusable machine behavior, component contracts, and execution logic in `core`. Keep Minecraft-specific devices and their guest callbacks (including redstone) in `common`, alongside Minecraft adapters, rendering, game data, and TOML loading. Keep loader-specific wiring in `fabric` and `neoforge`.
- Mirror Minecraft's packages for shared game code under `li.cil.oc`. Keep `OpenComputers` focused on startup. Put registrations next to their types in `OCBlocks`, `OCItems`, `OCBlockEntityTypes`, `OCMenuTypes`, `OCRecipeSerializers` and `OCCreativeModeTabs`. Wire client screens and renderers in `OpenComputersClient`.
- Let each host supply configuration values, time, persistence, and external I/O through plain values or narrow interfaces. Never expose Minecraft types in core APIs. Use deterministic substitutes in core tests.
- Let each runtime select its execution architectures and component factories at construction. Hosts can replace, emulate, or omit devices. Keep supported components separate from installed hardware and network discovery.
- Aim for feature parity with the original OpenComputers. Use its behavior as a reference when writing tests. Improve inconsistent names where useful and document guest-facing differences. When two names should behave identically, map both to the same callback.
- Allow multiple independent runtimes in one JVM. Keep mutable state, registries, and resource lifetimes scoped to their owner. Avoid global mutable registries and singleton runtimes.
- Verify that both loader jars include core classes and resources. Players install a single OpenComputers jar for their loader.

## Mandatory test-driven development

For each new or changed behavior, including bugs found during review, follow this cycle before moving to the next behavior.

1. **Red.** Before changing production code, write or update a focused test that describes the expected behavior. For a bug, reproduce it with a regression test. Run the test and confirm it fails for the intended reason. An unrelated compilation or setup failure does not count.
2. **Green.** Implement the smallest correct change that makes the test pass. Rerun the test and affected suite.
3. **Refactor.** Simplify the code and tests while keeping the suite green. Never weaken assertions, skip tests, or change expectations just to make a build pass. If requirements change, explain why the old expectation no longer applies.

For behavior-preserving refactors, establish passing tests for the affected behavior first. Add characterization tests if coverage is missing.

### Coverage standard

Use risk-based coverage with no global percentage target. For each changed behavior, cover the normal outcome, relevant boundaries, and meaningful failure paths. For high-risk changes, also test what must remain true after failure, such as saved data staying intact, resources being released, or unauthorized operations leaving state unchanged.

Test every core behavior without a game launch. Run `./gradlew -p ../OpenComputers-Core test` for core changes. Test Minecraft adapters in `common` and use integration tests or Minecraft GameTests for game-dependent behavior. Exercise loader-sensitive behavior on both Fabric and NeoForge.

If a behavior cannot reasonably be automated, explain why, automate any separable logic, and document a repeatable manual check with expected and observed results. Missing test infrastructure alone is not an exception. Set up the smallest test harness needed.

## Mandatory review loop

For every implementation task, review the entire change and its tests before handing the work back. **Completion requires two consecutive review rounds with no actionable findings on the same revision.** There is no maximum round count.

1. **Verify the implementation.** Run the relevant checks and `./gradlew build` from this directory. Confirm the intended tests actually ran and passed. Exercise affected runtime paths on both loaders when applicable. A passing build does not count as a review round.
2. **Review the whole change.** Re-read the request and inspect the current implementation, including new files, callers, and affected code outside the diff. Trace normal use, edge cases, and failure paths. Check for missing requirements, regressions, crashes, and data loss. Review the tests against the coverage standard and check that their assertions would catch incorrect behavior.
3. **Fix and repeat.** Investigate each finding and fix every confirmed issue in scope. Apply the TDD cycle to behavior defects, close test gaps, and rerun verification. Any edit resets the clean-round count to zero. Start a fresh review of the entire change, including the fixes.
4. **Challenge a clean result.** After the first clean round, perform a separate review from a different angle. Trace the feature through Fabric and NeoForge, checking client and dedicated server behavior, registration order, networking, persistence, and resource packaging as applicable. Try to find a concrete case that breaks the implementation. If a finding emerges, return to step 3.

Do not declare the task complete while a finding remains unresolved or required verification is blocked. If progress genuinely requires user input or unavailable access, explain the blocker and remaining work. Flag unrelated pre-existing issues separately.

In the final response, summarize the observed failing and passing tests, review rounds, findings and fixes, verification results, any TDD exceptions, and untested paths. Only report reviews and checks actually performed.
