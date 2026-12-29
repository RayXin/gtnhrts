const item = ({registryId,meta=0})=>({registryId,meta})
const id = i => i.registryId + '@' + (i.meta ?? 0)

export async function quests(game,{action,query,chapter,ready,unclaimed,quest,unfinished,targets,branches,groups,offset,limit,minutes=10}) {
  if (action==='chapters') return game.query('quest_chapters',{query,offset,limit})
  if (action==='read') return game.query('quest_read',{quest})
  if (action==='search') return game.query('quest_search',{query,chapter,ready,unclaimed,unfinished,offset,limit})
  if (!targets?.length) throw new Error('请先搜索本局任务，再指定一个或多个任务编号。')
  const path={targets,branches,groups}
  if (action==='start') return game.act('start_quest_route',path)
  const route=await game.query('quest_workshop',{...path,offset,limit})
  if (!route.ok) return route
  const requests=[...route.estimatedOrders,...route.collectFirst]
  const alternatives=requests.filter(i=>i.meta===32767)
  const items=[...new Map(requests.filter(i=>i.meta!==32767).map(i=>[id(i),item(i)])).values()]
  const stock=items.length ? await game.query('material_check',{items:items.slice(0,96)}) : null
  if (stock && !stock.ok) return stock
  const quantities=new Map()
  for (const i of requests) quantities.set(id(i),(quantities.get(id(i)) ?? 0)+i.count)
  const materials=stock?.materials.map(m=>({...m, requested:quantities.get(id(m.item)),
    protected:Math.max(0,m.counts.held+m.counts.stored-m.usable)})) ?? []
  const result={...route, materials, moreMaterials:items.length>96, chooseVariant:alternatives}
  if (action!=='supplies' || !route.estimatedOrders.length) return result
  if (route.collectFirst.length) return {...result,nextAction:'先到指定机器核实并收取出料，重新规划后再备料。'}
  if (route.estimatedOrders.length>32) return {...result,nextAction:'请从当前可做的前置开始分段计算，避免提前占用后续分支的材料。'}
  const orders=route.estimatedOrders.filter(o=>o.meta!==32767).map(o=>({...item(o),count:o.count}))
  if (!orders.length) return {...result,nextAction:'先为可替换材料选定具体物品。'}
  const plan=await game.query('workshop_plan',{orders,minutes})
  return {...result, production:plan, nextAction:'这是估算。可替换材料另列在 chooseVariant，选定前不下单。按任务书推进用 start，避免重复提交同一批生产单。'}
}

export function bottlenecks(limits) {
  return limits.map(limit=>({...limit,seconds:limit.ticksLeft/20, full:limit.safeBatches===0 && limit.tank.capacity>0, unverified:!limit.tank.capacity}))
    .sort((a,b)=>a.seconds-b.seconds)
}

export async function chemistry(game,{action,steps,tanks,plastic,fuel,lubricant,route,tower,creosote}) {
  if (action==='balance') {
    const result=await game.query('process_balance',{steps,tanks})
    if (!result.ok) return result
    return {...result, constraints:bottlenecks(result.exitLimits)}
  }
  const site=await game.query('chemistry',{plastic,fuel,lubricant,route,tower,creosote})
  if (!site.ok) return site
  if (action==='visit') {
    if (!site.equipment.length) return {ok:false,error:'附近没有可巡查的化工设备。'}
    return game.act('machine_visit',{positions:site.equipment.slice(0,48)})
  }
  const constraints=bottlenecks(site.limits)
  const checks=[]
  if (site.observed<site.equipment.length) checks.push('先巡查设备，未读的槽不能按空槽计算')
  if (constraints.some(c=>c.unverified)) checks.push("核实产物及副产物的独立出口，缺少读数时不能确定连续生产时长")
  if (constraints.some(c=>c.full)) checks.push('先腾出出口罐，不继续投料')
  if (site.cells.recoverFirst) checks.push('先回收 '+site.cells.recoverFirst+' 个空单元')
  if (site.split.pooled>site.split.separate) checks.push('分槽导致批次损失，先比较补液和转运')
  return {...site, constraints, checks}
}
