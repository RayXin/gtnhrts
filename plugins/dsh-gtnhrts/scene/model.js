// 浏览器与静态预览共享同一份体素、切面和材质。
export const colors={place:0x3ec499,replace:0xffb649,remove:0xed6158,conflict:0xd72a43,relocate:0xef7052,
  unknown:0xa889ce,review:0xe08b35,zone:0x48abc8,keep:0x719750,reuse:0x8b9d98,clear:0x8b9d98}
export const label={place:'新增',replace:'更换',remove:'挖除',conflict:'冲突',relocate:'需迁移',
  unknown:'缺测',review:'待核对',zone:'示意',keep:'保留',reuse:'复用',clear:'净空'}

export function coordinates(v,i) {
  const w=v.hi[0]-v.lo[0]+1, d=v.hi[2]-v.lo[2]+1
  return [v.lo[0]+i%w,v.lo[1]+Math.floor(i/(w*d)),v.lo[2]+Math.floor(i/w)%d]
}

function material(b) {
  if (!b) return ['air',0]
  const id=b.registryId.toLowerCase().split(':').at(-1)
  if (id==='grass') return ['grass',0x92bd58]
  if (/grass_path/.test(id)) return ['soil',0xd9b870]
  if (id==='dirt') return ['soil',0x987055]
  if (/cobblestone/.test(id)) return ['rubble',0x899191]
  if (/stonebrick/.test(id)) return ['brick',0xc2b397]
  if (/brick_block/.test(id)) return ['brick',0xc35b3d]
  if (/stone_stairs|stairs/.test(id)) return ['stair',0xabb1ae]
  if (/gravel|clay|sand|netherrack/.test(id)) return ['rock',id==='gravel'?0x948d87:id==='sand'?0xe9d393:0xb48a71]
  if (/blockores|_ore/.test(id)) return ['ore',0x808688]
  if (/plank|slab|wooden/.test(id) && !/door/.test(id)) return ['wood',0xc3955e]
  if (/log|rubwood|paperbark/.test(id)) return ['log',0x765135]
  if (/leaves/.test(id)) return ['leaf',/rub/.test(id)?0x39805a:0x589341]
  if (/farmland/.test(id)) return ['field',0x72432a]
  if (/snow/.test(id)) return [id==='snow_layer'?'snow':'rock',0xeaf2f3]
  if (/door/.test(id)) return ['door',0xbf8840]
  if (/fence|gate/.test(id)) return ['fence',0xae763c]
  if (/^.*water$/.test(id)) return ['water',0x369fcb]
  if (/lava|pumpkin/.test(id)) return ['rock',0xff8c19]
  if (/reeds/.test(id)) return ['reeds',0x83bd48]
  if (/crop|wheat|carrot|potato|stem|garden|foliage|flower|tallgrass|sapling/.test(id))
    return ['crop',/soy|bean|lettuce|foliage|tallgrass/.test(id)?0x93c436:/tomato|chil|pepper|rasp|flower/.test(id)?0xf45632:0xefbb40]
  if (/chest$|barrel|trap$|drawer/.test(id)) return ['chest',0xd28b37]
  if (/torch/.test(id)) return ['torch',0xffc942]
  if (/glass|pane/.test(id)) return ['glass',0x92c9cf]
  if (/wire|cable|conduit|pipe/.test(id)) return ['pipe',0xb68556]
  if (b.machineMeta!=null || /machine|furnace|device|smeltery|station|boiler|cabinet|oven|casing/.test(id))
    return ['machine',/smeltery/.test(id)?0x475257:/machine\.alpha/.test(id)?0x614a3e:0x849fa6]
  if (/obsidian|portal/.test(id)) return ['rock',0x36354d]
  return ['rock',id==='stone'?0x959d9c:0x889190]
}

const thin=new Set(['air','fence','door','snow','reeds','crop','torch','pipe','stair','chest','mark'])
const changed=new Set(['place','replace','remove','zone'])
const warn=new Set(['unknown','conflict','relocate','review'])

export function model(data,{mode='design',axis=-1,level=0,single=false,reverse=false,group=''}={}) {
  const {v}=data, [lx,ly,lz]=v.lo, [hx,hy,hz]=v.hi
  const w=hx-lx+1, d=hz-lz+1, plane=w*d
  const palette=v.palette.map(material), codes=Uint32Array.from(v.cells)
  const marks=new Map(), zones=new Set(), boxes=[]
  const rows=mode==='current'?[]:mode==='prior'?data.previous:data.rows
  const old=mode==='revision'?new Map(data.previous.map(r=>[r[0],r])):null
  const diff=mode==='diff'||!!old
  for (const r of rows) {
    const [i,status,after,,role]=r
    marks.set(i,r)
    if (old && JSON.stringify(old.get(i))===JSON.stringify(r)) old.delete(i)
    else if (old && (!old.has(i) || status!=='clear')) old.set(i,r)
    if (changed.has(status)) {
      if (status==='zone' && role!=='sketch') {
        if (role==='reserve') zones.add(i)
      } else if (status==='remove' && !diff) codes[i]=1
      else if (after>1) codes[i]=after
      else if (status==='zone') zones.add(i)
    }
  }
  const cut=axis>=0
  const visible=(x,y,z)=>{
    const n=axis===0?x:axis===1?y:z
    return !cut || (single?n===level:reverse?n>=level:n<=level)
  }
  const mask=new Uint8Array(codes.length)
  for (let i=0;i<codes.length;i++) {
    if (cut && !visible(lx+i%w,ly+Math.floor(i/plane),lz+Math.floor(i/w)%d)) { codes[i]=1; continue }
    if (codes[i]>1 && !thin.has(palette[codes[i]][0])) mask[i]=1
  }
  const offsets=[-1,1,-plane,plane,-w,w]
  for (let i=0;i<codes.length;i++) {
    const r=marks.get(i), status=r?.[1], role=r?.[4]
    const selected=group && (r?.[3]===group || r?.[5]?.includes(group))
    const x=i%w, z=Math.floor(i/w)%d, y=Math.floor(i/plane)
    if (cut && !visible(lx+x,ly+y,lz+z)) continue
    const section=cut && (axis===0?x+lx:axis===1?y+ly:z+lz)===level
    const unknown=!codes[i] && section
    const highlight=old?.has(i)
    const mark=unknown || highlight || warn.has(status) && (diff || role!=='keep')
    const floor=zones.has(i) && (!zones.has(i-plane) || y===0)
    const outline=zones.has(i) && role!=='passage'
    if (codes[i]<2 && !mark && !outline && !(selected && !marks.has(i-plane))) continue
    const faces=(x===0 || !mask[i-1]?1:0)|(x===w-1 || !mask[i+1]?2:0)|
      (y+ly===hy || !mask[i+plane]?8:0)|(z===0 || !mask[i-w]?16:0)|(z===d-1 || !mask[i+w]?32:0)
    if (!faces && mask[i]) continue
    const [type,base]=palette[codes[i]]
    let tint=0, fade=diff||group?0.69:0
    if (!cut && !diff && !group && hy-ly>24 && v.origin.y>ly+20)
      fade=Math.max(0,Math.min(0.91,(v.origin.y-ly-y-10)/38))
    if (old) {
      if (highlight) { tint=old.get(i)===r?colors.place:colors.remove; fade=0 }
    } else if (diff && status && !['reuse','keep','clear'].includes(status)) {
      tint=colors[status]
      fade=0
    } else if (warn.has(status) && role!=='keep') tint=colors[status]
    if (selected) { fade=0; if (!tint) tint=0x42ccb5 }
    if (unknown) { tint=colors.unknown; fade=0 }
    const unit=(x*953+y*331+z*631+i*113)>>>0
    const close=mask[i+plane-1]+mask[i+plane+1]+mask[i+plane-w]+mask[i+plane+w] || 0
    let light=(0.96+((unit*37)%19)*0.005)*(1-Math.min(close,3)*0.075)
    for (let n=1;n<=5 && x+n<w && z>=n;n++) {
      if (mask[i+n*(plane+1-w)]) { light*=0.76+0.033*n; break }
    }
    let border=0
    if (r && (role==='grade' || role==='path' || outline || selected)) {
      for (const j of [0,1,4,5]) {
        const other=marks.get(i+offsets[j])
        if (other?.[4]!==role || other?.[3]!==r[3] || (j===0 && !x) || (j===1 && x===w-1) ||
          (j===4 && !z) || (j===5 && z===d-1)) border|=1<<j
      }
    }
    function box(a,b,c,u,h,t,color=base,texture=type,sides=59) {
      boxes.push({i,x:x+a,y:y+b,z:z+c,u,h,t,color,texture,sides,light,unit,tint,fade,border})
    }
    if (outline && !section && !highlight) {
      const line=tint||colors.zone
      if (floor) box(0,0,0,1,0.06,1,line,'mark')
      for (const a of [0,0.92]) for (const c of [0,0.92])
        if ((border&(a?2:1)) && (border&(c?32:16))) box(a,0,c,0.08,1,0.08,line,'mark')
      if (!zones.has(i+plane)) {
        for (const a of [0,0.92]) {
          if (border&(a?2:1)) box(a,0.92,0,0.08,0.08,1,line,'mark')
          if (border&(a?32:16)) box(0,0.92,a,1,0.08,0.08,line,'mark')
        }
      }
    } else if (codes[i]<2) {
      box(0,0,0,1,section || highlight?1:0.075,1,tint||colors.zone,'mark')
    } else if (type==='fence' || type==='pipe') {
      const pipe=type==='pipe', s=pipe?0.46:0.24, a=(1-s)/2
      box(a,pipe?a:0,a,s,pipe?s:1.15,s)
      for (const j of (pipe?[0,1,2,3,4,5]:[0,1,4,5])) {
        if (palette[codes[i+offsets[j]]]?.[0]!==type && !mask[i+offsets[j]]) continue
        const k=j%2?0.5:0, l=pipe?s:0.12, o=(1-l)/2
        for (const h of (pipe?[a]:[0.36,0.78]))
          box(j<2?k:o,j===2 || j===3?k:h,j>=4?k:o,j<2?0.5:l,j===2 || j===3?0.5:pipe?s:0.16,j>=4?0.5:l)
      }
    } else if (type==='crop' || type==='reeds') {
      for (let j=0;j<4;j++) {
        const a=0.1+(j%2)*0.45, c=0.09+(j>>1)*0.46, h=type==='reeds'?1:0.31+((unit+j*7)%12)*0.03
        box(a,0,c,0.29,h,0.3,type==='reeds'?base:0x548b2d,'leaf')
        if (type!=='reeds') box(a-0.02,h-0.08,c+0.03,0.31,0.18,0.29,base,'leaf')
      }
    } else if (type==='door') {
      const meta=v.palette[codes[i]].meta
      const bottom=meta&8?v.palette[codes[i-plane]]?.meta:meta
      const alongZ=(bottom??0)%2===0
      box(alongZ?0.42:0,0,alongZ?0:0.42,alongZ?0.16:1,1,alongZ?1:0.16,base,meta&8?'window':'door')
    } else if (type==='torch') {
      box(0.42,0,0.42,0.16,0.67,0.16,0x764926,'log')
      box(0.36,0.65,0.36,0.28,0.32,0.28,0xffdf61)
    } else if (type==='chest') box(0.045,0,0.045,0.91,0.89,0.91)
    else if (type==='snow') box(0,0,0,1,0.12,1)
    else if (type==='stair') {
      const m=v.palette[codes[i]].meta
      box(0,0,0,1,0.5,1)
      box(m===0?0.5:0,0.5,m===2?0.5:0,m<2?0.5:1,0.5,m<2?1:0.5)
    } else box(0,0,0,1,1,1,base,role==='grade' && type==='grass'?'lawn':type,faces)
  }
  return {v,boxes,marks,codes}
}
