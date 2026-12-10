# CraftTweaker speedup: F3 installed candidate

The existing logger and recipe-removal components are composed into
instance/game/mods/CraftTweaker2-1.12-4.1.20.647.jar. The furnace component is
deliberately deferred by its existing integration.json: no verified production
implementation exists, and the observed workload does not justify changing
predicate callbacks or first-match semantics. Its classes remain byte-identical.

Reproduce once from the repository root:

```powershell
python -B patches/crafttweaker-speedup/build.py --apply
```

The central build calls the existing component builds and parity suites. It reuses
the shared raw ZIP-record copier and preserves all three duplicate upstream
metadata names, their individual bytes, order and last-entry lookup behavior.
No inspection tools, test fixtures or unrelated sources enter the installed JAR.

Exact successful output:

```text
PASS preservation: 61 untouched methods, 6 minimal edits reversed exactly; warnings/errors/commands unchanged; all classes major 52
PASS actual logger differential scenarios; assertions=52
PASS: 32 byte-identical artifacts; JVM/ASM checks; no game or benchmark
{"parity_cases":203,"mismatches":0,"actual_original_action_and_matcher_bytecode":true,"no_static_or_action_index_retention":true}
PASS composed JAR: 5 replacements; 3 helpers; 1267 unrelated raw ZIP records unchanged; class major 52
```

Logger verification includes normal and shutdown paths. Recipe fixtures execute
the actual original matcher/action bytecode, including custom predicates, mutation
and failure cases. No CraftTweaker timing benchmark or game startup was run; the
logger suite reports parity, not elapsed-time savings. See verification.json and
the per-component verification/test-results files.

Installed SHA-256:
ae02ba633884ab7454b0f5ae83ce1f942147bc7f28cf8b9ee6908878cc88cb5e
