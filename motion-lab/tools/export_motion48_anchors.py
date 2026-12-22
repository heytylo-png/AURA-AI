"""Recreate the V4.8 local landmarks from the original V4.4 authoring source
and the V4.7.1 rest repair. Requires NumPy and SciPy; no image generation."""
import argparse, ast, json, zipfile
from pathlib import Path
import numpy as np
from scipy.interpolate import PchipInterpolator

def main():
    parser=argparse.ArgumentParser()
    parser.add_argument('--source-root',type=Path,required=True)
    parser.add_argument('--asset-zip',type=Path,required=True)
    parser.add_argument('--output',type=Path,required=True)
    args=parser.parse_args()
    script=ast.parse((args.source_root/'starai_motion_v44/morph_fingers.py').read_text())
    inside=next(ast.literal_eval(n.value) for n in script.body if isinstance(n,ast.Assign) and any(isinstance(t,ast.Name) and t.id=='INSIDE' for t in n.targets))
    curve=PchipInterpolator([0,.20,.33,.47,.69,.91,1.],np.array([inside[k] for k in (1,4,5,6,8,12,16)],float)[:,[3,5,6,7],:])
    ys=[450,565,630,720,810,900,990,1080,1180,1280,1350]
    cx=PchipInterpolator(ys,[0,0,-4,-22,-44,-47,-50,-60,-68,-70,-70])
    cy=PchipInterpolator(ys,[0,0,0,0,0,0,2,8,17,25,28])
    with zipfile.ZipFile(args.asset_zip) as z:
        p=np.array([a['p'] for a in json.loads(z.read('motion.json'))['arms']])
    pts=curve(p)
    u=np.clip(p/.27,0,1);w=1-u*u*(3-2*u)
    y=np.clip(pts[:,:,1],ys[0],ys[-1])
    pts[:,:,0]+=cx(y)*w[:,None];pts[:,:,1]+=cy(y)*w[:,None]
    rows=[', '.join(f'{x:.3f}f' for x in row.flatten()) for row in pts]
    args.output.write_text('package com.starai.motionlab;\n\n/** Elbow, cuff, wrist, palm at the 85 approved pose samples, in master pixels.\n * PCHIP of V4.4 INSIDE[3,5,6,7], with the V4.7.1 rest relocation applied. */\nfinal class Motion48Anchors {\n    static final float[][] XY={\n'+''.join('        {'+r+'},\n' for r in rows)+'    };\n}\n')

if __name__=='__main__':
    main()
