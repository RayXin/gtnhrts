export const directions=['NORTH','EAST','SOUTH','WEST']
export function vector(value) {
  if (!Array.isArray(value) || value.length!==3 || !value.every(Number.isSafeInteger))
    throw new Error('相对位置需要三个整数 [x,y,z]')
  return value
}

// Minecraft 从上方看，+x 向东，+z 向南。先在局部空间镜像、复制，再整体顺时针旋转。
export function transform([x,y,z],turn,mirror) {
  if (mirror==='x') x=-x
  if (mirror==='z') z=-z
  for (let t=0;t<turn;t++) [x,z]=[-z,x]
  // DSH 要求返回值无损往返 JSON，旋转或镜像产生的 -0 需归零。
  return [x+0,y+0,z+0]
}

export function expand({origin,parts,rotate=0,mirror,copies=1,step},limit=1024) {
  if (!origin || ![origin.x,origin.y,origin.z].every(Number.isSafeInteger) || !parts?.length)
    throw new Error('请指定原点 origin={x,y,z} 和 parts')
  const turn=rotate/90
  if (![0,1,2,3].includes(turn) || ![undefined,'x','z'].includes(mirror))
    throw new Error('rotate 取 0/90/180/270，mirror 取 x 或 z')
  if (!Number.isInteger(copies) || copies<1 || copies>limit) throw new Error('copies 取 1..'+limit)
  const delta=vector(copies===1 ? [0,0,0] : step)
  const cells=new Map(), materials=new Map()
  for (const {from,to=from,registryId,meta=0,facing,structure,circuit,...extra} of parts) {
    if (Object.keys(extra).length) throw new Error('未知部件字段 '+Object.keys(extra).join(','))
    if (!registryId || typeof registryId!=='string' || !Number.isInteger(meta) || meta<0 || meta>32767)
      throw new Error('部件需要物品 registryId 和正确的 meta')
    const block={registryId,meta}
    if (structure!==undefined && typeof structure!=='boolean') throw new Error('structure 需要布尔值')
    if (structure) block.structure=true
    if (facing!==undefined || structure) {
      let i=directions.indexOf(String(facing??'NORTH').toUpperCase())
      if (i<0) throw new Error('请指定水平方向')
      if (mirror===(i%2?'x':'z')) i+=2
      block.facing=directions[(i+turn)%4]
    }
    if (circuit!==undefined) {
      if (!block.facing || structure || !Number.isInteger(circuit) || circuit<1 || circuit>24)
        throw new Error('电路需要带正面的单方块机器和 1..24 的编号')
      block.circuit=circuit
    }
    vector(from)
    vector(to)
    const [a,b,c]=from.map((v,i)=>Math.min(v,to[i]))
    const [w,h,d]=from.map((v,i)=>1+Math.abs(v-to[i]))
    if (w*h*d>limit) throw new Error('每次展开最多 '+limit+' 个部件，请分段')
    for (let n=0;n<copies;n++) for (let j=0;j<h;j++) for (let k=0;k<d;k++) for (let i=0;i<w;i++) {
      const [x,y,z]=transform([a+i+n*delta[0],b+j+n*delta[1],c+k+n*delta[2]],turn,mirror)
      const pos={x:origin.x+x,y:origin.y+y,z:origin.z+z}
      if (!Object.values(pos).every(Number.isSafeInteger) || pos.y<1 || pos.y>254) throw new Error('位置超出施工范围')
      const key=Object.values(pos).join(',')
      const prior=cells.get(key)
      if (prior) {
        if (prior.registryId!==registryId || prior.meta!==meta || prior.facing!==block.facing ||
            prior.structure!==block.structure || prior.circuit!==block.circuit) throw new Error('部件冲突 '+key)
        continue
      }
      cells.set(key,{pos,...block})
      if (cells.size>limit) throw new Error('每次展开最多 '+limit+' 个部件，请分段')
      const item=registryId+'@'+meta
      materials.set(item,(materials.get(item)??0)+1)
    }
  }
  return {blocks:[...cells.values()],materials:Object.fromEntries(materials)}
}

export async function blueprint(game,args) {
  const {blocks,materials}=expand(args)
  const count=blocks.length
  if (args.action==='plan') return {ok:true,count,materials,blocks}
  if (args.action!=='preview') throw new Error('需要 plan 或 preview')
  return game.act('preview_layout',{blocks,label:args.label,shared:args.shared})
}
