"""V4.6: adjacent arm pose correspondence from the authored V3/V4.4 landmarks.
No generated art or optical flow. Coordinates in the original master canvas.
Export a compact little-endian int16 displacement field (1/64 pixel).
"""
from pathlib import Path
import sys,io,json,struct,hashlib,zipfile,os
import numpy as np
from scipy.spatial import Delaunay
from PIL import Image
P=Path(os.environ["STARAI_REPAIR_OUTPUT"]).resolve()
ROOT=Path(os.environ["STARAI_SOURCE_ROOT"]).resolve()
BASE=Path(os.environ["STARAI_MOTION_ZIP"]).resolve()
sys.path.insert(0,str(ROOT/'starai_motion_v44'))
import morph_fingers as m
from finger_mesh import GUIDES,GROUP,PAD,smooth,local
AW,AH=32,48
COUNT=(AW+1)*(AH+1)
z=zipfile.ZipFile(BASE)
meta=json.loads(z.read('motion.json'));arms=json.loads((P/'arms.json').read_text())
from repair_poses import inverse,forward
crop=np.array([m.X0,m.Y0],float)
nb=(len(m.VERTS[1])-len(m.INSIDE[1])-4)//2

def geom(p):
    return np.asarray(m.CURVE(p),float)

def interpolate(points,src,dst):
    # Exact piecewise barycentric map from the source triangulation.
    tri=Delaunay(src)
    ids=tri.find_simplex(points)
    valid=ids>=0
    result=points.copy()
    if valid.any():
        i=ids[valid];d=points[valid]-tri.transform[i,2]
        b=np.einsum('nij,nj->ni',tri.transform[i,:2],d)
        bary=np.c_[b,1-b.sum(1)]
        result[valid]=(dst[tri.simplices[i]]*bary[:,:,None]).sum(1)
    return result

def wrist(v):
    w,g=v[2*nb+6:2*nb+8];d=g-w;l=np.linalg.norm(d);a=d/l;n=np.array([-a[1],a[0]])
    return w,l,a,n

def finger_nodes(p,v):
    # Same three original finger drawings and per-digit stagger as V4.4.
    if p<.69-1e-8:return None
    j=0 if p<=.91 else 1;a,b=[8,12,16][j:j+2]
    lo,hi=[.69,.91,1.0][j:j+2];t=float(np.clip((p-lo)/(hi-lo),0,1))
    w,l,ax,n=wrist(v)
    refs=[]
    for key in (a,b):
        sw,sl,sa,sn=wrist(m.VERTS[key]);f=np.clip(sl/l,.85,1.15)
        refs.append(local(GUIDES[key],sw,sa,sn,f,crop))
    offsets=np.array([-.045,0,.035,.065])
    weights=np.full(len(GROUP),smooth(t))
    for i,o in enumerate(offsets):weights[GROUP==i]=smooth(t+4*t*(1-t)*o)
    loc=refs[0]*(1-weights[:,None])+refs[1]*weights[:,None]
    return np.vstack([loc,PAD])

def field(a,b):
    # Mesh has inclusive pixel-edge coordinates, as Android drawBitmapMesh.
    xx,yy=np.meshgrid(np.linspace(a['x'],a['x']+a['w'],AW+1),np.linspace(a['y'],a['y']+a['h'],AH+1))
    corrected=np.stack([xx,yy],-1).reshape(-1,2)-crop
    pa,pb=a['p'],b['p'];pts=inverse(corrected,pa);va,vb=geom(pa),geom(pb)
    mapped=interpolate(pts,va,vb)
    wa,la,aa,na=wrist(va);wb,lb,ab,nbb=wrist(vb)
    rel=pts-wa;u=rel@aa;v=rel@na
    portion=smooth((u+12)/40)*np.clip((110-np.abs(v))/25,0,1)
    # Preserve the distal hand's wrist-local motion, matching the approved similarity map.
    factor=np.clip(lb/la,.85,1.15)
    uv=np.c_[u,v]
    target=uv*factor
    fn0,fn1=finger_nodes(pa,va),finger_nodes(pb,vb)
    if fn0 is not None and fn1 is not None:
        f=interpolate(uv,fn0,fn1)
        w=smooth((u-42)/38)*smooth((115-abs(v))/20)
        # Finger nodes are in scaled wrist coordinates; keep the palm and cuff stable.
        target=target*(1-w[:,None])+f*w[:,None]
    hand=wb+target[:,0,None]*ab+target[:,1,None]*nbb
    mapped=mapped*(1-portion[:,None])+hand*portion[:,None]
    delta=forward(mapped,pb)-corrected
    # Limit unstable extrapolation at the transparent grid boundary.
    mag=np.linalg.norm(delta,axis=1)
    delta*=np.minimum(1,32/np.maximum(mag,1e-6))[:,None]
    delta=delta.reshape(AH+1,AW+1,2)
    origin=np.stack([xx,yy],-1)
    # Avoid folded triangles under any requested interpolation fraction.
    def minratio(d):
        ratios=[]
        for t in (.25,.5,.75,1):
            q=origin+d*t
            v1=q[:-1,1:]-q[:-1,:-1];v2=q[1:,:-1]-q[:-1,:-1]
            v3=q[1:,:-1]-q[1:,1:];v4=q[:-1,1:]-q[1:,1:]
            ratios.append(np.min(v1[...,0]*v2[...,1]-v1[...,1]*v2[...,0]))
            ratios.append(np.min(v3[...,0]*v4[...,1]-v3[...,1]*v4[...,0]))
        return min(ratios)/(a['w']/AW*a['h']/AH)
    scale=1.
    while minratio(delta*scale)<.16:scale*=.8
    return delta*scale,scale

def main():
    out=P/'arm_flow.bin';scales=[];motions=[]
    old=Path(os.environ['STARAI_ORIGINAL_FLOW']).read_bytes();pair_bytes=2*COUNT*2*2
    with out.open('wb') as f:
        f.write(struct.pack('<4sHHH',b'ARM6',AW,AH,len(arms)-1))
        for i,(a,b) in enumerate(zip(arms,arms[1:])):
            if a['p']>=.69:
                f.write(old[10+i*pair_bytes:10+(i+1)*pair_bytes]);continue
            for q,r in ((a,b),(b,a)):
                d,s=field(q,r);scales.append(s);motions.append(float(np.max(np.linalg.norm(d,axis=-1))))
                f.write(np.rint(d*64).astype('<i2').tobytes())
    print('pairs',len(arms)-1,'grid',AW,AH,'size',out.stat().st_size,'min guard scale',min(scales),'guarded',sum(s<1 for s in scales),'max displacement',max(motions))
    assert out.stat().st_size==10+(len(arms)-1)*2*COUNT*2*2
    print('sha256',hashlib.sha256(out.read_bytes()).hexdigest())
if __name__=='__main__':main()
