import test from 'node:test'
import assert from 'node:assert/strict'
import { ore } from '../ore.js'

const pos={x:1,y:61,z:3}
const raw={registryId:'ore',meta:1},product={registryId:'dust',meta:2}
const station={pos,controllable:true,formed:true,active:false,ports:{connected:true}}
function rig(overrides={}) {
  const calls=[]
  const result={
    steam_ore:{models:[{role:'wash',model:2,existing:[station]},{role:'hammer',model:4,existing:[]}]},
    machine_shape:{structure:true,width:3,length:3,height:3,maxX:1,minY:0,minZ:0},
    survey_site:{sites:[{first:pos,widthX:0,widthZ:1,depthX:1,depthZ:0,forward:'EAST'}]},
    check_structure:{differences:{61:[{state:'missing'}]},materials:[{...raw,count:4}]},
    material_check:{materials:[{item:raw,usable:2,counts:{stored:2,held:2}}]},
    preview_layout:{phase:'awaiting_player'},
    workshop_result:{orders:[{steps:[{trial:true,pos,steamMulti:true,target:product}]}]},
    machine_status:{device:station},probe_controller:{phase:'completed',formed:true},
    trial_batch:{phase:'completed',received:2,task:'p',verified:true,product,position:pos,remaining:6,receipt:'proof'},
    ...overrides,
  }
  const query=async (name,args,opts)=>{
    calls.push({name,args,opts})
    assert.ok(result[name],name)
    return {ok:true,...result[name]}
  }
  return {calls,query,call:(via,...args)=>query(...args)}
}

test('优先已有设备，按模板和场地方向预览，只列缺料',async()=>{
  const game=rig()
  const result=await ore(game,{action:'layout',roles:['hammer','wash'],id:'p'})
  assert.equal(result.blocks.length,1)
  assert.equal(result.blocks[0].facing,'WEST')
  assert.equal(result.blocks[0].meta,4)
  assert.deepEqual(result.missing,[{...raw,count:2}])
  assert.equal(result.reuse[0].role,'wash')
  assert.equal(result.phase,'awaiting_player')
  assert.equal(game.calls.at(-1).opts.id,'p')
})

test('逐矿种扣除在制、待取并保留任务用量',async()=>{
  const only={raw,product,count:12}
  const game=rig({
    material_check:{materials:[{usable:1,counts:{held:2,stored:3}},{usable:1,counts:{running:4,output:2}}]},
    workshop_plan:{plan:'p',orders:[{ready:true,raw,item:product,directCast:true,steps:[{stage:1,kind:'TIC_SMELTERY_MELT',inputs:[raw],target:product}]}]},
    cast_ore:{phase:'completed',task:'casting',received:5},
  })
  const result=await ore(game,{action:'plan',ores:[only]})
  assert.equal(result.routes[0].make,5)
  assert.equal(result.routes[0].reserved,4)
  assert.equal(result.routes[0].tinkers,true)
  assert.deepEqual(game.calls.at(-1).args.orders,[{...product,raw,count:5}])
  const cast=await ore(game,{action:'cast',order:1,plan:result.plan,id:'casting'})
  assert.equal(cast.received,5)
  assert.equal(game.calls.at(-1).opts.id,'casting')
  assert.deepEqual(game.calls.at(-1).args,{plan:'p',order:1})
  const locked=rig({material_check:{materials:[{usable:0,counts:{held:1,stored:0}},{usable:0,counts:{running:0,output:0}}]}})
  assert.equal((await ore(locked,{action:'plan',ores:[only]})).started,false)
  assert.equal(locked.calls.length,1)
})

const trial={action:'trial',order:1,stage:1,id:'p',plan:'plan-1'}
test('未确认成形、供能不足、设备忙或仓室已换时不投料',async()=>{
  for (const overrides of [{probe_controller:{phase:'failed'}},{probe_controller:{phase:'running'}},{probe_controller:{phase:'completed',formed:false}},
    ...[{formed:null},{active:true},{underpowered:true},{ports:{connected:false}},{controllable:false}].map(x=>({machine_status:{device:{...station,...x}}}))]) {
    const game=rig(overrides)
    await ore(game,trial)
    assert.equal(game.calls.some(c=>c.name==='trial_batch'),false)
  }
})

test('试产核对工位和实收，不自动续单或入库',async()=>{
  const game=rig()
  const result=await ore(game,trial)
  assert.equal(result.received,2)
  assert.equal(result.receipt,'proof')
  assert.deepEqual(game.calls.filter(c=>c.opts).map(c=>c.opts.id),['p.probe','p'])
  for (const mismatch of [{verified:false},{received:0},{position:{...pos,y:5}},{product:raw},{remaining:1,receipt:null}]) {
    const other=rig({trial_batch:{phase:'completed',verified:true,received:2,position:pos,product,...mismatch}})
    assert.equal((await ore(other,trial)).phase,'blocked')
  }
})
