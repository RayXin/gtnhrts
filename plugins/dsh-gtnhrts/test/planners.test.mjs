import { test } from 'node:test'
import assert from 'node:assert/strict'
import { quests, bottlenecks } from '../workshop.js'
import { storageOptions, storageGrid } from '../storage.js'
import { dependencies, channels, allocateCPUs, network } from '../network.js'
import { powerBudget, startup, engineering } from '../engineering.js'
import { atSite, lineLayout, machineIssues } from '../factory.js'
import { expedition, oreRoutes } from '../logistics.js'

test('每类独占箱子，大宗物品另算单格抽屉，不用木材空位抵扣矿石缺口',()=>{
  const site={ boxes:[{group:'WOOD',slots:27}], slotDemand:{WOOD:3,ORE:65,PART:1},
    bulk:[{group:'ORE',item:'iron',stacks:65}] }
  const { options,shortage }=storageOptions(site)
  assert.deepEqual(shortage.map(g=>g.group),['ORE','PART'])
  const byType=Object.fromEntries(options.map(o=>[o.option,o]))
  assert.equal(byType.wood.count,4)
  assert.equal(byType.iron.count,3)
  assert.equal(byType.diamond.count,2)
  assert.deepEqual(byType.drawer.uses,[{group:'ORE',count:2,filter:'iron'},{group:'PART',stillMissingSlots:1}])
})

test('配方按批取整，余量和空单元供下一单使用，成品足够时不会展开',()=>{
  const p={inputs:{dust:3,cell:1},outputs:{wire:6,empty:1}}
  const r=dependencies([{goods:'wire',count:7},{goods:'wire',count:3},{goods:'empty',count:2}],[p],{cell:2,dust:4})
  assert.equal(r.steps.length,1)
  assert.equal(r.steps[0].runs,2)
  assert.deepEqual(r.missingOrUnpatterned,{dust:2})
  assert.deepEqual(r.spare,{wire:2})
})

test('循环消耗启动料不能靠当前批的返还，多个样板不能随便挑一个',()=>{
  const p={inputs:{B:1},outputs:{A:1}}
  const r=dependencies([{goods:'A',count:1}],[p,{inputs:{A:1},outputs:{B:1}}])
  assert.deepEqual(r.cycles,[['A','B','A']])
  assert.equal(dependencies([{goods:'A',count:1}],[p,p]).alternatives.A.length,2)
})

test('留出小 CPU 接急单，忙碌和暂停的 CPU 不派单',()=>{
  const cpus=[{id:1,bytes:10},{id:2,bytes:40},{id:3,bytes:100,busy:true},{id:4,bytes:22,suspended:true}]
  const setup=allocateCPUs([{bytes:30},{bytes:9}],cpus,true)
  assert.equal(setup.reserved,1)
  assert.equal(setup.assignments[0].cpu,2)
  assert.ok(setup.assignments[1].reason)
  assert.equal(allocateCPUs([{bytes:8,urgent:true}],cpus,true).assignments[0].cpu,1)
})

test('按实际连接区分同频隧道，未知负载保留为空，致密线接近上限单独标注',()=>{
  const part=(x,output,face)=>({pos:{x,y:20,z:60},parts:[{face:'UP',tunnel:{me:true,frequency:'18fd',output}}],
    cable:{capacity:32,faces:{[face]:{min:28,max:32,connected:true}}}})
  const nodes=[part(2,false,'EAST'),part(3,true,'WEST'),part(4,true,'WEST')]
  const r=channels(nodes,[],[{name:'A',devices:10},{name:'B',devices:6}])
  assert.equal(r.pairs.length,2)
  assert.equal(r.pairs[0].inspect,false)
  assert.equal(r.pairs[0].demand,null)
  assert.equal(r.pairs[1].inspect,true)
  assert.equal(r.congested[0].confirmed,false)
  assert.deepEqual(r.moves,[{from:'A',to:'B',count:2}])
})

test('同一台机器上有不同流体配方时提示隔离进料',async()=>{
  const terminal={ok:true,interface:{blocking:false},visiblePatterns:[]}
  const installed=['a','b'].map(k=>({machine:'reactor',inputs:{['f:'+k]:10},outputs:{[k]:1}}))
  const r=await network({query:async()=>terminal},{action:'check',installed,orders:[{goods:'b',count:1}]})
  assert.equal(r.splitInputs,true)
  assert.equal(r.blocking.blocking,false)
})

test('逐段扣线损和分流，分别报告正常与开机峰值',()=>{
  const wire={blocks:3,loss:1,amps:2,voltage:32}
  const load={minVoltage:28,maxVoltage:32,eu:28,normal:10}
  const r=powerBudget({voltage:32,amps:2},[wire,wire],[{...load,segment:0},{...load,segment:1}])
  assert.deepEqual(r.lines.map(l=>[l.peakAmps,l.normalAmps]),[[3,2],[2,1]])
  assert.equal(r.demand[1].delivered,26)
  assert.equal(r.demand[1].undervoltage,true)
  assert.equal(r.safe,false)
})

test('启动优先保留运行负载，供水未知时不安排新增耗汽',()=>{
  const r=startup([{name:'a',steam:2},{name:'b',eu:10},{name:'c',eu:20,running:true},{name:'d',eu:2}],22,5,false)
  assert.deepEqual(r.start,['d'])
  assert.equal(r.remainingEu,0)
  assert.equal(r.hold.length,2)
})

test('按炉体宽度、控制器高度与场地朝向布局，工位之间留空',()=>{
  const small={structure:false,width:1,length:1,height:1,maxX:0,minY:0,minZ:0}
  const furnace={structure:true,width:3,length:3,height:4,maxX:1,minY:-1,minZ:0}
  const layout=lineLayout([{add:2,model:140},{add:1,model:200,circuit:9}],new Map([[140,furnace],[200,small]]))
  assert.deepEqual([layout.width,layout.length,layout.height],[11,5,4])
  const b=atSite(layout.units,{first:{x:10,y:60,z:5},widthX:0,widthZ:1,depthX:1,depthZ:0,forward:'EAST'})
  assert.deepEqual(b[0].block.pos,{x:11,y:61,z:7})
  assert.equal(b[1].block.pos.z,11)
  assert.equal(b[0].block.facing,'WEST')
  assert.equal(b[2].block.circuit,9)
})

test('故障先查已知的上游阻塞，不把缺少读数当成已检查',()=>{
  const pos={x:4,y:6,z:4}
  const r=machineIssues([{pos,requiresRedstone:true},{pos:{...pos,x:5}}],[{pos,loaded:true,readable:true,redstone:false,vent:{blocked:true}}])
  assert.deepEqual(r.upstream.problems,['排汽口受阻','未收到红石信号','尚未巡查'])
  assert.equal(r.issues.length,2)
})

test('概率副产物不能作为确定产量计入开采计划',()=>{
  const formula={inputs:[{id:'ore',amount:2,chance:10000}],outputs:[{id:'a',amount:2,chance:10000},{id:'b',amount:4,chance:1000}]}
  const r=oreRoutes([{formula}],'ore','a',3,1,2)[0]
  assert.equal(r.gather,3)
  assert.equal(r.byproductRisk,true)
  assert.equal(oreRoutes([{formula}],'ore','b',3,1,0)[0].runs,null)
})

test('出发清单的重复需求不会再次使用已经分配的背包库存',()=>{
  const item={registryId:'minecraft:coal',count:4}
  const r=expedition({inventory:[item]},'月球',[item,item])
  assert.deepEqual(r.manifest.map(i=>i.pack),[0,4])
  assert.ok(r.checkInGame.some(i=>i.includes('氧气')))
})


test('任务书通配耐久的物品留给选材，其他物品正常合并规划',async()=>{
  const calls=[]
  const game={query:async(name,args)=>{
    calls.push([name,args])
    if (name==='quest_workshop') return {ok:true,collectFirst:[],estimatedOrders:[
      {registryId:'flint',meta:32767,count:1},{registryId:'steel',meta:4,count:8}]}
    if (name==='material_check') return {ok:true,materials:[]}
    return {ok:true}
  }}
  const result=await quests(game,{action:'supplies',targets:['88']})
  assert.deepEqual(result.chooseVariant.map(r=>r.registryId),['flint'])
  assert.deepEqual(calls[1][1].items,[{registryId:'steel',meta:4}])
  assert.deepEqual(calls[2][1].orders,[{registryId:'steel',meta:4,count:8}])
})

test('区分出口未读和满罐，按剩余生产时间排序',()=>{
  const [a,b,c]=bottlenecks([{tank:{capacity:100},safeBatches:4,ticksLeft:1200},
    {tank:{capacity:0},safeBatches:0,ticksLeft:0},{tank:{capacity:60},safeBatches:0,ticksLeft:0}])
  assert.equal(a.unverified,true)
  assert.equal(a.full,false)
  assert.equal(b.full,true)
  assert.equal(c.seconds,60)
})

test('容量充足时只建议能减少占箱数的升级，单一大宗可释放旧箱',()=>{
  const site={boxes:[{group:'STONE',slots:27},{group:'STONE',slots:27}],slotDemand:{STONE:44},
    bulk:[{group:'STONE',item:'cobble',stacks:44}]}
  const {options}=storageOptions(site)
  assert.ok(options.every(o=>o.optional))
  assert.equal(options.find(o=>o.option==='iron').freed,2)
  site.slotDemand.METAL=1
  const drawer=storageOptions(site).options.find(o=>o.option==='drawer')
  assert.equal(drawer.count,1)
  assert.equal(drawer.freed,2)
  assert.deepEqual(drawer.uses,[{group:'STONE',count:1,filter:'cobble'}])
})

test('管线中间标记省略标签，未核对的误连点不进施工清单',async()=>{
  const calls=[]
  const blocks=[1,2,3].map(x=>({x,y:64,z:0}))
  const game={query:async()=>({ok:true,kind:'pipe',blocks,possibleConnections:[{pos:blocks[1]}]}),
    act:async(name,args)=>{calls.push([name,args]);return {ok:true}}}
  const lines=[{kind:'pipe',block:{registryId:'gregtech:gt.blockmachines',meta:1}}]
  await engineering(game,{action:'route',mark:true,lines})
  assert.equal(calls[0][0],'show_markers')
  assert.deepEqual(calls[0][1].points[1],{pos:blocks[1],blocked:true})
  assert.equal((await engineering(game,{action:'preview',lines})).started,false)
  assert.equal(calls.length,1)
})

test('分排扩容留走道，普通箱不会跨类别或三联',()=>{
  const groups=['wood','wood','wood','stone',...Array(46).fill('ore')]
  const grid=storageGrid(groups,true)
  assert.ok(grid.width<=32 && grid.length>3 && grid.length<=32)
  assert.deepEqual(grid.layout.slice(0,4).map(p=>p.x),[1,2,4,6])
  for (const [i,p] of grid.layout.entries()) {
    const next=grid.layout.filter(q=>Math.abs(p.x-q.x)+Math.abs(p.z-q.z)===1)
    assert.ok(next.length<=1)
    if (next.length) assert.equal(groups[i],groups[grid.layout.indexOf(next[0])])
  }
})
