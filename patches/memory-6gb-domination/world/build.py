"""One focused bytecode reproduction, raw ZIP preservation, guarded furniture update."""
import argparse
import hashlib
import importlib.util
import json
import os
from pathlib import Path
import shutil
import struct
import subprocess
import sys
import zipfile

sys.dont_write_bytecode = True
HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]
WORK = HERE / ".work"
TARGET = ROOT / "instance/game/mods/furniture-6.3.1-1.12.2.jar"
ENTRY = "com/mrcrayfish/furniture/client/MirrorWorldLifecycle.class"
JDK = Path(os.environ["APPDATA"]) / "sunrise/launcher/minecraft/runtime/java-runtime-epsilon/windows-x64/java-runtime-epsilon/bin"
REFERENCE_BUILDER = Path("F:/反重力项目/GCR/.cache/greedycraft-1.12.2-cleanroom/diagnostics/sliceA/render/RenderClassPath.java")
CLEANROOM = ROOT / "instance/libraries/com/cleanroommc/cleanroom/0.7.16-alpha/cleanroom-0.7.16-alpha-universal.jar"


def sha(data):
    return hashlib.sha256(data).hexdigest()


def run(name, tool, *args):
    language = ["-J-Duser.language=en", "-J-Dfile.encoding=UTF-8"] if tool in ("javac", "javap") else []
    result = subprocess.run([str(JDK / (tool + ".exe")), *language, *map(str, args)], cwd=WORK,
                            stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
    (HERE / (name + ".log")).write_bytes(result.stdout)
    if result.returncode:
        raise RuntimeError(name + ": " + result.stdout.decode("utf-8", errors="replace"))
    return result.stdout.decode("utf-8", errors="replace")


def fixture(name, source):
    path = WORK / "fixture-src" / (name.replace(".", "/") + ".java")
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(source, encoding="utf-8")
    return path


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apply", action="store_true")
    args = parser.parse_args()
    WORK.mkdir(exist_ok=True)
    before = WORK / "furniture.before.jar"
    if not before.exists():
        shutil.copy2(TARGET, before)
    initial = TARGET.read_bytes()
    baseline = before.read_bytes()
    report_path = HERE / "verification.json"
    if initial != baseline:
        if report_path.exists() and json.loads(report_path.read_text())["candidate_sha256"] == sha(initial):
            print("Previously verified candidate already installed; no repeat test round")
            return
        raise RuntimeError("Concurrent target change or unexpected baseline; refusing overwrite")
    tools, runtime, fixtures = (WORK / p for p in ("tools", "runtime", "fixture-classes"))
    for path in (tools, runtime, fixtures, WORK / "empty-sources"):
        path.mkdir(exist_ok=True)
    asm = sorted((ROOT / "instance/libraries/org/ow2/asm").glob("*/9.10.1/*.jar"))
    assert len(asm) >= 4
    cp = lambda items: os.pathsep.join(str(p) for p in items)
    # Reuse the existing offline SRG builder, reading its source without writing to QA.
    run("compile-framework", "javac", "--release", "21", "-encoding", "UTF-8", "-proc:none",
        "-cp", cp(asm), "-d", tools, ROOT / "patches/JeiFoamPatchIO.java", REFERENCE_BUILDER)
    with zipfile.ZipFile(CLEANROOM) as archive:
        (WORK / "mapping.tsrg").write_bytes(archive.read("deobf_data-1.12.2.tsrg"))
    reference = WORK / "reference-srg.jar"
    vanilla = ROOT / "instance/versions/1.12.2/1.12.2.jar"
    optifine = ROOT / "instance/game/mods/OptiFine_1.12.2_HD_U_G5.jar"
    run("reference-build", "java", "-Xverify:all", "-cp", cp([tools, *asm, CLEANROOM]),
        "RenderClassPath", WORK / "mapping.tsrg", vanilla, CLEANROOM, optifine, reference)
    guava = ROOT / "instance/libraries/com/google/guava/guava/33.6.0-jre/guava-33.6.0-jre.jar"
    compile_flags = ["--release", "8", "-Xlint:-options", "-encoding", "UTF-8", "-proc:none", "-implicit:none",
                     "-sourcepath", WORK / "empty-sources"]
    run("compile-runtime", "javac", *compile_flags, "-cp", cp([reference, before, guava]), "-d", runtime,
        HERE / "MirrorWorldLifecycle.java")
    replacement = (runtime / ENTRY).read_bytes()
    assert struct.unpack_from(">H", replacement, 6)[0] == 52
    # Reuse the repo's raw-local-record ZIP framework, redirecting every scratch file here.
    spec = importlib.util.spec_from_file_location("world_zip_framework", ROOT / "patches/geckolib-tree-index/run.py")
    archive_io = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(archive_io)
    archive_io.WORK = WORK
    candidate = WORK / "furniture.candidate.jar"
    archive_io.patch_zip(before, candidate, {ENTRY: replacement})
    old_records, old_comment = archive_io.records(before)
    new_records, new_comment = archive_io.records(candidate)
    new_by_name = {name: (local, central) for name, local, central in new_records}
    hashes = []
    with zipfile.ZipFile(before) as old, zipfile.ZipFile(candidate) as new:
        assert new.testzip() is None and old.namelist() == new.namelist()
        assert old_comment == new_comment and len(new.namelist()) == len(set(new.namelist()))
        changed = []
        for name, local, central in old_records:
            previous, following = old.read(name), new.read(name)
            raw_after, central_after = new_by_name[name]
            if previous != following:
                changed.append(name)
            else:
                assert local == raw_after, name
                assert central[:42] + central[46:] == central_after[:42] + central_after[46:], name
            hashes.append(dict(entry=name, before_sha256=sha(previous), after_sha256=sha(following),
                               before_raw_local_sha256=sha(local), after_raw_local_sha256=sha(raw_after)))
        assert changed == [ENTRY], changed
    (HERE / "entry-hashes.json").write_text(json.dumps(hashes, indent=2) + "\n", encoding="utf-8")
    sources = {
        "net.minecraft.world.World": """package net.minecraft.world;
public class World { public final java.util.List<Object> listeners = new java.util.ArrayList<>();
public void func_72848_b(IWorldEventListener listener){listeners.remove(listener);}
public void func_72954_a(IWorldEventListener listener){listeners.add(listener);} }""",
        "net.minecraft.world.IWorldEventListener": "package net.minecraft.world; public interface IWorldEventListener {}",
        "net.minecraft.client.multiplayer.WorldClient": "package net.minecraft.client.multiplayer; public class WorldClient extends net.minecraft.world.World {}",
        "net.minecraft.entity.Entity": "package net.minecraft.entity; public class Entity {public net.minecraft.world.World field_70170_p; public Entity(net.minecraft.world.World world){field_70170_p=world;} }",
        "net.minecraft.tileentity.TileEntity": """package net.minecraft.tileentity; public class TileEntity {
private net.minecraft.world.World field_145850_b; public net.minecraft.world.World func_145831_w(){return field_145850_b;}
public void func_145834_a(net.minecraft.world.World world){field_145850_b=world;} }""",
        "net.minecraft.client.renderer.entity.RenderManager": """package net.minecraft.client.renderer.entity; public class RenderManager {
public net.minecraft.world.World field_78722_g; public net.minecraft.entity.Entity field_78734_h;
public void func_78717_a(net.minecraft.world.World world){throw new AssertionError("not transplanted");} }""",
        "net.minecraft.client.renderer.ViewFrustum": "package net.minecraft.client.renderer; public class ViewFrustum {public void func_178160_a(){} }",
        "net.minecraft.client.renderer.chunk.ChunkRenderDispatcher": "package net.minecraft.client.renderer.chunk; public class ChunkRenderDispatcher {public void func_188244_g(){} }",
        "net.minecraft.client.renderer.RenderGlobal": """package net.minecraft.client.renderer;
import java.util.*; import net.minecraft.tileentity.TileEntity; import net.minecraft.client.multiplayer.WorldClient;
public class RenderGlobal implements net.minecraft.world.IWorldEventListener {
private WorldClient field_72769_h; private final Set<TileEntity> field_181024_n = new HashSet<>();
private final Set<Object> field_175009_l = new HashSet<>(); private final List<Object> field_72755_R = new ArrayList<>();
private ViewFrustum field_175008_n; private net.minecraft.client.renderer.chunk.ChunkRenderDispatcher field_174995_M;
private double field_174992_B,field_174993_C,field_174987_D; private int field_174988_E,field_174989_F,field_174990_G;
public final net.minecraft.client.renderer.entity.RenderManager manager = new net.minecraft.client.renderer.entity.RenderManager();
private final net.minecraft.client.renderer.entity.RenderManager field_175010_j=manager;
public void func_72732_a(WorldClient world){throw new AssertionError("not transplanted");}
public void func_181023_a(Collection<TileEntity> remove,Collection<TileEntity> add){throw new AssertionError("not transplanted");}
public void func_72712_a(){synchronized(field_181024_n){field_181024_n.clear();}}
public WorldClient testWorld(){return field_72769_h;} public Set<TileEntity> testTiles(){return field_181024_n;} }""",
        "net.minecraft.client.Minecraft": """package net.minecraft.client; public class Minecraft {
private static final Minecraft CLIENT = new Minecraft(); public boolean clientThread=true;
public final java.util.List<Runnable> tasks=new java.util.ArrayList<>();
public net.minecraft.client.multiplayer.WorldClient field_71441_e; public static Minecraft func_71410_x(){return CLIENT;}
public boolean func_152345_ab(){return clientThread;}
public com.google.common.util.concurrent.ListenableFuture<Object> func_152344_a(Runnable task){tasks.add(task);return null;} }""",
        "net.minecraft.client.renderer.GlStateManager": "package net.minecraft.client.renderer; public class GlStateManager { public static final java.util.List<Integer> deleted=new java.util.ArrayList<>(); public static void func_179150_h(int texture){deleted.add(texture);} }",
        "com.mrcrayfish.furniture.entity.EntityMirror": "package com.mrcrayfish.furniture.entity; public class EntityMirror extends net.minecraft.entity.Entity {public EntityMirror(net.minecraft.world.World world){super(world);} }",
        "com.mrcrayfish.furniture.proxy.ClientProxy": "package com.mrcrayfish.furniture.proxy; public class ClientProxy {public static net.minecraft.entity.Entity backupEntity,renderEntity; public static boolean rendering;}"
    }
    fixture_sources = [fixture(name, text) for name, text in sources.items()]
    run("compile-fixtures", "javac", *compile_flags, "-cp", guava, "-d", fixtures, *fixture_sources)
    run("compile-tests", "javac", *compile_flags, "-cp", cp([fixtures, before, guava]), "-d", fixtures,
        HERE / "tests/WorldLeakScenario.java")
    run("compile-tools", "javac", *compile_flags, "-cp", cp([tools, *asm]), "-d", tools,
        HERE / "PrepareWorldFixtures.java", HERE / "ReproduceFurnitureWorldLeak.java")
    run("bytecode-verification", "java", "-Xverify:all", "-cp", cp([tools, *asm]),
        "PrepareWorldFixtures", reference, fixtures, before, candidate)
    for path in [*runtime.rglob("*.class"), *fixtures.rglob("*.class"),
                 tools / "PrepareWorldFixtures.class", tools / "ReproduceFurnitureWorldLeak.class"]:
        assert struct.unpack_from(">H", path.read_bytes(), 6)[0] == 52, path
    output = run("focused-test", "java", "-Xverify:all", "-cp", tools, "ReproduceFurnitureWorldLeak",
                 fixtures, before, candidate, CLEANROOM, guava)
    print(output, end="")
    for jar, suffix in [(before, "before"), (candidate, "after")]:
        for name in ["com.mrcrayfish.furniture.client.MirrorWorldLifecycle"]:
            run(name.rsplit(".", 1)[-1] + "." + suffix + ".javap", "javap", "-p", "-c", "-s", "-classpath", jar, name)
    report = dict(baseline_sha256=sha(baseline), candidate_sha256=sha(candidate.read_bytes()),
                  changed_entries=changed, added_entries=[], removed_entries=[],
                  unchanged_entry_contents=len(hashes)-1, unchanged_raw_local_zip_records=len(hashes)-1,
                  unchanged_central_records_except_offsets=len(hashes)-1, entry_order_preserved=True,
                  archive_comment_preserved=True, zip_crc="PASS", basic_verifier="PASS",
                  runtime_class_major=52, compile_release=8, focused_test_rounds=1,
                  actual_reference_methods=["RenderGlobal.func_72732_a", "RenderGlobal.func_181023_a", "RenderManager.func_78717_a"],
                  reference_scope="current Cleanroom before mixins; not a merged OptiRefine runtime",
                  baseline_reproduction="global TileEntity retains old World after unload",
                  candidate_reproduction="departed client tile removed; active client/server entries preserved",
                  minecraft_launched=False, ws_savings_measured=False, committed=False, pushed=False, applied=False,
                  inputs={str(p):sha(p.read_bytes()) for p in [CLEANROOM, vanilla, optifine, REFERENCE_BUILDER]})
    assert TARGET.read_bytes() == initial, "Concurrent target mutation"
    if args.apply:
        install = WORK / "furniture.install.jar"
        shutil.copyfile(candidate, install)
        assert TARGET.read_bytes() == initial, "Concurrent target mutation before replace"
        os.replace(install, TARGET)
        assert sha(TARGET.read_bytes()) == report["candidate_sha256"]
        report["applied"] = True
    report_path.write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
    print(json.dumps(report, indent=2))


if __name__ == "__main__":
    main()
