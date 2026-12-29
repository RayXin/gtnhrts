const $=s=>document.querySelector(s)
const all=s=>[...document.querySelectorAll(s)]
const data=JSON.parse($('#scene').textContent), {v}=data
const view=$('#view'), context=view.getContext('2d',{alpha:false})
const dirs=['NORTH','EAST','SOUTH','WEST'], heading=dirs.indexOf(v.facing)
const origin=[v.origin.x,v.origin.y,v.origin.z]
const opts={mode:'design',axis:-1,level:0,single:false,reverse:false,group:''}
const kinds={keep:'保留',grade:'整地',path:'道路',reserve:'预留',sketch:'示意',build:'建造',remove:'拆除'}
const swatch={keep:'#77a454',grade:'#bddb63',path:'#b08d5d',reserve:'#54abc3',sketch:'#ca6843',build:'#369d82',remove:'#d55447'}
let cam=camera(v), scene, frame, selected=-1, first, area, timer, pending, rebuild=true, dragging=false
let lastIssue='', cursor=-1
const world=i=>coordinates(v,i)
const fmt=p=>p.join('  ')
const num=n=>n.toLocaleString('zh-CN')
const fromWorld=([x,y,z])=>x-v.lo[0]+(v.hi[0]-v.lo[0]+1)*(z-v.lo[2]+(v.hi[2]-v.lo[2]+1)*(y-v.lo[1]))
const prior=()=>opts.mode==='prior'
const groups=()=>prior()?data.previousGroups:data.groups
const planId=()=>prior()?data.base:data.plan
const active=()=>groups().find(g=>g.id===opts.group)
const axisName=()=>['X','Y','Z'][opts.axis]
const labelOf=(i)=>i===0?'缺测':i===1?'空气':v.palette[i].registryId+' @'+v.palette[i].meta+
  (v.palette[i].machineMeta!=null?' · 型号 '+v.palette[i].machineMeta:'')
const local=([x,y,z])=>{
  x-=origin[0]; y-=origin[1]; z-=origin[2]
  for (let i=0;i<heading;i++) [x,z]=[z,-x]
  return [x,y,z]
}
function element(name,text) {
  const item=document.createElement(name)
  item.textContent=text
  return item
}
function message(text,duration=2400) {
  clearTimeout(timer)
  $('#notice').hidden=!text
  $('#notice').textContent=text
  if (duration) timer=setTimeout(()=>$('#notice').hidden=true,duration)
}

function render() {
  pending=null
  if (rebuild) {
    scene=model(data,opts)
    rebuild=false
  }
  const ratio=dragging?0.67:Math.min(window.devicePixelRatio||1,1.8)
  const w=Math.max(1,Math.round(view.clientWidth*ratio)), h=Math.max(1,Math.round(view.clientHeight*ratio))
  if (w!==view.width || h!==view.height) { view.width=w; view.height=h }
  frame=raster(scene,cam,w,h)
  if (selected>=0 || area) {
    const {pixels,pick}=frame
    const selectedArea=new Map()
    for (let j=0;j<pick.length;j++) {
      const i=pick[j]
      if (i===-1) continue
      if (area && !selectedArea.has(i)) selectedArea.set(i,world(i).every((n,k)=>n>=area.lo[k] && n<=area.hi[k]))
      if (i!==selected && !selectedArea.get(i)) continue
      if (pick[j-2]!==i || pick[j+2]!==i || pick[j-w*2]!==i || pick[j+w*2]!==i || area) {
        const a=area?0.52:0.08
        pixels[4*j]=pixels[4*j]*a+248*(1-a)
        pixels[4*j+1]=pixels[4*j+1]*a+235*(1-a)
        pixels[4*j+2]=pixels[4*j+2]*a+82*(1-a)
      }
    }
  }
  context.putImageData(new ImageData(frame.pixels,w,h),0,0)
  $('#needle').setAttribute('transform','rotate('+cam.yaw+' 32 32)')
  const angle=cam.yaw*Math.PI/180
  $('#n').setAttribute('x',32+Math.sin(angle)*22)
  $('#n').setAttribute('y',36-Math.cos(angle)*22)
  const blocks=[50,20,10,5,2,1].find(n=>frame.unit*n/ratio<=100)??1
  $('#rule').style.width=frame.unit*blocks/ratio+'px'
  $('#scale span').textContent=blocks+' 格'
  for (const b of all('[data-yaw]')) b.setAttribute('aria-pressed',
    b.dataset.yaw==='top'?cam.pitch===90:cam.pitch===45 && (cam.yaw-Number(b.dataset.yaw))%360===0)
  selection()
}
function draw(dirty=false) {
  rebuild||=dirty
  if (!pending) pending=requestAnimationFrame(render)
}

function selection() {
  const panel=$('#selection'), g=active()
  panel.replaceChildren()
  $('#clear').hidden=selected<0 && !g && !area
  if (area) {
    panel.append(element('strong','选区 · '+area.hi.map((n,i)=>n-area.lo[i]+1).join(' × ')+' 格'),
      '从 '+fmt(area.lo)+'\n到 '+fmt(area.hi))
  } else if (selected>=0) {
    const p=world(selected), r=scene.marks.get(selected)
    const heading=r?label[r[1]]+' · '+(groups().find(g=>g.id===r[3])?.name??r[3]):'现场方块'
    const prev=v.cells[selected], next=scene.codes[selected]
    panel.append(element('strong',heading),labelOf(prev)+(next!==prev?' → '+labelOf(next):''),
      '\n世界  '+fmt(p)+'\n相对  '+fmt(local(p)))
  } else if (g) {
    panel.append(element('strong',g.name+' · '+kinds[g.kind]),'起点  '+fmt(g.at)+'\n相对  '+fmt(local(g.at)))
    if (g.lo) panel.append('\n范围  '+g.hi.map((n,i)=>n-g.lo[i]+1).join(' × ')+' 格')
    if (g.support) panel.append('\n每柱查到连续 '+g.support+' 格地基为止，更深处未核实。')
  } else {
    panel.append(element('strong','原点  '+fmt(origin)),'面朝'+'北东南西'[heading]+' · 维度 '+v.dimension)
  }
}
function reference() {
  const r=scene.marks.get(selected), id=selected>=0?r?.[3]:active()?.id
  const ref={plan:planId(),snapshot:data.snapshot,group:id}
  if (area) { ref.from=local(area.lo); ref.to=local(area.hi) }
  else if (selected>=0) { ref.pos=world(selected); ref.local=local(ref.pos) }
  if (opts.axis>=0) ref.section=axisName()+'='+opts.level
  if (opts.mode==='revision') ref.base=data.base
  return JSON.stringify(ref)
}
$('#copy').onclick=async()=>{
  const text=reference()
  try {
    await navigator.clipboard.writeText(text)
    message('已复制方案引用，可粘贴到聊天中')
  } catch {
    message('请复制下方引用',0)
    const field=element('textarea',text)
    field.readOnly=true
    field.id='reference'
    $('#notice').append(field)
    field.focus()
    field.select()
    field.onblur=()=>message('')
  }
}

function groupList() {
  const list=$('#groups')
  list.replaceChildren()
  for (const g of groups()) {
    const b=element('button','')
    b.dataset.group=g.id
    b.setAttribute('aria-pressed',opts.group===g.id)
    b.title=g.name+' · '+g.id
    const icon=element('i','')
    icon.style.setProperty('--color',swatch[g.kind])
    b.append(icon,element('span',g.name),element('small',kinds[g.kind]))
    b.onclick=()=>{
      if (opts.mode==='current') opts.mode='design'
      opts.group=opts.group===g.id?'':g.id
      clearSelection()
      sync()
      list.querySelector('[data-group="'+g.id+'"]').focus({preventScroll:true})
    }
    list.append(b)
  }
  $('#total').textContent=groups().length+' 组'
  if (!groups().length) list.textContent='本稿仅查看现场'
}
function summary() {
  const rows=prior()?data.previous:data.rows
  const counts=prior()?data.previousCounts:data.counts
  const items=$('#summary')
  items.replaceChildren()
  const revisions=opts.mode==='revision'
  $('#summaryTitle').textContent=revisions?'两稿差异':prior()?'上一稿用量':'规划与现状'
  if (revisions) {
    items.append(element('span','改动位置'),element('strong',num(data.comparison.changed)))
    $('#hint').textContent='绿色为本稿位置，红色为上稿移出的位置。'
  } else {
    for (const key of ['place','replace','remove','reuse','relocate','conflict','unknown','review','cavity','support']) {
      const issue=['cavity','support'].includes(key)
      const points=issue?(prior()?data.previousIssues:data.issues).filter(a=>a.kind===key).map(a=>a.kind==='support'?a.surface:a.at):[]
      const n=issue?points.length:counts[key]
      if (!n) continue
      const alert=issue || ['relocate','conflict','unknown','review'].includes(key)
      const row=element(alert?'button':'div','')
      row.className='row'
      const icon=element('i','')
      icon.style.setProperty('--color','#'+(colors[key]??colors.unknown).toString(16).padStart(6,'0'))
      row.append(icon,label[key]??(key==='cavity'?'空洞柱':'缺支撑'),element('strong',num(n)))
      if (alert) {
        row.title='逐个定位'
        row.onclick=()=>{
          const hits=issue?points:rows.filter(r=>r[1]===key).map(r=>world(r[0]))
          cursor=lastIssue===key?(cursor+1)%hits.length:0
          lastIssue=key
          const p=hits[cursor]
          clearSelection()
          selected=fromWorld(p)
          opts.group=''
          if (!prior()) opts.mode='diff'
          cut(issue?0:1,p[issue?0:1])
          cam.center=p.map((n,i)=>n-v.lo[i]+0.5)
          cam.zoom=2.3
          message((cursor+1)+' / '+hits.length+' · '+fmt(p))
          sync()
        }
      }
      items.append(row)
    }
    $('#hint').textContent=items.querySelector('button')?'点问题项逐个定位。空洞与支撑按柱列出。':'示意和预留不计入用料。'
  }
  const materials=revisions?data.comparison.delta:prior()?data.previousMaterials:data.materials
  $('#materials').textContent=Object.entries(materials).map(([k,n])=>k+'  ×  '+num(n)).join('\n')||'无新增用料'
  $('details summary').textContent=revisions?'用料增减':'查看用料'
}
function sync() {
  $('#ref').textContent=planId()
  for (const b of all('[data-mode]')) {
    b.hidden=!data.base && ['prior','revision'].includes(b.dataset.mode)
    b.setAttribute('aria-pressed',opts.mode===b.dataset.mode)
  }
  if (!active()) opts.group=''
  groupList()
  summary()
  section()
  draw(true)
}
function section() {
  const cut=opts.axis>=0
  $('#slicing').hidden=!cut
  $('#tips').hidden=cut
  for (const b of all('[data-axis]')) b.setAttribute('aria-pressed',Number(b.dataset.axis)===opts.axis)
  if (!cut) return
  $('#level').min=v.lo[opts.axis]
  $('#level').max=v.hi[opts.axis]
  $('#level').value=opts.level
  $('#layer').value=axisName()+' '+opts.level
  $('#flip').hidden=opts.axis===1 || opts.single
  $('#reverse').checked=opts.reverse
  $('#single').checked=opts.single
}
function cut(axis,level) {
  opts.axis=axis
  opts.reverse=false
  if (axis>=0) {
    opts.level=level??(selected>=0?world(selected)[axis]:Math.min(v.hi[axis],Math.max(v.lo[axis],origin[axis])))
    cam=camera(v,[90,0,0][axis],axis===1?90:0)
    cam.center=v.hi.map((n,i)=>(n-v.lo[i]+1)/2)
    cam.zoom=1
  } else cam=camera(v)
  section()
  draw(true)
}
function clearSelection() {
  selected=-1
  first=area=null
  $('#range').setAttribute('aria-pressed',false)
  message('')
}
$('#clear').onclick=()=>{ clearSelection(); opts.group=''; sync() }
$('#range').onclick=()=>{
  const on=$('#range').getAttribute('aria-pressed')==='false'
  clearSelection()
  $('#range').setAttribute('aria-pressed',on)
  if (on) message('请选择第一个角',0)
  draw()
}
for (const b of all('[data-mode]')) b.onclick=()=>{opts.mode=b.dataset.mode; sync()}
for (const b of all('[data-yaw]')) b.onclick=()=>{
  if (opts.axis<0) cam=camera(v)
  cam.yaw=b.dataset.yaw==='top'?0:Number(b.dataset.yaw)
  cam.pitch=b.dataset.yaw==='top'?90:45
  if (cam.pitch===90) cam.zoom=1
  draw()
}
for (const b of all('[data-axis]')) b.onclick=()=>cut(Number(b.dataset.axis))
$('#level').oninput=e=>{opts.level=Number(e.target.value); section(); draw(true)}
$('#single').onchange=e=>{opts.single=e.target.checked; section(); draw(true)}
$('#reverse').onchange=e=>{
  opts.reverse=e.target.checked
  cam.yaw=(opts.axis===0?90:0)+(opts.reverse?180:0)
  draw(true)
}
$('#reset').onclick=()=>{
  clearSelection()
  opts.group=''
  opts.single=false
  cut(-1)
  sync()
}
function zoom(factor) {cam.zoom=Math.max(0.15,Math.min(24,cam.zoom*factor)); draw()}
$('#in').onclick=()=>zoom(1.25)
$('#out').onclick=()=>zoom(0.8)
function select(x,y) {
  const i=frame?.pick[Math.floor(y*view.height)*view.width+Math.floor(x*view.width)]
  if (i==null || i<0) { message('这里没有可见方块'); return }
  selected=i
  area=null
  if ($('#range').getAttribute('aria-pressed')==='true') {
    if (!first) {
      first=world(i)
      message('请选择另一个角',0)
    } else {
      const p=world(i)
      area={lo:p.map((n,j)=>Math.min(n,first[j])),hi:p.map((n,j)=>Math.max(n,first[j]))}
      first=null
      $('#range').setAttribute('aria-pressed',false)
      message('已选择 '+area.hi.map((n,j)=>n-area.lo[j]+1).join(' × ')+' 格')
    }
  }
  draw()
}
view.oncontextmenu=e=>e.preventDefault()
view.onwheel=e=>{e.preventDefault(); zoom(Math.exp(-e.deltaY*0.00135))}
const pointers=new Map()
let moved=false
view.onpointerdown=e=>{
  view.setPointerCapture(e.pointerId)
  pointers.set(e.pointerId,[e.clientX,e.clientY])
  moved=pointers.size>1
}
view.onpointermove=e=>{
  const prev=pointers.get(e.pointerId)
  if (!prev) return
  const {clientX:x,clientY:y}=e, dx=x-prev[0], dy=y-prev[1]
  if (!moved && Math.abs(dx)+Math.abs(dy)<3) return
  moved=dragging=true
  if (pointers.size>1) {
    const [a,b]=[...pointers].find(([k])=>k!==e.pointerId)[1]
    zoom(Math.hypot(x-a,y-b)/Math.max(1,Math.hypot(prev[0]-a,prev[1]-b)))
  }
  if (e.shiftKey || e.buttons!==1 || pointers.size>1) {
    const divisor=pointers.size>1?2:1
    cam.pan[0]+=dx/view.clientWidth/divisor
    cam.pan[1]+=dy/view.clientHeight/divisor
  } else {
    cam.yaw-=dx*0.42
    cam.pitch=Math.min(90,Math.max(0,cam.pitch+dy*0.33))
  }
  pointers.set(e.pointerId,[x,y])
  draw()
}
view.onpointerup=view.onpointercancel=e=>{
  pointers.delete(e.pointerId)
  if (!pointers.size) {
    dragging=false
    if (!moved && e.type==='pointerup' && e.button===0) select(e.offsetX/view.clientWidth,e.offsetY/view.clientHeight)
    draw()
  }
}
view.onkeydown=e=>{
  const dx=Number(e.key==='ArrowRight')-Number(e.key==='ArrowLeft')
  const dy=Number(e.key==='ArrowDown')-Number(e.key==='ArrowUp')
  if (dx || dy) {
    e.preventDefault()
    if (e.shiftKey) {cam.pan[0]+=dx*0.04; cam.pan[1]+=dy*0.04}
    else {cam.yaw+=dx*10; cam.pitch=Math.max(0,Math.min(90,cam.pitch+dy*5))}
    draw()
  } else if (e.key==='Enter') select(0.5,0.5)
  else if (e.key==='+' || e.key==='=') zoom(1.2)
  else if (e.key==='-') zoom(1/1.2)
  else if (e.key==='Escape') $('#clear').click()
}

document.title=$('h1').textContent=data.title
$('#scope').textContent=v.hi.map((n,i)=>n-v.lo[i]+1).join(' × ')+' 格\n'+data.snapshot
$('#source').textContent=data.source??('本地快照 · '+new Date(data.created).toLocaleString('zh-CN'))
if (data.base) {
  $('#history').hidden=false
  const names=data.comparison.edits.map(id=>data.groups.find(g=>g.id===id)?.name??id)
  $('#history').textContent='相较 '+data.base+'，'+(names.length?'改动了'+names.join('、')+'。':'分组未变。')
}
new ResizeObserver(()=>draw()).observe(view)
sync()
