import { apply as registerPlugin } from '../index.js'
import assert from 'node:assert/strict'
import { writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { saveSnapshot } from '../scene/index.js'
import { create } from '../scene/volume.js'

export const name = 'gtnhrts-test'
export const inject = ['tools']

// 在 SDK 的工具注册表上发起独立调用，全程无需大模型或游戏存档。
export function apply(ctx) {
  setImmediate(async () => {
    const report = join(process.env.DSH_HOME, 'result')
    try {
      await verify(ctx)
      writeFileSync(report, 'ok')
    } catch (error) {
      writeFileSync(report, error.stack)
    }
  })
}

async function verify(ctx) {
  const definitions=[]
  registerPlugin({tools:{register:({name,description,parameters})=>definitions.push({name,description,parameters})}})
  assert.equal(definitions.length,6)
  assert.ok(definitions.every(t=>t.name && t.description && t.parameters))
  const serialized=JSON.stringify(definitions)
  writeFileSync(join(process.env.DSH_HOME,'descriptions'),JSON.stringify({
    tools:definitions.length,chars:[...serialized].length,bytes:Buffer.byteLength(serialized),
  }))
  let id = 0
  async function invoke(name, args = {}, expectError = false) {
    if (['gtnh_quest','gtnh_storage','gtnh_ae','gtnh_logistics','gtnh_factory','gtnh_chemistry','gtnh_engineering'].includes(name)) {
      args={name,arguments:args}
      name='gtnh_plan'
    }
    const call = { type: 'tool-call', id: 'test_' + ++id, name, arguments: JSON.stringify(args) }
    const { results } = await ctx.tools.execute({ calls: [call], signal: AbortSignal.timeout(5000) })
    const { result } = results[0]
    assert.equal(result.isError, expectError, JSON.stringify(result.content))
    return result.value
  }

  process.env.GTNH_SCENE_DIR=join(process.env.DSH_HOME,'scene-test')
  const site=create({dimension:0,origin:{x:-1,y:64,z:-1},facing:'WEST'},{lo:[-1,64,-1],hi:[0,65,0]})
  site.cells.fill(1)
  const {snapshot}=await saveSnapshot(site,{offline:true})
  const scene=args=>invoke('gtnh_plan',{name:'gtnh_scene',arguments:args})
  assert.equal((await scene({action:'inspect',snapshot,columns:true})).air,8)
  const draft=await scene({action:'plan',snapshot,groups:[{id:'store',name:'仓库',kind:'reserve',size:[1,1,1]}]})
  const moved=await scene({action:'plan',base:draft.plan,move:{id:'store',world:[0,0,1]}})
  assert.deepEqual(moved.comparison.edits,['store'])

  const tools = await invoke('gtnh_tools', { names: ['inspect_storage', 'organize_storage', 'unknown'] })
  assert.deepEqual(tools.unavailable, ['unknown'])
  assert.equal(tools.tools.find(t => t.name === 'inspect_storage').via, 'gtnh_query')
  assert.equal(tools.tools.find(t => t.name === 'organize_storage').parameters.properties.radius.type, 'integer')
  assert.equal((await invoke('gtnh_act',{name:'unknown'})).ok,false)
  assert.equal((await invoke('gtnh_query',{name:'organize_storage'})).ok,false)
  assert.equal((await invoke('gtnh_act',{name:'organize_storage',arguments:{radius:'8'}})).ok,false)
  assert.equal((await invoke('gtnh_act',{name:'organize_storage',arguments:{direction:'left'}})).ok,false)
  assert.equal((await invoke('gtnh_act',{name:'run_plan',arguments:{jobs:[
    {tool:'organize_storage',arguments:{radius:8}},
    {tool:'organize_storage',arguments:{extra:true}},
  ]}})).ok,false)
  await invoke('gtnh_storage',{action:'invalid'},true)
  assert.equal((await invoke('gtnh_tools')).tools.length,12)
  const catalog = (await invoke('gtnh_tools',{names:['line_inspection','connect_line']})).tools
  assert.equal(catalog.find(t => t.name === 'line_inspection').via, 'gtnh_query')
  assert.equal(catalog.find(t => t.name === 'connect_line').via, 'gtnh_act')
  const ore = await invoke('gtnh_plan',{ name:'gtnh_ore',arguments:{action:'inspect'} })
  assert.equal(ore.models[0].role,'wash')
  assert.equal((await invoke('gtnh_quest', {action:'search'})).bookSize,3798)
  assert.deepEqual((await invoke('gtnh_storage', {action:'inspect'})).shortage,[])
  assert.deepEqual((await invoke('gtnh_ae', {action:'scan'})).nodes,[])
  assert.equal((await invoke('gtnh_logistics', {action:'expedition',destination:'月球'})).freeSlots,22)
  assert.equal((await invoke('gtnh_factory', {action:'plan',graphIndex:0})).bottleneck.add,1)
  assert.equal((await invoke('gtnh_chemistry', {action:'refinery'})).checks.length,1)
  assert.equal((await invoke('gtnh_engineering', {action:'chunks',points:[{x:1,y:64,z:2}]})).loaded,false)
  const stock = await invoke('gtnh_query', { name: 'inspect_storage', arguments: { radius: 8 } })
  assert.equal(stock.locations[0].items[0].name, '锡锭')
  const preview = await invoke('gtnh_act', { name: 'plan_base' })
  assert.match(preview.next, /rts confirm/)
  assert.equal((await invoke('gtnh_status', { waitSeconds: 10 })).phase, 'awaiting_player')
  assert.equal((await invoke('gtnh_stop')).stopped, true)
  const plan = await invoke('gtnh_act', { name: 'run_plan', arguments: { jobs: [
    { tool: 'organize_storage', arguments: { radius: 8 } },
  ] } })
  assert.equal(plan.phase,'started')
  const done=await invoke('gtnh_status',{task:plan.task,waitSeconds:3})
  assert.equal(done.phase,'completed')
  assert.equal(done.task,plan.task)
  assert.equal((await invoke('gtnh_status')).phase,'paused')
  assert.equal((await invoke('gtnh_status')).phase,'partial')
  assert.equal((await invoke('gtnh_status')).phase,'failed')
}
