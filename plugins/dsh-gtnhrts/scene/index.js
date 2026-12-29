import { randomUUID } from 'node:crypto'
import { mkdir, readFile, writeFile } from 'node:fs/promises'
import { homedir } from 'node:os'
import { join, resolve } from 'node:path'
import { performance } from 'node:perf_hooks'
import { capture } from './capture.js'
import { check, inspect, volume } from './volume.js'
import { compare, review, revise } from './review.js'

const root=()=>resolve(process.env.GTNH_SCENE_DIR || join(homedir(),'.gtnhrts','scenes'))
const makeId=kind=>kind+'-'+randomUUID().replaceAll('-','').slice(0,12)
const save=(path,data)=>writeFile(path,JSON.stringify(data),{flag:'wx',mode:0o600})
const elapsed=start=>Math.round(performance.now()-start)

async function load(kind,id) {
  check(typeof id==='string' && /^[sp]-[0-9a-f]{12}$/.test(id) && id[0]===kind,
    kind==='s'?'需要 snapshot 快照号':'需要方案号')
  const file=kind==='s'?join(root(),id+'.json'):join(root(),id,'plan.json')
  return JSON.parse(await readFile(file,'utf8'))
}

export async function saveSnapshot(v,source) {
  check(volume(v)===v.cells.length && v.cells.every(i=>Number.isInteger(i) && i>=0 && i<v.palette.length),'快照方块数据不完整')
  const snapshot=makeId('s'), file=join(root(),snapshot+'.json')
  await mkdir(root(),{recursive:true,mode:0o700})
  await save(file,{...v,source,created:new Date().toISOString()})
  return {snapshot,file,dimension:v.dimension,origin:v.origin,facing:v.facing,lo:v.lo,hi:v.hi}
}

const options={
  capture:['snapshot','anchor','pos','facing','from','to','budget'],
  inspect:['snapshot','from','to','columns','find','limit','offset'],
  plan:['snapshot','base','groups','move','drop','title'],
  compare:['base','plan'],
}

export async function scene(game,args) {
  const start=performance.now(), {action}=args
  check(Object.hasOwn(options,action),'请选择 capture、inspect、plan 或 compare')
  for (const key of Object.keys(args)) check(key==='action' || options[action].includes(key),action+' 没有参数 '+key)
  if (action==='capture') {
    const prior=args.snapshot?await load('s',args.snapshot):null
    check(!prior?.source?.offline,'离线导入的样本不能和游戏采集合并')
    const {v,capture:stats}=await capture(game,args,prior)
    return {ok:true,...await saveSnapshot(v,{...stats,parent:args.snapshot}),capture:stats,ms:elapsed(start),
      ...(stats.unknown?{next:'按缺测位置缩小 from、to 补扫，或提高 budget。'}:{})}
  }
  const parent=args.base?await load('p',args.base):null
  const draft=action==='compare'?await load('p',args.plan):null
  const snapshot=args.snapshot??parent?.snapshot
  const v=await load('s',snapshot)
  if (action==='inspect') return {snapshot,...inspect(v,args)}
  const useNewSnapshot=parent && parent.snapshot!==snapshot
  if (useNewSnapshot) {
    check(action==='plan' && v.source.parent===parent.snapshot,'只能换到原快照的补扫结果，不能混用现场')
  }
  const base=useNewSnapshot?undefined:args.base
  const prior=base?{...parent,...review(v,parent.groups)}:null
  if (draft) {
    check(prior && draft.snapshot===snapshot,'比较需要同一快照的 base 和 plan')
    return {ok:true,snapshot,base,plan:args.plan,...compare(prior,{...draft,...review(v,draft.groups)})}
  }
  const groups=revise(v,parent?.groups,args)
  const title=args.title??parent?.title??'现场规划'
  check(typeof title==='string' && title.trim() && title.length<=72,'标题需要 1..72 字')
  const plan=makeId('p'), data={plan,snapshot,base,title,groups,...(useNewSnapshot?{derivedFrom:args.base}:{})}
  const result=review(v,groups)
  const comparison=prior?compare(prior,{...data,...result}):undefined
  const calculationMs=elapsed(start)
  const dir=join(root(),plan)
  const {render}=await import('./output.js')
  const rendering=performance.now()
  const {html,png}=await render(v,data,result,prior,comparison)
  const renderMs=elapsed(rendering)
  const {counts,materials,alerts,issues,removals,replacements,batches,extents}=result
  const files={viewer:join(dir,'index.html'),preview:join(dir,'views.png'),draft:join(dir,'plan.json'),
    report:join(dir,'review.json'),materials:join(dir,'materials.json')}
  await mkdir(dir,{mode:0o700})
  const batchFiles=[]
  for (const batch of batches) {
    const name='blueprint-'+String(batchFiles.length+1).padStart(3,'0')+'.json'
    await save(join(dir,name),batch)
    batchFiles.push(name)
  }
  const warnings={}
  for (const {kind} of issues) warnings[kind]=(warnings[kind]??0)+1
  await Promise.all([
    save(files.draft,data),save(files.materials,materials),
    save(files.report,{plan,snapshot,base,comparison,counts,extents,alerts,issues,removals,replacements,batchFiles,
      cells:[...result.cells.values()]}),
    writeFile(files.viewer,html,{flag:'wx'}),writeFile(files.preview,png,{flag:'wx'}),
  ])
  return {ok:true,plan,snapshot,...(base?{base,comparison}:{}),counts,warnings,examples:alerts.slice(0,4),batches:batches.length,
    files,calculationMs,renderMs,ms:elapsed(start)}
}
