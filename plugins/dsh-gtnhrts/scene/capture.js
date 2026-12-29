import { block, bounds, check, create, each, get, index, integer, pos, recorder, size, volume, xyz } from './volume.js'

const chunk = ([x,,z]) => Math.floor(x/16)+','+Math.floor(z/16)
const middle = ({lo,hi}) => lo.map((n,i)=>Math.floor((n+hi[i])/2))

// 用小长方体分摊请求。只采纳内接范围，球外和跨层多读的部分不推断为空气。
function* tiles(area,map) {
  const {lo,hi}=area, center=middle(area)
  const span=hi.map((n,i)=>n-center[i])
  const radius=Math.max(1,map?Math.max(span[0],span[2]):Math.ceil(Math.hypot(...span)))
  if (map ? radius<=32 && !span[1] : radius<=12) {
    yield {lo,hi,center,radius}
    return
  }
  const axis=map && span[1]?1:span.indexOf(Math.max(...span))
  const left=[...hi], right=[...lo]
  left[axis]=center[axis]
  right[axis]=center[axis]+1
  yield* tiles({lo,hi:left},map)
  yield* tiles({lo:right,hi},map)
}

async function pages(read,name,args,tile,dimension) {
  let total, offset=0, grid
  const rows=new Map()
  do {
    const r=await read(name,{...args,offset,limit:64})
    if (!r) return null
    if (r.dimension!=null) check(r.dimension===dimension,'采集时维度改变，未合并')
    if (!Array.isArray(r.rows) || !Number.isInteger(r.total) || r.total<0 ||
        (total!=null && total!==r.total) || r.rows.length!==Math.min(64,r.total-offset)) return null
    total=r.total
    if (name==='map_area') {
      check(r.dimension===dimension && r.plane==='xz' && xyz(r.center).join()===tile.center.join() &&
        r.right==='+x' && r.down==='+z','地图坐标或维度不符，未合并')
      if (!grid) grid={grid:r.grid,legend:r.legend}
      else if (JSON.stringify(grid)!==JSON.stringify({grid:r.grid,legend:r.legend})) return null
    }
    for (const row of r.rows) {
      const p=xyz(row.pos), delta=p.map((n,i)=>n-tile.center[i])
      if (rows.has(p.join()) || (grid?delta[1]!==0 || Math.max(...delta.map(Math.abs))>tile.radius:
          delta.reduce((s,n)=>s+n*n,0)>tile.radius**2)) return null
      rows.set(p.join(),block(row))
    }
    offset+=r.rows.length
    if ((offset<total && r.nextOffset!==offset) || (offset===total && r.nextOffset!=null)) return null
  } while (offset<total)
  if (!grid) return p=>rows.get(p.join())??null
  const w=tile.radius*2+1
  if (grid.grid?.length!==w || !grid.grid.every(s=>typeof s==='string' && s.length===w)) return null
  return p=>{
    const symbol=grid.grid[p[2]-tile.center[2]+tile.radius][p[0]-tile.center[0]+tile.radius]
    const detail=rows.get(p.join())
    if (symbol==='?' || symbol==='.') {
      check(!detail,'图例与设备记录不一致')
      return symbol==='?'?undefined:null
    }
    const value=grid.legend?.[symbol]
    check(typeof value==='string' && /@\d+$/.test(value),'地图缺少方块图例')
    if (detail) {
      check(detail.registryId+'@'+(detail.machineMeta??detail.meta)===value,'地图与设备型号不一致')
      return detail
    }
    const registryId=value.slice(0,value.lastIndexOf('@'))
    // GT 图例里的数字可能是机器型号，缺设备明细时不能用它填世界 meta。
    if (/^gregtech:gt\.blockmachines$/i.test(registryId)) return undefined
    return block({registryId,meta:Number(value.slice(value.lastIndexOf('@')+1))})
  }
}

export async function capture(game,{anchor='player',pos:at,facing,from=[-3,-2,-3],to=[3,3,3],budget=128},previous) {
  integer(budget,5,4096,'budget')
  check(!previous || (!at && (!facing || facing===previous.facing) && anchor==='player'),'补扫沿用原点和朝向，只指定 from、to')
  check(!at || anchor==='player','pos 和准星不能同时指定')
  await game.connect()
  const catalog=await game.catalog()
  const can=name=>catalog.get(name)?.via==='gtnh_query'
  check(can('check_chunks') && can('observe'),'本机工具缺少只读 check_chunks 或 observe')
  const map=can('map_area'), method=map?'map_area':'observe'
  let requests=0, incomplete=0, skipped=0
  async function query(name,args,partial=false) {
    requests++
    const result=await game.query(name,args)
    if (partial && !result.ok) return null
    check(result.ok,'无法读取 '+name+'，请检查游戏和取景范围。'+(result.error??''))
    return result
  }
  const start=await query('observe',{view:'target'})
  const {dimension}=start
  check(!previous || previous.dimension===dimension,'维度与快照不一致，未合并')
  const origin=previous?.origin??at??(anchor==='target'?start.target?.pos:start.feet)
  check(origin,'请对准一个方块或指定 pos')
  const frame={dimension,origin:pos(xyz(origin)),facing:facing??previous?.facing??'NORTH'}
  volume({lo:xyz(origin),hi:xyz(origin)})
  const area=bounds(frame,from,to)
  volume(area)
  const v=create(frame,area,previous), record=recorder(v)
  const points=[]
  for (let x=area.lo[0];x<=area.hi[0];x=(Math.floor(x/16)+1)*16)
    for (let z=area.lo[2];z<=area.hi[2];z=(Math.floor(z/16)+1)*16) points.push({x,y:origin.y,z})
  check(points.length<=1024,'区块过多，请缩小范围')
  async function chunks() {
    const r=await query('check_chunks',{points})
    check(r.dimension===dimension && r.chunks,'无法确认区块或维度改变，未合并')
    return r.chunks
  }
  const before=await chunks()
  const read=(name,args)=>requests<budget-2?query(name,args,args.offset>0):null
  for (const tile of tiles(area,map)) {
    let needed=false
    each(tile,p=>{if (before[chunk(p)]===true && !get(v,p)) needed=true})
    if (!needed) { skipped++; continue }
    if (requests>=budget-2) { incomplete++; break }
    const args={pos:pos(tile.center),radius:tile.radius,...(map?{plane:'xz',detail:true}:{view:'blocks'})}
    const lookup=await pages(read,method,args,tile,dimension)
    if (!lookup) { incomplete++; continue }
    each(tile,p=>{
      if (before[chunk(p)]!==true) return
      const b=lookup(p)
      if (b===undefined) v.cells[index(v,p)]=0
      else record(p,b)
    })
  }
  const after=await chunks()
  const end=await query('observe',{view:'target'})
  check(end.dimension===dimension,'维度改变，未合并')
  check(map || xyz(start.feet).join()===xyz(end.feet).join(),'分页期间玩家移动，排序会变化，请站定后重采')
  let unknown=0
  const unloaded=new Set()
  each(area,p=>{
    const c=chunk(p)
    if (before[c]!==true || after[c]!==true) {
      v.cells[index(v,p)]=0
      unloaded.add(c)
    }
    if (!get(v,p)) unknown++
  })
  const capture={method,requests,skipped,incomplete,unloaded:[...unloaded],unknown,...area,size:size(area.lo,area.hi)}
  return {v,capture}
}
