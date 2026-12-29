const nether = ['回程传送门或传送工具','点火和备用燃料','防火与补给','工具维修']
const space = ['返航火箭或可用传送方式','返航燃料','氧气面罩、供氧装置和已充氧的气罐','热防护及目的地所需装备','维修与补给']

export function expedition(data, destination, needs) {
  const required = /下界|地狱|nether/i.test(destination) ? nether
    : /太空|月球|月亮|moon|火星|mars|星球|轨道|空间站/i.test(destination) ? space : ['往返方式','燃料与补给','工具维修']
  const stock = new Map()
  const identity = i => i.registryId + '@' + (i.meta ?? 0)
  for (const item of data.inventory) stock.set(identity(item),(stock.get(identity(item)) ?? 0)+item.count)
  const manifest = needs.map(item => {
    if (!item.registryId || !Number.isInteger(item.count) || item.count<1) throw new Error('补给单需要物品注册名和正整数数量。')
    const held = stock.get(identity(item)) ?? 0
    stock.set(identity(item), Math.max(0,held-item.count))
    return { ...item, held, pack:Math.max(0,item.count-held) }
  })
  return { destination, manifest, checkInGame:required, equipment:data.inventory.filter(i=>i.equipped || i.durability!=null),
    freeSlots:data.freeSlots, inventory:data.inventory }
}

export function oreRoutes(recipes, raw, product, count, available, reserved) {
  const rows = []
  for (const { recipe,formula } of recipes) {
    const per = formula.inputs.filter(i=>i.id===raw && i.chance===10000).reduce((n,i)=>n+i.amount,0)
    if (!per) continue
    const yieldPerBatch = formula.outputs.filter(o=>o.id===product && o.chance===10000).reduce((n,i)=>n+i.amount,0)
    const runs = yieldPerBatch>0 ? Math.ceil(count/yieldPerBatch) : null
    rows.push({ recipe, machine:formula.machine, inputs:formula.inputs, outputs:formula.outputs, yieldPerBatch,
      runs, rawNeeded:runs==null?null:per*runs, gather:runs==null?null:Math.max(0,runs*per-available),
      otherOutputs:formula.outputs.filter(o=>o.id!==product), ticks:runs==null?null:formula.ticks*runs,
      byproductRisk:formula.outputs.some(o=>o.chance!==10000), reserved })
  }
  return rows.sort((a,b)=>(a.rawNeeded ?? Infinity)-(b.rawNeeded ?? Infinity) || (a.ticks ?? Infinity)-(b.ticks ?? Infinity))
}

export async function logistics(game,{ action, destination, needs=[], query='', raw, product, count=1, home, sources, box, radius=16 }) {
  if (action==='pack') {
    if (!needs.length || !box || !sources?.length) throw new Error('请核实所选补给箱、来源箱和各物品目标数量。')
    return game.act('pack_box',{pos:box,sources,radius,items:needs.map(({registryId,meta=0,count})=>({registryId,meta,count}))})
  }
  const data = await game.query('logistics',query?{query}:{})
  if (!data.ok) return data
  if (action==='expedition') {
    if (!destination) throw new Error('请指定目的地。')
    return { ok:true,...expedition(data,destination,needs) }
  }
  if (!raw || !product || !query || !Number.isSafeInteger(count) || count<1)
    throw new Error('需要矿种、原矿物品、目标产物和数量。')
  const check = await game.query('material_check',{items:[raw,product]})
  if (!check.ok) return check
  const [ore,goods] = check.materials
  if (!ore.goods || !goods.goods) return { ok:false,error:'没有找到对应的配方浏览器物品。' }
  const deficit = Math.max(0,count-goods.usable-goods.counts.running-goods.counts.output)
  const formulas=[]
  let offset=0
  do {
    const result = await game.query('recipe_browser',{goods:ore.goods,uses:true,offset,limit:64})
    if (!result.ok) return result
    formulas.push(...result.rows)
    offset=result.nextOffset
  } while (offset!=null && formulas.length<512)
  const protectedCount=Math.max(0,ore.counts.stored+ore.counts.held-ore.usable)
  const routes=oreRoutes(formulas,ore.goods,goods.goods,deficit,ore.usable,protectedCount)
  const veins = data.veins.map(v => ({...v,travel:v.distance+(home?Math.hypot(home.x-v.top.x,home.y-v.top.y,home.z-v.top.z):v.distance)}))
    .sort((a,b)=>a.travel-b.travel || b.observed-a.observed)
  const plan=deficit?await game.query('workshop_plan',{orders:[{...product,count:deficit}]}):null
  return { ok:true,deficit,ore,goods,protectedCount,routes,plan,veins,freeSlots:data.freeSlots,tools:data.inventory.filter(i=>i.durability!=null),
    surveyEnabled:data.surveyEnabled,moreRecipes:offset,
    next:'先看现有库存和预留。routes 仅列原矿直接用途，多步链参考 plan。矿点取实际观测，单独看稀有副产，未授权不开采。' }
}
