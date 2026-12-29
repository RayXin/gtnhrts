import { expand, transform, vector } from '../blueprint.js'
import { absolute, add, block, category, check, get, integer, max, min, pos, turn, volume, xyz } from './volume.js'

const limit=250_000
const fields={
  grade:['size','outline','top','fill','slope','clearance','support','depth'],
  path:['size','points','width','block','clearance'],
  build:['parts'],
  remove:['size','outline'],
  keep:['size','outline'],
  reserve:['size','outline'],
  sketch:['size','parts','outline'],
}

function pair(value) {
  check(Array.isArray(value) && value.length===2 && value.every(Number.isSafeInteger),'平面坐标需要 [x,z]')
  return value
}

function rectangle(g) {
  const [w,h,d]=vector(g.size)
  check(w>0 && d>0 && h>0 && w*h*d<=limit,'size 需要正整数，单组最多 '+limit+' 格')
  if (['grade','path'].includes(g.kind)) check(h===1,'整地或路面 size 中的高度应为 1')
  const cells=[]
  for (let x=0;x<w;x++) for (let z=0;z<d;z++) cells.push([x,z])
  return {cells,h}
}

// 轮廓顶点在方格边界上，使用格心和奇偶规则填充。
function polygon(points) {
  check(Array.isArray(points) && points.length>=3 && points.length<=256,'outline 需要 3..256 个顶点')
  const lo=points.map(pair).reduce(min), hi=points.reduce(max)
  check((hi[0]-lo[0])*(hi[1]-lo[1])<=limit,'轮廓过大')
  const cells=[]
  for (let z=lo[1];z<hi[1];z++) {
    const cuts=[]
    for (let i=0;i<points.length;i++) {
      const [x1,z1]=points[i], [x2,z2]=points.at(i-1)
      if ((z1>z)!==(z2>z)) cuts.push(x1+(x2-x1)*(z+0.5-z1)/(z2-z1))
    }
    cuts.sort((a,b)=>a-b)
    for (let i=0;i<cuts.length;i+=2) for (let x=Math.ceil(cuts[i]-0.5);x+0.5<cuts[i+1];x++) cells.push([x,z])
  }
  check(cells.length,'轮廓没有覆盖方块')
  return {cells,h:1}
}

function road(points,width=1) {
  integer(width,1,64,'width')
  check(Array.isArray(points) && points.length>=2 && points.length<=256,'points 需要 2..256 个拐点')
  const cells=new Map()
  for (let k=1;k<points.length;k++) {
    const [x,z]=pair(points[k-1]), [u,v]=pair(points[k])
    check(x===u || z===v,'道路拐点之间应沿一个轴')
    for (let i=Math.min(x,u);i<Math.max(x,u)+width;i++) for (let j=Math.min(z,v);j<Math.max(z,v)+width;j++) {
      cells.set(i+','+j,[i,j])
      check(cells.size<=limit,'道路过长')
    }
  }
  return {cells:[...cells.values()],h:1}
}

function terrainBlock(value) {
  if (typeof value==='string') return block({registryId:value,meta:0})
  check(value && Object.keys(value).every(k=>['registryId','meta'].includes(k)),'请指定材料注册名和 meta')
  return block({meta:0,...value})
}

const neighbors=[[1,0],[-1,0],[0,1],[0,-1]]
function apron(v,put,cells,slope) {
  const distances=new Map(cells.map(p=>[p.join(),{point:p,d:0}]))
  if (!slope) return [...distances.values()]
  const width=integer(slope.width,1,32,'slope.width')
  const shoulder=integer(slope.shoulder??0,0,width,'slope.shoulder')
  check(Number.isFinite(slope.drop) && slope.drop>0 && slope.drop<=16,'slope.drop 需要每横移一格下降的高度')
  const boundary=cells.filter(([x,z])=>neighbors.some(([i,j])=>!distances.has([x+i,z+j].join())))
  for (const [x,z] of boundary) for (let i=-width;i<=width;i++) for (let j=-width;j<=width;j++) {
    const d=Math.hypot(i,j)
    if (d>width) continue
    const point=[x+i,z+j], key=point.join()
    if ((distances.get(key)?.d??Infinity)>d) distances.set(key,{point,d})
  }
  // 收边遇到已有山脊即止，避免隔着山脊在背面单独起一片填方。
  const connected=[]
  for (const item of [...distances.values()].sort((a,b)=>a.d-b.d)) {
    const {point:[x,z],d}=item
    item.y=d?-Math.max(1,Math.round(Math.min(d,shoulder)+Math.max(0,d-shoulder)*slope.drop)):0
    if (d && (!neighbors.some(([i,j])=>distances.get([x+i,z+j].join())?.connected) ||
        solid(v.palette[get(v,put.point(x,item.y,z))]))) continue
    item.connected=true
    connected.push(item)
  }
  return connected
}

export const solid = b => category(b)==='ground' || b?.registryId==='minecraft:cobblestone'

// 从标高一直查到连续支撑。遇到空洞重新累计，下方没测到就隔离整柱。
function grade(v,g,cells,put,issues) {
  const top=terrainBlock(g.top), fill=terrainBlock(g.fill)
  const outer=g.slope?.top?terrainBlock(g.slope.top):top
  const support=integer(g.support??3,1,255,'support')
  const depth=integer(g.depth??1,1,255,'depth')
  const clearance=integer(g.clearance??3,0,64,'clearance')
  for (const {point:[x,z],d,y=0} of apron(v,put,cells,g.slope)) {
    const surface=d && d>(g.slope.shoulder??0)?outer:top
    const first=put.point(x,y,z)
    const column=[]
    let run=0, seenGround=false, missing, cavity
    for (let j=0;j<256;j++) {
      const p=[first[0],first[1]-j,first[2]]
      const code=get(v,p), b=v.palette[code]
      if (!code || p[1]<1) { missing=p; break }
      if (solid(b)) {
        run++
        seenGround=true
      } else {
        if (seenGround && code===1) cavity??=p
        run=0
      }
      if (!j || !solid(b)) column.push([p,j?fill:surface])
      if (run>=support && j>=depth) break
    }
    if (cavity) issues.push({group:g.id,kind:'cavity',at:cavity})
    if (missing) {
      issues.push({group:g.id,kind:'support',at:missing,surface:first})
      put(first,surface,'support')
      continue
    }
    for (const [p,b] of column) put(p,b,d?'slope':'grade')
    for (let j=1;j<=clearance;j++) {
      const p=put.point(x,y+j,z), c=get(v,p)
      if (!d || (c>1 && ['tree','plant'].includes(category(v.palette[c])))) put(p,null,'clear')
    }
  }
}

export function layout(v,groups) {
  const claims=new Map(), issues=[], extents=[]
  let lo=v.lo, hi=v.hi
  for (const g of groups) {
    check(Object.hasOwn(fields,g.kind),'未知分组类型 '+g.kind)
    for (const key of Object.keys(g))
      check(['id','name','kind','rotate','mirror','copies','step','at',...fields[g.kind]].includes(key),'未知分组字段 '+key)
    check(typeof g.name==='string' && g.name.trim() && g.name.length<=64,'请填写 1..64 字分组名称')
    const origin=absolute(v,g.at??[0,0,0])
    const rotation=g.rotate??0
    check([0,90,180,270].includes(rotation) && [undefined,'x','z'].includes(g.mirror),'请检查 rotate、mirror')
    const rotate=(turn(v)*90+rotation)%360
    const copies=integer(g.copies??1,1,limit,'copies')
    const step=copies>1?vector(g.step):[0,0,0]
    const extent={id:g.id,name:g.name,kind:g.kind,at:origin}
    if (g.kind==='grade') extent.support=g.support??3
    extents.push(extent)
    function put(p,after,role=g.kind) {
      check(p[1]>=1 && p[1]<=254,'规划超出允许高度 1..254，位置 '+p)
      const key=p.join()
      const list=claims.get(key)??[]
      if (list.some(a=>a.group===g.id && a.role===role && JSON.stringify(a.after)===JSON.stringify(after))) return
      list.push({group:g.id,role,after,p})
      claims.set(key,list)
      check(claims.size<=limit,'规划超过 '+limit+' 格，请缩小范围')
      extent.lo=extent.lo?min(extent.lo,p):p
      extent.hi=extent.hi?max(extent.hi,p):p
      lo=min(lo,p)
      hi=max(hi,p)
    }
    check([g.size,g.outline,g.parts,g.points].filter(Boolean).length===1,'每组指定一种形状，使用 size、outline、parts 或 points')
    if (g.parts) {
      const {blocks}=expand({...g,origin:pos(origin),rotate},limit)
      for (const {pos:p,...b} of blocks) {
        block(b)
        put(xyz(p),b)
      }
      continue
    }
    const {cells,h}=g.outline?polygon(g.outline):g.points?road(g.points,g.width):rectangle(g)
    check(cells.length*h*copies<=limit,'复制范围过大')
    const path=g.kind==='path'?terrainBlock(g.block):null
    const clearance=path?integer(g.clearance??2,1,64,'clearance'):0
    for (let n=0;n<copies;n++) {
      put.point=(x,y,z)=>add(origin,transform([x+n*step[0],y+n*step[1],z+n*step[2]],rotate/90,g.mirror))
      if (g.kind==='grade') grade(v,g,cells,put,issues)
      else for (const [x,z] of cells) {
        for (let y=0;y<h;y++) put(put.point(x,y,z),path)
        for (let y=1;y<=clearance;y++) put(put.point(x,y,z),null,'passage')
      }
    }
  }
  volume({lo,hi})
  return {claims,issues,extents,lo,hi}
}
