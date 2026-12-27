import {qualityReport} from '../app/adaptive-quality.js'
import {preference,setPref} from '../app/preferences.js'

// Lightweight frame logger and debug overlay. It samples display frame
// intervals only while the viewport is actively rendering, then writes one
// summary line to the console and to window.__humanoitPerf. Idle frames cost
// nothing. The on-screen overlay is off until the perfOverlay preference,
// the ?perf=1 URL flag or window.humanoitPerfOverlay(true) turns it on.
const history=[]
const round=n=>Math.round(n*10)/10
const fixed=n=>Number.isFinite(n)?n.toFixed(1):'—'
function tris(n){
  if(!(n>0))return '0'
  if(n>=1e6)return (n/1e6).toFixed(2)+'M'
  if(n>=1e3)return Math.round(n/1e3)+'k'
  return String(Math.round(n))
}

export function summarizeIntervals(intervals,{renders=0,cpu=0,gpu=null,pressure=0,scale=1,width=0,height=0,dragging=false,calls=0,triangles=0}={}){
  if(!intervals.length)return null
  const sorted=[...intervals].sort((a,b)=>a-b)
  const total=intervals.reduce((a,b)=>a+b,0)
  const avg=total/intervals.length
  const p95=sorted[Math.min(sorted.length-1,Math.floor(sorted.length*.95))]
  const peak=sorted[sorted.length-1]
  const longFrames=intervals.filter(ms=>ms>33.4).length
  return {
    frames:intervals.length,ms:Math.round(total),avgMs:round(avg),fps:round(1000/avg),
    p95Ms:round(p95),peakMs:round(peak),longFrames,
    renders,renderedFps:total>0?round(renders*1000/total):0,
    dragging,cpuMs:round(cpu),gpuMs:gpu==null?null:round(gpu),
    pressure,scale:round(scale),width,height,
    calls:Math.round(calls),triangles:Math.round(triangles)
  }
}

export function describePerformance(entry){
  if(!entry)return 'No interaction measured yet. Rotate or drag the view, then open Settings → Viewport → Quality.'
  const r=entry.report??{}
  const gpu=entry.gpuMs==null?'':' · GPU '+entry.gpuMs+' ms'
  return [
    'Last '+(entry.dragging?'drag':'interaction')+': '+entry.frames+' frames · '+entry.fps+' FPS average · '+entry.p95Ms+' ms p95 · '+entry.peakMs+' ms peak · '+entry.longFrames+' slow frames (>33 ms)',
    'Render '+entry.renders+' frames · '+entry.renderedFps+' FPS drawn · CPU submit '+entry.cpuMs+' ms'+gpu+' · '+(entry.calls??0)+' draw calls · '+tris(entry.triangles??0)+' tris · pressure '+entry.pressure+' · scale '+Math.round(entry.scale*100)+'% · '+entry.width+'×'+entry.height,
    'Tier '+r.effective+(r.mode==='auto'?' (detected '+r.detected+')':'')+(r.reason?' · '+r.reason:'')
  ].join('\n')
}

export function formatLive({fps=0,ms=0,cpu=0,gpu=null,scale=1,width=0,height=0,calls=0,triangles=0,pressure=0,dragging=false}={}){
  return [
    'PERF '+(fps>0?round(fps):'—')+' fps · '+fixed(ms)+' ms/frame · '+(dragging?'drag':'idle'),
    'CPU '+fixed(cpu)+' ms · '+(gpu==null?'GPU —':'GPU '+fixed(gpu)+' ms')+' · scale '+Math.round(scale*100)+'% · '+(width||'—')+'×'+(height||'—'),
    'draw '+calls+' calls · '+tris(triangles)+' tris · pressure '+pressure
  ].join('\n')
}

let overlay=null,live=null,hudAt=0
export function perfOverlayEnabled(){
  if(typeof window==='undefined')return false
  try{
    const query=new URLSearchParams(window.location.search)
    if(query.has('perf'))return !['0','false','off'].includes(query.get('perf'))
    if(String(query.get('debug')||'').split(',').map(s=>s.trim()).includes('perf'))return true
  }catch{}
  try{return preference('perfOverlay')===true}catch{return false}
}
function overlayNode(){
  if(typeof document==='undefined'||!document.body)return null
  if(overlay?.isConnected)return overlay
  overlay=document.createElement('div')
  overlay.id='perf-overlay'
  overlay.setAttribute('role','status')
  overlay.setAttribute('aria-label','Frame performance')
  overlay.style.cssText='position:fixed;top:72px;left:50%;transform:translateX(-50%);z-index:9999;pointer-events:none;display:none;white-space:pre;background:rgba(18,16,24,.82);color:#f3f0fa;font:11px/1.45 ui-monospace,SFMono-Regular,Menlo,monospace;letter-spacing:0;padding:5px 9px;border-radius:6px'
  document.body.append(overlay)
  return overlay
}
export function refreshPerfOverlay(){
  if(typeof document==='undefined')return
  const el=overlayNode()
  if(!el)return
  if(!perfOverlayEnabled()){el.style.display='none';return}
  el.style.display='block'
  el.textContent=live?formatLive(live):'PERF waiting for frames…'
}
export function setPerfOverlay(on){
  setPref('perfOverlay',!!on)
  refreshPerfOverlay()
}

export function lastPerformance(){
  return history.at(-1)??null
}

export function attachPerfMonitor(stage,orbit){
  if(typeof performance==='undefined'||typeof window==='undefined')return {dispose(){}}
  const {quality,onRender}=stage
  let disposed=false,timer=0,raf=0,lastTick=0,lastRender=0,renders=0,intervals=[],rendersInBurst=0
  let peakPressure=0,minScale=1,cpuSum=0,cpuMax=0,gpuSum=0,gpuCount=0,width=0,height=0,dragging=false,wasDragging=false
  let callsSum=0,triSum=0
  const liveGaps=[]
  function reset(){
    rendersInBurst=0;intervals=[];peakPressure=0;minScale=1;cpuSum=0;cpuMax=0;gpuSum=0;gpuCount=0;wasDragging=false
    callsSum=0;triSum=0;liveGaps.length=0
  }
  function stats(){
    const s=quality.stats
    return {pressure:s.pressure??0,scale:s.scale??1,width:s.width||0,height:s.height||0,cpu:s.cpuMs??0,gpu:s.gpuMs??null,calls:s.calls??0,triangles:s.triangles??0}
  }
  // Refresh the on-screen overlay at most about six times per second so the
  // overlay itself never adds measurable frame cost.
  function showLive(now,gap,s){
    const total=liveGaps.reduce((a,b)=>a+b,0)
    live={fps:liveGaps.length&&total>0?1000*liveGaps.length/total:0,
      ms:gap>0&&gap<=400?gap:live?.ms??0,cpu:s.cpu,gpu:s.gpu,scale:s.scale,
      width:s.width||width,height:s.height||height,calls:s.calls,triangles:s.triangles,
      pressure:s.pressure,dragging}
    if(now-hudAt>=150){hudAt=now;if(perfOverlayEnabled())refreshPerfOverlay()}
  }
  function publish(){
    clearTimeout(timer);timer=0
    if(!intervals.length&&!rendersInBurst)return
    const s=stats()
    const entry=summarizeIntervals(intervals,{
      renders:rendersInBurst,renderedFps:undefined,
      cpu:rendersInBurst?cpuSum/rendersInBurst:cpuMax,gpu:gpuCount?gpuSum/gpuCount:null,
      pressure:peakPressure,scale:minScale,width:s.width,height:s.height,dragging:wasDragging,
      calls:rendersInBurst?callsSum/rendersInBurst:0,triangles:rendersInBurst?triSum/rendersInBurst:0
    })
    if(!entry||entry.frames<2)return
    Object.assign(entry,{
      cpuMs:round(cpuSum/Math.max(1,rendersInBurst)),cpuMaxMs:round(cpuMax),
      gpuMs:gpuCount?round(gpuSum/gpuCount):null,report:qualityReport()
    })
    history.push(entry)
    if(history.length>12)history.shift()
    window.__humanoitPerf={last:entry,history:[...history],report:qualityReport()}
    console.info('[Humanoit perf] '+(wasDragging?'drag':'interaction')+' '+entry.frames+' frames, '+entry.fps+' FPS avg, '+entry.p95Ms+' ms p95, '+entry.peakMs+' ms peak, '+entry.longFrames+' slow, render '+entry.renders+' frames / '+entry.renderedFps+' FPS, cpu '+entry.cpuMs+' ms, gpu '+(entry.gpuMs??'—')+' ms, calls '+entry.calls+', tris '+entry.triangles+', pressure '+entry.pressure+', scale '+entry.scale+', '+entry.width+'x'+entry.height+', tier '+entry.report.effective+' ('+entry.report.reason+')')
  }
  function tick(now){
    raf=0
    if(disposed)return
    const elapsed=lastTick?now-lastTick:0
    lastTick=now
    const active=lastRender&&now-lastRender<220
    if(active){
      if(elapsed>0&&elapsed<400)intervals.push(elapsed)
      raf=requestAnimationFrame(tick)
    }else{
      lastTick=0
      publish()
    }
  }
  function frame(){
    if(disposed)return
    const now=performance.now()
    const gap=lastRender?now-lastRender:0
    if(lastRender&&gap>220){publish();reset()}
    lastRender=now
    if(gap>0&&gap<=400)liveGaps.push(gap)
    if(liveGaps.length>30)liveGaps.shift()
    renders++;rendersInBurst++
    const s=stats()
    peakPressure=Math.max(peakPressure,s.pressure)
    if(s.scale>0)minScale=Math.min(minScale,s.scale)
    cpuSum+=s.cpu;cpuMax=Math.max(cpuMax,s.cpu)
    if(s.gpu!=null){gpuSum+=s.gpu;gpuCount++}
    callsSum+=s.calls;triSum+=s.triangles
    width=s.width||width;height=s.height||height
    if(dragging)wasDragging=true
    clearTimeout(timer)
    timer=setTimeout(publish,400)
    if(!raf)raf=requestAnimationFrame(tick)
    showLive(now,gap,s)
  }
  onRender.add(frame)
  const onStart=()=>{dragging=true}
  const onEnd=()=>{dragging=false}
  orbit?.addEventListener?.('start',onStart)
  orbit?.addEventListener?.('end',onEnd)
  window.__humanoitPerf={last:null,history:[],report:qualityReport()}
  window.humanoitPerfOverlay=setPerfOverlay
  refreshPerfOverlay()
  return {
    dispose(){
      disposed=true
      clearTimeout(timer);cancelAnimationFrame(raf)
      onRender.delete(frame)
      orbit?.removeEventListener?.('start',onStart)
      orbit?.removeEventListener?.('end',onEnd)
      if(overlay)overlay.style.display='none'
    }
  }
}
