function number(value, name, positive = false) {
  if (!Number.isFinite(value) || value < 0 || (positive && !value)) throw new Error('请核对 ' + name + ' 的数值和单位。')
  return value
}

// EU 按包逐段扣线损。支路分流后只计还会流经本段的负载。
export function powerBudget(source, segments, loads) {
  const voltage = number(source.voltage,'电源电压',true)
  if (!segments.length || !loads.length) throw new Error('需要从电源到末端的线段和实际用电设备。')
  for (const s of segments) {
    number(s.blocks,'线长',true)
    number(s.loss,'每格每包线损')
    number(s.amps,'导线安培上限',true)
    number(s.voltage,'导线电压上限',true)
  }
  const drops = []
  let cumulative = 0
  for (const s of segments) {
    cumulative += s.blocks*s.loss
    drops.push(cumulative)
  }
  const demand = loads.map(l => {
    if (!Number.isInteger(l.segment) || !segments[l.segment]) throw new Error('负载的 segment 必须是从 0 开始的线段下标。')
    const delivered = voltage-drops[l.segment]
    const min = number(l.minVoltage,'启动电压')
    const max = number(l.maxVoltage,'设备耐压',true)
    const peak = number(l.eu,'设备 EU/t',true)
    const normal = number(l.normal ?? peak,'常用 EU/t')
    if (normal>peak) throw new Error('常用功率高于峰值，请核实 EU/t。')
    const amps = w => !w || delivered<=0 ? 0 : Math.ceil(w/delivered)
    return { name:l.name, segment:l.segment, delivered, min, peak, normal, peakAmps:amps(peak), normalAmps:amps(normal),
      undervoltage:delivered<min || delivered<=0, overvoltage:voltage>max }
  })
  const lines = segments.map((s,i) => {
    const downstream = demand.filter(l=>l.segment>=i)
    const sum = k => downstream.reduce((total,l)=>total+l[k],0)
    return { index:i, remainingVoltage:voltage-drops[i], normalAmps:sum('normalAmps'), peakAmps:sum('peakAmps'),
      limit:s.amps, overload:sum('peakAmps')>s.amps, normalOverload:sum('normalAmps')>s.amps, overvoltage:voltage>s.voltage }
  })
  const spare = number(source.amps,'电源安培上限',true)-lines[0].peakAmps
  return { lines, demand, spareAmps:spare, safe:spare>=0 && !lines.some(l=>l.overload||l.overvoltage)
    && !demand.some(l=>l.undervoltage||l.overvoltage) }
}

export function startup(machines, eu, steam, water) {
  const ordered = [...machines].sort((a,b) => (Number(!!b.running)-Number(!!a.running)) ||
    (Number(!!b.continuous)-Number(!!a.continuous)) || (b.priority ?? 0)-(a.priority ?? 0))
  let power = number(eu,'可用 EU/t'), vapor = number(steam,'供汽 L/t')
  const start = [], hold = [], positions = []
  for (const m of ordered) {
    const watts = number(m.eu ?? 0,'设备 EU/t')
    const gas = number(m.steam ?? 0,'耗汽 L/t')
    let reason
    if (gas && !water) reason='先核实锅炉供水及安全状态'
    else if (gas>vapor) reason='等锅炉供汽稳定'
    else if (watts>power) reason='供电余量不足，等前序设备停机'
    if (reason) hold.push({ name:m.name, reason, running:!!m.running })
    if (!reason || m.running) {
      power-=watts
      vapor-=gas
      if (!reason && !m.running) {
        start.push(m.name)
        if (m.pos) positions.push(m.pos)
      }
    }
  }
  return { start, hold, positions, remainingEu:power, remainingSteam:vapor }
}

const key = p => [p.x,p.y,p.z].join(',')
export async function route(game, { lines, mark, reserve=[] }) {
  if (!lines.length) throw new Error('请先从 machine_list 或实际准星目标获取线路两端。')
  const avoid = new Map(reserve.map(p=>[key(p),p]))
  const points = [], results = []
  for (const { from,to,kind,fluid,isolate=true } of lines) {
    const args={ from,to,kind,isolate }
    if (avoid.size) args.avoid=[...avoid.values()]
    const step=await game.query('route_line',args)
    if (!step.ok) return { ...step, planned:results, at:results.length }
    for (const [i,pos] of step.blocks.entries()) {
      const blocked = step.possibleConnections.some(link=>key(link.pos)===key(pos))
      const marker={pos,blocked}
      if (i===0 || i===step.blocks.length-1)
        marker.label=String(fluid || ({power:'供电',pipe:'管道',me:'ME 线'})[kind]).slice(0,32)
      points.push(marker)
      avoid.set(key(pos),pos)
    }
    const shared = lines.filter(l=>l!==lines[results.length] && kind==='pipe' && l.kind==='pipe'
      && (!l.fluid || !fluid || l.fluid!==fluid) && [key(l.from),key(l.to)].some(k=>k===key(from)||k===key(to)))
    results.push({ ...step, fluid:fluid ?? null, checkValves:!!shared.length || !!step.possibleConnections.length })
  }
  const display = mark ? await game.act('show_markers',points.length?{points}:{}) : null
  return { ok:display?.ok ?? true, results, display }
}

export async function engineering(game, args) {
  const { action, machines=[], lines=[], source={}, segments=[], loads=[], points=[], reserve=[] } = args
  if (action==='power') return { ok:true, ...powerBudget(source,segments,loads) }
  if (action==='startup') {
    const result=startup(machines,source.eu,source.steam,source.water)
    if (!args.prepare || !result.start.length) return {ok:true,...result}
    if (result.start.length!==result.positions.length) throw new Error('请先核对每台待启动设备的工位。')
    const diff=await game.query('machine_diff',{positions:result.positions,working:true})
    return { ok:diff.ok, ...result, diff, next:'仅在玩家允许并核对供水、出料和机器顺序后，用 configure_machines 执行本组。下一组先重新测算。' }
  }
  if (action==='route') return route(game,{lines,reserve,mark:args.mark})
  if (action==='preview') {
    const plan=await route(game,{lines,reserve,mark:false})
    if (!plan.ok) return plan
    const blocks=[]
    for (const [i,line] of plan.results.entries()) {
      const {block}=lines[i]
      if (line.kind==='me' || !block || line.checkValves)
        return {...plan, started:false, next:'先核对选材、支路和流体隔离。ME 部件请用 route 标记走向。'}
      for (const pos of line.blocks) blocks.push({pos,registryId:block.registryId,meta:block.meta ?? 0})
    }
    if (!blocks.length) return {...plan, started:false, next:'端口已经相邻，请直接检查连接面。'}
    const budget=segments.length || loads.length ? powerBudget(source,segments,loads) : null
    if (budget && !budget.safe) return {...plan,started:false,budget,next:'请先处理超载、过压或欠压，再准备施工。'}
    const review=await game.act('preview_layout',{label:'管线施工',blocks})
    return {...review,results:plan.results,budget,afterBuild:'确认施工后，按 from、blocks、to 的顺序用 inspect 核实每个连接面。'}
  }
  if (action==='connect') return game.act('connect_line',{points,kind:args.kind})
  if (action==='inspect') {
    const result=await game.query('line_inspection',{points})
    if (!result.ok) return result
    const issues=result.rows.filter(r=>r.issues.length)
    const markers=issues.map(r=>({pos:r.pos,blocked:true,label:r.issues[0]}))
    const display=args.mark ? await game.act('show_markers',markers.length ? {points:markers} : {}) : null
    return { ...result, issues, display }
  }
  if (action==='structure') {
    const structure = await game.query('check_structure',args.structure)
    if (!structure.ok || !args.mark) return structure
    const markers = Object.values(structure.differences).flat().filter(d=>d.state!=='unloaded')
      .map(d=>({pos:d.pos,blocked:d.state==='mismatch',label:d.item.name.slice(0,32)}))
    const display=await game.act('show_markers',markers.length?{points:markers}:{})
    return { ...structure, display }
  }
  const chunks = await game.query('check_chunks',{points})
  if (!chunks.ok || !chunks.loaded) return { ...chunks, next:'区块未加载，先恢复沿线供电和回收，不追加订单。' }
  return chunks
}
