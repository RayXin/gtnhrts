import { test } from 'node:test'
import assert from 'node:assert/strict'
import { execFileSync, spawn, spawnSync } from 'node:child_process'
import { existsSync, mkdtempSync, mkdirSync, writeFileSync, rmSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { once } from 'node:events'
import { createInterface } from 'node:readline'

test('JDK 17 replaces a method atomically and keeps the last working definition on schema changes',async t=>{
  const root=mkdtempSync(join(tmpdir(),'gtnhrts-hotswap-'))
  t.after(()=>rmSync(root,{recursive:true,force:true}))
  const file='gtnhrts-test-harness-dev.jar'
  const compile=(where,n,fields='')=>{
    const dir=join(root,where)
    mkdirSync(dir,{recursive:true})
    writeFileSync(join(root,'Probe.java'),`package com.gtnhrts.test;
      public class Probe {
        ${fields}
        ${'\n'.repeat(n)}
        private record NotLoaded(int value) {}
        static int value() { return ${n}; }
        public static void main(String[] args) throws Exception {
          do { System.out.println(value()); } while(System.in.read()>=0);
        }
      }`)
    execFileSync('javac',['--release','17','-d',dir,join(root,'Probe.java')])
    execFileSync('jar',['cf',join(dir,file),'-C',dir,'com'])
    return join(dir,file)
  }
  const original=compile('mods',1)
  writeFileSync(join(root,'gtnhrts-e2e.trigger'),'loopback:25566')
  const cli=['tools/harness-dev.mjs']
  const arg=execFileSync(process.execPath,[...cli,'setup',root],{encoding:'utf8'}).trim()
  const child=spawn('java',['-Xmx64m',arg,'-cp',original,'com.gtnhrts.test.Probe'],{cwd:root,stdio:['pipe','pipe','inherit']})
  const closed=once(child,'exit')
  try {
    const lines=createInterface({input:child.stdout})[Symbol.asyncIterator]()
    assert.equal((await lines.next()).value,'1')
    for(const [n,fields,code] of [[2,'',0],[3,'int extra;',1],[4,'',0]]) {
      const run=spawnSync(process.execPath,[...cli,'reload',root,compile('build',n,fields)],{encoding:'utf8'})
      assert.equal(run.status,code,run.stderr+run.stdout)
      assert.match(run.stdout,code?/RESTART/:/APPLIED 1/)
      child.stdin.write('x')
      assert.equal((await lines.next()).value,String(n===3?2:n))
    }
  } finally {
    child.stdin.end()
    await closed
    assert.equal(existsSync(join(root,'harness-dev','result.txt')),false)
  }
})
