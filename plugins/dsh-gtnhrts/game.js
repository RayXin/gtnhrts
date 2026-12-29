import { setTimeout as sleep } from 'node:timers/promises'
import { randomUUID } from 'node:crypto'

function entry(name, queries) {
  if (name === 'get_status') return 'gtnh_status'
  if (name === 'stop_all') return 'gtnh_stop'
  return queries.has(name) ? 'gtnh_query' : 'gtnh_act'
}

function phase(status) {
  if (!status.ok) return 'unavailable'
  if (status.needsRespawn) return 'needs_attention'
  if (status.awaitingConfirmation) return 'awaiting_player'
  if (status.gamePaused || status.task?.state === 'PAUSED') return 'paused'
  if (status.task?.state === 'WAITING') return 'waiting'
  if (status.task?.state === 'HELD' || status.task?.state === 'FAILED') return 'needs_attention'
  if (status.autoActive || status.tc4Busy || status.activeJob?.state === 'RUNNING' ||
      (status.autoBuild && status.queuedProjections > 0) ||
      (status.autoDemolish && status.queuedDemolitions > 0)) return 'running'
  return 'idle'
}

const confirmation = '请玩家回到游戏查看，输入 /rts confirm 确认或 /rts cancel 取消。'

export class Game {
  constructor(signal = new AbortController().signal) {
    this.signal = signal
    const port = Number(process.env.GTNH_RTS_PORT ?? 25575)
    if (!Number.isInteger(port) || port < 1024 || port > 65535) {
      throw new Error('请把 GTNH_RTS_PORT 设为游戏里的本地服务端口（1024–65535）。')
    }
    this.url = 'http://127.0.0.1:' + port + '/api/v1'
  }

  async request(path, body) {
    const headers = { 'Content-Type': 'application/json' }
    if (this.token) headers.Authorization = 'Bearer ' + this.token
    let response
    let data
    try {
      response = await fetch(this.url + path, {
        method: body ? 'POST' : 'GET',
        redirect: 'error',
        headers,
        body: body ? JSON.stringify(body) : undefined,
        signal: AbortSignal.any([this.signal, AbortSignal.timeout(12000)]),
      })
      data = await response.json()
    } catch {
      this.signal.throwIfAborted()
      throw new Error(body
        ? '没有收到游戏回执。操作可能已生效，请先用 gtnh_status 核对，不要重复下单。'
        : '无法读取 GTNH RTS。请检查游戏是否已启动、本地服务是否开启、端口是否一致。')
    }
    if (response.status === 401) throw new Error('游戏拒绝了连接，请检查 GTNH_RTS_TOKEN。')
    if (!response.ok || typeof data?.ok !== 'boolean') {
      throw new Error(body ? '游戏回执异常，请先检查进度，不要重复下单。' : '请检查端口是否对应 GTNH RTS 本地服务。')
    }
    return data
  }

  async connect() {
    if (this.version) return this.version
    const health = await this.request('/health')
    if (!health.ok || health.mod !== 'gtnhrts') throw new Error('所选端口没有运行 GTNH RTS。')
    if (health.authRequired) {
      this.token = process.env.GTNH_RTS_TOKEN?.trim()
      if (!this.token) throw new Error('游戏已启用本地令牌，请在启动 DSH 前设置 GTNH_RTS_TOKEN。')
    }
    return this.version = health.version
  }

  async catalog() {
    if (this.catalogue) return this.catalogue
    const result = await this.request('/tools')
    if (!result.ok || !Array.isArray(result.tools) || !Array.isArray(result.queries)) throw new Error('无法读取游戏工具及读写权限，请检查 GTNH RTS 模组版本。')
    const queries = new Set(result.queries)
    return this.catalogue = new Map(result.tools.map(({ function: tool }) => [tool.name, { ...tool, via: entry(tool.name, queries) }]))
  }

  async tools(names, query = '', offset = 0, limit = 12, planners = []) {
    const local=[...planners]
    const offline=local.some(t=>t.offlineHelp &&
      (names?.length===1?names[0]===t.name:!names?.length && query===t.name))
    const version = offline ? null : await this.connect()
    const catalog = offline ? new Map() : await this.catalog()
    const tools = []
    if (!Number.isInteger(offset) || offset < 0 || !Number.isInteger(limit) || limit < 1 || limit > 64)
      throw new Error('offset >= 0, limit 1..64')
    for (const tool of [...catalog.values(), ...local]) {
      if (query && !(tool.name+' '+tool.description).toLowerCase().includes(query.toLowerCase())) continue
      if (names?.length && !names.includes(tool.name)) continue
      const row = { via: tool.via, name: tool.name }
      if (names?.length) Object.assign(row, { description:tool.description, parameters:tool.parameters })
      tools.push(row)
    }
    return { ok:true, version, tools:tools.slice(offset,offset+limit), total:tools.length,
      ...(offset+limit<tools.length ? {nextOffset:offset+limit} : {}),
      ...(names?.length ? {unavailable:names.filter(n => !tools.some(t=>t.name===n))} : {}) }
  }

  async status(seconds) {
    if (seconds < 0 || seconds > 30) throw new Error('等待时间应为 0 到 30 秒。')
    const version = await this.connect()
    const until = Date.now() + seconds * 1000
    while (true) {
      const status = await this.request('/status')
      const state = phase(status)
      if (status.needsRespawn) status.next = '请先重生，再核实背包、机器出料和任务进度。'
      else if (status.awaitingConfirmation) status.next = confirmation
      else if (status.gamePaused) {
        status.next = '请回到游戏解除暂停。' + (status.pauseOnLostFocus
          ? '已开启失焦暂停。如果要切到 DSH 后继续运行，可在游戏中按 F3 + P 关闭失焦暂停。' : '')
      } else if (status.task?.advice) status.next = status.task.advice
      const remaining = until - Date.now()
      if (state !== 'running' || remaining <= 0) return { ...status, version, phase: state }
      await sleep(Math.min(1000, remaining), undefined, { signal: this.signal })
    }
  }

  async harness(body) {
    await this.connect()
    try {
      const result = await this.request('/harness', body)
      if (!body.query && body.id && !result.phase)
        return {...result,ok:false,phase:'unknown',task:body.id,next:'用原任务号查询进度，勿重发'}
      return result
    } catch (error) {
      this.signal.throwIfAborted()
      return {ok:false,phase:'unknown',task:body.id, error:error.message, next:'用原任务号查询进度，勿重发'}
    }
  }

  async wait(task, seconds = 0) {
    const end = deadline(seconds)
    do {
      const result = await this.harness({id:task})
      if (task && result.ok && result.task !== task)
        return {ok:false,phase:'unknown',task,error:'回执任务号不匹配'}
      if (!result.ok || !['started','running'].includes(result.phase) || Date.now() >= end) return result
      await sleep(Math.min(500,end-Date.now()),undefined,{signal:this.signal})
    } while (true)
  }

  async call(via, name, args = {}, {id, waitSeconds = 0, until, storeAt} = {}) {
    if (typeof name!=='string' || !name || !args || Array.isArray(args) || typeof args !== 'object') throw new Error('需要动作名和 JSON 参数对象')
    const query = via === 'gtnh_query'
    if (until && (!query || typeof until.field!=='string' || !until.field || !Object.hasOwn(until,'equals') || !waitSeconds))
      throw new Error('until 仅用于查询，需要 field、equals 和 waitSeconds')
    const end = deadline(waitSeconds)
    if (!query) id ??= randomUUID()
    const body = {name, arguments:args, query, id, storeAt}
    let result = await this.harness(body)
    if (!query && result.ok && result.task !== id)
      return {ok:false,phase:'unknown',task:id,error:'回执任务号不匹配'}
    if ((name === 'workshop_plan' || name === 'workshop_result') && result.ok && result.pending) {
      const ready = Date.now() + 15000
      while (result.ok && result.pending && Date.now() < ready) {
        await sleep(300, undefined, { signal: this.signal })
        result = await this.harness({name:'workshop_result',arguments:{plan:result.plan},query:true})
      }
      if (result.pending) return { ...result, next: '用当前 plan 查 workshop_result，无需重新规划。' }
    }
    if (until) {
      while (result.ok && field(result,until.field)!==until.equals) {
        if (Date.now() >= end) return {...result,ok:false,phase:'timeout'}
        await sleep(Math.min(500,end-Date.now()),undefined,{signal:this.signal})
        result = await this.harness(body)
      }
    }
    if (!query && waitSeconds && result.task && ['started','running'].includes(result.phase))
      return this.wait(result.task,Math.max(0,(end-Date.now())/1000))
    return result
  }

  query(name, args = {}) { return this.call('gtnh_query',name,args) }
  act(name, args = {}) { return this.call('gtnh_act',name,args) }
  stop() { return this.act('stop_all') }
}

export function deadline(seconds) {
  if (typeof seconds !== 'number' || !Number.isFinite(seconds) || seconds < 0 || seconds > 3600)
    throw new Error('waitSeconds 0..3600')
  return Date.now()+seconds*1000
}

export function project(result,keys) {
  if (!result.ok || !keys) return result
  const out = {}
  const outcome=['ok','task','phase','code','next','received','stored','requested','remaining','verified','receipt',
    'accounted','due','preparing','draft','written','skipped',
    'submitted','sent','evidence','quote','ready','blocked','reached','delta','openedBy','housing','closed','mined','settingsUnavailable','done','pending','plan','nextOffset']
  if (result.phase && !['completed','acknowledged'].includes(result.phase)) outcome.push('detail')
  for (const k of [...outcome,...keys]) {
    const value = field(result,k)
    if (value !== undefined) out[k]=value
  }
  return out
}

export function field(result,path) {
  return path.split('.').reduce((v,k) => v != null && Object.hasOwn(v,k) ? v[k] : undefined,result)
}
