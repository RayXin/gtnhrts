import { readFile } from 'node:fs/promises'
import { crc32, deflateSync } from 'node:zlib'
import { create, index, max, min } from './volume.js'
import { model } from './model.js'
import { camera, raster } from './raster.js'

function chunk(name,data) {
  const buf=Buffer.alloc(12+data.length)
  buf.writeUInt32BE(data.length)
  buf.write(name,4)
  data.copy(buf,8)
  buf.writeUInt32BE(crc32(buf.subarray(4,8+data.length)),8+data.length)
  return buf
}

// RGB、无交错，逐行使用 Sub 过滤。只用 Node 内置 zlib，离线出图无需启动浏览器。
function png(rgb,w,h) {
  const header=Buffer.alloc(13)
  header.writeUInt32BE(w)
  header.writeUInt32BE(h,4)
  header[8]=8
  header[9]=2
  const lines=Buffer.alloc((w*3+1)*h)
  for (let y=0;y<h;y++) {
    const start=y*w*3
    lines[start+y]=1
    for (let i=start;i<start+w*3;i++) lines[i+y+1]=rgb[i]-(i<start+3?0:rgb[i-3])
  }
  return Buffer.concat([Buffer.from([137,80,78,71,13,10,26,10]),chunk('IHDR',header),
    chunk('IDAT',deflateSync(lines,{level:4})),chunk('IEND',Buffer.alloc(0))])
}

function views(data) {
  const scene=model(data)
  const w=880,h=660, rgb=Buffer.alloc(w*h*12,255)
  const angles=[-45,45,-135,135]
  for (let k=0;k<4;k++) {
    const cam=camera(data.v,angles[k])
    const {pixels}=raster(scene,cam,w*2,h*2)
    for (let y=1;y<h-1;y++) for (let x=1;x<w-1;x++) {
      const dest=((y+(k>>1)*h)*w*2+x+k%2*w)*3
      const src=(y*w*2+x)*8
      for (let c=0;c<3;c++) {
        const i=src+c
        rgb[dest+c]=(pixels[i]+pixels[i+4]+pixels[i+w*8]+pixels[i+w*8+4]+2)>>2
      }
    }
  }
  return png(rgb,w*2,h*2)
}

export function pack(snapshot,data,result,prior,comparison) {
  const lo=prior?min(result.lo,prior.lo):result.lo, hi=prior?max(result.hi,prior.hi):result.hi
  const v=create(snapshot,{lo,hi},snapshot)
  const codes=new Map()
  function rows(r) {
    return [...r.cells.values()].map(({p,status,after,group,role,groups})=>{
      const k=JSON.stringify(after)
      if (after && !codes.has(k)) codes.set(k,v.palette.push(after)-1)
      return [index(v,p),status,after?codes.get(k):1,group,role,groups]
    })
  }
  return {v,plan:data.plan,snapshot:data.snapshot,title:data.title,base:data.base,comparison,
    rows:rows(result),previous:prior?rows(prior):[],groups:result.extents,previousGroups:prior?.extents,
    previousCounts:prior?.counts,previousMaterials:prior?.materials,previousIssues:prior?.issues,
    counts:result.counts,materials:result.materials,issues:result.issues,source:snapshot.source?.note,created:snapshot.created}
}

export async function render(snapshot,data,result,prior,comparison) {
  const state=pack(snapshot,data,result,prior,comparison)
  const files=['viewer.html','model.js','raster.js','viewer.js']
  const [template,...scripts]=await Promise.all(files.map(f=>readFile(new URL(f,import.meta.url),'utf8')))
  const html=template.replace('/*MODULE*/',()=>scripts.join('\n'))
    .replace('/*SCENE*/',()=>JSON.stringify(state).replaceAll('<','\\u003c'))
  return {html,png:views(state)}
}
