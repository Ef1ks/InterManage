"""Atrapa /api/collector do oglądania ekranów."""
import sys,struct,zlib,hashlib,datetime,unicodedata,urllib.parse,json
from http.server import ThreadingHTTPServer,BaseHTTPRequestHandler
N="itm8 ean name brand subfam sale promo pfrom pto preg stock rot case unit net cadp active cad supplier last eans multi deposit codes cadbuy sales deliv su lp".split()
def art(**k):
    d=dict(active="1",multi="0",subfam="010203",last="20261221"); d.update(k); return [d.get(x,"") for x in N]
T=datetime.date.today(); D=lambda n:(T+datetime.timedelta(n)).strftime("%Y%m%d")
A=[art(itm8="01234567",ean="5906660548089",name="KAWA ZIARNISTA BRAZIL SANTOS 250G",brand="VASPIATTA",sale="37.99",stock="14",rot="6.5",case="8",unit="g",net="250",cadp="36.99",cad="1",supplier="BAZA WROCŁAW",cadbuy="21.35",sales="2;0;1;3;2",deliv=D(-2)+";8;BAZA WROCŁAW|"+D(-9)+";16;BAZA WROCŁAW",su="szt",lp="21.35;"+D(-2)+";BAZA WROCŁAW",eans="5906660548010 5906660548027"),
 (["02000001"]+art(ean="5901359062013",name="PIWO TYSKIE 4X0.5L",brand="TYSKIE",sale="23.99",stock="42",rot="88",case="6",unit="L",net="2",multi="4",deposit="0;",codes="5901359062020;0.25;0.5;PUSZKA;PIWO TYSKIE 0.5L;szt;5.99;1",eans="5901359062020",lp="16.4;"+D(-5)+";BAZA",su="szt",subfam="140101",sales="12;9;15;20;31")[1:]),
 art(itm8="3",ean="59012344",name="NAPÓJ HERBACIANY FIFTEA CYTRYNA 0,5L",brand="FIFTEA",sale="2.99",promo="0.99",pfrom=D(-3),pto=D(7),preg="2.99",stock="-3",rot="120",case="12",unit="l",net="0.5",su="szt",sales="22;18;25;30;41",subfam="140201"),
 art(itm8="4",ean="5012345678902",name="JOGURT NATURALNY 400G",brand="PIĄTNICA",sale="5.99",stock="9",rot="14",case="6",unit="g",net="400",codes="5012345678919;0.5;;;JOGURT PRZECENA;szt;2.99;0.5|3012345678902;0.7;;;;szt;4.19;0.7",lp="3.4;"+D(-1)+";PIĄTNICA SA",su="szt",subfam="260101",sales="1;2;2;0;3"),
 art(itm8="5",ean="2412345000001",name="SER ŻÓŁTY GOUDA NA WAGĘ",brand="ŁOWICZ",sale="40.00",stock="6.35",rot="9.2",unit="A.Wa",net="1",su="kg",subfam="260202",sales="1.2;0.8;1.5;2;1.1"),
 art(itm8="6",ean="5900000000008",name="OLEJ KUJAWSKI Z PIERWSZEGO TŁOCZENIA RZEPAKOWY 1L BUTELKA PET",brand="KUJAWSKI",sale="1234.99",stock="0",active="0",unit="l",net="1",su="szt")]
for i in range(300): A.append(art(itm8=str(1000+i),ean=str(5907000000000+i),name=f"CZEKOLADA MLECZNA WZÓR {i}",brand="WEDEL",sale=f"{3+i%9}.49",stock=str(i%17),rot="3",unit="g",net="100",su="szt"))
MULT={"5901359062020":(1,4)}
def plain(t):
    t=t.replace("ł","l").replace("Ł","L"); t=unicodedata.normalize("NFD",t.upper()); return "".join(c if c.isalnum() and ord(c)<128 else " " for c in t if not unicodedata.combining(c))
def catalog():
    ver=hashlib.sha256(json.dumps(A).encode()).hexdigest()[:16]
    head=f"version={ver}\nstore=06713\nreport={T:%Y%m%d}0612\nsalesTo={D(-1)}\n".encode()
    rows=["\t".join(a).encode() for a in A]; search="".join(plain(a[2]+" "+a[3])+"\n" for a in A).encode("ascii")
    e=[]
    for i,a in enumerate(A):
        for c in {a[1],*a[20].split(),*[x.split(";")[0] for x in a[23].split("|") if x]}: e.append((int(c),i,*MULT.get(c,(1,1))))
    e.sort(); it=sorted((int(a[0]),i) for i,a in enumerate(A)); names="01\tArtykuły spożywcze\n0102\tKawa i herbata\n010203\tKawa ziarnista\n14\tNapoje\n26\tNabiał\n".encode()
    o=b"IMKATAL2"+struct.pack("<i",len(head))+head+struct.pack("<iiiii",len(rows),sum(map(len,rows)),len(search),len(e),len(names))
    at=0
    for r in rows: o+=struct.pack("<i",at); at+=len(r)
    o+=struct.pack("<i",at)+b"".join(rows)+search+b"".join(struct.pack("<q",x[0]) for x in e)
    for f in (1,2,3): o+=b"".join(struct.pack("<i",x[f]) for x in e)
    o+=b"".join(struct.pack("<q",x[0]) for x in it)+b"".join(struct.pack("<i",x[1]) for x in it)+names
    return ver,o
VER,CAT=catalog()
SHELF="\n".join(["D\t3","R\tN\t26\t3\t1",f"B\tb1\t4\t{D(4)}\t12\tO\tB\t0",f"B\tb2\t1234567\t{D(60)}\t8\tO\tB\t1","K\tk1\tR000001\tRegał A1\tAlejka 1\tRACK\t1\t1","K\tk2\tR000002\tPaleta promo\tWejście\tPALLET\t1\t1","S\ts1\tP000001\tk1\t1","S\ts2\tP000002\tk1\t2","S\ts3\tP000003\tk2\t1","P\ts1\t4\t5012345678902\tJOGURT NATURALNY 400G",f"O\tr1\tNabiał, sobota"])+"\n"
ROUND="\n".join([f"L\t1\tb1\t4\t5012345678902\tJOGURT NATURALNY 400G\tPIĄTNICA\tR\t{D(1)}\t12\t\tH\t5\tO\t2 szt.\ts1",f"L\t2\tb9\t1000\t5907000000000\tCZEKOLADA MLECZNA WZÓR 0\tWEDEL\tR\t{D(2)}\t4\t\tM\t1\tD\t1 szt.\ts2",f"L\t3\tb7\t1001\t5907000000001\tCZEKOLADA MLECZNA WZÓR 1\tWEDEL\tR\t{D(2)}\t2\t\tL\t1\tO\t9 szt.\ts3"])+"\n"
class H(BaseHTTPRequestHandler):
    def log_message(s,*a): pass
    def out(s,b,code=200,ct="text/plain; charset=UTF-8",**h):
        b=b if isinstance(b,bytes) else b.encode(); s.send_response(code); s.send_header("Content-Type",ct); s.send_header("Content-Length",str(len(b)))
        for k,v in h.items(): s.send_header(k.replace("_","-"),str(v))
        s.end_headers(); s.wfile.write(b)
    def go(s):
        body=s.rfile.read(int(s.headers.get("Content-Length") or 0)).decode(); f=dict(urllib.parse.parse_qsl(body,keep_blank_values=True)); p=s.path.split("?")[0].replace("/api/collector","")
        print(s.command,p,s.headers.get("X-Collector-Version"),json.dumps(f,ensure_ascii=False)[:600],flush=True)
        d=f"time={datetime.datetime.now():%Y%m%d%H%M%S}\nstore=06713\nstoreName=Intermarché Wzorowo\nname=Kolektor 1\n"
        if p=="/pair": return s.out(d+"key=imk_test\n") if f.get("code")=="12345678" else s.out(json.dumps({"detail":"Kod jest zły albo wygasł. Nowy kod jest w retilo: Kolektory, Urządzenia."}),403,"application/problem+json")
        if p=="/status": return s.out(d+f"catalog={VER}\nprinters=p1\nnight=\ninventory=48 Zimowa\nshelf=1\nshelfv=s1\ncheck=30\ntstores=t1\n")
        if p=="/transfer-stores": return s.out(d+"tstores=t1\ncount=2\nstore.1.number=09575\nstore.1.name=Zielona Góra\nstore.2.number=10024\nstore.2.name=Nowa Sól\n")
        if p=="/printers": return s.out(d+"printers=p1\ncount=2\nprinter.1.mac=AC3FA4000001\nprinter.1.name=Zebra biuro\nprinter.1.model=QLn220\nprinter.1.pin=\nprinter.2.mac=AC3FA4000002\nprinter.2.name=Zebra nabiał\nprinter.2.model=ZQ520\nprinter.2.pin=\n")
        if p=="/catalog": return s.out(zlib.compress(CAT),ct="application/octet-stream",X_Catalog_Version=VER,X_Catalog_Size=len(CAT),X_Catalog_Sha256=hashlib.sha256(CAT).hexdigest())
        if p=="/lists": return s.out(d+("output=ok\n" if f.get("output") else "")+("macro=ok\n" if f.get("print") else ""))
        if p=="/promotions": return s.out(d+("macro=komputer sklepu nie odpowiada.\n" if f.get("macro")=="1" else "macro=\n"))
        if p=="/shelf/data": return s.out(SHELF,X_Shelf_Version="s1")
        if p.startswith("/shelf/rounds/") and s.command=="GET": return s.out(ROUND)
        if p.startswith("/shelf"): return s.out("ok=1\naccepted=1\nskipped=0\n")
        return s.out(d)
    do_GET=do_POST=go
ThreadingHTTPServer(("127.0.0.1",8099),H).serve_forever()
