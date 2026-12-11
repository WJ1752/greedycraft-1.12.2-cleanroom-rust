# Worker 5B melting integration

All worker writes are inside `patches/tconstruct-melting/`. No installed JAR
mutation, commit, push or game launch was performed.

- `artifacts/TConstruct-melting-candidate.jar`: complete verified candidate.
- `artifacts/TConstruct-melting-candidate.json`: exact changed/added entries.
- `artifacts/TConstruct-melting-entries.jar`: only the seven integration classes.
- `artifacts/TConstruct-melting-entries.json`: archive and entry SHA-256 values.
- `test-results.txt`: the single complete suite, 3737 checks passed.

Candidate SHA-256:
`a79cede914b8d7c4355bc4e8c8cd33a43363902b824a92875f1beb1ab7db148b`.
Read-only Wave3 input copy SHA-256:
`4d4b9cc2459f69361b321c279abdd9c10f4d1b3ec8ffe7f1bbddbc1188d7fccd`.

Replace these six entries in the main agent's **model-patched candidate**:

```text
slimeknights/tconstruct/smeltery/OredictMeltingIndex.class
slimeknights/tconstruct/smeltery/OredictMeltingIndex$MatchEntry.class
slimeknights/tconstruct/smeltery/OredictMeltingIndex$MatchIndex.class
slimeknights/tconstruct/smeltery/OredictMeltingIndex$OreGroup.class
slimeknights/tconstruct/smeltery/OredictMeltingIndex$OreIndex.class
slimeknights/tconstruct/smeltery/OredictMeltingIndex$TrackedMeltingList.class
```

Add this entry:

```text
slimeknights/tconstruct/smeltery/OredictMeltingIndex$MetadataBucket.class
```

Use the existing ZIP-entry patching workflow. Read exactly these seven entries
from the entries-only archive; preserve all other bytes, entry order and archive
comment from the model candidate. Verify replacement entry SHA-256 values
against the entries manifest and every non-overlay entry against the model
candidate. All emitted classes have major 52. Do not package test fixtures.

There is **no TinkerSmeltery replacement**: its existing index/lifecycle hooks
are sufficient and its bytes are unchanged. This overlay preserves model fixes,
PatchWindowPump, MeltingRecipe and SingleStackCombination. Do not install this
worker's whole baseline-derived JAR over the model candidate.

Main agent owns final merging, installation and game-level acceptance. The
offline metadata case improved from 945.912 ms to 8.831 ms; this is not a new
measurement of the logged 2568.0083 ms startup phase.
