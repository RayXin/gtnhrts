import { setTimeout as sleep } from 'node:timers/promises'
import { deadline } from './game.js'

function whole(n, min = 0) {
  if (!Number.isSafeInteger(n) || n < min) throw new Error('数量、容量和频道数需要使用有效整数。')
  return n
}

// 供给先消耗库存。多产出的中间件和容器只在该批全部投入之后才可回用。
export function dependencies(orders, patterns, stock = {}) {
  const balance = new Map(Object.entries(stock).map(([k,n]) => [k, whole(n)]))
  const missing = new Map(), cycles = [], steps = [], alternatives = {}
  const path = []
  let nodes = 0
  const add = (k,n) => balance.set(k,whole((balance.get(k) ?? 0) + n))
  function need(id, n) {
    if (!id || typeof id !== 'string' || ++nodes > 4096 || path.length > 96) throw new Error('请按几个中间件分开检查这张合成单。')
    const take = Math.min(whole(n,1), balance.get(id) ?? 0)
    add(id,-take)
    n -= take
    if (!n) return
    if (path.includes(id)) {
      cycles.push([...path.slice(path.indexOf(id)), id])
      return
    }
    const matches = patterns.filter(p => Object.hasOwn(p.outputs,id) && p.outputs[id] > 0)
    if (matches.length !== 1) {
      if (matches.length) alternatives[id] = matches
      else missing.set(id,whole((missing.get(id) ?? 0)+n))
      return
    }
    const p = matches[0]
    const runs = Math.ceil(n / whole(p.outputs[id],1))
    path.push(id)
    for (const [key,q] of Object.entries(p.inputs)) need(key,whole(q,1)*runs)
    path.pop()
    steps.push({ product:id, runs, machine:p.machine ?? null, checkReturn:p.returnsToNetwork !== true })
    for (const [key,q] of Object.entries(p.outputs)) add(key,whole(q,1)*runs)
    add(id,-n)
  }
  for (const { goods, count } of orders) need(goods,count)
  return { steps, missingOrUnpatterned:Object.fromEntries(missing), cycles, alternatives,
    spare:Object.fromEntries([...balance].filter(([,n]) => n>0)) }
}

export function allocateCPUs(orders, cpus, keepOne) {
  const available = cpus.filter(c => !c.busy && !c.suspended && c.mode !== 'ONLY_NONPLAYER')
    .sort((a,b) => a.bytes-b.bytes || b.coprocessors-a.coprocessors)
  const reserve = keepOne && available.length ? available[0] : null
  const jobs = [...orders].sort((a,b) => Number(!!b.urgent)-Number(!!a.urgent) || b.bytes-a.bytes)
  const assignments = jobs.map(job => {
    if (!Number.isSafeInteger(job.bytes) || job.bytes < 1) return { job, reason:'等待合成确认窗口给出实际字节数' }
    const i = available.findIndex(c => (c!==reserve || job.urgent) && c.bytes>=job.bytes)
    if (i<0) return { job, reason:'剩余 CPU 存储不足、忙碌或预留给急单' }
    return { job, cpu: available.splice(i,1)[0].id }
  })
  return { assignments, reserved:available.includes(reserve)?reserve?.id:null }
}

// 只沿两端都报告已连接的线缆归组。无线桥和未加载部分可能把多个可见段连在一起。
function cableSegments(rows) {
  const posKey = p => [p.x,p.y,p.z].join(',')
  const cables = new Map(rows.filter(r=>r.cable).map(r=>[posKey(r.pos),r]))
  const steps = { NORTH:[0,0,-1,'SOUTH'], SOUTH:[0,0,1,'NORTH'], EAST:[1,0,0,'WEST'],
    WEST:[-1,0,0,'EAST'], UP:[0,1,0,'DOWN'], DOWN:[0,-1,0,'UP'] }
  const segments = new Map()
  for (const start of [...cables.keys()].sort()) {
    const node=cables.get(start)
    if (segments.has(node)) continue
    const queue=[node]
    segments.set(node,start)
    for (const n of queue) {
      for (const [face,load] of Object.entries(n.cable.faces)) {
        if (!load.connected || !steps[face]) continue
        const [x,y,z,other]=steps[face]
        const neighbor=cables.get([n.pos.x+x,n.pos.y+y,n.pos.z+z].join(','))
        if (neighbor?.cable.faces[other]?.connected && !segments.has(neighbor)) {
          segments.set(neighbor,start)
          queue.push(neighbor)
        }
      }
    }
  }
  return segments
}

export function channels(rows, endpoints=[], branches = []) {
  const segments=cableSegments(rows)
  const unknown = [], congested = [], offline = []
  const tunnels = new Map()
  for (const node of rows) {
    const cable = node.cable
    if (cable) for (const [face,load] of Object.entries(cable.faces)) {
      if (load.max >= cable.capacity) congested.push({ pos:node.pos, face, ...load, capacity:cable.capacity, confirmed:load.min>=cable.capacity })
    }
    for (const p of node.parts ?? []) {
      if (p.online === false) offline.push({ pos:node.pos, face:p.face, type:p.type, powered:p.powered })
      if (!p.tunnel?.me) continue
      const match = endpoints.find(e => e.face===p.face && ['x','y','z'].every(k => e.pos?.[k]===node.pos[k]))
      const point = { ...match, pos:node.pos, face:p.face, color:node.color, segment:segments.get(node) ?? null }
      for (const [k,v] of Object.entries(p.tunnel)) if (v!=null) point[k]=v
      if (!point.frequency || typeof point.output !== 'boolean') unknown.push(point)
      else {
        const key = (point.subnet ?? point.segment ?? '?')+'/'+String(point.frequency).toLowerCase()
        if (!tunnels.has(key)) tunnels.set(key,[])
        tunnels.get(key).push(point)
      }
    }
  }
  const pairs = Array.from(tunnels, ([key,points]) => {
    const inputs = points.filter(p=>!p.output).length
    const demand = points.reduce((n,p) => n+(p.output ? whole(p.channels ?? 0) : 0),0)
    const reported=points.find(p=>!p.output)?.outputs
    const missingOutputs=reported==null ? null : reported-(points.length-inputs)
    const measured=points.length>inputs && !missingOutputs && points.filter(p=>p.output).every(p=>p.channels!=null)
    return { key, points, carrierChannels:points.length, demand:measured?demand:null, capacity:32,
      overload:measured || demand>32 ? Math.max(0,demand-32) : null, missingOutputs,
      inspect:inputs!==1 || points.length===inputs || demand>32 || !!missingOutputs ||
        points.some(p=>p.linked===false || (!p.subnet && !p.segment) || p.ageSeconds>90) }
  })
  const trunks = branches.map(b => {
    const capacity = b.controller === false || !b.dense ? 8 : 32
    const channels = whole(b.devices)+whole(b.endpoints ?? 0)
    return { name:b.name, channels, capacity, spare:capacity-channels }
  })
  const moves = []
  const spare = trunks.map(b => b.spare)
  trunks.forEach((b,i) => {
    let excess = -b.spare
    for (const j of [i-1,i+1]) if (excess>0 && spare[j]>0) {
      const count = Math.min(excess,spare[j])
      moves.push({ from:b.name, to:trunks[j].name, count })
      excess-=count
      spare[j]-=count
    }
  })
  return { congested, offline, pairs, unknown, trunks, moves }
}

function sameMap(a,b) {
  return Object.keys(a).length===Object.keys(b).length && Object.entries(a).every(([k,v])=>v===b[k])
}
function matches(a,b) {
  return sameMap(a.inputs,b.inputs) && sameMap(a.outputs,b.outputs)
}

async function readPattern(game,owner,accept) {
  const end=Date.now()+5000
  do {
    await sleep(200,undefined,{signal:game.signal})
    const state=await game.query('ae_terminal')
    if (!state.ok || state.openedBy!==owner || !state.pattern) return null
    if (accept(state.pattern,state.visiblePatterns)) return state.pattern
  } while (Date.now()<end)
  return null
}

async function encode(game,patterns,installed,id) {
  if (typeof id!=='string' || !/^[a-zA-Z0-9_.:-]{1,80}$/.test(id))
    throw new Error('encode 需要唯一任务号 id（最多 80 位）')
  const preview=await game.query('pattern_draft',{patterns})
  if (!preview.ok) return preview
  const written=[], skipped=[]
  for (const [i,entry] of preview.rows.entries()) {
    if (entry.existing || installed.some(p=>matches(entry.pattern,p))) { skipped.push(i); continue }
    const failure=(next,result={})=>({phase:'unverified',next,...result,ok:false,written,skipped,at:i})
    if (entry.issues.length) return failure('请先核实样板用料',{issues:entry.issues})
    const before=await game.query('ae_terminal')
    if (!before.ok || !before.openedBy || !before.pattern) return failure('请先用 ae open 打开样板终端')
    const write=(action,args,suffix)=>game.call('gtnh_act',action,args,{id:id+'.'+i+'.'+suffix})
    let blanks=before.pattern.blank, fill
    const done=new Set()
    // 每个准备动作只能发一次。收到对应读数后才放入草稿。
    for (let n=0;n<3;n++) {
      fill=await write('pattern_stage',{patterns:[patterns[i]]},'s'+n)
      if (!fill.ok) return failure('请核对当前样板槽',fill)
      if (!fill.preparing) break
      if (done.has(fill.preparing)) return failure('终端未确认准备动作，请核实空白样板和模式')
      done.add(fill.preparing)
      const check=fill.preparing==='blank'?p=>p.blank===fill.expected:p=>p.crafting===false
      const ready=await readPattern(game,before.openedBy,check)
      if (!ready) return failure('请核实空白样板和终端模式')
      blanks=ready.blank
    }
    if (!fill.draft || !fill.pattern || !matches(entry.pattern,fill.pattern) ||
        !await readPattern(game,before.openedBy,p=>p.blank===blanks && matches(p.draft,entry.pattern)))
      return failure('请先核对草稿，未请求编码')
    const submit=await write('pattern_encode',{draft:fill.draft},'encode')
    if (!submit.ok || !submit.submitted) return failure('请核对编码回执，勿重发',submit)
    const received=await readPattern(game,before.openedBy,(p,visible)=>
      p.blank===blanks-1 && visible?.some(v=>matches(v,entry.pattern)))
    if (!received) return failure('核对背包和空白样板数量，勿重复编码',{task:submit.task,draft:fill.draft})
    written.push(i)
    const clear=await write('pattern_complete',{draft:fill.draft},'clear')
    if (!clear.ok || !clear.verified) return failure('已收到样板，请核对草稿',clear)
    if (!await readPattern(game,before.openedBy,p=>!Object.keys(p.draft.inputs).length && !Object.keys(p.draft.outputs).length))
      return failure('已收到样板，终端尚未清空')
  }
  return {ok:true,phase:'completed',written,skipped}
}

// 两个写动作始终使用同一对任务号。等待只轮询原终端的同一物品，不再请求合成。
async function order(game,{goods,nbt,count,id,waitSeconds=60}) {
  if (!goods || typeof id!=='string' || !/^[a-zA-Z0-9_.:-]{1,90}$/.test(id))
    throw new Error('order 需要 stock 中的 goods 和唯一的 id（最多 90 位）。')
  const end=deadline(waitSeconds)
  const estimate=await game.call('gtnh_act','ae_quote',{goods,nbt,count:whole(count,1)},
    {id:id+'.quote',waitSeconds})
  if (!estimate.ok || estimate.phase!=='completed') return estimate
  const {quote}=estimate
  if (!quote || !estimate.ready) return {...estimate,ok:false,phase:'blocked',next:'用 ae review 核实用料和 CPU'}
  const submit=await game.call('gtnh_act','ae_submit',{quote},{id})
  if (!submit.ok || !submit.sent || submit.quote!==quote)
    return {...submit,ok:false,quote,next:submit.next??'请核对提交回执和 ae delivery，不要重发'}
  const left=Math.max(0,(end-Date.now())/1000)
  const read=await game.call('gtnh_query','ae_delivery',{quote},
    left?{waitSeconds:left,until:{field:'reached',equals:true}}:{})
  const receipt={...read,task:id,quote,sent:true,requested:count}
  if (!read.ok || !read.reached || read.quote!==quote || !(read.delta>=count))
    return {...receipt,ok:false,phase:read.phase??'unverified',next:'用 ae delivery 继续观察原终端，勿再次下单'}
  return {...receipt,phase:'completed',evidence:'netStock'}
}

export async function network(game,args) {
  const {action,radius=24,branches=[],endpoints=[],orders=[],installed=[],patterns=[],stock={},keepOne=true}=args
  const {query,craftable,detail,offset,limit,goods,nbt,count,quote,id,waitSeconds}=args
  if (action==='order') return order(game,args)
  if (action==='open') return game.call('gtnh_act','open_device',{pos:args.pos,face:args.face},{id,waitSeconds:waitSeconds??30})
  if (action==='close') return game.call('gtnh_act','close_device',{openedBy:args.openedBy},{id})
  if (action==='stock') return game.query('ae_stock',{query,craftable,detail,offset,limit})
  if (action==='quote') {
    if (!goods) throw new Error('用 ae stock 查 goods。')
    return game.call('gtnh_act','ae_quote',{goods,nbt,count:whole(count,1)},{id,waitSeconds:waitSeconds??30})
  }
  if (['review','submit','delivery'].includes(action)) {
    if (!quote) throw new Error('需要 ae quote 返回的核对号。')
    if (action==='review') return game.query('ae_review',{quote,offset,limit})
    if (action==='submit') return game.call('gtnh_act','ae_submit',{quote},{id})
    return game.call('gtnh_query','ae_delivery',{quote},
      waitSeconds?{waitSeconds,until:{field:'reached',equals:true}}:{})
  }
  if (action==='scan') {
    const nodes = []
    let offset = 0
    do {
      const page = await game.query('ae_scan',{radius,offset,limit:64})
      if (!page.ok) return page
      nodes.push(...page.rows)
      offset=page.nextOffset
    } while (offset!=null && nodes.length<1024)
    return { ok:true, nodes, nextOffset:offset ?? null, ...channels(nodes,endpoints,branches),
      scope:'按可见的已连接线段分组。隧道信息不完整或过期时，对准对应隧道等 Waila 显示频率后再扫描。' }
  }
  if (action==='draft') return game.query('pattern_draft',{patterns})
  if (action==='encode') return encode(game,patterns,installed,id)
  const terminal=await game.query('ae_terminal')
  if (!terminal.ok || action==='terminal') return terminal
  if (!orders.length) throw new Error('请指定要检查的 AE 订单。')
  const recipes = [...installed]
  for (const p of terminal.visiblePatterns) if (!recipes.some(q=>matches(p,q))) recipes.push(p)
  const cpuJobs=orders.map(o=>({...o,bytes:o.bytes ?? (orders.length===1?terminal.bytesRequired:null)}))
  const conflict = recipes.some((p,i) => p.machine && recipes.slice(i+1).some(q=>
    q.machine===p.machine && (p.circuit!==q.circuit || Object.keys(p.inputs).filter(k=>k.startsWith('f:')).sort().join()!==
      Object.keys(q.inputs).filter(k=>k.startsWith('f:')).sort().join())))
  return { ok:true, ...dependencies(orders,recipes,stock),
    schedule:terminal.cpus ? allocateCPUs(cpuJobs,terminal.cpus,keepOne) : null,
    blocking:terminal.interface ?? null, splitInputs:conflict, scope:'当前窗口、背包与明确提供的网络记录。看不到的接口或 CPU 需先开窗核对。' }
}
