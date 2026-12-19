"""Standard-library packaging regression: overlays cannot alter timing or grip artwork."""
import json,zipfile
from pathlib import Path
p=Path(__file__).resolve().parents[1]/'src/main/assets'
with zipfile.ZipFile(p/'motion.zip') as z,zipfile.ZipFile(p/'arm_repair.zip') as repair:
    base=json.loads(z.read('motion.json'))['arms']
    fixed=json.loads(repair.read('repair.json'))['arms']
    names={e['image']:e for e in base}
    seen=set()
    for e in fixed:
        n=e['image'];assert n not in seen and n in names
        assert e['p']==names[n]['p'] and e['p']<.69
        assert 0<=e['x']<1024 and 0<=e['y']<1536 and e['x']+e['w']<=1024 and e['y']+e['h']<=1536
        assert e['w']>0 and e['h']>0
        data=repair.read(n);assert data[:4]==b'RIFF' and data[8:12]==b'WEBP'
        seen.add(n)
    assert set(repair.namelist())==seen|{'repair.json'}
    assert 'arms/000.webp' in seen and 'arms/023.webp' in seen,'reported poses must be repaired'
    assert repair.testzip() is None
    print('PASS repaired rest and returning-hand art; exact progress, bounded patches, unchanged held grip; patches:',len(seen))
