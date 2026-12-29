import { atSite, lineLayout } from './factory.js'
import { engineering } from './engineering.js'

const actions = ['inspect','layout','pipes','plan','cast','trial','finish','store']
export const oreParameters = {
  action:{type:'string',required:true,enum:actions},
  roles:{type:'array',items:{type:'string'},description:'layout 选择 macerate、wash、centrifuge、hammer、smelt、water'},
  lines:{type:'array',items:{type:'object',additionalProperties:true},description:'pipes 逐条指定 from、to、fluid 和 block'},
  ores:{type:'array',items:{type:'object',additionalProperties:true},description:'plan 按矿种给 raw、product 和目标库存 count'},
  plan:{type:'string'},order:{type:'integer'},stage:{type:'integer'},receipt:{type:'string'},
  box:{type:'object',additionalProperties:true},task:{type:'string'},id:{type:'string'},waitSeconds:{type:'integer'},
}

const identity = item => ({registryId:item.registryId,meta:item.meta??0})
const key = item => JSON.stringify(identity(item))
const samePos = (a,b) => a && b && a.x===b.x && a.y===b.y && a.z===b.z
const blocked = (error,more={}) => ({ok:false,phase:'blocked',error,...more})

async function layout(game,roles,act) {
  const site=await game.query('steam_ore')
  if (!site.ok) return site
  if (!roles?.length || new Set(roles).size!==roles.length) return blocked('请指定不重复的工序')
  const additions=[], shapes=new Map(), reuse=[]
  for (const role of roles) {
    const matches=site.models.filter(m=>m.role===role)
    if (matches.length!==1) return blocked('机型不明确，先核对本局注册表',{role})
    const m=matches[0]
    if (m.existing.length) {
      reuse.push({role,existing:m.existing.map(s=>({pos:s.pos,next:s.next}))})
      continue
    }
    const shape=await game.query('machine_shape',{registryId:'gregtech:gt.blockmachines',meta:m.model})
    if (!shape.ok || !shape.structure) return blocked('缺少完整结构模板',{role,reason:shape.error})
    shapes.set(m.model,shape)
    additions.push({model:m.model,machine:role,add:1})
  }
  if (!additions.length) return {ok:true,reuse,started:false,next:'核对现有机器权限和仓室'}
  const {width,length,height,units}=lineLayout(additions,shapes)
  if (width>32 || length>32 || height>16) return blocked('请按工序分段施工',{width,length,height})
  const land=await game.query('survey_site',{width,length,height})
  if (!land.ok || !land.sites.length) return blocked(land.error || '附近没有合适空地')
  const blocks=atSite(units,land.sites[0]).map(b=>b.block)
  const parts=new Map()
  for (const {pos,registryId,meta,facing} of blocks) {
    const check=await game.query('check_structure',{pos,registryId,meta,facing})
    if (!check.ok) return check
    if (Object.values(check.differences).flat().some(d=>d.state!=='missing')) return blocked('场地有冲突或区块尚未加载',{pos})
    for (const item of check.materials) {
      const id=key(item)
      parts.set(id,{...identity(item),count:(parts.get(id)?.count??0)+item.count})
    }
  }
  const materials=[...parts.values()]
  if (!materials.length || materials.length>96) return blocked('请按工序分开核实建材')
  const stock=await game.query('material_check',{items:materials.map(identity)})
  if (!stock.ok) return stock
  const missing=stock.materials.flatMap(({item,usable})=>{
    const count=parts.get(key(item)).count-usable
    return count>0?[{...identity(item),count}]:[]
  })
  const preview=await act('preview_layout',{label:'蒸汽矿物处理',blocks})
  return {...preview,blocks,reuse,missing}
}

async function plan(game,ores) {
  if (!Array.isArray(ores) || !ores.length || ores.length>32) return blocked('请指定 1 至 32 种矿料')
  const orders=[], routes=[], products=new Set()
  for (const {raw,product,count} of ores) {
    if (!raw?.registryId || !product?.registryId || !Number.isSafeInteger(count) || count<1 ||
        products.has(key(product)) || key(raw)===key(product)) return blocked('请核对矿料、产物和目标数量，合并同种产物')
    products.add(key(product))
    const info=await game.query('material_check',{items:[identity(raw),identity(product)]})
    if (!info.ok) return info
    const [input,output]=info.materials
    const make=Math.max(0,count-output.usable-output.counts.running-output.counts.output)
    const route={raw:identity(raw),product:identity(product),usable:input.usable,
      reserved:input.counts.stored+input.counts.held-input.usable,make,waiting:output.counts.running+output.counts.output}
    routes.push(route)
    if (make && input.usable>0) {
      orders.push({...identity(product),raw:identity(raw),count:make})
      route.order=orders.length
    } else if (make) route.next='先核对任务预留和补料'
  }
  if (!orders.length) return {ok:true,routes,started:false}
  const p=await game.query('workshop_plan',{orders})
  if (!p.ok || p.pending) return p
  for (const route of routes.filter(r=>r.order)) {
    const order=p.orders[route.order-1]
    if (!order?.raw || key(order.raw)!==key(route.raw) || !order.item || key(order.item)!==key(route.product))
      return blocked('计划与所选矿料或产物不匹配')
    if (!order.ready) { route.missing=order.missing; continue }
    const first=order.steps.find(s=>s.inputs.some(i=>key(i)===key(route.raw)))
    if (!first) { route.next='当前配方未使用指定矿料，先核实配方'; continue }
    route.steps=order.steps.map(s=>({stage:s.stage,kind:s.kind,pos:s.pos,map:s.machine,output:s.output,
      product:identity(s.target),trial:s.trial,steamMulti:s.steamMulti}))
    route.first=first.stage
    route.tinkers=order.directCast===true
    if (route.tinkers) route.next='cast'
  }
  routes.sort((a,b)=>Number(!!b.tinkers)-Number(!!a.tinkers))
  return {ok:true,plan:p.plan,routes,steam:p.steam,next:'核对后用 cast 直接熔铸，或用 trial 试产指定蒸汽工序。投产后按现有库存重新规划。'}
}

async function trial(game,a,act) {
  const {plan,order,stage}=a
  if (!plan || !Number.isInteger(order) || !Number.isInteger(stage)) return blocked('需要计划号、订单和工序')
  const draft=await game.query('workshop_result',{plan})
  if (!draft.ok || draft.pending) return draft
  const s=draft.orders[order-1]?.steps[stage-1]
  if (!s?.trial || !s.pos || !s.steamMulti) return blocked('请选择固定产量的蒸汽多方块工序')
  const probe=await act('probe_controller',{pos:s.pos},'.probe')
  if (!probe.ok || probe.phase!=='completed') return probe
  if (probe.formed!==true) return blocked('控制器未确认成形，请检查结构',{task:probe.task})
  const state=await game.query('machine_status',{pos:s.pos})
  if (!state.ok) return state
  const device=state.device
  if (!device.controllable || !device.formed || !device.ports?.connected || device.active || device.underpowered)
    return blocked('仓室、供汽或控制器未就绪',{next:device.next})
  const run=await act('trial_batch',{plan,order,stage})
  if (run.phase!=='completed') return run
  if (!run.verified || !samePos(run.position,s.pos) || !run.product || key(run.product)!==key(s.target)
      || !(run.received>0) || run.remaining>0 && !run.receipt)
    return blocked('试产回执不匹配，勿重复投料',{task:run.task})
  return run
}

export async function ore(game,a) {
  if (!a || !actions.includes(a.action) || Object.keys(a).some(k=>!Object.hasOwn(oreParameters,k))) return blocked('请检查矿处操作和参数')
  if (a.id!==undefined && (typeof a.id!=='string' || !/^[A-Za-z0-9._:-]{1,88}$/.test(a.id))) return blocked('请使用不超过 88 字符的任务号')
  const act=(name,args,suffix='')=>game.call('gtnh_act',name,args,{id:a.id?a.id+suffix:undefined,waitSeconds:a.waitSeconds??30})
  switch(a.action) {
    case 'inspect': return game.query('steam_ore')
    case 'layout': return layout(game,a.roles,act)
    case 'pipes': {
      if (!a.lines?.length || a.lines.some(l=>!['steam','water'].includes(l.fluid) || !l.block?.registryId))
        return blocked('请逐段指定蒸汽或水和已核实的管材')
      const lines=a.lines.map(l=>({...l,kind:'pipe',isolate:true}))
      return engineering({query:game.query.bind(game),act},{action:'preview',lines})
    }
    case 'plan': return plan(game,a.ores)
    case 'cast':
      if (!a.plan || !Number.isInteger(a.order) || a.order<1) return blocked('需要计划号和直接熔铸订单号')
      return act('cast_ore',{plan:a.plan,order:a.order})
    case 'trial': return trial(game,a,act)
    case 'finish':
      if (!a.receipt) return blocked('需要已核实的试产回执')
      return act('finish_trial',{receipt:a.receipt})
    case 'store': {
      if (!a.task || !a.box || !a.id) return blocked('请指定入库任务号、生产任务号和目的箱')
      return act('store_output',{task:a.task,pos:a.box})
    }
  }
}
