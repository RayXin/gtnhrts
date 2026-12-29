// 正交相机让每格保持相同的比例。深度和拾取共用逐像素命中结果。
export function camera(v,yaw=-45,pitch=45) {
  const [w,h,d]=v.hi.map((n,i)=>n-v.lo[i]+1)
  const high=h>24 && v.origin.y-v.lo[1]>h*0.6
  const center=[w/2,high?v.origin.y-v.lo[1]:h/2,d/2]
  return {center,yaw,pitch,zoom:high?1.5:1,pan:[0,0]}
}

function mix(a,b,k) {
  return ((a>>16)*(1-k)+(b>>16)*k)<<16 |
    ((a>>8&255)*(1-k)+(b>>8&255)*k)<<8 |
    (a&255)*(1-k)+(b&255)*k
}

function pixel(box,top,u,v,light) {
  const {texture,unit,tint,fade,border}=box
  const a=Math.floor(u*16), b=Math.floor(v*16)
  const hash=Math.imul((a*5519+b*1229+unit*7)^(unit>>>2),0x45d9f3b)>>>0
  const n=((hash>>>17)%31)/30
  let color=box.color, intensity=0.93+n*0.14
  const rim=u<0.025 || u>0.975 || v<0.025 || v>0.975
  switch (texture) {
    case 'lawn':
    case 'grass':
      if (!top && b<12+((unit+a*7)%3)) color=0x956a46
      else if (texture==='lawn') color=0xb1d969
      intensity=0.91+n*0.16+(top?(unit%7)*0.01:0)
      break
    case 'rock':
    case 'soil':
    case 'ore':
      if (texture==='ore' && n<0.25) color=0xc68b54
      intensity=0.87+n*0.2+((unit>>>3)%7)*0.01
      break
    case 'leaf': intensity=0.78+n*0.36+((unit>>>5)%7)*0.013; break
    case 'rubble':
      intensity=(b%5===0 || (a+Math.floor(b/5)*3)%7===0?0.82:0.98)+n*0.14
      break
    case 'wood':
    case 'brick':
      if (b%5===0 || (a+(Math.floor(b/5)%2)*7)%15===0) intensity*=0.72
      break
    case 'water': if ((b+unit)%7===0 && n>0.45) color=0x75d7ec; break
    case 'log':
      if (top) color=0xb48d57
      else if (a%4===0 || a%7===0) intensity*=0.74
      break
    case 'chest':
      if (a===0 || a===15 || b===0 || b===15 || !top && b===10) color=0x573519
      if (!top && a>=7 && a<=9 && b>=8 && b<=11) color=0xffe091
      break
    case 'window':
    case 'door':
      if (a%7===0 || b%7===0) color=0x714624
      else if (texture==='window' && a>1 && a<14 && b<14 && b>1) color=0xffda78
      break
    case 'machine':
      if (a<2 || b<2 || a>13 || b>13) color=0x45555a
      else if (!top && a>=4 && a<=11 && b>=4 && b<=11) color=b<7?0x304049:0x27353e
      if (!top && a===4 && b===11) color=0xffbe56
      break
    case 'glass': if (a<=1 || a>=14 || b<=1 || b>=14) color=0x577682; break
    case 'mark': intensity=(a+b)%8<3?0.72:1.12; break
  }
  if (rim) intensity*=0.93
  if (fade) color=mix(color,0xd7e6e2,fade)
  if (tint && texture!=='mark') color=mix(color,tint,0.78)
  if (top && border && ((u<0.095 && border&1) || (u>0.905 && border&2) ||
      (v<0.095 && border&16) || (v>0.905 && border&32))) {
    color=tint||0xf8ffe3
    intensity=1.38
  }
  const k=light*intensity
  return Math.min(255,(color>>16)*k)<<16 | Math.min(255,(color>>8&255)*k)<<8 | Math.min(255,(color&255)*k)
}

// 每个可见面是平行四边形。反投影得到纹理坐标，遮挡按深度判断，与绘制次序无关。
function face(frame,box,x,y,z,A,B,w,h,top,illumination) {
  const {pixels,depth,pick,width,height}=frame
  const ax=A[0]*w, ay=A[1]*w, az=A[2]*w
  const bx=B[0]*h, by=B[1]*h, bz=B[2]*h
  const det=ax*by-ay*bx
  if (Math.abs(det)<0.00001) return
  const x0=Math.max(0,Math.floor(x+Math.min(0,ax)+Math.min(0,bx)))
  const x1=Math.min(width,Math.ceil(x+Math.max(0,ax)+Math.max(0,bx)))
  const y0=Math.max(0,Math.floor(y+Math.min(0,ay)+Math.min(0,by)))
  const y1=Math.min(height,Math.ceil(y+Math.max(0,ay)+Math.max(0,by)))
  const du=by/det, dv=-ay/det, light=box.light*illumination
  for (let sy=y0;sy<y1;sy++) {
    let u=((x0+0.5-x)*by-(sy+0.5-y)*bx)/det
    let v=((sy+0.5-y)*ax-(x0+0.5-x)*ay)/det
    for (let sx=x0,j=sy*width+sx;sx<x1;sx++,j++,u+=du,v+=dv) {
      if (u< -1e-7 || v< -1e-7 || u>1.0000001 || v>1.0000001) continue
      const distance=z+az*u+bz*v
      if (distance<depth[j]) continue
      depth[j]=distance
      pick[j]=box.i
      const color=pixel(box,top,u,v,light)
      pixels[j*4]=color>>16
      pixels[j*4+1]=color>>8&255
      pixels[j*4+2]=color&255
    }
  }
}

export function raster(scene,cam,width,height) {
  const {boxes,v}=scene, [cx,cy,cz]=cam.center
  const yaw=cam.yaw*Math.PI/180, pitch=cam.pitch*Math.PI/180
  const c=Math.cos(yaw), s=Math.sin(yaw), ct=Math.cos(pitch), st=Math.sin(pitch)
  const [w,h,d]=v.hi.map((n,i)=>n-v.lo[i]+1)
  const vertical=cam.center[1]===h/2 || cam.pitch===0?h:Math.min(h,Math.max(w,d)*0.65)
  const unit=cam.zoom*0.94*Math.min(width/(Math.abs(c)*w+Math.abs(s)*d),
    height/(st*(Math.abs(s)*w+Math.abs(c)*d)+ct*vertical))
  const X=[c*unit,s*st*unit,s*ct], Y=[0,-ct*unit,st], Z=[-s*unit,c*st*unit,c*ct]
  const ox=width*(0.5+cam.pan[0]), oy=height*(0.5+cam.pan[1])
  const frame={width,height,unit,pixels:new Uint8ClampedArray(width*height*4),
    depth:new Float32Array(width*height).fill(-Infinity),pick:new Int32Array(width*height).fill(-1)}
  const {pixels}=frame
  for (let j=0;j<pixels.length;j+=4) {
    const l=Math.floor(8*j/pixels.length)
    pixels[j]=226+l
    pixels[j+1]=236+l
    pixels[j+2]=234+l
    pixels[j+3]=255
  }
  const sx=s>0?2:1, sz=c>0?32:16
  for (const box of boxes) {
    const {u,h,t,sides}=box
    const a=box.x-cx,b=box.y-cy,f=box.z-cz
    const x=ox+a*X[0]+f*Z[0], y=oy+a*X[1]+b*Y[1]+f*Z[1], z=a*X[2]+b*Y[2]+f*Z[2]
    if (x< -unit*2 || x>width+unit*2 || y< -unit*2 || y>height+unit*3) continue
    if (sides&8) face(frame,box,x,y+h*Y[1],z+h*Y[2],X,Z,u,t,true,1.13)
    if (sides&sx) {
      const k=s>0?u:0
      face(frame,box,x+k*X[0],y+k*X[1],z+k*X[2],Z,Y,t,h,false,s>0?0.71:0.93)
    }
    if (sides&sz) {
      const k=c>0?t:0
      face(frame,box,x+k*Z[0],y+k*Z[1],z+k*Z[2],X,Y,u,h,false,c>0?0.78:0.87)
    }
  }
  return frame
}
