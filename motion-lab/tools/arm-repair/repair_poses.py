"""Expand inverse-warp bounds and relocate rest sleeve/hand toward supplied master.
Preserve untouched sampled artwork byte for byte outside the affected region."""
from pathlib import Path
import io,sys,json,zipfile,inspect,hashlib,os
from concurrent.futures import ProcessPoolExecutor
import numpy as np
from PIL import Image,ImageDraw
from scipy.ndimage import map_coordinates
from scipy.interpolate import PchipInterpolator
P=Path(os.environ["STARAI_REPAIR_OUTPUT"]).resolve();P.mkdir(parents=True,exist_ok=True)
ROOT=Path(os.environ["STARAI_SOURCE_ROOT"]).resolve()
BASE=Path(os.environ["STARAI_MOTION_ZIP"]).resolve()
sys.path.insert(0,str(ROOT/'starai_motion_v3'))
import morph_final as old
sys.path.insert(0,str(ROOT/'starai_motion_v44'))
import morph_fingers as fingers
z=zipfile.ZipFile(BASE)
meta=json.loads(z.read('motion.json'))
arms=meta['arms']
X0,Y0=old.X0,old.Y0
W,H=old.W,old.H
# Pixel-space anchor correction: leave shoulder registration intact; gradually put
# the elbow, cuff and hand back toward the supplied master. Release continuously
# into the already approved reach; no shift at or beyond p=.27.
YS=np.array([450,565,630,720,810,900,990,1080,1180,1280,1350],float)
DX=np.array([0,0,-4,-22,-44,-47,-50,-60,-68,-70,-70],float)
DY=np.array([0,0,0,0,0,0,2,8,17,25,28],float)
cx=PchipInterpolator(YS,DX);cy=PchipInterpolator(YS,DY)
def weight(p):
 t=np.clip(p/.27,0,1);return 1-t*t*(3-2*t)
def forward(points,p):
    pts=np.asarray(points,float);w=weight(p);y=np.clip(pts[...,1]+Y0,YS[0],YS[-1])
    return pts+np.stack([cx(y)*w,cy(y)*w],axis=-1)
def inverse(points,p):
    pts=np.asarray(points,float);w=weight(p);ys=np.arange(YS[0]-100,YS[-1]+101,.25)
    ysclip=np.clip(ys,YS[0],YS[-1]);dest=ys+cy(ysclip)*w
    y=np.interp(pts[...,1]+Y0,dest,ys);dx=cx(np.clip(y,YS[0],YS[-1]))*w
    return np.stack([pts[...,0]-dx,y-Y0],axis=-1)
def widen(module):
    # Original raster_map allocated by the contour mesh only. The separate
    # wrist-local similarity mapping can extend past those bounds.
    source=inspect.getsource(module.raster_map)
    source=source.replace('dst[:-4,0].min()))-2','dst[:-4,0].min()))-112').replace('dst[:-4,0].max()))+3','dst[:-4,0].max()))+113').replace('dst[:-4,1].min()))-2','dst[:-4,1].min()))-112').replace('dst[:-4,1].max()))+3','dst[:-4,1].max()))+113')
    exec(source,module.__dict__)
widen(old);widen(fingers)
def restore(p):
 im=old.pose(p) if p<=.69 else fingers.pose(p)
 if weight(p)>0:
    # Extend the working canvas downward before relocating the tips.
    arr=np.asarray(im).astype(np.float32)/255;arr[:,:,:3]*=arr[:,:,3:4]
    yy,xx=np.meshgrid(np.arange(H+64),np.arange(W),indexing='ij')
    pts=inverse(np.stack([xx,yy],axis=-1),p)
    fn=np.stack([map_coordinates(arr[:,:,c],(pts[:,:,1],pts[:,:,0]),order=1,prefilter=False,mode='constant',cval=0) for c in range(4)],axis=-1)
    rgb=np.divide(fn[:,:,:3],fn[:,:,3:4],out=np.zeros_like(fn[:,:,:3]),where=fn[:,:,3:4]>1e-6)
    im=Image.fromarray(np.uint8(np.rint(np.clip(np.concatenate([rgb,fn[:,:,3:4]],axis=-1),0,1)*255)))
 return im
def repair(i):
 e=arms[i];p=e['p']
 if p>=.69:return None # leave grip art and later finger forms intact
 im=restore(p)
 if weight(p)==0:
    prev=np.zeros((im.height,im.width),dtype=np.uint8)
    with zipfile.ZipFile(BASE) as isolated:
      src=np.asarray(Image.open(io.BytesIO(isolated.read(e['image']))).convert('RGBA'))[:,:,3]
    x,y=e['x']-X0,e['y']-Y0
    prev[y:y+e['h'],x:x+e['w']]=src
    alpha=np.asarray(im)[:,:,3]
    # Only retain expanded artwork where the former output lost actual contour.
    outside=(alpha>127)&(prev<=127)
    if outside.sum()<8:return None
 box=im.getbbox();assert box
 box=(max(0,box[0]-4),max(0,box[1]-4),min(im.width,box[2]+4),min(im.height,box[3]+4))
 crop=im.crop(box);buf=io.BytesIO();crop.save(buf,format='WEBP',lossless=True,method=3,exact=True)
 row={'p':p,'x':int(X0+box[0]),'y':int(Y0+box[1]),'w':crop.width,'h':crop.height,'image':e['image']}
 return i,row,buf.getvalue()
def main():
 fixed=[]
 with ProcessPoolExecutor(max_workers=4) as pool:
    for result in pool.map(repair,range(len(arms)),chunksize=1):
      if result is not None:fixed.append(result)
      if result is not None and len(fixed)%10==0:print('repaired',len(fixed),flush=True)
 dest=P/'arm_repair.zip'
 with zipfile.ZipFile(dest,'w',zipfile.ZIP_DEFLATED,compresslevel=4) as out:
    newmeta=[dict(x) for x in arms]
    for i,row,data in fixed:out.writestr(row['image'],data);newmeta[i]=row
    out.writestr('repair.json',json.dumps({'arms':[r for _,r,_ in fixed]},separators=(',',':')))
 (P/'arms.json').write_text(json.dumps(newmeta,separators=(',',':')))
 print('repair archive',dest.stat().st_size,'entries',len(fixed),flush=True)
if __name__=='__main__':main()
