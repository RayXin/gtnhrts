import { directions, transform, vector } from '../blueprint.js'

export function check(condition,message) {
  if (!condition) throw new Error(message)
}

export function integer(v,min,max,key) {
  check(Number.isSafeInteger(v) && v>=min && v<=max,key+' 取 '+min+'..'+max)
  return v
}

export function xyz(p) {
  return vector([p?.x,p?.y,p?.z])
}
export const pos = ([x,y,z]) => ({x,y,z})
export const add = (a,b) => a.map((n,i)=>n+b[i])
export const min = (a,b) => a.map((n,i)=>Math.min(n,b[i]))
export const max = (a,b) => a.map((n,i)=>Math.max(n,b[i]))
export const size = (lo,hi) => hi.map((n,i)=>n-lo[i]+1)
export const inside = ({lo,hi},p) => p.every((n,i)=>n>=lo[i] && n<=hi[i])
export const turn = v => directions.indexOf(v.facing)
export const absolute = (v,p) => add(xyz(v.origin),transform(vector(p),turn(v)))
export function relative(v,p) {
  const origin=xyz(v.origin)
  return transform(p.map((n,i)=>n-origin[i]),(4-turn(v))%4)
}
export const location = (v,p) => ({pos:pos(p),local:relative(v,p)})

export function bounds(v,from,to) {
  const a=absolute(v,from), b=absolute(v,to)
  return {lo:min(a,b),hi:max(a,b)}
}

export function volume({lo,hi}) {
  const [w,h,d]=size(vector(lo),vector(hi))
  check(w>0 && h>0 && d>0 && w*h*d<=2_000_000 && w<=512 && d<=512 &&
    lo[1]>=0 && hi[1]<=255 && [lo,hi].every(([x,,z])=>Math.abs(x)<=3e7 && Math.abs(z)<=3e7),
    '范围应在世界内，水平每边最多 512 格，总计最多 200 万格')
  return w*h*d
}

export function each({lo,hi},visit) {
  for (let y=lo[1];y<=hi[1];y++) for (let z=lo[2];z<=hi[2];z++)
    for (let x=lo[0];x<=hi[0];x++) visit([x,y,z])
}

export function index({lo,hi},[x,y,z]) {
  return x-lo[0]+(hi[0]-lo[0]+1)*(z-lo[2]+(hi[2]-lo[2]+1)*(y-lo[1]))
}

// 0 未测，1 已确认的空气。机器型号和世界方块状态分开保存。
export const get = (v,p) => inside(v,p) ? v.cells[index(v,p)] : 0
export function block({registryId,meta,machineMeta,station}) {
  check(typeof registryId==='string' && registryId.includes(':') && registryId!=='minecraft:air','方块注册名无效')
  integer(meta,0,32767,'meta')
  const result={registryId,meta}
  if (machineMeta!=null) result.machineMeta=integer(machineMeta,0,32767,'machineMeta')
  if (typeof station==='string' && station) result.station=station
  return result
}

export function create(frame,range,previous) {
  const {dimension,origin,facing}=frame
  check(Number.isInteger(dimension) && turn(frame)>=0,'需要维度和 NORTH/EAST/SOUTH/WEST 朝向')
  xyz(origin)
  const lo=previous?min(range.lo,previous.lo):range.lo
  const hi=previous?max(range.hi,previous.hi):range.hi
  const cells=new Array(volume({lo,hi})).fill(0)
  const palette=previous?[...previous.palette]:[null,null]
  const v={dimension,origin,facing,lo,hi,palette,cells}
  if (previous) each(previous,p=>{cells[index(v,p)]=previous.cells[index(previous,p)]})
  return v
}

export function recorder(v) {
  const codes=new Map(v.palette.map((b,i)=>[JSON.stringify(b),i]))
  return (p,b)=>{
    const key=JSON.stringify(b)
    if (!codes.has(key)) codes.set(key,v.palette.push(b)-1)
    const i=index(v,p), code=codes.get(key)
    check(!v.cells[i] || v.cells[i]===code,'现场变化 '+p+'，请重新采集，未合并')
    v.cells[i]=code
  }
}

export function category(b) {
  if (!b) return 'air'
  const id=b.registryId.toLowerCase().split(':').at(-1)
  if (b.machineMeta!=null || b.station || /machine|furnace|smeltery|cable|pipe|conduit|tank|controller|boiler|device|station|oven|trap$/.test(id)) return 'device'
  if (/chest$|drawer|cabinet|barrel|hopper|storage/.test(id)) return 'storage'
  if (/door|gate/.test(id)) return 'door'
  if (/farmland/.test(id)) return 'field'
  if (/crop|wheat|potato|carrot|stem|garden|reeds|cocoa|pumpkin|melon/.test(id)) return 'crop'
  if (/^(stone|dirt|grass|gravel|sand|snow|sandstone|clay|(stained_)?hardened_clay|netherrack|end_stone|grass_path|bedrock|(?:gt\.)?blockores\d*)$/.test(id)) return 'ground'
  if (/leaves|log|sapling|rubwood|paperbark/.test(id)) return 'tree'
  if (/tallgrass|foliage|flower|mushroom|double_plant|vine|snow_layer/.test(id)) return 'plant'
  if (/^(flowing_)?(water|lava)$/.test(id)) return 'liquid'
  return 'built'
}

export function inspect(v,{from,to,find='',limit=8,offset=0,columns=false}) {
  const area=from||to?bounds(v,from,to??from):v
  volume(area)
  integer(limit,1,64,'limit')
  integer(offset,0,2_000_000,'offset')
  const landmarks={}, holes=[], hits=[], obstacles=[], levels={}, rows=[]
  const types=v.palette.map(category), keyword=find.toLowerCase()
  let known=0, air=0, total=0, n=0, obstructed=0, missingRange
  for (let z=area.lo[2];z<=area.hi[2];z++) for (let x=area.lo[0];x<=area.hi[0];x++) {
    let ground=null, headroom=0, missing=0, stop=null
    for (let y=area.lo[1];y<=area.hi[1];y++) {
      const p=[x,y,z], c=get(v,p), b=v.palette[c], type=types[c]
      if (c) known++
      if (c===1) air++
      if (!c) {
        missing++
        missingRange=missingRange?{lo:min(missingRange.lo,p),hi:max(missingRange.hi,p)}:{lo:p,hi:p}
        if (holes.length<limit) holes.push(location(v,p))
      }
      if (type==='ground' || type==='field' || /:(cobblestone|stonebrick|planks|.*_floor)$/.test(b?.registryId)) {
        ground=y
        headroom=0
        stop=null
      } else if (ground!=null && !stop) {
        if (c===1) headroom++
        else stop=c?b.registryId:'?'
      }
      if (!b) continue
      if (type!=='ground' && type!=='plant') {
        const row=landmarks[type]??={count:0,lo:p,hi:p,first:location(v,p)}
        row.count++
        row.lo=min(row.lo,p)
        row.hi=max(row.hi,p)
        if (type!=='field') {
          obstructed++
          if (obstacles.length<limit) obstacles.push({...location(v,p),...b})
        }
      }
      if (keyword && (type+' '+b.registryId+' '+(b.station??'')).toLowerCase().includes(keyword)) {
        if (total++>=offset && hits.length<limit) hits.push({...location(v,p),...b})
      }
    }
    levels[ground??'?']=(levels[ground??'?']??0)+1
    if (columns && n++>=offset && rows.length<limit)
      rows.push({...location(v,[x,ground??area.lo[1],z]),ground,headroom,stop,missing})
  }
  const heights=Object.keys(levels).filter(y=>y!=='?').map(Number)
  const ground=heights.length?{min:Math.min(...heights),max:Math.max(...heights),missing:levels['?']??0}:null
  return {ok:true,dimension:v.dimension,origin:v.origin,facing:v.facing,lo:area.lo,hi:area.hi,
    size:size(area.lo,area.hi),known,air,occupied:known-air,free:air===volume(area),unknown:volume(area)-known,
    ...(missingRange?{missingRange,holes}:{}),ground,landmarks,obstructed,obstacles,
    ...(keyword?{total,hits}:{}),...(columns?{columns:rows}:{}),
    ...(Math.max(total,n)>offset+limit?{nextOffset:offset+limit}:{})}
}
