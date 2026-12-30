import struct,collections
p='chdman'; d=bytearray(open(p,'rb').read())
w=list(struct.unpack('<%dI'%(len(d)//4),d[:len(d)//4*4]))
bad={99:'set_robust_list',293:'rseq',435:'clone3'}; done=collections.Counter(); unknown=0
for i,x in enumerate(w):
    if x!=0xD4000001: continue
    for j in range(i-1,max(0,i-24),-1):
        y=w[j]
        if (y&0xFFE0001F) in (0xD2800008,0x52800008):
            n=(y>>5)&0xFFFF
            if n in bad:
                struct.pack_into('<I',d,i*4,0x928004A0); done[bad[n]]+=1   # x0 = -ENOSYS
            break
    else: unknown+=1
open(p,'wb').write(d); print(dict(done),'svc sem número fixo:',unknown)
