"""Verify approved site textures, config mappings, aliases, and packaged classes."""
import base64
import json
import re
import zipfile
import argparse
from pathlib import Path

root = Path(__file__).resolve().parents[2]
parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument('jar', type=Path, nargs='?', default=root / 'target' / 'HeadDrop-Free-5.4.21-paper-26.3.jar')
args = parser.parse_args()

choices = [line.split('|') for line in (root / 'compatibility-tests/halloween-2026/approved-heads.txt').read_text(encoding="utf-8").splitlines()]
enum = (root / 'src/main/java/me/rrs/headdrop/database/EntityHead.java').read_text(encoding="utf-8")
entries = {name: (mob, payload) for name, mob, payload in re.findall(r'(\w+)\("([^"]+)", "[^"]+", "([^"]+)", "Halloween"\)', enum)}
config = (root / 'src/main/resources/holidays/halloween.yml').read_text(encoding="utf-8")
mappings = dict(re.findall(r'^  (\w+): (\w+)', config, re.M))
with zipfile.ZipFile(args.jar) as jar:
    assert jar.read('holidays/halloween.yml').decode().replace('\r\n', '\n') == config.replace('\r\n', '\n')
    compiled = jar.read('me/rrs/headdrop/database/EntityHead.class')
    listener = jar.read('me/rrs/headdrop/listener/EntityDeath.class')
    for mob, texture, source in choices:
        name = mappings[mob]
        _, payload = entries[name]
        assert json.loads(base64.b64decode(payload))['textures']['SKIN']['url'].endswith('/' + texture), (root, mob)
        assert payload.encode() in compiled, (root, 'stale compiled texture', mob)
        for alias, (alias_mob, alias_payload) in entries.items():
            if alias_mob == mob and alias != 'GHAST_HALLOWEEN':
                assert alias_payload == payload, (root, 'old variant texture', alias)
    assert all(mob.encode() in listener for mob in ['CREEPER', 'ZOMBIE', 'SKELETON', 'WITHER_SKELETON'])
assert len(mappings) == 43
assert len(choices) == 43
print(f'{root.name}: 43 approved texture mappings and packaged classes verified; 43 configured mobs')
