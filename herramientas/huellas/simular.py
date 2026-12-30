import numpy as np, subprocess, os, glob, json, random, sys
S=sys.argv[1] if len(sys.argv)>1 else '.'
M=S+'/musica'; O=S+'/datos'; os.makedirs(O+'/db',exist_ok=True); os.makedirs(O+'/q',exist_ok=True)
rng=np.random.default_rng(7); random.seed(7)
def dec(f,rate):
    r=subprocess.run(['ffmpeg','-v','quiet','-i',f,'-ac','1','-ar',str(rate),'-f','s16le','-'],capture_output=True)
    return np.frombuffer(r.stdout,dtype=np.int16).astype(np.float32)/32768
files=sorted(glob.glob(M+'/*.ogg'))
random.shuffle(files)
held=files[:8]; lib=files[8:]
meta={'lib':[],'held':[]}
for i,f in enumerate(lib):
    x=dec(f,44100); (x*32767).astype(np.int16).tofile(f'{O}/db/{i:03d}.s16')
    meta['lib'].append({'i':i,'name':os.path.basename(f),'sec':len(x)/44100})
def pink(n):
    w=rng.standard_normal(n); X=np.fft.rfft(w); f=np.arange(len(X)); f[0]=1; X=X/np.sqrt(f); y=np.fft.irfft(X,n); return y/np.std(y)
def band(x,rate,lo,hi):
    X=np.fft.rfft(x); f=np.fft.rfftfreq(len(x),1/rate)
    g=1/np.sqrt(1+(lo/np.maximum(f,1))**4)/np.sqrt(1+(f/hi)**4); return np.fft.irfft(X*g,len(x))
def room(x,rate,rt60):
    n=int(rate*rt60); t=np.arange(n)/rate; ir=rng.standard_normal(n)*np.exp(-6.9*t/rt60)*0.35; ir[0]=1
    m=len(x)+n; L=1<<int(np.ceil(np.log2(m))); y=np.fft.irfft(np.fft.rfft(x,L)*np.fft.rfft(ir,L),L)[:len(x)]; return y
def phone(x,rate,snr,other=None):
    y=room(x,rate,rng.uniform(.25,.6)); y=band(y,rate,rng.uniform(150,300),rng.uniform(4000,6000))
    y=y/ (np.std(y)+1e-9)
    if snr is not None:
        nz=pink(len(y)); 
        if other is not None: nz=0.6*nz+0.8*other/(np.std(other)+1e-9)
        nz=nz/np.std(nz)*10**(-snr/20); y=y+nz
    y=np.tanh(y*0.35*rng.uniform(.7,1.4))  # ganancia automática + algo de saturación
    return y/np.max(np.abs(y))*0.9
CONDS=[('limpio',None),('ruido10dB',10),('ruido5dB',5),('ruido0dB',0),('bar',3)]
q=[]
heldx=[dec(f,16000) for f in held]
def write(x,name): (np.clip(x,-1,1)*32767).astype(np.int16).tofile(f'{O}/q/{name}.s16')
for e in meta['lib']:
    x=dec(lib[e['i']],16000)
    for L in (5,8,12):
        for c,snr in CONDS:
            st=rng.uniform(0,max(0,len(x)/16000-L-0.1)); a=int(st*16000); seg=x[a:a+L*16000]
            if len(seg)<L*16000*0.8: continue
            other=None
            if c=='bar': o=heldx[rng.integers(len(heldx))]; o=np.resize(o,max(len(o),len(seg)+1)); b=rng.integers(0,len(o)-len(seg)); other=o[b:b+len(seg)]
            y=seg if c=='limpio' else phone(seg,16000,snr,other)
            name=f"{e['i']:03d}_{L}_{c}_{int(st)}"; write(y,name); q.append({'f':name,'song':e['i'],'L':L,'c':c,'st':st})
for j,x in enumerate(heldx):
    for L in (5,8,12):
        for c,snr in CONDS[:4]:
            for rep in range(2):
                st=rng.uniform(0,max(0.01,len(x)/16000-L-0.1)); a=int(st*16000); seg=x[a:a+L*16000]
                if len(seg)<L*16000*0.8: continue
                y=seg if c=='limpio' else phone(seg,16000,snr)
                name=f"neg{j}_{L}_{c}_{rep}"; write(y,name); q.append({'f':name,'song':-1,'L':L,'c':c,'st':st})
meta['q']=q; meta['held']=[os.path.basename(f) for f in held]
json.dump(meta,open(O+'/meta.json','w'),indent=0)
print('biblioteca',len(meta['lib']),'canciones;',sum(e['sec'] for e in meta['lib'])/60,'min; grabaciones',len(q))
