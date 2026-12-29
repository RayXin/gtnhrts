import { transform, vector } from '../blueprint.js'
import { add, category, check, get, location, turn, xyz } from './volume.js'
import { layout } from './layout.js'

export function revise(v,prior,{groups=[],move,drop=[]}) {
  const byId=new Map((prior??[]).map(g=>[g.id,g])), edited=new Set()
  function once(id) {
    check(typeof id==='string' && /^[a-zA-Z0-9_-]{1,48}$/.test(id) && !edited.has(id),'分组 id 重复或无效 '+id)
    edited.add(id)
  }
  for (const id of drop) {
    once(id)
    check(byId.delete(id),'未找到分组 '+id)
  }
  if (move) {
    const {id,by,world}=move
    once(id)
    check(byId.has(id) && !!by!==!!world,'move 需要已有 id 和 by 或 world 偏移')
    const g=byId.get(id), delta=by?vector(by):transform(vector(world),(4-turn(v))%4)
    byId.set(id,{...g,at:add(g.at??[0,0,0],delta)})
  }
  for (const g of groups) {
    once(g.id)
    byId.set(g.id,g)
  }
  return [...byId.values()]
}

const areas=new Set(['reserve','sketch','passage','keep'])
const facilities=new Set(['storage','device','door','field','crop','liquid'])
const same=(before,after)=>before && after && before.registryId===after.registryId &&
  (before.machineMeta??before.meta)===after.meta

function decide(v,list) {
  const p=list[0].p, code=get(v,p), before=v.palette[code], type=category(before)
  const keep=list.find(a=>a.role==='keep')
  const zone=list.find(a=>areas.has(a.role) && a.role!=='keep')
  const physical=list.filter(a=>!areas.has(a.role) && a.role!=='clear')
  // 路面替代整地的表层，净空可以让给后续建筑，预留通道不可以。
  const changes=physical.some(a=>a.role==='path')?physical.filter(a=>a.role!=='grade' && a.role!=='slope'):physical
  const clear=list.find(a=>a.role==='clear')
  const a=changes[0]??zone??clear??keep
  const {group,role,after}=a
  function result(status,reason) {
    return {p,group,role,status,reason,before,after,
      ...(list.length>1?{groups:[...new Set(list.map(c=>c.group))]}:{})}
  }
  if (!code) return result('unknown','unscanned')
  if (list.some(c=>c.role==='support')) return result('unknown','support')
  if (changes.length>1 || (zone && changes.length) || list.filter(c=>areas.has(c.role) && c.role!=='keep').length>1)
    return result('conflict','overlap')
  if (role==='keep') return result('keep')
  if (keep && (zone || !same(before,after) && (before || after))) return result('conflict','protected')
  if (zone && !before) return result('zone')
  if (zone && !clear) return facilities.has(type)?result('relocate',type):result('conflict','occupied')
  if (role==='build' && before?.registryId===after.registryId && before.machineMeta==null &&
      /gt\.blockmachines/i.test(before.registryId)) return result('review','configuration')
  if (same(before,after)) {
    if (after.facing || after.structure) return result('review','configuration')
    return result('reuse')
  }
  if (before) {
    if (facilities.has(type)) return result('relocate',type)
    if (role!=='remove' && (role==='build' && !clear || type==='built' && before.registryId!=='minecraft:cobblestone'
      || /blockores/i.test(before.registryId)))
      return result('conflict','occupied')
    if (before.registryId==='minecraft:bedrock') return result('conflict','occupied')
    return result(after && !zone?'replace':'remove')
  }
  if (after?.structure) return result('review','structure')
  return result(after?'place':'clear')
}

const inc=(o,k)=>{o[k]=(o[k]??0)+1}
const flags=new Set(['unknown','conflict','relocate','review'])
export function review(v,groups) {
  const {claims,extents,issues,lo,hi}=layout(v,groups)
  const cells=new Map(), counts={}, materials={}, batches=[], removals=[], replacements=[], alerts=[]
  const origin=xyz(v.origin)
  for (const [key,list] of claims) cells.set(key,decide(v,list))
  // 单独列出悬空的底座，不把支撑未知的机器或路面交给蓝图。
  for (const c of [...cells.values()].sort((a,b)=>a.p[1]-b.p[1])) {
    const {p,group,after,before,role}=c
    if ((role==='build' || role==='path') && c.status==='place') {
      const below=[p[0],p[1]-1,p[2]], other=cells.get(below.join())
      const base=get(v,below)
      if (!base || other?.status==='unknown') {
        c.status='unknown'
        c.reason='support'
        issues.push({group,kind:'support',at:below,surface:p})
      } else if (other && flags.has(other.status) || (other?.status==='remove' ||
          base===1 && !['place','replace'].includes(other?.status))) {
        issues.push({group,kind:'unsupported',at:below,surface:p})
        c.status='review'
        c.reason='unsupported'
      }
    }
    const {status,reason}=c
    inc(counts,status)
    if (flags.has(status)) alerts.push({status,reason,group,...(c.groups?{groups:c.groups}:{}),...location(v,p),before,after})
    if (status==='remove' || status==='replace') removals.push({group,...location(v,p),before})
    if (status==='place' || status==='replace') {
      inc(materials,after.registryId+'@'+after.meta)
      if (status==='replace') replacements.push({group,...location(v,p),before,after})
      else {
        if (!batches.length || batches.at(-1).parts.length===1024)
          batches.push({action:'plan',origin:v.origin,parts:[]})
        batches.at(-1).parts.push({from:p.map((n,i)=>n-origin[i]),...after})
      }
    }
  }
  return {lo,hi,extents,cells,counts,materials,batches,removals,replacements,alerts,issues}
}

export function compare(a,b) {
  const changed=[], keys=new Set([...a.cells.keys(),...b.cells.keys()])
  for (const key of keys) {
    const before=a.cells.get(key), after=b.cells.get(key)
    if (JSON.stringify(before)!==JSON.stringify(after)) changed.push((after??before).p)
  }
  const edits=[...new Set([...a.extents,...b.extents].map(e=>e.id))]
    .filter(id=>JSON.stringify(a.groups.find(g=>g.id===id))!==JSON.stringify(b.groups.find(g=>g.id===id)))
  const delta={}
  for (const k of new Set([...Object.keys(a.materials),...Object.keys(b.materials)])) {
    const n=(b.materials[k]??0)-(a.materials[k]??0)
    if (n) delta[k]=n
  }
  return {edits,changed:changed.length,delta,examples:changed.slice(0,6)}
}
