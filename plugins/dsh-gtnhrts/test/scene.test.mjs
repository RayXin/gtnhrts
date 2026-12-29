import test from 'node:test'
import assert from 'node:assert/strict'
import { spawn } from 'node:child_process'
import { createServer } from 'node:http'
import { once } from 'node:events'
import { mkdtemp, readFile, rm } from 'node:fs/promises'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { fileURLToPath } from 'node:url'
import { expand } from '../blueprint.js'
import { capture } from '../scene/capture.js'
import { absolute, create, each, get, index, inspect, recorder, relative } from '../scene/volume.js'
import { compare, review, revise } from '../scene/review.js'
import { pack } from '../scene/output.js'
import { model, coordinates } from '../scene/model.js'
import { camera, raster } from '../scene/raster.js'

const origin={x:-16,y:64,z:-1}, frame={dimension:-1,origin,facing:'NORTH'}
const rock={registryId:'minecraft:stone',meta:0}, dirt={registryId:'minecraft:dirt',meta:0}
const machine={registryId:'gregtech:gt.blockmachines',meta:7,machineMeta:1193}
const path={id:'path',name:'双格路',kind:'path',size:[2,1,1],block:'minecraft:stonebrick'}
const grade={id:'site',name:'场地',kind:'grade',size:[1,1,1],top:'minecraft:grass',fill:'minecraft:dirt',clearance:2}

function flat({lo=[-22,56,-6],hi=[-10,70,6],facing='NORTH',cell=([,y])=>y<64?rock:null}={}) {
  const v=create({...frame,facing},{lo,hi}), set=recorder(v)
  each(v,p=>{
    const b=cell(p)
    if (b!==undefined) set(p,b)
  })
  return v
}

test('负坐标的地标、旋转、净空和空洞不会变成空气',()=>{
  const v=flat({facing:'WEST',cell:([x,y,z])=>{
    if (x===-16 && z===-1) {
      if (y===64) return {registryId:'minecraft:wooden_door',meta:0}
      if (y===65) return undefined
    }
    return y<64?rock:null
  }})
  assert.deepEqual(absolute(v,[-2,0,-3]),[-19,64,1])
  assert.deepEqual(relative(v,[-16,64,-1]),[0,0,0])
  const info=inspect(v,{from:[0,-1,0],to:[0,2,0],find:'door',columns:true})
  assert.deepEqual(info,JSON.parse(JSON.stringify(info)))
  assert.equal(info.landmarks.door.count,1)
  assert.equal(info.hits[0].pos.x,-16)
  assert.equal(info.unknown,1)
  assert.equal(info.columns[0].ground,63)
  assert.equal(info.columns[0].headroom,0)
  assert.equal(info.columns[0].stop,'minecraft:wooden_door')
  assert.equal(inspect(v,{from:[9,0,0]}).unknown,1)
})

test('按列填到连续支撑，挖除、替换、复用和待补扫分开',()=>{
  const v=flat({cell:([x,y])=>{
    if (x===-16 && y===62) return null
    if (x===-15 && y===62) return undefined
    if (x===-14 && y===64) return {registryId:'minecraft:grass',meta:0}
    if (x===-13 && y===64) return dirt
    if (x===-13 && y===65) return rock
    return y<64?rock:null
  }})
  const r=review(v,[{...grade,size:[4,1,1]}])
  assert.equal(r.counts.place,2)
  assert.equal(r.counts.reuse,1)
  assert.equal(r.counts.replace,1)
  assert.equal(r.counts.remove,1)
  assert.equal(r.counts.unknown,1)
  assert.deepEqual(r.materials,{'minecraft:dirt@0':1,'minecraft:grass@0':2})
  assert.equal(r.removals.length,2)
  assert.equal(r.replacements.length,1)
  assert.deepEqual(r.issues.map(a=>a.kind),['cavity','support'])
  assert.deepEqual(r.batches[0].parts.map(a=>a.from),[[0,-2,0],[0,0,0]])
})

test('不规则轮廓向外收坡，地面足够高就停，路面替代草皮',()=>{
  const v=flat({cell:([x,y])=>y<=(x===-17?63:60)?rock:null})
  const {size,...spec}=grade
  const r=review(v,[{...spec,outline:[[0,0],[2,0],[2,1],[1,1],[1,2],[0,2]],slope:{width:2,drop:1}},path])
  assert.equal(r.materials['minecraft:grass@0']>=1,true)
  assert.equal(r.materials['minecraft:stonebrick@0'],2)
  assert.equal(r.cells.has('-15,64,0'),false)
  assert.equal(r.cells.get('-15,63,0').role,'slope')
  assert.equal(r.cells.has('-17,63,-1'),false)
  assert.equal(r.cells.has('-18,62,-1'),false)
  assert.equal(r.cells.get('-16,62,-1').after.registryId,'minecraft:dirt')
  assert.equal(r.counts.conflict,undefined)
})

test('保护、箱子、设备、通道和示意分别处理，禁把机器状态当型号',()=>{
  const v=flat({cell:([x,y])=>y<64?rock:y===64?({
    '-16':{registryId:'minecraft:chest',meta:2},'-15':machine,'-14':dirt,'-13':{...machine,machineMeta:undefined},
  })[x]??null:null})
  const group=(id,kind,x)=>({id,kind,name:id,at:[x,0,0],size:[1,1,1]})
  const r=review(v,[{...grade,size:[3,1,1]},group('farm','keep',2),group('zone','reserve',4),
    group('mock','sketch',5),{id:'machines',name:'机组',kind:'build',parts:[
      {from:[3,0,0],registryId:machine.registryId,meta:7},
      {from:[4,0,0],...rock},{from:[6,0,0],...rock,structure:true},
    ]}])
  assert.equal(r.counts.relocate,2)
  assert.equal(r.cells.get('-14,64,-1').reason,'protected')
  assert.equal(r.cells.get('-12,64,-1').reason,'overlap')
  assert.equal(r.counts.zone,1)
  assert.equal(r.counts.review,2)
  assert.deepEqual(r.materials,{})
  assert.deepEqual(r.batches,[])
  assert.equal(review(v,[{id:'m',name:'复用机器',kind:'build',parts:[{from:[1,0,0],registryId:machine.registryId,meta:1193}]}]).counts.reuse,1)
})

test('旋转、镜像和多份机器沿用蓝图语义；只挪一组可复核差量',()=>{
  const v=flat({facing:'EAST'})
  const machineGroup={id:'m',name:'机器',kind:'build',rotate:90,mirror:'x',copies:2,step:[0,0,1],
    parts:[{from:[1,0,0],registryId:machine.registryId,meta:1193,facing:'EAST',circuit:2}]}
  const groups=[machineGroup,{...path,at:[3,0,3]}]
  const a=review(v,groups)
  const parts=expand(a.batches[0]).blocks.filter(b=>b.circuit)
  assert.deepEqual(parts,expand({...machineGroup,origin,rotate:180}).blocks)
  const next=revise(v,groups,{move:{id:'m',world:[0,0,2]}})
  assert.deepEqual(next[0].at,[2,0,0])
  assert.equal(next[1],groups[1])
  assert.deepEqual(compare({...a,groups},{...review(v,next),groups:next}).edits,['m'])
  assert.deepEqual(revise(v,groups,{groups:[path],drop:['m']}),[path])
  assert.throws(()=>revise(v,groups,{move:{id:'bad',by:[0,0,1]}}))
})

test('同一组超过 1024 格，分批后的所有部件仍可由原蓝图展开',()=>{
  const v=flat({lo:[-16,63,-1],hi:[16,64,30]})
  const g={id:'platform',kind:'build',name:'地板',parts:[{from:[0,0,0],to:[32,0,31],...dirt}]}
  const r=review(v,[g])
  assert.equal(r.counts.place,1056)
  assert.equal(r.materials['minecraft:dirt@0'],1056)
  assert.deepEqual(r.batches.map(b=>expand(b).blocks.length),[1024,32])
  assert.throws(()=>expand({...g,origin}),/1024/)
})

test('相同机位切换现场、规划和单层，拾取世界坐标正确',()=>{
  const v=flat(), groups=[grade]
  const data=pack(v,{groups},review(v,groups))
  const top=camera(v,0,90)
  const at=(mode,opts={})=>{
    const scene=model(data,{mode,...opts}), frame=raster(scene,top,301,301)
    return coordinates(v,frame.pick[150*301+150])
  }
  assert.deepEqual(at('current'),[-16,63,0])
  const i=index(v,[-16,64,-1])
  assert.equal(model(data,{mode:'current'}).codes[i],1)
  assert.ok(model(data).codes[i]>1)
  assert.deepEqual(at('design',{axis:1,level:60,single:true}),[-16,60,0])
  assert.ok(model(data,{axis:0,level:-16,single:true}).boxes.every(b=>b.x===6))
})

function harness({map=false,loaded=true,respond,dimension=-1}={}) {
  const calls=[]
  return {calls,connect:async()=>{},catalog:async()=>new Map(['observe','check_chunks',...(map?['map_area']:[])].map(k=>[k,{via:'gtnh_query'}])),
    async query(name,a) {
      calls.push({name,...a})
      if (name==='check_chunks') return {ok:true,dimension,chunks:Object.fromEntries(a.points.map(p=>[[p.x>>4,p.z>>4].join(),loaded]))}
      if (name==='observe' && a.view==='target') return {ok:true,dimension,feet:origin,target:{pos:{x:-17,y:64,z:0}}}
      return respond(name,a)
    }}
}

test('按层独立图例，未加载和设备明细，世界 meta 不被型号覆盖',async()=>{
  const game=harness({map:true,respond:(name,a)=>{
    assert.equal(name,'map_area')
    const machineLayer=a.pos.y===65
    return {ok:true,dimension:-1,plane:'xz',center:a.pos,right:'+x',down:'+z',grid:['.?.','.A.','...'],
      legend:{A:machineLayer?machine.registryId+'@1193':'minecraft:stone@2'},
      total:+machineLayer,rows:machineLayer?[{...machine,pos:a.pos}]:[]}
  }})
  const {v,capture:stats}=await capture(game,{anchor:'target',from:[-1,0,-1],to:[1,1,1]})
  assert.equal(stats.requests,6)
  assert.equal(stats.unknown,2)
  assert.equal(get(v,[-17,64,-1]),0)
  assert.equal(get(v,[-18,64,-1]),1)
  assert.equal(v.palette[get(v,[-17,64,0])].meta,2)
  assert.deepEqual(v.palette[get(v,[-17,65,0])],machine)
})

test('读取中断、区块未加载和维度切换均不会把未知变空气',async()=>{
  const points=[]
  for (let i=-2;i<=2;i++) for (let j=-2;j<=2;j++) for (let k=-2;k<=2;k++)
    points.push({...rock,pos:{x:origin.x+i,y:64+j,z:origin.z+k}})
  const r={from:[-2,-2,-2],to:[2,2,2]}
  const paged=harness({respond:(_,a)=>a.offset?{ok:true,rows:[],total:125}:{ok:true,rows:points.slice(0,64),total:125,nextOffset:64}})
  const partial=await capture(paged,r)
  assert.equal(partial.capture.unknown,125)
  assert.equal(partial.capture.incomplete,1)
  const limited=await capture(paged,{...r,budget:5})
  assert.equal(limited.capture.requests,5)
  assert.equal(limited.capture.unknown,125)
  const filled=await capture(harness({respond:()=>({ok:true,rows:[],total:0})}),r,limited.v)
  assert.equal(filled.capture.unknown,0)
  assert.equal(get(limited.v,[-16,64,-1]),0)
  assert.equal((await capture(harness({loaded:false}),r)).capture.unknown,125)
  await assert.rejects(capture(harness({dimension:2}),r,partial.v),/维度/)
  const changed=harness({respond:()=>({ok:true,rows:[],total:0,dimension:2})})
  await assert.rejects(capture(changed,r),/维度/)
  const overlap=flat({cell:([x])=>x===-16?rock:undefined})
  await assert.rejects(capture(harness({respond:()=>({ok:true,rows:[],total:0})}),r,overlap),/变化/)
})

test('折线路径预留净空，剖面只显示选中一层，未知格保留斜纹标记',()=>{
  const v=flat({cell:([x,y,z])=>{
    if (x===-16 && y===64 && z===-1) return undefined
    return y<64?rock:null
  }})
  const {size,...road}=path
  const groups=[{...road,points:[[0,0],[0,2],[2,2]],width:2},
    {id:'cabinet',name:'机柜',kind:'reserve',at:[1,1,1],size:[1,1,1]}]
  const r=review(v,groups)
  assert.equal(r.counts.unknown,1)
  assert.equal(r.counts.conflict,1)
  assert.equal(r.counts.place,11)
  const packed=pack(v,{groups},r)
  const layer=model(packed,{axis:2,level:-1,single:true})
  assert.ok(layer.boxes.every(b=>coordinates(v,b.i)[2]===-1))
  assert.ok(layer.boxes.some(b=>b.texture==='mark' && b.i===index(v,[-16,64,-1])))
})

const cli=fileURLToPath(new URL('../cli.js',import.meta.url))
test('本地 HTTP 模拟 Harness，命令发现、分页、离线改图与 run、stream 共用同一份快照',async t=>{
  const dir=await mkdtemp(join(tmpdir(),'gtnh-scene-'))
  const calls=[]
  const server=createServer(async(req,res)=>{
    const send=r=>res.end(JSON.stringify({ok:true,...r}))
    if (req.url==='/api/v1/health') return send({mod:'gtnhrts',version:'test',authRequired:true})
    assert.equal(req.headers.authorization,'Bearer offline-secret')
    if (req.url==='/api/v1/tools') return send({tools:['observe','check_chunks'].map(name=>({function:{name}})),queries:['observe','check_chunks']})
    assert.equal(req.url,'/api/v1/harness')
    let body=''
    for await (const chunk of req) body+=chunk
    const {name,arguments:a,query}=JSON.parse(body)
    assert.equal(query,true)
    calls.push(name)
    if (name==='check_chunks') return send({dimension:-1,chunks:Object.fromEntries(a.points.map(p=>[[p.x>>4,p.z>>4].join(),true]))})
    assert.equal(name,'observe')
    if (a.view==='target') return send({feet:origin,dimension:-1})
    assert.equal(a.view,'blocks')
    assert.ok(!a.query && a.limit===64 && a.radius<=12)
    const rows=[]
    for (let x=-a.radius;x<=a.radius;x++) for (let y=-a.radius;y<=a.radius;y++) for (let z=-a.radius;z<=a.radius;z++)
      if (x*x+y*y+z*z<=a.radius*a.radius && a.pos.y+y<64)
        rows.push({...rock,pos:{x:a.pos.x+x,y:a.pos.y+y,z:a.pos.z+z}})
    return send({rows:rows.slice(a.offset,a.offset+64),total:rows.length,...(a.offset+64<rows.length?{nextOffset:a.offset+64}:{})})
  })
  server.listen(0,'127.0.0.1')
  await once(server,'listening')
  t.after(async()=>{server.close(); await rm(dir,{recursive:true,force:true})})
  async function run(args,input='') {
    const child=spawn(process.execPath,[cli,...args],{env:{...process.env,GTNH_SCENE_DIR:dir,
      GTNH_RTS_PORT:String(server.address()?.port??65430),GTNH_RTS_TOKEN:'offline-secret'}})
    let stdout='',stderr=''
    child.stdout.on('data',b=>stdout+=b)
    child.stderr.on('data',b=>stderr+=b)
    child.stdin.end(input)
    const [code]=await once(child,'close')
    assert.equal(code,0,stderr+stdout)
    return JSON.parse(stdout)
  }
  assert.equal((await run(['tools','scene'])).tools[0].name,'scene')
  assert.ok((await run(['help','scene'])).tools[0].parameters.action.enum.includes('plan'))
  const s=await run(['scene','capture'])
  assert.equal(s.capture.requests,calls.length)
  assert.ok(calls.length>5)
  assert.equal(s.capture.unknown,0)
  const s2=await run(['scene','capture',JSON.stringify({snapshot:s.snapshot})])
  assert.equal(s2.capture.requests,4)
  const wide=await run(['scene','capture',JSON.stringify({from:[-8,-4,-8],to:[7,3,7]})])
  assert.equal(wide.capture.unknown,0)
  t.diagnostic('模拟 7×6×7 与 16×8×16 查询量 '+s.capture.requests+' / '+wide.capture.requests)
  await new Promise(resolve=>server.close(resolve))
  const groups=[path,{id:'store',name:'仓库</script>',kind:'sketch',at:[-2,0,0],size:[1,2,1]}]
  const {results:[before,after]}=await run(['run'],JSON.stringify([
    {op:'scene',arguments:{action:'plan',snapshot:s.snapshot,groups}},
    {op:'scene',arguments:{action:'plan',base:{$ref:'0.plan'},move:{id:'store',world:[0,0,2]}}},
  ]))
  assert.deepEqual(after.comparison.edits,['store'])
  assert.deepEqual(after.comparison.delta,{})
  assert.notEqual(after.plan,before.plan)
  const rebased=await run(['scene','plan',JSON.stringify({base:before.plan,snapshot:s2.snapshot})])
  assert.deepEqual(JSON.parse(await readFile(rebased.files.draft)).groups,groups)
  assert.equal(rebased.snapshot,s2.snapshot)
  assert.equal(rebased.comparison,undefined)
  const diff=await run(['stream'],JSON.stringify({op:'scene',arguments:{action:'compare',base:before.plan,plan:after.plan}})+'\n')
  assert.equal(diff.changed,4)
  assert.deepEqual(JSON.parse(await readFile(before.files.draft)).groups,groups)
  assert.deepEqual(JSON.parse(await readFile(after.files.draft)).groups[0],path)
  const viewer=await readFile(after.files.viewer,'utf8')
  assert.doesNotMatch(viewer,/offline-secret|127\.0\.0\.1|仓库<\/script>|preview_layout|show_markers/)
  assert.ok(viewer.includes(after.plan) && viewer.includes(before.plan))
  assert.equal((await readFile(after.files.preview)).subarray(1,4).toString(),'PNG')
})
