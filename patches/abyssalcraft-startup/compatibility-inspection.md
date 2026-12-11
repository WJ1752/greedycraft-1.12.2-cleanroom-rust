# W1-2 configuration and resource-pack compatibility audit

Audit date: 2026-12-06. Scope: the three requested configuration files and this document only. All inspected JARs are read-only; no Minecraft launch, Git commit, or push. Toolchain: supplied JDK javap 25.0.5.1.

## Immediate handoff to runtime-patch owner

**ChanceCubes configuration alone does not suppress its startup HTTP request.** In ChanceCubes-1.12.2-5.0.2.385.jar, chanceCubes.config.CustomRewardsLoader.loadCustomRewards()V first loads local JSON files (offsets 0-413), then unconditionally posts version/date to the API at offset 472:

~~~text
436: ldc           "POST"
438: ldc           "https://api.theprogrammingturkey.com/chance_cubes/ChanceCubesAPI.php"
472: invokestatic  chanceCubes/util/HTTPUtil.getWebFile:(Ljava/lang/String;Ljava/lang/String;[LchanceCubes/util/CustomEntry;)Lcom/google/gson/JsonElement;
490: invokespecial loadDisabledRewards:(Lcom/google/gson/JsonArray;)V
501: invokespecial loadHolidayRewards:(Lcom/google/gson/JsonElement;)V
~~~

loadDisabledRewards checks CCubesSettings.disabledRewards at offset 0, and loadHolidayRewards checks CCubesSettings.holidayRewards at offset 0: both checks occur **after** that request. CCubesCore calls loadCustomRewards at offset 27 of its initialization handler without guarding these flags. HTTPUtil.getWebFile calls URL.openConnection at offset 8, sets a 5000 ms read timeout at offset 24, and does not set a connect timeout. An additional offline guard is required in the runtime transformer's scope. Preserve the local-loading loop; do not return from the whole loader at its entry. A guard on HTTPUtil.getWebFile can fail immediately through the loader's existing Exception handler (remote block offsets 416-504, handler 507).

CustomUserReward.getCustomUserReward(UUID)V checks CCubesSettings.userSpecificRewards at offset 0 and returns at offset 6 when false, before its first request at offset 15; this flag does suppress that separate user-reward path.

**StellarCore:** MixinAbstractResourcePack.func_110592_c(ResourceLocation)String is a private static **@Shadow**, not an overwrite. Its @Inject(method="resourceExists", at=@At("HEAD"), cancellable=true) calls the shadow at offset 53. Keep the target's name/descriptor and semantics so this cache automatically uses the fast implementation. The refmap maps resourceExists to func_110589_b(ResourceLocation)Z; it has no injection into locationToName.

**OptiFine:** files.txt lists net.minecraft.client.resources.AbstractResourcePack, and patch/ced.class.xdelta exists. Reconstructed using OptiFine's existing optifine.xdelta.GDiffPatcher, without editing either JAR. The resulting 3815-byte class matches bundled MD5 387647cf620cb9d64971edd913e466d4 (SHA-256 fa28b6ee95a6b525fd3c245487b277ca6ce1223464548c73f8964a27c696a3dd). Its private static c(nf)String still has the exact formatting/getter instruction sequence above, so the same fast-path rewrite applies. **Ordering requirement:** OptiFineClassTransformer.transform calls getOptiFineResource at offset 24 and returns those replacement bytes at offset 36, using the incoming bytes only on a miss (offsets 37-38). Therefore an optimization applied before this class replacement can be erased. Apply/verify the fast path after the replacement, and include the reconstructed OptiFine bytes in the patch owner's bytecode tests. Static inspection establishes compatibility of the method bodies, not the final runtime transformer order.

**Fugue:** scanned all 222 class entries (166 under transformer/) and both JSON entries in +Fugue-0.25.5.jar for AbstractResourcePack, func_110592_c, locationToName, and Lced;: zero matches. fugue.mixin.json lists no resource-pack target. No direct mixin/transformer conflict was found in this installed version.

## Configuration edits

- Both Xaero configuration files: one updateNotification:true -> updateNotification:false replacement each.
- ChanceCubes: GloballyDisabledRewards, HolidayRewards, and UserSpecificRewards set false; EnableDefaultRewards=true retained. All unrelated bytes and local CustomRewards/ files are retained.

## Exact resource-pack target and getters

instance/versions/1.12.2/1.12.2.jar is obfuscated. javap -c -p -s ... ced nf establishes:

- ced.c(nf)String is private static; its descriptor is (Lnf;)Ljava/lang/String;. It formats %s/%s/%s with assets, nf.b()String, then nf.a()String and calls String.format at offset 25.
- nf.b()String returns namespace field nf.a; nf.a()String returns path field nf.b. The constructor lowercases both with Locale.ROOT, replaces empty/null namespace with minecraft, and validates a non-null path.
- The runtime SRG target descriptor, confirmed by StellarCore's shadow, is (Lnet/minecraft/util/ResourceLocation;)Ljava/lang/String;, named func_110592_c.

| Meaning | Obfuscated Minecraft getter | Installed SRG getter |
| --- | --- | --- |
| Namespace | nf.b()Ljava/lang/String; | ResourceLocation.func_110624_b()Ljava/lang/String; |
| Path | nf.a()Ljava/lang/String; | ResourceLocation.func_110623_a()Ljava/lang/String; |

The SRG getter names are independently visible in StellarCore's ClasspathAssetIndex.contains: func_110624_b at offset 7 feeds NAMESPACE_INDEX; func_110623_a at offset 40 feeds NamespaceIndex lookup. The supplied vanilla JAR does not expose named getNamespace/getPath methods. Preserve the getter owners/names/descriptors present in the incoming bytecode rather than assuming those aliases. Keep the method signature and access flags so StellarCore's shadow continues resolving. A StringBuilder must retain namespace-before-path getter evaluation and ordinary String null rendering; null ResourceLocation must continue throwing NullPointerException. Do not normalize, trim, escape, or resolve path components.

## ChanceCubes coverage and preserved local rewards

ConfigLoader maps EnableDefaultRewards -> CCubesSettings.enableHardCodedRewards, UserSpecificRewards -> userSpecificRewards, GloballyDisabledRewards -> disabledRewards, and HolidayRewards -> holidayRewards. All 331 class entries were scanned for HTTPUtil, java/net/, Apache HTTP, HttpClient, openStream, and openConnection. HTTPUtil callers are exactly CustomRewardsLoader and CustomUserReward. The remaining java/net/ references are FileUtil's local File.toURI/URI.relativize operations and ProfileGui's user-triggered browser URI. This supports the startup gap above; it does not justify claiming the three configuration edits alone remove every startup request.

## Reproduce without a game launch

Run from the repository root. These commands only inspect bytecode; the Python block reconstructs a class in an automatically removed temporary directory using OptiFine's own implementation.

~~~powershell
$w12AuditJdk = Join-Path $env:APPDATA 'sunrise/launcher/minecraft/runtime/java-runtime-epsilon/windows-x64/java-runtime-epsilon'
$w12AuditJavap = Join-Path $w12AuditJdk 'bin/javap.exe'
& $w12AuditJavap -version
& $w12AuditJavap -c -p -s -classpath 'instance/game/mods/ChanceCubes-1.12.2-5.0.2.385.jar' chanceCubes.config.CustomRewardsLoader chanceCubes.config.ConfigLoader chanceCubes.CCubesCore chanceCubes.util.HTTPUtil chanceCubes.rewards.defaultRewards.CustomUserReward chanceCubes.util.FileUtil chanceCubes.client.gui.ProfileGui
& $w12AuditJavap -c -p -s -classpath 'instance/versions/1.12.2/1.12.2.jar' ced nf
& $w12AuditJavap -c -p -v -classpath 'instance/game/mods/StellarCore-1.6.11.jar' github.kasuminova.stellarcore.mixin.minecraft.resources.MixinAbstractResourcePack
& $w12AuditJavap -c -p -s -classpath 'instance/game/mods/StellarCore-1.6.11.jar' github.kasuminova.stellarcore.client.resource.ClasspathAssetIndex
& $w12AuditJavap -c -p -s -classpath 'instance/game/mods/OptiFine_1.12.2_HD_U_G5.jar' optifine.OptiFineClassTransformer optifine.OptiFineForgeTweaker
@'
import os, subprocess, tempfile, zipfile, hashlib
from pathlib import Path
jdk = Path(os.environ['APPDATA']) / 'sunrise/launcher/minecraft/runtime/java-runtime-epsilon/windows-x64/java-runtime-epsilon/bin'
of = Path('instance/game/mods/OptiFine_1.12.2_HD_U_G5.jar').resolve()
with tempfile.TemporaryDirectory(prefix='w12-resource-audit-') as td:
    t = Path(td)
    with zipfile.ZipFile('instance/versions/1.12.2/1.12.2.jar') as z:
        (t / 'vanilla.class').write_bytes(z.read('ced.class'))
    with zipfile.ZipFile(of) as z:
        (t / 'ced.xdelta').write_bytes(z.read('patch/ced.class.xdelta'))
        expected = z.read('patch/ced.class.md5').decode().strip()
    subprocess.run([str(jdk / 'java.exe'), '-cp', str(of), 'optifine.xdelta.GDiffPatcher', str(t / 'vanilla.class'), str(t / 'ced.xdelta'), str(t / 'ced.class')], check=True)
    assert hashlib.md5((t / 'ced.class').read_bytes()).hexdigest() == expected
    subprocess.run([str(jdk / 'javap.exe'), '-c', '-p', '-s', str(t / 'ced.class')], check=True)
with zipfile.ZipFile('instance/game/mods/+Fugue-0.25.5.jar') as z:
    entries = [n for n in z.namelist() if n.endswith(('.class', '.json'))]
    terms = (b'AbstractResourcePack', b'func_110592_c', b'locationToName', b'Lced;')
    assert len(entries) == 224
    assert not [(n, term) for n in entries for term in terms if term in z.read(n)]
    print(z.read('fugue.mixin.json').decode())
with zipfile.ZipFile('instance/game/mods/StellarCore-1.6.11.jar') as z:
    print(z.read('mixins.stellar_core_minecraft_resourcepack.json').decode())
    import json
    refmap = json.loads(z.read('mixins.stellar_core.refmap.json'))
    print(refmap['mappings']['github/kasuminova/stellarcore/mixin/minecraft/resources/MixinAbstractResourcePack'])
'@ | python -
~~~

## One consolidated configuration/integrity verification

PASS: compared each edited file against its captured pre-edit bytes after exactly the five requested replacements (1 minimap + 1 world map + 3 ChanceCubes). No other configuration bytes, encoding, or CRLF line endings changed; EnableDefaultRewards=true remains. Git numstat reports 1/1, 1/1, and 3/3 added/deleted lines respectively.

PASS: all 59 files below ChanceCubes/CustomRewards retain identical paths and SHA-256 values. The sorted manifest digest is 96534752ccea2af69768f9aa2e795de759549ebd5ddd9b951ea323b87461b416; serialization is UTF-8 of each repository-relative POSIX path, NUL, lowercase file SHA-256, newline, sorted by path.

PASS: all eight inspected/protected JAR SHA-256 values below match their pre-edit values. Top-level mod JAR count remains 514. No JAR was written, no Java class was compiled, and no Minecraft process was launched.

| JAR (under instance/game/mods unless indicated) | Unchanged SHA-256 |
| --- | --- |
| ChanceCubes-1.12.2-5.0.2.385.jar | f049bb3519ad500e07fd75e1ff344df6022f12c0c4a9b881371fe742a6e0cd9b |
| StellarCore-1.6.11.jar | 1916c1326faf8cd934f6ba023ec4925c2ee0f4672f09461b53ab012267d0d511 |
| +Fugue-0.25.5.jar | bf1efc160a00261c55fdaeba5d8d67081cd9179115c3932eb68cab20710cd308 |
| OptiFine_1.12.2_HD_U_G5.jar | 8e63790c91cd808dfb096d4ca06437a97a7aaccf2c8a30a3a2d61a80f0105bf0 |
| HammerLib-1.12.2-2.0.6.26.jar | 924f53c938f83236592821c103910dafe54f308139be4382085ce5554dcd82be |
| AbyssalCraft-1.12.2-1.10.3.jar | e75802e2a8fad18671c7f94b02ca3ef1d76118ba594885d81aeaf789f822ee1c |
| AbyssalCraft Integration-1.12.2-1.11.2.jar | b5e527a2dfa259f85671c303bf5a607d0f3244bcdb0fa1db1307dd4715fe484b |
| instance/versions/1.12.2/1.12.2.jar | 8ada07da5ee77dad3527bd7278fbd05ee1fc8a597813b216a871a2d7d64cc64f |

The default git diff --check treats existing tracked CRLF endings as trailing whitespace on the five changed lines. Preserve those endings; use the command-local setting below for the whitespace check, without changing Git configuration or normalizing unrelated bytes:

~~~powershell
git -c core.whitespace=blank-at-eol,blank-at-eof,space-before-tab,cr-at-eol diff --check -- instance/game/config/xaerominimap.txt instance/game/config/xaeroworldmap.txt instance/game/config/ChanceCubes/chancecubes.cfg
git diff --numstat -- instance/game/config/xaerominimap.txt instance/game/config/xaeroworldmap.txt instance/game/config/ChanceCubes/chancecubes.cfg
~~~
