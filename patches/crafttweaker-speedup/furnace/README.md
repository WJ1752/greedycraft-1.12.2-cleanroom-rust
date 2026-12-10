# Furnace inspection: defer

Decision: do not include a furnace optimization in the central candidate. There
is a real repeated scan in removal, but this reference workload does not establish
a material cost. A replacement preserving callbacks, intermediate mutations,
exceptions and first-match order is substantially more constrained than a simple
item/metadata index. No production helper or ASM patcher was introduced.

## Central build interface

Read integration.json. The decision is defer; runtime_sources, patch_targets
and emitted_classes are empty, and patcher_entrypoint is null. Do not compile
or package inspection tools, evidence classes or anything under work/ into the
runtime candidate. This component adds no cache, field, hook or action ordering
change. It requires no invocation by the central production build.

The shared baseline is read only:
patches/crafttweaker-speedup/work/CraftTweaker.before.jar, SHA-256
5069db731ffe39a9c707aeac0bafb630b209f267134459327bf22b19e18cd306.

## Observed work

The supplied startup-wave3-final/instance/game/crafttweaker.log contains:

- Two removal actions at lines 108340 and 108342, matching one and two recipes.
- 68 addition actions at lines 108344 through 108411, including ore ingredients.
  An action can expand to multiple stacks; 68 is not the expanded stack count.
- No remove-all action.

The current scripts contain one furnace.all call, in
recipes/mods/machines/blazing_furnace.zs:19, plus the remove and add loops in
recipes/vanilla/furnace.zs. The startup log reports 480 loaded modular
blazing_furnace recipes. This includes separately generated script recipes and
does not establish an exact vanilla furnace-map size or an elapsed furnace time.
The supplied menu summary has jfr_exists: false. No benchmark was run and no
speedup is claimed.

## Actual action and query behavior

MCFurnaceManager.remove(output,input) rejects a null output and appends a new
removal action. The addRecipe method obtains and converts the ingredient's item
list when the action is queued. Its apply then traverses that stored input array
in order, calls the furnace singleton for each input and casts double XP to float
for each registration. Cleanroom's registration first calls its smelting lookup
and rejects an input conflict; earlier additions can therefore affect later
inputs within the same action.

The existing post-initialization order is crafting additions, furnace removals,
furnace additions, then late actions. Each action is individually passed to
CraftTweakerAPI.apply with the original exception handling. It is not correct to
replace that scheduling with source-script order or to batch furnace actions.

ActionFurnaceRemoveRecipe.apply:

1. Scans the live smelting map in its iterator order. It converts each output to
   an IItemStack and calls output.matches. If an input constraint exists, that
   input is tested only after the output matches.
2. Stores matches in the action's HashMap, without mutating the live map during
   the selection scan. That HashMap is a constructor-initialized instance field
   and is not cleared by apply. Reapplying an action preserves its prior entries.
3. Iterates that HashMap's order. For each entry it reacquires the furnace
   singleton, performs Map.remove(key,value), then reacquires the singleton and
   calls XP-map keySet.removeIf with output.matches. XP cleanup occurs even if
   Map.remove returns false, and ignores the input constraint.
4. Logs the retained HashMap size after completing the loop.

Thus a fresh action costs O(R + K*E) predicate work in the broad worst case,
where R is the smelting-map size, K its selected entries and E the XP-map size.
For the reference's K=1 and K=2 actions there are three XP cleanup invocations,
not thousands. A second XP pass sees the survivors and any callback mutations
from the first. Consolidating those calls changes a stateful predicate's trace;
moving cleanup changes which recipes have been removed when a predicate throws.
Removing during the selection scan also changes exception-visible state.

MCFurnaceManager.getAll streams the live smelting entries. It checks output
emptiness before input emptiness, warns for empty entries, and creates non-copy
wrappers for accepted entries. It calls the furnace XP lookup for every accepted
output. Null entries are not normalized: their dereference can throw. An eager
snapshot can change both exceptions and visibility of hook-driven mutations.

## Two different comparator contracts

The evidence includes actual CraftTweaker bytecode and a class decoded from the
installed Cleanroom binary patch using Cleanroom's own BinDelta implementation.
Mappings identify obfuscated akp as FurnaceRecipes, aip as ItemStack and ain as
Item. This is offline evidence before later coremod or mixin transforms; the
game was not started to obtain a fully transformed runtime class.

Cleanroom FurnaceRecipes.compareItemStacks(query,key) is exactly item identity
plus (key.metadata == 32767 || key.metadata == query.metadata). NBT and count
are ignored by this comparator. Wildcard on the query alone is insufficient.
Lookup and XP scanning return the first matching map entry in iteration order.
An exact metadata candidate cannot always take precedence over an earlier
wildcard entry. XP lookup first calls Item.getSmeltingExperience(query) on every
invocation, returning that result unless it is exactly -1.0f; a memoized XP value
would skip this hook. NaN also takes the hook-result return branch.

CraftTweaker MCItemStack.matches(candidate) has different rules:

- A null candidate returns false. Conversion via CraftTweakerMC.getIItemStack
  turns null and empty native stacks into null; nonempty stacks are copied.
- With a tagged pattern and matchTagExact=true, it delegates immediately to
  matchesExact, before the normal empty-stack/count checks.
- Otherwise both stacks must be nonempty and their Item references identical.
  Candidate count must be at least the pattern count unless wildcardSize=true.
- The normal metadata condition is pattern damage 32767, equal item damage, or
  a pattern that is neither damageable nor an Item with subtypes. Consequently a
  simple exact item/metadata key is not equivalent even without NBT.
- matchesExact first requires equal tag-presence flags and item identity. Its
  wildcard check is on the candidate metadata, not the pattern metadata. When
  tags are present, candidate data must contain the pattern data through
  NBTConverter and IData.contains. This is containment, not NBT equality.
  matchesExact does not perform the normal count check.

These asymmetric wildcard directions and count/tag differences must be tested
independently. Furnace comparison must not be substituted for ingredient
matching, and arbitrary IIngredient implementations must not be indexed by
enumerating getItems or by skipping matches callbacks.

## Why a per-action index is deferred

A removal action already scans its map once. Building a second index of the
same entries cannot improve that asymptotic selection cost; getting value from
it across removals would violate the requested lifetime boundary. The only
obvious same-action saving is redundant XP cleanup, which changes observable
predicate calls and partial failure state unless restricted to a proven pure
domain. Even that restricted saving removes only the reference's second pass
after its two-match action.

Additions can trigger repeated conflict scans, so an action with many expanded
inputs could justify a transient index in a future profiled workload. Such an
index must incorporate each successful insertion immediately, preserve the
first-match wildcard rule and still invoke custom furnace behavior. At the
observed action counts, no timing evidence demonstrates that benefit.

The single getAll call could in principle use an order-preserving transient XP
index, but it must still call every item XP hook and account for hooks or custom
stack getters mutating the XP map. A frozen snapshot is not provably equivalent
for that domain. No speculative implementation of any of these ideas is shipped.

## Evidence and validation

Run from the repository root:

    python patches/crafttweaker-speedup/furnace/inspect.py

This reads the pinned shared baseline, vanilla jar, Cleanroom jar, scripts and
reference logs. All output goes inside this furnace directory. It saves javap
evidence for the manager, actions, MCItemStack, CraftTweakerMC, scheduling,
vanilla comparator and Cleanroom-decoded comparator, plus mappings and workload
counts in evidence/inspection.json. DecodeEvidence.java is inspection-only,
compiled with --release 8 and checked for class major 52. Its invocation uses
-Xverify:all. The decoded existing Cleanroom class retains its upstream version;
it is evidence, not a new Java 8 runtime patch.

No production differential tests were run because there is no production change
to compare. The evidence-tool check is not a gameplay or patch-equivalence
claim. If furnace work resumes after profiling authorization, actual-bytecode
differential tests must cover additions/removals/interleaving, conflicting and
wildcard inputs, normal versus tagged MCItemStack rules, null/empty values,
custom predicates/hooks, exact callback order, exceptions after partial state
changes, action reapplication and release of any transient index.

No JAR was modified, no Git command was run, no benchmark ran and no game was
launched. Work is confined to patches/crafttweaker-speedup/furnace/.
