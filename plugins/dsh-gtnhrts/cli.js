#!/usr/bin/env node
import { createInterface } from 'node:readline'
import { planners } from './planners.js'
import { Game, deadline, field, project } from './game.js'

let game
const plans=new Map([...planners].map(([key,p])=>{
  const name=key.slice('gtnh_'.length)
  return [name,{...p,name,via:'gtnh '+name}]
}))
const help = `gtnh status [id] | wait id [seconds] | stop | resume [id]
gtnh tools [filter] [offset] | help name ...
gtnh query name [JSON] [field,field...] | act name [JSON] [id] [seconds]
gtnh <${[...plans.keys()].join('|')}> action [JSON]
gtnh run    JSON object or array on stdin: {name,arguments,id?,waitSeconds?,until?,select?}
            {"$ref":"0.rows.0.pos"} in arguments takes a value from an earlier result
gtnh stream    one request and one response per line
`

function parse([command, name, args, id, seconds, ...rest]) {
  if (plans.has(command)) {
    if (id!==undefined) throw new Error('需要操作和一个 JSON 参数对象')
    if (name?.trimStart().startsWith('{') && args===undefined) return {op:command,arguments:JSON.parse(name)}
    const input=JSON.parse(args??'{}')
    if (!input || typeof input!=='object' || Array.isArray(input) || 'action' in input) throw new Error('需要一个参数对象，操作只需指定一次')
    return {op:command,arguments:{action:name??(command==='ore'?'inspect':undefined),...input}}
  }
  switch (command) {
    case 'tools': return {op:'tools',query:name,offset:Number(args??0)}
    case 'help': return {op:'tools',names:[name,args,id,seconds,...rest].filter(Boolean)}
    case 'status': return {op:'status',id:name}
    case 'wait': if (!name) throw new Error('需要任务号')
      return {op:'status',id:name,waitSeconds:Number(args??30)}
    case 'stop': if (name!==undefined) throw new Error('stop 无需参数')
      return {name:'stop_all',query:false}
    case 'resume': if (args!==undefined) throw new Error('resume 只接受本次恢复的任务号')
      return {name:'resume_interrupted_job',id:name,query:false}
    case 'query':
      if (seconds!==undefined) throw new Error('参数过多')
      return {name,arguments:JSON.parse(args??'{}'),select:id?.split(','),query:true}
    case 'act':
      if (rest.length) throw new Error('参数过多')
      return {name,arguments:JSON.parse(args??'{}'),id,query:false,waitSeconds:Number(seconds??0)}
    default: throw new Error(help)
  }
}

const options = {
  call:['op','name','arguments','query','id','waitSeconds','until','select','storeAt'],
  status:['op','id','waitSeconds','select'],
  ...Object.fromEntries([...plans.keys()].map(op=>[op,['op','arguments','select']])),
  tools:['op','names','query','offset','limit'],
}

function validate(spec,template=false) {
  if (!spec || typeof spec !== 'object' || Array.isArray(spec)) throw new Error('需要 JSON 对象')
  const {op='call',name,arguments:args,id,query,select,until,waitSeconds=0}=spec
  if (!Object.hasOwn(options,op)) throw new Error('未知操作')
  for (const key of Object.keys(spec)) if (!options[op].includes(key)) throw new Error('未知字段 '+key)
  if (id!==undefined && (typeof id!=='string' || !/^[a-zA-Z0-9_.:-]{1,96}$/.test(id))) throw new Error('任务号格式不正确')
  if (op==='tools') return
  deadline(waitSeconds)
  if (select!==undefined && (!Array.isArray(select) || !select.every(k=>typeof k==='string' && k)))
    throw new Error('select 需要字段名数组')
  if (op==='status') return
  if (plans.has(op)) {
    const {parameters}=plans.get(op)
    if (!args || !parameters.action.enum.includes(args.action)) throw new Error(op+' '+parameters.action.enum.join('|'))
    for (const [key,definition] of Object.entries(parameters))
      if (definition.required && !Object.hasOwn(args,key)) throw new Error('缺少 '+op+'.'+key)
    for (const [key,value] of Object.entries(args)) {
      if (!Object.hasOwn(parameters,key)) throw new Error('未知字段 '+key)
      if (template && value && Object.hasOwn(value,'$ref')) continue
      const {type,enum:choices}=parameters[key]
      if ((type==='array'?!Array.isArray(value):type==='integer'?!Number.isInteger(value):
          value===null || Array.isArray(value) || typeof value!==type) || choices && !choices.includes(value))
        throw new Error(op+'.'+key+' 参数类型或选项错误')
    }
    if (args.waitSeconds!==undefined && !(template && args.waitSeconds?.$ref)) deadline(args.waitSeconds)
    return
  }
  if (typeof name!=='string' || !name || args!==undefined && (!args || typeof args!=='object' || Array.isArray(args)))
    throw new Error('需要动作名和 JSON 参数对象')
  if (query!==undefined && typeof query!=='boolean') throw new Error('query 需要布尔值')
  if (until!==undefined && (!until || !waitSeconds || query===false || typeof until.field!=='string' ||
      !until.field || !Object.hasOwn(until,'equals') || Object.keys(until).length!==2))
    throw new Error('until 仅用于查询，需要 field、equals 和 waitSeconds')
}

function resolve(value,previous,index=previous.length) {
  if (value===null || typeof value!=='object') return value
  if (Array.isArray(value)) return value.map(v=>resolve(v,previous,index))
  if (Object.hasOwn(value,'$ref')) {
    const path=value.$ref
    if (Object.keys(value).length!==1 || typeof path!=='string' || !/^(0|[1-9]\d*)(?:\.[^.]+)+$/.test(path)
        || Number(path.split('.')[0])>=index) throw new Error('只能引用前面步骤的字段')
    if (!previous) return value
    const resolved=field(previous,path)
    if (resolved==null) throw new Error('未读到 '+path)
    return resolved
  }
  return Object.fromEntries(Object.entries(value).map(([k,v])=>[k,resolve(v,previous,index)]))
}

async function execute(spec) {
  if (Array.isArray(spec)) {
    if (!spec.length || spec.length>64) throw new Error('batch 1..64')
    spec.forEach((step,index)=>{
      validate(step,true)
      resolve(step.arguments,null,index)
      resolve(step.storeAt,null,index)
    })
    const results=[],previous=[]
    for (const step of spec) {
      let r
      try {
        const {select,...input}=step
        if (input.arguments!==undefined) input.arguments=resolve(input.arguments,previous)
        if (input.storeAt!==undefined) input.storeAt=resolve(input.storeAt,previous)
        r=await execute(input)
      } catch (e) { r={ok:false,error:e.message} }
      previous.push(r)
      results.push(project(r,step.select))
      if (!r.ok || r.pending || (r.phase && !['completed','acknowledged'].includes(r.phase))) break
    }
    const last=results.at(-1)
    const pending=last.pending || last.phase && !['completed','acknowledged'].includes(last.phase)
    return {ok:results.every(r=>r.ok),results,remaining:spec.length-results.length,...(pending?{phase:last.phase??'running'}:{})}
  }
  validate(spec)
  const {op='call',id,waitSeconds,select,name,arguments:args} = spec
  if (plans.has(op)) return project(await plans.get(op).run(game,args),select)
  if (op==='tools') return game.tools(spec.names,spec.query,spec.offset,spec.limit,plans.values())
  if (op==='status') return project(await game.wait(id,waitSeconds),select)
  if (op!=='call' || !name) throw new Error('需要 name')
  let query=spec.query
  if (query==null) {
    await game.connect()
    const tool=(await game.catalog()).get(name)
    if (!tool) throw new Error('未知动作 '+name)
    query=['gtnh_status','gtnh_query'].includes(tool.via)
  }
  if (typeof query!=='boolean') throw new Error('query 需要布尔值')
  return project(await game.call(query?'gtnh_query':'gtnh_act',name,args,spec),select)
}

async function respond(request) {
  let result
  try {
    game ??= new Game()
    result=await execute(request())
  }
  catch (e) { result={ok:false,error:e.message} }
  process.stdout.write(JSON.stringify(result)+'\n')
  if (!result.ok) process.exitCode=1
}

const argv=process.argv.slice(2)
if (argv[0]==='stream') {
  for await (const line of createInterface({input:process.stdin,crlfDelay:Infinity}))
    if (line.trim()) await respond(()=>JSON.parse(line))
} else if (argv[0]==='run' || !argv.length && !process.stdin.isTTY) {
  let input=''
  process.stdin.setEncoding('utf8')
  for await (const chunk of process.stdin) input+=chunk
  await respond(()=>JSON.parse(input.replace(/^\uFEFF/,'')))
} else if (!argv.length || argv[0]==='--help' || argv[0]==='help' && !argv[1]) {
  process.stdout.write(help)
} else await respond(()=>parse(argv))
