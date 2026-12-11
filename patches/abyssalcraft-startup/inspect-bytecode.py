"""Record javap evidence without loading Minecraft or changing vendor JARs."""
import os
from pathlib import Path
import re
import subprocess

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
JDK = Path(os.environ.get("GC112_JDK", str(Path(os.environ["APPDATA"]) /
    "sunrise/launcher/minecraft/runtime/java-runtime-epsilon/windows-x64/java-runtime-epsilon")))
MODS = ROOT / "instance/game/mods"
TARGETS = [
    ("AbyssalCraft-1.12.2-1.10.3.jar", "com.shinoow.abyssalcraft.common.handlers.InternalNecroDataHandler"),
    ("AbyssalCraft-1.12.2-1.10.3.jar", "com.shinoow.abyssalcraft.init.InitHandler"),
    ("AbyssalCraft Integration-1.12.2-1.11.2.jar", "com.shinoow.acintegration.ACIntegration"),
    ("Xaeros_Minimap_21.10.0.2_Forge_1.12.jar", "xaero.patreon.Patreon6"),
    ("Xaeros_Minimap_21.10.0.2_Forge_1.12.jar", "xaero.common.misc.Internet"),
    ("XaerosWorldMap_1.14.1_Forge_1.12.jar", "xaero.map.misc.Internet"),
    ("HammerLib-1.12.2-2.0.6.26.jar", "com.zeitheron.hammercore.client.witty.DaylengthSplashes"),
    ("HammerLib-1.12.2-2.0.6.26.jar", "com.zeitheron.hammercore.lib.zlib.io.IOUtils"),
    ("ChanceCubes-1.12.2-5.0.2.385.jar", "chanceCubes.util.HTTPUtil"),
    ("ChanceCubes-1.12.2-5.0.2.385.jar", "chanceCubes.config.CustomRewardsLoader"),
    ("../../../versions/1.12.2/1.12.2.jar", "ced"),
    ("../../../versions/1.12.2/1.12.2.jar", "nf"),
    ("@cleanroom", "net.minecraftforge.fml.relauncher.CoreModManager"),
    ("@cleanroom", "net.minecraftforge.fml.relauncher.CoreModManager$FMLPluginWrapper"),
    ("OptiFine_1.12.2_HD_U_G5.jar", "optifine.OptiFineForgeTweaker"),
    ("OptiFine_1.12.2_HD_U_G5.jar", "optifine.OptiFineClassTransformer"),
]
METHODS = {
    "InternalNecroDataHandler": ("setupPatreonData(",),
    "InitHandler": ("getSupporterList(",),
    "ACIntegration": ("getSupporterList(",),
    "Patreon6": ("checkPatreon(", "loadSettings(", "static {};"),
    "Internet": ("checkModVersion(", "static {};"),
    "DaylengthSplashes": ("static {};",),
    "IOUtils": ("downloadjsonOrLoadFromInternal(", "pipeOut(", "ioget(java.lang.String)"),
    "HTTPUtil": ("getWebFile(",),
    "CustomRewardsLoader": ("loadCustomRewards(",),
    "ced": ("c(nf)",),
    "nf": ("nf(", " a();", " b();"),
    "CoreModManager": ("sortTweakList(", "lambda$sortTweakList$0(", "lambda$sortTweakList$1(",
                       "handleCascadingTweak(", "injectDiscoveredCascadingTweaker(", "loadCoreMod("),
    "CoreModManager$FMLPluginWrapper": ("injectIntoClassLoader(",),
    "OptiFineForgeTweaker": ("injectIntoClassLoader(",),
    "OptiFineClassTransformer": ("transform(",),
}


def main():
    output = HERE / "bytecode"
    output.mkdir(exist_ok=True)
    for jar, name in TARGETS:
        path = ROOT / "instance/versions/1.12.2/1.12.2.jar" if name in ("ced", "nf") else MODS / jar
        if jar == "@cleanroom":
            path = ROOT / "instance/libraries/com/cleanroommc/cleanroom/0.7.16-alpha/cleanroom-0.7.16-alpha-universal.jar"
        result = subprocess.run([str(JDK / "bin/javap.exe"), "-J-Dstdout.encoding=UTF-8",
                                 "-classpath", str(path), "-c", "-p", "-s", name],
                                check=True, capture_output=True, text=True, encoding="utf-8")
        sections = re.split(r"(?m)(?=^  \S)", result.stdout)
        kept = [sections[0]]
        for section in sections[1:]:
            if not any(s in section.splitlines()[0] for s in METHODS[name.rsplit(".", 1)[-1]]):
                continue
            if name.endswith("$FMLPluginWrapper"):
                section = section.split("       110:", 1)[0] + "    // Remaining GUI/coremod setup omitted.\n"
            elif name.endswith("CoreModManager") and "loadCoreMod(" in section.splitlines()[0]:
                lines = section.splitlines()
                selected = []
                for i, line in enumerate(lines):
                    if "IFMLLoadingPlugin$SortingIndex" in line:
                        selected.extend(lines[max(0, i - 1):i + 10])
                section = "\n".join(lines[:3] + ["    // SortingIndex annotation excerpt:"]
                                    + list(dict.fromkeys(selected))) + "\n"
            kept.append(section)
        (output / (name + ".javap.txt")).write_text("".join(kept), encoding="utf-8")
        print("Inspected", name)


if __name__ == "__main__":
    main()
