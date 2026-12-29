// GTNH 2.9.3，IronChest 6.1.13 和本包 StorageDrawers 的基础容量。
const boxTypes = [
  ['wood', 'minecraft:chest', 0, 27],
  ['iron', 'IronChest:BlockIronChest', 0, 54],
  ['gold', 'IronChest:BlockIronChest', 1, 81],
  ['diamond', 'IronChest:BlockIronChest', 2, 108],
  ['drawer', 'StorageDrawers:fullDrawers1', 0, 64],
]

export function storageOptions(site) {
  const capacity = {}
  for (const box of site.boxes) {
    if (box.group) capacity[box.group] = (capacity[box.group] ?? 0) + box.slots
  }
  const shortage = Object.entries(site.slotDemand).flatMap(([group, slots]) => {
    const missing = slots - (capacity[group] ?? 0)
    if (missing <= 0) return []
    const bulk = site.bulk.filter(b => b.group === group).sort((a, b) => b.stacks - a.stacks)
    return [{ group, missing, bulk }]
  })
  const options = boxTypes.map(([option, registryId, meta, slots]) => {
    let count = 0
    const uses = []
    for (const { group, missing, bulk } of shortage) {
      if (option !== 'drawer') {
        const n = Math.ceil(missing / slots)
        count += n
        uses.push({ group, count: n })
      } else {
        let need = missing
        for (const b of bulk) {
          if (need <= 0) break
          const n = Math.ceil(Math.min(b.stacks, need) / slots)
          uses.push({ group, count: n, filter: b.item })
          count += n
          need -= Math.min(b.stacks, n * slots)
        }
        if (need > 0) uses.push({ group, stillMissingSlots: need })
      }
    }
    let freed = 0
    // 散落在多个小箱的大类可以整体移入大箱。旧箱留在原位，下一次盘点决定它们收哪一类。
    if (!shortage.length && option !== 'wood' && option !== 'drawer') {
      for (const [group,demand] of Object.entries(site.slotDemand)) {
        const current=site.boxes.filter(b=>b.group===group)
        if (current.length<2 || demand>slots || current.some(b=>b.slots>=slots)) continue
        uses.push({group,count:1})
        count++
        freed+=current.length
      }
    }
    if (option==='drawer' && !shortage.length) {
      for (const b of site.bulk) {
        const n=Math.ceil(b.stacks/slots)
        count+=n
        uses.push({group:b.group,count:n,filter:b.item})
      }
    }
    if (option==='drawer' && shortage.length===1 && !count) {
      const b=site.bulk.find(b=>b.stacks===site.slotDemand[b.group] && b.group!==shortage[0].group &&
        site.boxes.some(box=>box.group===b.group && box.slots>=shortage[0].missing))
      if (b) {
        count=Math.ceil(b.stacks/slots)
        freed=site.boxes.filter(box=>box.group===b.group).length
        uses.splice(0,uses.length,{group:b.group,count,filter:b.item})
      }
    }
    return { option, registryId, meta, slots, count, uses, freed, optional:!shortage.length }
  }).filter(o => o.count)
  return { shortage, options }
}

// 两个普通箱成对，换类别或放第三个时留出间隔。行间留通道，避免前后的箱子也合并。
export function storageGrid(groups, wood) {
  const layout=[]
  let x=1,z=1,width=0
  for (let i=0;i<groups.length;) {
    const size=wood && groups[i]===groups[i+1]?2:1
    if (x+size>31) { x=1; z+=2 }
    for (let j=0;j<size;j++) layout.push({x:x+j,z})
    width=Math.max(width,x+size+1)
    x+=size+(wood?1:0)
    i+=size
  }
  return {layout,width,length:z+2}
}

function requiredPositions(site) {
  return [...site.boxes, ...site.drawers].map(b => b.pos)
}

export async function storage(game, { action, radius = 16, positions, option }) {
  const params = { radius }
  if (positions) params.positions = positions
  if (action === 'survey') return game.act('inspect_boxes',params)
  const site = await game.query('warehouse_plan', { ...params, useEmptyDrawers:option==='drawer' })
  if (!site.ok) return site
  const { shortage, options } = storageOptions(site)
  const selected = requiredPositions(site)
  const incomplete = site.uninspected.length || site.unavailable.length ||
    (positions && selected.length !== positions.length)
  if (incomplete) {
    return { ok: true, needsInspection: true, site, shortage, next: '先核对未读、被占用或超出范围的箱子。用 survey 只走到目标箱子巡查。未查全前不要花材料。' }
  }
  if (!selected.length) return { ok: false, error: '这个范围没有可读写箱子，请走近仓库或检查仓储权限。' }
  if (action === 'sort') {
    if (shortage.length) return { ok: true, started: false, shortage, options, next: '先补够独立分箱的容量。' }
    return game.act('organize_boxes', { radius, positions: selected, ...(site.filters.length?{ filters:site.filters }:{}) })
  }
  const choices = []
  for (const o of options) {
    const { registryId, meta, count } = o
    const check = await game.query('material_check', { items: [{ registryId, meta }] })
    if (!check.ok) return check
    const { usable, counts } = check.materials[0]
    const make = Math.max(0, count - usable - counts.running - counts.output)
    const cost = make ? await game.query('plan_craft', { registryId, meta, count: make }) : null
    const feasible = !make || !!cost?.craftable
    choices.push({ ...o, make, usable, counts, feasible, materials: cost?.materials ?? [], missing: cost?.missing ?? [],
      readyToPlace: usable >= count, complete: !o.uses.some(u => u.stillMissingSlots) })
  }
  choices.sort((a,b) => Number(b.complete && b.feasible) - Number(a.complete && a.feasible) ||
    a.make - b.make || a.count - b.count || a.slots - b.slots)
  if (action === 'inspect') return { ok: true, site, shortage, choices,
    suggested: choices.find(o => !o.optional && o.complete && o.feasible)?.option ?? null, next: shortage.length
      ? '按实际缺口选方案。制作、放置和整理分别核对。允许使用空抽屉时用 option=drawer 重新 inspect，核对 filters 后同参数 sort。'
      : '可按指定范围执行 sort。完成后复查分箱，带特殊数据或不可堆叠的物品留在原箱。' }
  const choice = choices.find(o => o.option === option)
  if (!choice || !choice.feasible) throw new Error('请按最新检查选择能负担的扩容方案。')
  const { registryId, meta, count, make } = choice
  if (action === 'craft') {
    if (!make) return { ok: true, started: false, choice, next: '检查已备料、在途和待取的容器。' }
    return game.act('start_craft', { registryId, meta, count: make })
  }
  if (action !== 'preview' || !choice.readyToPlace) throw new Error('请先把所选容器备齐，再看扩容投影。')
  if (count>128) throw new Error('请分成几个较小的仓区扩容。')
  const groups = choice.uses.flatMap(u => Array(u.count ?? 0).fill(u.group))
  const {layout,width,length}=storageGrid(groups,registryId==='minecraft:chest')
  const free = await game.query('survey_site', { width, length, height: 2, radius:Math.min(48,Math.max(3,radius)) })
  if (!free.ok || !free.sites.length) return { ok: false, error: '附近没有能放下这些箱子的空地，请分区扩容。' }
  const distance = (p,q) => Math.abs(p.x-q.x) + Math.abs(p.y-q.y) + Math.abs(p.z-q.z)
  const closest = s => Math.min(...selected.map(pos => distance(s.first,pos)))
  const s = free.sites.sort((a,b) => closest(a)-closest(b))[0]
  const blocks = layout.map(({x,z}) => ({ registryId, meta, pos: {
    x: s.first.x + x*s.widthX + z*s.depthX, y: s.first.y,
    z: s.first.z + x*s.widthZ + z*s.depthZ,
  } }))
  const result = await game.act('preview_layout', { label: '仓储扩容', blocks })
  return { ...result, blocks, uses: choice.uses }
}
