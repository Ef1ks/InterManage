import re,glob,sys
base='frontend/node_modules/lucide-react/dist/esm/icons/'
names={'Scan':'scan-barcode','Lists':'clipboard-list','Promo':'badge-percent','Tag':'tag','Sticker':'sticker','Calendar':'calendar-clock','Settings':'settings','Back':'arrow-left','Search':'search','Close':'x','Plus':'plus','Minus':'minus','Send':'send','Trash':'trash','Undo':'undo-2','Printer':'printer','Check':'check','Warning':'triangle-alert','Info':'info','Edit':'pencil','Refresh':'refresh-cw','Camera':'camera','Chevron':'chevron-right','Down':'chevron-down','Download':'download','Up':'arrow-up','DownArrow':'arrow-down','Left':'arrow-left','Right':'arrow-right','Backspace':'delete','Cloud':'cloud-upload','Offline':'wifi-off','Shelf':'layout-list','Truck':'truck','More':'ellipsis-vertical','Flash':'flashlight','Box':'package','Keyboard':'keyboard'}
def circle(cx,cy,r): return f"M{cx-r:g} {cy:g}a{r:g} {r:g} 0 1 0 {2*r:g} 0a{r:g} {r:g} 0 1 0 {-2*r:g} 0"
NUM=r'-?(?:\d*\.\d+|\d+)'
def absolute(p):
    if p[0]!='m': return p
    m=re.match(r'm\s*('+NUM+r')[\s,]*('+NUM+r')\s*(.*)$',p,re.S); rest=m.group(3)
    return f"M{m.group(1)} {m.group(2)}"+(('l' if rest and (rest[0].isdigit() or rest[0] in '-.') else '')+rest)
out=[]
for k,n in names.items():
    f=glob.glob(base+n+'.mjs') or glob.glob(base+n+'.js')
    s=open(f[0],encoding='utf-8').read(); s=s[s.index('node:'):] if 'node:' in s else s
    ps=[]
    for t,a in re.findall(r'\[\s*"(\w+)",\s*\{(.*?)\}\s*\]',s,re.S):
        g=dict(re.findall(r'(\w+): "([^"]*)"',a)); fl=lambda q,d=0: float(g.get(q,d))
        if t=='path': ps.append(g['d'])
        elif t=='circle': ps.append(circle(fl('cx'),fl('cy'),fl('r')))
        elif t=='line': ps.append(f"M{g['x1']} {g['y1']}L{g['x2']} {g['y2']}")
        elif t in('polyline','polygon'): ps.append('M'+g['points']+('z' if t=='polygon' else ''))
        elif t=='rect':
            x,y,w,h=fl('x'),fl('y'),fl('width'),fl('height'); r=fl('rx',g.get('ry',0))
            ps.append(f"M{x+r:g} {y:g}h{w-2*r:g}a{r:g} {r:g} 0 0 1 {r:g} {r:g}v{h-2*r:g}a{r:g} {r:g} 0 0 1 {-r:g} {r:g}h{2*r-w:g}a{r:g} {r:g} 0 0 1 {-r:g} {-r:g}v{2*r-h:g}a{r:g} {r:g} 0 0 1 {r:g} {-r:g}z")
        else: sys.exit(n+t)
    d=''.join(absolute(p) for p in ps)
    d=re.sub(r'(a[\d.]+ [\d.]+ [\d.]+ )([01])([01])',r'\1\2 \3 ',d)
    chunks=[d[i:i+96] for i in range(0,len(d),96)]
    out.append(f"    val {k} by icon(\n        "+" +\n            ".join(f'"{c}"' for c in chunks)+",\n    )")
head='''package app.retilo.collector.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** Ikony Lucide (ISC), te same co na stronie retilo; kreska 2 w polu 24. */
object Icons {
'''
tail='''

    private fun icon(path: String) = lazy(LazyThreadSafetyMode.NONE) {
        ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
            .addPath(
                addPathNodes(path), stroke = SolidColor(Color.Black), strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ).build()
    }
}
'''
open('collector-android/app/src/main/java/app/retilo/collector/ui/Icons.kt','w',encoding='utf-8',newline='\n').write(head+"\n".join(out)+tail)
