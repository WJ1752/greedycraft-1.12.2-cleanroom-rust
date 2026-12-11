# Wave3 melting index follow-up

The supplied Wave3 `latest.log:14473` records `2568.0083 ms` for oredict melting.
The installed index already avoids full registry scans for distinct Items. It
still puts every metadata variant of an Item in the same melting/ignore/ore
bucket, leaving O(N²) predicate work for a shared Item with N metadata recipes.
Ore selection also sorts/rebuilds large subsets for every ingredient. The
previous large test used distinct Items and missed that case.
`MatchEntry.unchanged()` additionally had a nested member/input scan, O(K²).

The logs do not contain a per-method profile. These are confirmed algorithmic
hotspots and offline reproductions, not an attribution of all 2568 ms or a
prediction of the next game's startup time.

The existing per-invocation indexes now use Item/metadata buckets. Candidates
are selected and deduplicated in original order; final decisions still invoke
the real original matchers. Snapshot validation compares Item and exact metadata
by position in O(K), including same-Item metadata invalidation.

- Mantle Item/Oredict matching relaxes stored template wildcards only. Query
  wildcards do not broaden exact melting/ignore candidates.
- ItemCombination uses strict metadata/NBT equality. Its 32767 metadata remains
  literal, preserving the existing SingleStackCombination behavior.
- Raw Ingredient/OreIngredient wildcards retain all ore metadata for that Item.
- Wildcard ore groups remain in fallback because getSubItems can expose another
  Item. Custom Ingredient/matcher/recipe subclasses and unusable display inputs
  retain their conservative original paths.
- Existing registry tracking, ore event invalidation, cancellation/append and
  finally cleanup remain. The blacklist, registration, amount arithmetic,
  ingredient matcher, lambda and window pump bytecode remain unchanged.

Run one complete offline round from the repository root:

```powershell
python patches/tconstruct-melting/build.py --input patches/tconstruct-melting/artifacts/TConstruct-wave3-input.jar --baseline instance/tmp/w1-2/TConstruct-original.jar
```

Default output is `artifacts/TConstruct-melting-candidate.jar` inside this patch,
with a JSON changed-entry manifest. The builder rejects outputs outside this
patch. Builder and inspector scratch is under `patches/tconstruct-melting/build/`.
The input may already contain the index; supply `--baseline` with the pre-index
method for semantic comparison. The baseline retains the prior pump/single-stack
patches and has SHA-256
`b245e3e6e2283e9d94554196a3e1627e3377935fcd8c5059176d85ec5e4defa1`.

The builder reuses the shared JeiFoamPatchIO ASM reader/writer/verifier. Only its
newer Java syntax is lowered in scratch; the shared source remains unchanged.
All Java helpers, including builders, runtime classes, fixtures and the inspector
decoder, compile with `--release 8`. Emitted majors are checked as 52. Fixtures
are never packaged. Existing archive order/comment and unrelated entry contents
are verified. Minecraft is never launched.

One complete `-Xverify:all` round passed **3737 checks**. Original algorithm,
Wave3 index and candidate produced identical registrations and ordering:

| Scenario | Original | Wave3 index | Candidate | Wave3/candidate predicate checks |
| --- | ---: | ---: | ---: | ---: |
| 4800 crafting / 4096 initial melting / 2400 distinct-Item ore groups | 995.827 ms | 28.344 ms | 42.828 ms | 10,972 / 10,972 |
| 3072 shared-Item metadata crafting and ore groups | 284.680 ms | 945.912 ms | 8.831 ms | 9,437,184 / 3,072 |

The metadata stress verifies linear candidate predicate work and about 107x
speedup over Wave3. The distinct-Item case shows extra index overhead in this
single run. Timing is diagnostic; predicate counts are asserted deterministically.
Coverage includes directional/literal wildcards, NBT/counts, priority and
fallback order, opaque matchers, subclasses, ignores/blacklists, cancellation,
append/removal, same-Item metadata edits, ore edits and restoration after an Error.
Full output: `test-results.txt`.

Only six existing index classes change and one is added. TinkerSmeltery is
byte-identical to the Wave3 input; no new method hook is needed. All 3112
unrelated existing entries, including model classes, MeltingRecipe,
SingleStackCombination and the window pump, are preserved. Integration must
overlay the seven index classes onto the main agent's model candidate; see
`INTEGRATION.md`. The worker did not install, commit or push.
