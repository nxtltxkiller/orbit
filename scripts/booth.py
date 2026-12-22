# booth.py [keep]: cut-outs for the Wardrobe from the photo booth's black/white pairs (Booth.java) -> agent/thumbs/<tab>-<value>.png
# colour on black = c*a, on white = c*a + (1-a): so a = 1 - (white - black), and c = black / a. No green-screen edges, glass stays glass.
import glob,os,sys
import numpy as np
from PIL import Image
src=[d for d in (os.path.expandvars(r'%APPDATA%\.minecraft\screenshots'),os.path.expanduser('~/.orbit/instance/screenshots')) if glob.glob(d+'/booth-*.png')][0]
out=os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))),'agent','thumbs'); os.makedirs(out,exist_ok=True)
W,H=192,144
def save(im,name):
    k=min((W-12)/im.width,(H-12)/im.height); pre=im.convert('RGBa').resize((max(1,round(im.width*k)),max(1,round(im.height*k))),Image.LANCZOS if k<1 else Image.NEAREST).convert('RGBA')
    t=Image.new('RGBA',(W,H)); t.paste(pre,((W-pre.width)//2,(H-pre.height)//2)); t.quantize(255,method=Image.Quantize.FASTOCTREE).save(os.path.join(out,name+'.png'),optimize=True)
for b in sorted(glob.glob(src+'/booth-*-b.png')):
    w=b.replace('-b.png','-w.png'); name=os.path.basename(b)[6:-6]
    if not os.path.exists(w): print('no white picture',name); continue
    B=np.asarray(Image.open(b).convert('RGB')).astype(np.float32); A0=np.asarray(Image.open(w).convert('RGB')).astype(np.float32)
    a=np.clip(1-(A0-B).mean(2)/255,0,1); a[a<.03]=0
    if (a>.1).sum()<60: print('empty',name); continue
    ys,xs=np.where(a>.08); x0,x1,y0,y1=xs.min(),xs.max()+1,ys.min(),ys.max()+1
    c=np.where(a[...,None]>0,B/np.maximum(a[...,None],.03),0); top=np.percentile(c.max(2)[a>.5],97) if (a>.5).any() else 200; c=c*min(2.4,max(1,235/max(top,1)))   # the menu's light is dim: lift each to the same brightness
    im=Image.fromarray(np.dstack([np.clip(c,0,255),a*255]).astype(np.uint8)[y0:y1,x0:x1],'RGBA')
    save(im,name)
    if 'keep' not in sys.argv: os.remove(b); os.remove(w)
for g in sorted(glob.glob(src+'/booth-*-g0.png')):   # light (auras, hands): seven moments laid over each other, brightest wins; how bright = how solid
    fs=sorted(glob.glob(g.replace('-g0.png','-g*.png'))); name=os.path.basename(g)[6:-7]
    use=fs[:1] if name[0]=='4' or name in ('3-11','3-12','3-13','3-21','3-26','3-28','3-29','3-32') else fs   # big shapes: one moment is enough
    B=np.max([np.asarray(Image.open(f).convert('RGB')).astype(np.float32) for f in use],0); a=B.max(2)/255; a[a<.03]=0
    if 'keep' not in sys.argv: [os.remove(f) for f in fs]
    if (a>.1).sum()<60: print('empty',name); continue
    ys,xs=np.where(a>.2); x0,x1,y0,y1=xs.min(),xs.max()+1,ys.min(),ys.max()+1; c=np.where(a[...,None]>0,B/np.maximum(a[...,None],.03),0)
    save(Image.fromarray(np.dstack([np.clip(c,0,255),np.clip(a*1.6,0,1)*255]).astype(np.uint8)[y0:y1,x0:x1],'RGBA'),name)
f=glob.glob(out+'/*.png'); print(len(f),'pictures,',sum(map(os.path.getsize,f))//1024,'KB')
