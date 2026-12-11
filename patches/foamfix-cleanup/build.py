"""Use the vendor's vanilla-sprite fallback; keep the complete patched FoamFix JAR unchanged."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import zipfile

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
CONFIG = ROOT / 'instance/game/config/foamfix.cfg'
JAR = ROOT / 'instance/game/mods/foamfix-0.10.14-1.12.2.jar'

def apply():
    code = CONFIG.read_text(encoding='utf-8-sig')
    head, textures = code.split('textures {', 1)
    section, tail = textures.split('}', 1)
    section = re.sub(r'B:enable=(true|false)', 'B:enable=false', section)
    section = re.sub(r'I:fasterAnimation=\d+', 'I:fasterAnimation=0', section)
    CONFIG.write_text(head + 'textures {' + section + '}' + tail, encoding='utf-8', newline='\n')

def verify():
    data = CONFIG.read_bytes(); code = data.decode('utf-8')
    assert not data.startswith(b'\xef\xbb\xbf')
    section = code.split('textures {', 1)[1].split('}', 1)[0]
    assert 'B:enable=false' in section and 'I:fasterAnimation=0' in section
    assert 'B:disableTextureAnimations=false' in code and 'I:maxAnimationMipLevel=-1' in code
    with zipfile.ZipFile(JAR) as z:
        cleanup = z.read('pl/asie/foamfix/client/ModelLoaderCleanup.class')
        assert b'clearAndRelease' in cleanup
        tested = ROOT / 'patches/memory-6gb-domination/foamfix/.work/classes/pl/asie/foamfix/client/ModelLoaderCleanup.class'
        assert tested.read_bytes() == cleanup, 'Previously tested bucket-release method must remain byte-identical'
        fast = z.read('pl/asie/foamfix/client/FastTextureAtlasSprite.class')
        assert b'uploadTextureMaxMips' in fast
    baseline = json.loads((ROOT / 'patches/zero-errors-final-sweep/baseline.json').read_text(encoding='utf-8'))
    digest = hashlib.sha256(JAR.read_bytes()).hexdigest()
    assert digest == baseline[JAR.relative_to(ROOT).as_posix()], 'FoamFix JAR must remain byte-identical'
    result = {'jar_sha256': digest, 'jar_unchanged': True,
              'model_loader_cleanup_sha256': hashlib.sha256(cleanup).hexdigest(),
              'vanilla_animated_sprites': True, 'all_frames_and_mips_retained': True,
              'live_opengl_context_tested': False}
    (HERE / 'verification.json').write_text(json.dumps(result, indent=2) + '\n', encoding='utf-8')
    print('PASS: FoamFix vendor compatibility switch selects vanilla sprites; animations/mips and patched JAR preserved')
    return result

if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__); parser.add_argument('--apply', action='store_true')
    if parser.parse_args().apply: apply()
    verify()
