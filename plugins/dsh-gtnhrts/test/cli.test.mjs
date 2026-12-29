import { test } from 'node:test'
import assert from 'node:assert/strict'
import { createServer } from 'node:http'
import { spawn } from 'node:child_process'
import { once } from 'node:events'
import { fileURLToPath } from 'node:url'

const path=fileURLToPath(new URL('../cli.js',import.meta.url))

async function run(t,mode,body,reply,inWorld=true) {
  const requests=[]
  const server=createServer(async(req,res)=>{
    res.setHeader('content-type','application/json')
    if (req.url==='/api/v1/health')
      return res.end(JSON.stringify({ok:true,mod:'gtnhrts',inWorld,authRequired:true,version:'test'}))
    assert.equal(req.headers.authorization,'Bearer offline')
    assert.equal(req.url,'/api/v1/harness')
    let data=''
    for await (const part of req) data+=part
    const request=JSON.parse(data)
    requests.push(request)
    const result=reply(request,requests.length)
    if (result===null) return res.destroy()
    res.end(JSON.stringify(result))
  })
  t.after(()=>server.close())
  server.listen(0,'127.0.0.1')
  await once(server,'listening')
  const child=spawn(process.execPath,[path,mode],{env:{...process.env,
    GTNH_RTS_TOKEN:'offline',GTNH_RTS_PORT:String(server.address().port)}})
  let output='',errors=''
  child.stdout.on('data',data=>output+=data)
  child.stderr.on('data',data=>errors+=data)
  const done=once(child,'close')
  child.stdin.end(body)
  const [code]=await done
  assert.equal(errors,'')
  return {code,requests,replies:output.trim().split('\n').map(s=>JSON.parse(s))}
}

const query={name:'food_status',query:true}
const order={name:'taste_food',query:false,id:'a',waitSeconds:2}
test('Waits outside the game and only prints the selected result once',async t=>{
  const input={...query,until:{field:'canEat',equals:true},waitSeconds:3,select:['points']}
  const r=await run(t,'run',JSON.stringify(input),(_,i)=>({ok:true,canEat:i>1,points:37,rows:[{},{}]}))
  assert.equal(r.requests.length,2)
  assert.deepEqual(r.replies,[{ok:true,points:37}])
})

test('One action despite pending and unchanged polls, player pause blocks the next step',async t=>{
  const r=await run(t,'run',JSON.stringify([order,query]),(_,i)=>({ok:true,task:'a',phase:['started','running','paused'][i-1]}))
  assert.equal(r.requests.filter(x=>x.name).length,1)
  assert.equal(r.replies[0].remaining,1)
  assert.equal(r.replies[0].results[0].phase,'paused')
})

test('A lost receipt never resubmits and can be looked up after disconnect',async t=>{
  const r=await run(t,'stream',[order,{op:'status',id:'a'}].map(x=>JSON.stringify(x)).join('\n'),
    (_,i)=>i===1?null:{ok:false,task:'a',phase:'failed',code:'disconnected'},false)
  assert.equal(r.requests.length,2)
  assert.equal(r.replies[0].phase,'unknown')
  assert.equal(r.replies[0].task,'a')
  assert.equal(r.replies[1].code,'disconnected')
})

test('An unrelated idle response cannot count as completion',async t=>{
  const r=await run(t,'run',JSON.stringify([order,query]),(_,i)=>i===1?{ok:true,phase:'started',task:'a'}:{ok:true,phase:'idle'})
  assert.equal(r.code,1)
  assert.equal(r.replies[0].results[0].phase,'unknown')
  assert.equal(r.requests.length,2)
})

test('Validate the entire batch envelope before a side effect',async t=>{
  for (const invalid of [{...query,waitSecond:2},{op:'ore',arguments:{action:'typo'}}]) {
    const r=await run(t,'run',JSON.stringify([order,invalid]),()=>null)
    assert.equal(r.requests.length,0)
    assert.equal(r.code,1)
  }
})

test('Invalid configuration still returns a single JSON error',async ()=>{
  const child=spawn(process.execPath,[path,'status'],{env:{...process.env,GTNH_RTS_PORT:'bad-port'}})
  let output='',errors=''
  child.stdout.on('data',data=>output+=data)
  child.stderr.on('data',data=>errors+=data)
  const [code]=await once(child,'close')
  assert.equal(code,1)
  assert.equal(errors,'')
  assert.match(JSON.parse(output).error,/GTNH_RTS_PORT/)
})

test('A projected result still supplies the real source slot and position for the next action',async t=>{
  const steps=[{name:'observe',query:true,arguments:{view:'blocks'},select:['total']},
    {name:'transfer',id:'take1',query:false,arguments:{pos:{ref:{$ref:'0.rows.0.ref'}},direction:'take',count:3,registryId:'a:b'}}]
  const r=await run(t,'run',JSON.stringify(steps),(_,i)=>i===1?
    {ok:true,total:1,rows:[{ref:'lab-42'}]}:{ok:true,phase:'completed',task:'take1',received:3})
  assert.deepEqual(r.requests[1].arguments.pos,{ref:'lab-42'})
  assert.deepEqual(r.replies[0].results[0],{ok:true,total:1})
  assert.equal(r.replies[0].results[1].received,3)
})

test('A missing reference preserves earlier receipts and stops before another side effect',async t=>{
  const steps=[order,{...order,id:'b',arguments:{pos:{$ref:'0.missing'}}},query]
  const r=await run(t,'run',JSON.stringify(steps),()=>({ok:true,phase:'completed',task:'a'}))
  assert.equal(r.requests.length,1)
  assert.equal(r.replies[0].remaining,1)
  assert.equal(r.replies[0].results[0].task,'a')
  assert.match(r.replies[0].results[1].error,/missing/)
})

test('A planner can consume the previous map from stdin without ticking a machine',async t=>{
  const steps=[{name:'map_area',query:true,select:[]},{op:'blueprint',arguments:{action:'plan',
    origin:{$ref:'0.center'},rotate:90,mirror:'x',copies:2,step:[0,0,1],
    parts:[{from:[1,0,0],to:[2,0,0],registryId:'m:b',facing:'east',circuit:2}]}}]
  const r=await run(t,'run',JSON.stringify(steps),()=>({ok:true,center:{x:10,y:64,z:15}}))
  assert.equal(r.requests.length,1)
  const plan=r.replies[0].results[1]
  assert.deepEqual(plan.materials,{'m:b@0':4})
  assert.deepEqual(plan.blocks.at(-1),{registryId:'m:b',meta:0,pos:{x:9,y:64,z:13},facing:'NORTH',circuit:2})
})

test('Rejects an incomplete layout or a forward reference before an earlier debit',async t=>{
  for (const invalid of [
    {op:'blueprint',arguments:{action:'preview',parts:[]}},
    {...order,id:'b',arguments:{pos:{$ref:'1.pos'}}},
    {...order,id:'b',arguments:{pos:{$ref:'0..pos'}}}
  ]) {
    const r=await run(t,'run',JSON.stringify([order,invalid]),()=>null)
    assert.equal(r.requests.length,0)
    assert.equal(r.replies[0].ok,false)
  }
})

test('Uses the trial task receipt directly and retains the measured delta under projection',async t=>{
  const trial={ok:true,phase:'completed',task:'a',verified:true,received:1,remaining:2,receipt:'verified'}
  const steps=[{...order,name:'trial_batch',select:[]},
    {...order,id:'b',name:'finish_trial',arguments:{receipt:{$ref:'0.receipt'}}}]
  const r=await run(t,'run',JSON.stringify(steps),(_,n)=>n===1?trial:{ok:true,task:'b',phase:'completed',received:2})
  assert.deepEqual(r.requests[1].arguments,{receipt:'verified'})
  assert.deepEqual(r.replies[0].results[0],trial)
})

test('Duplicate cells are merged, competing blueprints cannot reach the preview API',async t=>{
  const part={from:[0,0,0],registryId:'m:b'}
  const step={op:'blueprint',arguments:{action:'preview',origin:{x:2,y:64,z:3},parts:[part,part]}}
  const result=await run(t,'run',JSON.stringify(step),r=>({ok:true,phase:'awaiting_player',task:r.id}))
  assert.equal(result.requests[0].name,'preview_layout')
  assert.equal(result.requests[0].arguments.blocks.length,1)
  step.arguments.parts[1]={...part,meta:2}
  const conflict=await run(t,'run',JSON.stringify(step),()=>null)
  assert.match(conflict.replies[0].error,/冲突/)
  assert.equal(conflict.requests.length,0)
})

test('ME preparation gets a job-bound quote without starting the CPU',async t=>{
  const goods='i:minecraft:iron_ingot:0'
  const steps=[
    {op:'ae',arguments:{action:'stock',query:'iron',craftable:true},select:[]},
    {op:'ae',arguments:{action:'quote',goods:{$ref:'0.rows.0.goods'},count:8,id:'me-1'},select:[]},
    {op:'ae',arguments:{action:'review',quote:{$ref:'1.quote'}}}]
  const r=await run(t,'run',JSON.stringify(steps),(request,i)=>[
    {ok:true,rows:[{goods}]},{ok:true,phase:'started',task:'me-1'},
    {ok:true,phase:'completed',task:'me-1',quote:'q1',ready:false,blocked:'缺料'},
    {ok:true,quote:'q1',ready:false,rows:[{missing:3}]}
  ][i-1])
  assert.equal(r.code,0)
  assert.deepEqual(r.requests.map(x=>x.name),['ae_stock','ae_quote',undefined,'ae_review'])
  assert.deepEqual(r.requests[1].arguments,{goods,count:8})
  assert.deepEqual(r.requests[3].arguments,{quote:'q1'})
  assert.equal(r.replies[0].results[1].blocked,'缺料')
})

test('A submit without proof stops the batch, delivery only polls stock',async t=>{
  const step={op:'ae',arguments:{action:'submit',quote:'q1',id:'me-2'}}
  const delivery={op:'ae',arguments:{action:'delivery',quote:'q1',waitSeconds:3},select:[]}
  const r=await run(t,'stream',[JSON.stringify([step,step]),JSON.stringify(delivery)].join('\n'),(request,i)=>
    i===1?{ok:true,task:'me-2',phase:'unverified',sent:true,quote:'q1'}:
      {ok:true,delta:i===2?1:8,reached:i===3})
  assert.deepEqual(r.requests.map(x=>x.name),['ae_submit','ae_delivery','ae_delivery'])
  assert.equal(r.replies[0].remaining,1)
  assert.deepEqual(r.replies[1],{ok:true,delta:8,reached:true})
})

test('Scans the bus once, selects the terminal face and closes that exact opening after inspection',async t=>{
  const steps=[
    {name:'ae_scan',query:true,select:[]},
    {op:'ae',arguments:{action:'open',pos:{ref:{$ref:'0.rows.0.ref'}},face:{$ref:'0.rows.0.parts.0.face'},id:'open-1'},select:[]},
    {op:'ae',arguments:{action:'stock',query:'planks'},select:['rows.0.stored']},
    {op:'ae',arguments:{action:'close',openedBy:{$ref:'1.openedBy'},id:'close-1'},select:[]}]
  const r=await run(t,'run',JSON.stringify(steps),(request,n)=>[
    {ok:true,rows:[{ref:'test-1',parts:[{terminal:true,face:'NORTH'}]}]},
    {ok:true,phase:'completed',task:'open-1',openedBy:'open-1'},
    {ok:true,rows:[{stored:6}]},
    {ok:true,phase:'acknowledged',closed:true,task:'close-1'}
  ][n-1])
  assert.equal(r.code,0)
  assert.deepEqual(r.requests[1].arguments,{pos:{ref:'test-1'},face:'NORTH'})
  assert.deepEqual(r.requests[3].arguments,{openedBy:'open-1'})
  assert.equal(r.replies[0].results[2]['rows.0.stored'],6)
  assert.equal(r.replies[0].results[3].closed,true)
})

test('Explicit ME order keeps both ids stable and waits for the requested net stock change',async t=>{
  const step={op:'ae',arguments:{action:'order',id:'parts',goods:'i:minecraft:planks:0',count:6,waitSeconds:3},select:[]}
  const r=await run(t,'stream',[step,step].map(v=>JSON.stringify(v)).join('\n'),({name,id},i)=>
    name==='ae_quote'?{ok:true,task:id,phase:'completed',ready:true,quote:'q'}:
    name==='ae_submit'?{ok:true,task:id,phase:'unverified',sent:true,quote:'q'}:
      {ok:true,quote:'q',delta:i===3?2:6,reached:i!==3})
  assert.equal(r.code,0)
  assert.deepEqual(r.requests.filter(x=>x.id).map(x=>x.id),['parts.quote','parts','parts.quote','parts'])
  assert.equal(r.requests.filter(x=>x.name==='ae_delivery').length,3)
  assert.deepEqual(r.replies[0],{ok:true,phase:'completed',task:'parts',sent:true,quote:'q',delta:6,reached:true,requested:6,evidence:'netStock'})
  assert.deepEqual(r.replies[1],r.replies[0])
})

test('ME order stops before a protected ingredient and after a lost submission receipt',async t=>{
  const step={op:'ae',arguments:{action:'order',id:'parts',goods:'i:minecraft:planks:0',count:8}}
  const blocked=await run(t,'run',JSON.stringify([step,step]),({id})=>
    ({ok:true,phase:'completed',task:id,quote:'q',ready:false,blocked:'预留'}))
  assert.equal(blocked.requests.length,1)
  assert.equal(blocked.replies[0].phase,'blocked')
  const lost=await run(t,'run',JSON.stringify([step,step]),({id},i)=>
    i===1?{ok:true,phase:'completed',task:id,quote:'q',ready:true}:null)
  assert.deepEqual(lost.requests.map(x=>x.name),['ae_quote','ae_submit'])
  assert.equal(lost.replies[0].phase,'unknown')
  assert.equal(lost.replies[0].results[0].quote,'q')
})

const ironPattern={inputs:{'i:minecraft:iron_ingot:0':9},outputs:{'i:minecraft:iron_block:0':1}}
const encodeIron={op:'ae',arguments:{action:'encode',id:'metal',patterns:[{goods:'i:minecraft:iron_block:0',recipe:0}]}}

test('ME encoding waits for blank, processing mode, exact draft, receipt and an empty grid',async t=>{
  const empty={inputs:{},outputs:{}}
  const views=[
    [0,true,empty],[1,true,empty],[1,false,empty],[1,false,ironPattern],
    [0,false,ironPattern],[0,false,ironPattern,true],[0,false,empty,true]
  ]
  const stages=[{preparing:'blank',expected:1},{preparing:'processing'},{draft:'q',pattern:ironPattern}]
  const r=await run(t,'run',JSON.stringify(encodeIron),({id,name})=>{
    if (name==='pattern_draft') return {ok:true,rows:[{pattern:ironPattern,issues:[]}]}
    if (name==='ae_terminal') {
      const [blank,crafting,draft,received]=views.shift()
      return {ok:true,openedBy:'term',pattern:{blank,crafting,draft},visiblePatterns:received?[ironPattern]:[]}
    }
    const result=name==='pattern_stage'?stages.shift():name==='pattern_encode'?{submitted:true}:{verified:true}
    return {task:id,ok:true,phase:'acknowledged',...result}
  })
  assert.deepEqual(r.requests.filter(x=>x.id).map(x=>x.id),
    ['metal.0.s0','metal.0.s1','metal.0.s2','metal.0.encode','metal.0.clear'])
  assert.deepEqual(r.replies[0],{ok:true,phase:'completed',written:[0],skipped:[]})
  assert.equal(views.length,0)
})

test('ME encoding stops on handover and never clears or repeats a lost encoding request',async t=>{
  for (const takeover of [true,false]) {
    let reads=0
    const r=await run(t,'run',JSON.stringify([encodeIron,encodeIron]),({id,name})=>{
      if (name==='pattern_draft') return {ok:true,rows:[{pattern:ironPattern,issues:[]}]}
      if (name==='ae_terminal') return {ok:true,openedBy:++reads===2&&takeover?null:'term',
        pattern:{blank:1,draft:ironPattern},visiblePatterns:[]}
      if (name==='pattern_stage') return {ok:true,task:id,phase:'acknowledged',draft:'q',pattern:ironPattern}
      return null
    })
    assert.equal(r.requests.filter(x=>x.name==='pattern_encode').length,takeover?0:1)
    assert.equal(r.requests.some(x=>x.name==='pattern_complete'),false)
    assert.equal(r.replies[0].phase,takeover?'unverified':'unknown')
  }
})

test('Factory batch waits for trial verification, finishes the remainder and deposits each measured receipt',async t=>{
  const step={op:'factory',arguments:{action:'batch',plan:'p',id:'lv',order:2,stage:4,box:{ref:'west'}}}
  const r=await run(t,'run',JSON.stringify(step),({name,id})=>({
    ok:true,task:id,phase:'completed',received:2,stored:2,...(name==='trial_batch'?{verified:true,receipt:'q',remaining:2}:{})
  }))
  assert.equal(r.code,0)
  assert.deepEqual(r.requests.map(x=>[x.id,x.name,x.arguments]),[
    ['lv','trial_batch',{plan:'p',order:2,stage:4}],
    ['lv.rest','finish_trial',{receipt:'q'}]
  ])
  assert.deepEqual(r.requests.map(x=>x.storeAt),[{ref:'west'},{ref:'west'}])
  assert.deepEqual(r.replies[0],{task:'lv',ok:true,phase:'completed',received:4,remaining:0,stored:4,verified:true})
})

test('Factory batch stops on unverified, paused, lost and partial results',async t=>{
  const step={op:'factory',arguments:{action:'batch',plan:'p',id:'batch',box:{ref:'chest'}}}
  const proof={ok:true,phase:'completed',verified:true,remaining:4,receipt:'r',received:2,stored:2}
  for (const [first,rest,phase] of [
    [{...proof,verified:false},null,'unverified'],[{...proof,receipt:''},null,'unverified'],
    [proof,{ok:true,phase:'paused'},'paused'],[proof,null,'unknown'],
    [proof,{ok:false,phase:'partial',received:1},'partial']
  ]) {
    const r=await run(t,'run',JSON.stringify([step,step]),({id},i)=>{
      const reply=i===1?first:rest
      return reply && {...reply,task:id}
    })
    assert.equal(r.replies[0].phase,phase)
    assert.equal(r.requests.length,phase==='unverified'?1:2)
    if (phase==='partial') assert.equal(r.replies[0].results[0].received,3)
  }
})

test('Factory batch cannot continue when the first deposit is missing or short',async t=>{
  const step={op:'factory',arguments:{action:'batch',plan:'p',id:'batch',box:{ref:'chest'}}}
  for (const stored of [undefined,1]) {
    const r=await run(t,'run',JSON.stringify(step),({id})=>({
      ok:true,phase:'completed',task:id,verified:true,remaining:2,receipt:'r',received:2,stored
    }))
    assert.deepEqual(r.requests.map(x=>x.name),['trial_batch'])
    assert.equal(r.replies[0].phase,'partial')
    assert.equal(r.replies[0].stored,stored??0)
  }
})

test('Factory routes counts whole runs, keeps jigs and avoids double crediting shared stock',async t=>{
  const step={op:'factory',arguments:{action:'routes',registryId:'test:cell',count:3,limit:1}}
  const r=await run(t,'run',JSON.stringify(step),()=>({ok:true,total:1,rows:[{
    count:2,extra:[],inputs:[
      {count:144,usable:280,examples:[]},{count:1,retained:true,usable:1},
      {count:2,shared:true,usable:5},{count:1,shared:true,usable:5}
    ]
  }]}))
  assert.equal(r.requests[0].arguments.detail,true)
  assert.equal(r.requests[0].arguments.limit,1)
  const route=r.replies[0].rows[0]
  assert.equal(route.batches,2)
  assert.equal(route.nominalOutput,4)
  assert.deepEqual(route.inputs.map(x=>x.required),[288,1,4,2])
  assert.deepEqual(route.inputs.map(x=>x.short),[8,0,undefined,undefined])
  assert.equal(route.extra,undefined)
  assert.equal(route.inputs[0].examples,undefined)
})

test('Factory inspect separates portable stock from tank contents and derives the recipe map from the visit',async t=>{
  const pos={ref:'reactor'}
  const step={op:'factory',arguments:{action:'inspect',id:'read',pos,registryId:'test:cell',count:2}}
  const item={registryId:'fluid:ethylene'}
  const recipe={count:1,tier:1,machine:'reactor',inputs:[{item,count:144,usable:136}]}
  const input={input:true,amount:152,fluid:item}
  const other={input:true,amount:2000,fluid:{registryId:'fluid:water'}}
  for(const [tank,running] of [[input,false],[input,true],[other,false]]) {
    const r=await run(t,'run',JSON.stringify(step),({name,id})=>{
      if (name==='machine_visit') return {ok:true,phase:'completed',task:id}
      if (name==='machine_status') return {ok:true,device:{pos,map:'reactor',tier:1,controllable:true,
        readable:true,lastReading:{running,tanks:[tank,{...input,input:false}]}}}
      return {ok:true,total:3,rows:[{...recipe,tier:2},{...recipe,machine:'large_reactor'},recipe]}
    })
    assert.deepEqual(r.requests.map(x=>x.name),['machine_visit','machine_status','live_recipes'])
    assert.deepEqual(r.requests[0].arguments,{positions:[pos]})
    assert.equal(r.requests[2].arguments.machine,'reactor')
    assert.equal(r.replies[0].rows.length,1)
    const fluid=r.replies[0].rows[0].inputs[0]
    assert.equal(fluid.short,152)
    assert.equal(fluid.inTank,tank===input?152:0)
    assert.equal(fluid.conflict,tank===other?true:undefined)
    assert.equal(fluid.bring,running||tank===other?undefined:136)
    assert.equal(fluid.shortHere,running||tank===other?undefined:0)
  }
})

test('Factory inspect never uses a cached reading when a visit is blocked or interrupted',async t=>{
  const step={op:'factory',arguments:{action:'inspect',id:'read',pos:{ref:'r'},registryId:'test:cell',waitSeconds:0}}
  for(const phase of ['failed','paused','running']) {
    const r=await run(t,'run',JSON.stringify(step),({id})=>({ok:phase!=='failed',phase,task:id}))
    assert.deepEqual(r.requests.map(x=>x.name),['machine_visit'])
    assert.equal(r.replies[0].phase,phase)
  }
})

test('Factory recovery reuses the same receipt even after the interrupted job has been cleared',async t=>{
  const box={ref:'depot'}
  const step={op:'factory',arguments:{action:'recover',id:'recover-1',box}}
  const r=await run(t,'run',JSON.stringify([step,step]),({id})=>({
    ok:true,phase:'completed',task:id,accounted:4,received:1,stored:1
  }))
  assert.deepEqual(r.requests.map(x=>[x.name,x.id,x.storeAt]),[
    ['resume_interrupted_job','recover-1',box],['resume_interrupted_job','recover-1',box]
  ])
  assert.equal(r.replies[0].results[1].stored,1)
})

test('Factory routes keeps source pagination after filtering by tier and circuit',async t=>{
  const step={op:'factory',arguments:{action:'routes',registryId:'fluid:oxygen',maxTier:1,circuit:2,limit:1}}
  const r=await run(t,'run',JSON.stringify(step),({arguments:{offset}})=>offset===0?
    {ok:true,total:4,rows:[{tier:2,circuit:2},{tier:1,circuit:1}],nextOffset:2}:
    {ok:true,total:4,rows:[{tier:1,circuit:2,route:'lv'},{tier:0,circuit:2,route:'ulv'}]})
  assert.deepEqual(r.requests.map(x=>x.arguments.offset),[0,2])
  assert.equal(r.replies[0].nextOffset,3)
  assert.equal(r.replies[0].rows[0].route,'lv')
})
