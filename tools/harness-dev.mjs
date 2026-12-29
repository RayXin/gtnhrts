import { execFileSync } from 'node:child_process'
import { existsSync, mkdirSync, readFileSync, readdirSync, renameSync, rmSync, writeFileSync } from 'node:fs'
import { basename, join, resolve } from 'node:path'
import { setTimeout as sleep } from 'node:timers/promises'

const [mode,home,jar]=process.argv.slice(2)
if (!['setup','reload'].includes(mode) || !home || (mode==='reload' && !jar))
  throw new Error('node tools/harness-dev.mjs setup|reload <测试游戏目录> [reobf 开发 JAR]')
const mods=resolve(home,'mods')
const current=readdirSync(mods).filter(name=>/^gtnhrts-.*-harness-dev\.jar$/.test(name))
if (current.length!==1) throw new Error('仅用于独立 Harness 开发实例')
const dir=resolve(home,'harness-dev')
mkdirSync(dir,{recursive:true})
if (mode==='setup') {
  const manifest=join(dir,'MANIFEST.MF')
  writeFileSync(manifest,'Premain-Class: HarnessReload\nCan-Redefine-Classes: true\n\n')
  execFileSync('javac',['--release','17','-d',dir,'tools/HarnessReload.java'],{stdio:'inherit'})
  execFileSync('jar',['cfm',join(dir,'reload.jar'),manifest,'-C',dir,'HarnessReload.class'],{stdio:'inherit'})
  console.log('-javaagent:harness-dev/reload.jar')
} else {
  if (basename(jar)!==current[0]) throw new Error('测试模组版本不一致')
  const request=join(dir,'update.jar'),report=join(dir,'result.txt')
  if (!existsSync(report) || existsSync(request)) throw new Error('请检查测试端是否启用热替换或正在处理上次请求')
  const tmp=join(dir,'staged.jar')
  execFileSync('java',['-Xmx128m','--source','17','tools/HarnessDelta.java',join(mods,current[0]),jar,tmp],{stdio:'inherit'})
  rmSync(report)
  renameSync(tmp,request)
  for (let i=0;i<100;i++) {
    await sleep(100)
    if (!existsSync(report)) continue
    const message=readFileSync(report,'utf8').trim()
    if (!message) continue
    console.log(message)
    process.exitCode=message.startsWith('APPLIED ')?0:1
    break
  }
  if (!existsSync(report)) throw new Error('未收到开发端回执，请检查测试端，勿自动重启')
}
