#!/usr/bin/env -S python3 -I
"""threads.py <run dir>... : mean cores per process and the busiest threads, from threads.txt, over each pass's measured window."""
import sys,re,glob,json,os,collections
for a in sys.argv[1:]:
    snaps=[];cur=None
    for l in open(a+'/threads.txt',errors='replace'):
        if l.startswith('@ '): cur=(float(l.split()[1]),{}); snaps.append(cur); proc=None; continue
        if l.startswith('P '): _,p,n=l.split(None,2); proc=(int(p),n.strip()); continue
        m=re.match(r'(\d+) \((.*)\) \S (.*)',l)
        if m and proc and cur:
            f=m.group(3).split(); cur[1][(proc,int(m.group(1)),m.group(2))]=int(f[10])+int(f[11])
    for res in glob.glob(a+'/*/results.json'):
        j=json.load(open(res));w=j['window']
        for p in j['passes']:
            t0=None
            for f in glob.glob(os.path.dirname(res)+'/'+p['dir']+'/panvk-fps-*.log'):
                m=re.search(r'first_present_unix_ms=(\d+)',open(f).readline()); t0=int(m.group(1))/1000 if m else t0
            if not t0: continue
            s=[x for x in snaps if t0+w['warmupSec']-2<=x[0]<=t0+w['warmupSec']+w['measureSec']+2]
            if len(s)<2: print(a,p['dir'],'too few snapshots');continue
            A,B=s[0],s[-1];dt=B[0]-A[0];th={k:(B[1][k]-A[1][k])/100/dt for k in B[1] if k in A[1]}
            pr=collections.Counter()
            for (q,t,n),v in th.items(): pr[q[1].split('\\')[-1].split('/')[-1]]+=v
            top=sorted(th.items(),key=lambda x:-x[1])[:7]
            print(os.path.basename(a.rstrip('/'))[16:],p['dir'],'dt %.0f'%dt,'| '+' '.join('%s=%.2f'%(k[-26:],v) for k,v in pr.most_common(5)),'| '+' '.join('%s/%s=%.2f'%(k[0][1][-10:],k[2],v) for k,v in top))
