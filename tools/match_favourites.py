import sys, os, glob, json
import numpy as np
from PIL import Image
from multiprocessing import Pool
S=sys.argv[1]; LIB=f"{S}/wa/all"; FR=f"{S}/frames"
BG=np.array([18,24,28]); F=20
Y0,Y1=1330,2830
COLS=[(36+i*282, 36+i*282+250) for i in range(5)]

def feat(rgb):  # rgb: HxWx3 uint8 composited on BG, already cropped to content
    im=Image.fromarray(rgb).resize((F,F), Image.BILINEAR)
    return np.asarray(im).astype(np.float32)

def content_bbox(rgb, tol=22):
    d=np.abs(rgb.astype(int)-BG).sum(2)>tol
    ys=np.where(d.any(1))[0]; xs=np.where(d.any(0))[0]
    if len(ys)<8 or len(xs)<8: return None
    return ys[0],ys[-1]+1,xs[0],xs[-1]+1

def lib_feats(path):
    out=[]
    try:
        im=Image.open(path)
        nf=getattr(im,"n_frames",1)
        idx=sorted(set([0]+[int(nf*k/6) for k in range(1,6)])) if nf>1 else [0]
        for i in idx:
            im.seek(i); fr=im.convert("RGBA").resize((160,160), Image.BILINEAR)
            a=np.asarray(fr).astype(np.float32)
            rgb=(a[:,:,:3]*(a[:,:,3:]/255)+BG*(1-a[:,:,3:]/255)).astype(np.uint8)
            bb=content_bbox(rgb)
            if bb: out.append(feat(rgb[bb[0]:bb[1],bb[2]:bb[3]]))
    except Exception: pass
    return os.path.basename(path), out

def crops(path):
    im=np.asarray(Image.open(path).convert("RGB"))
    res=[]
    for x0,x1 in COLS:
        strip=im[Y0:Y1,x0:x1]
        rows=(np.abs(strip.astype(int)-BG).sum(2)>22).sum(1)>2
        runs=[]; start=None; gap=0
        for y,v in enumerate(rows):
            if v:
                if start is None: start=y
                gap=0
            elif start is not None:
                gap+=1
                if gap>18: runs.append((start,y-gap+1)); start=None; gap=0
        if start is not None: runs.append((start,len(rows)))
        for a,b in runs:
            if a<=2 or b>=len(rows)-2: continue        # cut off at the edge
            if not (90 <= b-a <= 290): continue        # text headers / junk
            cell=strip[a:b]
            bb=content_bbox(cell)
            if bb: res.append((os.path.basename(path), x0, Y0+a, feat(cell[bb[0]:bb[1],bb[2]:bb[3]])))
    return res

if __name__=="__main__":
    cache=f"{S}/wa/libfeat.npz"
    if os.path.exists(cache):
        z=np.load(cache, allow_pickle=True); names=list(z["names"]); X=z["X"]
    else:
        with Pool(8) as p: L=p.map(lib_feats, sorted(glob.glob(LIB+"/*")), chunksize=64)
        names=[]; X=[]
        for n,fs in L:
            for f in fs: names.append(n); X.append(f)
        X=np.stack(X); np.savez(cache, names=np.array(names), X=X)
    print("library vectors",len(names),"files",len(set(names)))
    frames=sorted(glob.glob(FR+"/f[0-9][0-9][0-9].png"))
    with Pool(8) as p: C=[c for cs in p.map(crops, frames) for c in cs]
    print("crops",len(C))
    Xf=X.reshape(len(X),-1); names=np.array(names)
    out=[]
    for fr,x,y,f in C:
        d=np.abs(Xf-f.reshape(-1)).mean(1)
        order=np.argsort(d)
        best=d[order[0]]
        second=next((d[i] for i in order[1:50] if names[i]!=names[order[0]]), 999)
        out.append(dict(frame=fr,x=x,y=y,file=str(names[order[0]]),d=float(best),d2=float(second)))
    json.dump(out, open(f"{S}/wa/matches.json","w"))
    ds=np.array([o["d"] for o in out]); print("distance percentiles 10/50/90:", np.percentile(ds,[10,50,90]).round(1))
