"""Export the exact authored control samples using only the standard library."""
from pathlib import Path
import json,zipfile
p=Path(__file__).resolve().parents[1]/'src/main/assets/motion.zip'
with zipfile.ZipFile(p) as z:
    m=json.loads(z.read('motion.json'))
groups=[
    ('body','torso_deg torso_shift_px lift_px active_shoulder_px head_deg head_nod_px breath_px'),
    ('secondary','ahoge hair_l hair_r ear_l ear_r bow_l bow_r'),
    ('bag','bag_x_px bag_y_px bag_roll_deg red_tassel_deg white_tassel_deg')
]
for row in m['samples']:
    vals=[row['progress']]
    for group,keys in groups:
        vals.extend(row[group][k] for k in keys.split())
    assert len(vals)==20
    print(' '.join(map(str,vals)))
