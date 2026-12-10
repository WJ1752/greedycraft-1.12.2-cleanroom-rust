"""Reuse the earlier FoamFix raw ZIP writer for this single-entry replacement."""
import importlib.util
from pathlib import Path
import sys

sys.dont_write_bytecode = True
source = Path(__file__).resolve().parents[2] / "foamfix-dedup-presize/raw_jar.py"
spec = importlib.util.spec_from_file_location("foamfix_raw_zip", source)
writer = importlib.util.module_from_spec(spec)
spec.loader.exec_module(writer)
writer.ENTRY = "pl/asie/foamfix/client/ModelLoaderCleanup.class"

if __name__ == "__main__":
    writer.main()
