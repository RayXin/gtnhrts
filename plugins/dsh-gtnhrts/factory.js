import { setTimeout as sleep } from 'node:timers/promises'
import { deadline } from './game.js'

const point = p => [p.x,p.y,p.z].join(',')
const identity = i => i.registryId+'@'+(i.meta ?? 0)

export function machineIssues(line, rows) {
  const seen = new Map(rows.map(r=>[point(r.pos),r]))
  const issues = []
  for (const spec of line) {
    const id = point(spec.pos)
    const r = seen.get(id)
    const problems = []
    if (!r || !r.loaded) problems.push('未发现设备或区块已卸载')
    else {
      if (r.vent?.blocked) problems.push('排汽口受阻')
      const view = r.lastReading
      if (spec.machine && r.machine!==spec.machine) problems.push('机器类型不符')
      if (spec.tier!=null && r.tier<spec.tier) problems.push('设备电压等级不足')
      if (spec.powered===false) problems.push('上游无电')
      if (spec.requiresRedstone && r.redstone===false) problems.push('未收到红石信号')
      if (r.readable && !view) problems.push('尚未巡查')
      if (view) {
        if (view.settings?.working===false) problems.push('机器已禁用')
        if (spec.circuit!=null && view.settings?.circuit!==spec.circuit) problems.push('电路号不匹配')
        if (spec.output && view.settings?.output!==spec.output) problems.push('输出面不匹配')
        const tanks = view.tanks ?? []
        if (spec.fluid && tanks.some(t=>t.input && t.amount>0 && t.fluid?.registryId!=='fluid:'+spec.fluid))
          problems.push('输入槽有其他流体')
        if (tanks.some(t=>!t.input && t.drainable && t.capacity>0 && t.amount>=t.capacity)) problems.push('输出罐已满')
        if (spec.changeover && (view.inputs.length || view.outputs.length || tanks.some(t=>t.amount>0)))
          problems.push('换线前有材料或返还物待收回')
        if (!r.active && spec.inputs?.some(i => !view.inputs.some(s=>identity(s)===identity(i) && s.count>=i.count)))
          problems.push('输入材料不足')
      }
    }
    if (problems.length) issues.push({ pos:spec.pos, problems, observation:r ?? null })
  }
  return { upstream:issues[0] ?? null, issues }
}

// 模板中控制器朝北，局部 +Z 指向机身，正面留一条操作通道。
export function lineLayout(capacity, shapes) {
  const units = []
  let width=1, length=1, height=3, rowDepth=0, cursor=1
  for (const load of capacity) {
    if (!load.add) continue
    const shape=shapes.get(load.model)
    for (let n=0;n<load.add;n++) {
      if (cursor>1 && cursor+shape.width+1>18) {
        length+=rowDepth+2
        cursor=1
        rowDepth=0
      }
      units.push({ load, structure:shape.structure, x:cursor+shape.maxX, y:-shape.minY, z:length-shape.minZ })
      cursor+=shape.width+1
      rowDepth=Math.max(rowDepth,shape.length)
      width=Math.max(width,cursor)
      height=Math.max(height,shape.height)
    }
  }
  length+=rowDepth+1
  return { width, length, height, units }
}

export function atSite(units,site) {
  const { first, widthX, widthZ, depthX, depthZ, forward } = site
  const facing = { SOUTH:'NORTH', NORTH:'SOUTH', WEST:'EAST', EAST:'WEST' }[forward]
  return units.map(({ load, structure, x,y,z })=>{
    const block={ registryId:'gregtech:gt.blockmachines', meta:load.model, structure, facing,
      pos:{ x:first.x+x*widthX+z*depthX, y:first.y+y, z:first.z+x*widthZ+z*depthZ } }
    if (!structure && load.circuit>0) block.circuit=load.circuit
    return { block, machine:load.machine, circuit:load.circuit }
  })
}

async function planning(game,{orders,minutes=1,plan,graphIndex,polyethylene=false,radius=24}) {
  if (graphIndex!=null || polyethylene) {
    if (orders || plan) throw new Error('请分开检查 Planner 图纸和生产订单。')
    return game.query('planner_requirements',{graphIndex,polyethylene,radius})
  }
  if (plan) return game.query('workshop_result',{plan})
  if (!orders?.length) throw new Error('请先指定一批生产订单或已有计划号。')
  return game.query('workshop_plan',{orders,minutes})
}

async function diagnose(game, line, mark) {
  if (!line?.length || line.length>48) throw new Error('请按上游到下游提供 1 到 48 个机器工位。')
  const chunks=await game.query('check_chunks',{points:line.map(m=>m.pos)})
  if (!chunks.ok) return chunks
  let offset=0
  const machines=[]
  do {
    const r=await game.query('machine_list',{offset,limit:64,detail:true})
    if (!r.ok) return r
    machines.push(...r.rows)
    offset=r.nextOffset
  } while (offset!=null && machines.length<2048)
  const report=machineIssues(line,machines)
  const points=report.issues.filter(i=>i.observation?.loaded)
    .map(i=>({ pos:i.pos, blocked:true, label:i.problems[0] }))
  const display=mark ? await game.act('show_markers',points.length?{points}:{}) : null
  const action=report.issues.filter(i=>i.observation?.readable).map(i=>i.pos)
  return { ok:true, chunks, ...report, display, recheck:action, next:'按机器读取时间决定是否需 machine_visit 重查，先处理上游。清料前核对残留和可用回收空间。' }
}

async function rush(game,{plan,order,stage}) {
  for (let i=0;i<10;i++) {
    const state=await game.status(0)
    if (!state.activeJob || state.phase!=='running') return { ok:false, state, error:'主线当前没有加工中的订单。' }
    if (state.activeJob.canInsert) {
      const result=await game.act('rush_order',{plan,order,stage})
      if (result.started || !result.ok || result.canInsert!==false) return result
    }
    await sleep(750,undefined,{signal:game.signal})
  }
  return { ok:true,started:false,next:'当前工序还不能插单。稍后检查 activeJob.canInsert 后再试。' }
}

// offset 指向实时配方源，筛选后也可直接取下一页，不重复从头扫描。
async function routes(game,{registryId,meta,machine,input,maxTier,circuit,offset=0,limit=8,detail,count},device) {
  if (count!=null && (!Number.isSafeInteger(count) || count<1 || count>1000000)) throw new Error('count 1..1000000')
  if (!registryId || !Number.isInteger(limit) || limit<1 || limit>64 || !Number.isSafeInteger(offset) || offset<0 ||
      maxTier!=null && (!Number.isInteger(maxTier) || maxTier<0) || circuit!=null && !Number.isInteger(circuit))
    throw new Error('需要 registryId，limit 1..64，offset、maxTier 从 0 开始。')
  const rows=[]
  const pageSize=maxTier==null && circuit==null?limit:Math.max(8,limit)
  let page
  do {
    page=await game.query('live_recipes',{registryId,meta,machine,input,detail:count!=null || detail,offset,limit:pageSize})
    if (!page.ok || page.pending) return page
    for (const recipe of page.rows) {
      offset++
      if (device && recipe.machine!==device.map || maxTier!=null && !(recipe.tier<=maxTier) ||
          circuit!=null && recipe.circuit!==circuit) continue
      if (count!=null && recipe.count>0) {
        const batches=Math.ceil(count/recipe.count)
        recipe.batches=batches
        recipe.nominalOutput=batches*recipe.count
        for (const part of recipe.inputs) {
          part.required=part.retained?part.count:part.count*batches
          // 同一个库存栈可被多个矿辞命中，交给工坊统一分配，避免重复抵扣。
          if (!part.shared && part.usable!=null) part.short=Math.max(0,part.required-part.usable)
          if (!detail) delete part.examples
        }
        if (!detail) delete recipe.extra
        if (device) compareTanks(recipe,device)
      }
      rows.push(recipe)
      if (rows.length===limit) break
    }
  } while (rows.length<limit && page.nextOffset!=null && page.rows.length)
  return {ok:true,product:page.product,rows,...(offset<page.total?{nextOffset:offset}:{})}
}

// 窗口读数只适用于这一台机器。不修改公共库存或工坊的缺料量。
function compareTanks(recipe,device) {
  const reading=device.lastReading
  const inputs=reading.tanks.filter(t=>t.input)
  const fluids=recipe.inputs.filter(p=>p.item?.registryId?.startsWith('fluid:'))
  for (const part of fluids) {
    const id=part.item.registryId
    if (part.choices>1 || part.shared || fluids.filter(p=>p.item.registryId===id).length>1) continue
    const matches=inputs.filter(t=>t.fluid?.registryId===id)
    part.inTank=matches.reduce((sum,t)=>sum+t.amount,0)
    if (!matches.length && inputs.length && inputs.every(t=>t.amount>0)) part.conflict=true
    if (!inputs.length || part.conflict || device.active || reading.running || !device.controllable) continue
    part.bring=Math.max(0,part.required-part.inTank)
    if (part.usable!=null) part.shortHere=Math.max(0,part.bring-part.usable)
  }
}

async function inspect(game,args) {
  const {pos,registryId,id,waitSeconds=30,count=1}=args
  if (!pos || !registryId || !Number.isSafeInteger(count) || count<1 || count>1000000)
    throw new Error('请提供机器 pos、目标 registryId 和有效数量 count')
  const visit=await game.call('gtnh_act','machine_visit',{positions:[pos]},{id,waitSeconds})
  if (!visit.ok || visit.phase!=='completed') return visit
  const status=await game.query('machine_status',{pos})
  if (!status.ok) return {...status,task:visit.task}
  const d=status.device
  if (!d?.readable || !d.map || !d.lastReading)
    return {ok:false,phase:'unverified',task:visit.task,next:d?.next??'请重新巡查目标机器'}
  const maxTier=Math.min(args.maxTier??d.tier,d.tier)
  const result=await routes(game,{...args,count,machine:d.map,maxTier},d)
  const {ageSeconds,settings,tanks}=d.lastReading
  const device=args.detail?d:{pos:d.pos,map:d.map,tier:d.tier,circuit:settings?.circuit??d.circuit,
    active:d.active,working:settings?.working,controllable:d.controllable,ageSeconds,euInputFaces:d.euInputFaces,
    underpowered:d.underpowered,stuttering:d.stuttering,lastProgress:d.lastProgress,
    tanks:tanks.filter(t=>t.amount>0)}
  return {...result,task:visit.task,device}
}

// 只有经过原机器实收核对的首批才允许继续。中断后仍使用同一组模组回执。
async function batch(game,{id,plan,order=1,stage=1,box,waitSeconds=120}) {
  if (!plan || typeof id!=='string' || !/^[a-zA-Z0-9_.:-]{1,90}$/.test(id))
    throw new Error('batch 需要计划号 plan 和唯一的 id（最多 90 位）。')
  if (box!==undefined && !(box?.ref || [box?.x,box?.y,box?.z].every(Number.isSafeInteger)))
    throw new Error('box 需要箱子坐标或现场引用')
  const end=deadline(waitSeconds)
  const act=(name,args,task)=>game.call('gtnh_act',name,args,
    {id:task,storeAt:box,waitSeconds:Math.max(0,(end-Date.now())/1000)})
  const first=await act('trial_batch',{plan,order,stage},id)
  if (!first.ok || first.phase!=='completed') return {...first,batch:id,plan}
  if (!first.verified || !(first.received>0) || !Number.isInteger(first.remaining) || first.remaining<0 ||
      first.remaining>0 && !first.receipt)
    return {...first,ok:false,phase:'unverified',next:'核实 trial_receipt，未继续投料'}
  const result={task:id,product:first.product,position:first.position,received:first.received,remaining:first.remaining}
  const incomplete=r=>({...result,ok:false,phase:['failed','deferred'].includes(r.phase)?'partial':r.phase,
    step:r,task:r.task??id,batch:id,plan})
  if (box) {
    result.stored=first.stored??0
    if (first.stored!==first.received) return incomplete({...first,phase:'partial',next:'未确认试产入库，核对箱子和背包'})
  }
  if (first.remaining>0) {
    const rest=await act('finish_trial',{receipt:first.receipt},id+'.rest')
    if (rest.received>0) {
      result.received+=rest.received
      result.remaining=Math.max(0,result.remaining-rest.received)
    }
    if (box && rest.stored>0) result.stored+=rest.stored
    if (!rest.ok || rest.phase!=='completed') return incomplete(rest)
    if (result.remaining>0 || box && rest.stored!==rest.received)
      return incomplete({...rest,ok:false,phase:'partial',next:'核对续单实收和箱子余量'})
  }
  return {...result,ok:true,phase:'completed',verified:true}
}

export async function factory(game,args) {
  const {action, line, mark=false, shared=false} = args
  if (action==='routes') return routes(game,args)
  if (action==='inspect') return inspect(game,args)
  if (action==='batch') return batch(game,args)
  if (action==='diagnose') return diagnose(game,line,mark)
  if (action==='rush') return rush(game,args)
  if (action==='recover') return game.call('gtnh_act','resume_interrupted_job',{},
    {id:args.id,storeAt:args.box,waitSeconds:args.waitSeconds??120})
  if (action==='watch') {
    const state=await game.status(args.waitSeconds ?? 20)
    const needsAttention=['paused','waiting','needs_attention','awaiting_player','unavailable'].includes(state.phase)
      || state.hasRecoverableJob || state.activeJob?.machines?.some(m=>!m.loaded)
    if (needsAttention || state.phase==='idle') return { ...state, needsAttention:!!needsAttention,
      recent: (await game.query('activity_log',{limit:8})).events ?? [] }
    return { ok:true, phase:state.phase, needsAttention:false,
      remainingSeconds:state.activeJob?.remainingTicks!=null ? Math.ceil(state.activeJob.remainingTicks/20) : null,
      canInsert:!!state.activeJob?.canInsert, step:state.activeJob?.step ?? state.task?.step ?? '' }
  }
  const plan=await planning(game,args)
  if (!plan.ok || plan.pending) return plan
  const additions=plan.capacity.filter(c=>c.add>0)
  if (action==='plan') return { ...plan, bottleneck:additions[0] ?? null }
  const visit=additions.flatMap(c=>c.visit ?? [])
  if (visit.length) return { ok:true, started:false, visit, next:'先用 machine_visit 核对已有同型号设备的电路，再更新补建数量。' }
  const count=additions.reduce((sum,x)=>sum+x.add,0)
  if (!count) return { ...plan,builds:[],next:'当前方案没有可补建的设备。请核对缺料与机器需求。' }
  if (count>64) throw new Error('超过 64 台设备，请按工段分别规划。')
  const shapes=new Map(), unknown=[]
  for (const load of additions) {
    if (shapes.has(load.model)) continue
    if (!(load.model>0) || (!plan.graph && !load.machine.startsWith('gt.recipe.'))) {
      unknown.push(load)
      continue
    }
    const shape=await game.query('machine_shape',{registryId:'gregtech:gt.blockmachines',meta:load.model})
    if (!shape.ok) unknown.push({ ...load, reason:shape.error })
    else shapes.set(load.model,shape)
  }
  if (unknown.length) return { ok:false, unknown, error:'请先核实机型和仓室，尚未生成投影。' }
  const { width, length, height, units } = lineLayout(additions,shapes)
  if (width>32 || length>32 || height>16) return { ok:false, width, length, height, error:'场地超过 32×32×16 格，请分段规划。' }
  const survey=await game.query('survey_site',{width,length,height})
  if (!survey.ok || !survey.sites.length) return { ok:false, error:'未找到能保留维护面和布线空间的空地。', additions, width, length,height }
  const builds=atSite(units,survey.sites[0])
  const result=await game.act('preview_layout',{label:'产线补建',shared,blocks:builds.map(b=>b.block)})
  return { ...result, builds, width, length, height, afterBuild:'实机巡查并核对电路、输入输出和排汽，再试产。' }
}
