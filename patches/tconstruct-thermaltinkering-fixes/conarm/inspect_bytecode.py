"""Save primary bytecode evidence without changing shipped jars."""
import subprocess
from pathlib import Path

ROOT = Path(__file__).resolve().parents[3]
OUT = Path(__file__).resolve().parent / "evidence"
TARGETS = {
    "instance/game/mods/conarm-1.12.2-1.2.5.10.jar": ["c4.conarm.proxy.ClientProxy"],
    "instance/game/mods/TConstruct-1.12.2-2.13.0.183.jar": [
        "slimeknights.tconstruct.common.ModelRegisterUtil",
        "slimeknights.tconstruct.library.client.model.ModifierModelLoader"],
    "instance/game/mods/StellarCore-1.6.11.jar": [
        "github.kasuminova.stellarcore.mixin.tconstruct.MixinModifierModelLoader"],
}

for jar, classes in TARGETS.items():
    for name in classes:
        result = subprocess.run(["javap", "-c", "-p", "-classpath", str(ROOT / jar), name],
                                capture_output=True, check=True)
        (OUT / (name + ".javap.txt")).write_bytes(result.stdout)
        print(name + ": " + str(len(result.stdout)) + " bytes")
