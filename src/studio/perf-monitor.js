import {qualityReport} from '../app/adaptive-quality.js'

// Lightweight frame logger. It samples display frame intervals only while
// the viewport is actively rendering, then writes one summary line to the
// console and to window.__humanoitPerf. Idle frames cost nothing.
const history=[]
const round=n=>Math.round(n*10)/10

export function summarizeIntervals(intervals,{renders=0,cpu=0,gpu=null,pressure=0,scale=1,width=0,height=0,dragging=false}={}){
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
    pressure,scale:round(scale),width,height
  }
}

export function describePerformance(entry){
  if(!entry)return 'No interaction measured yet. Rotate or drag the view, then open Settings → Viewport → Quality.'
  const r=entry.report??{}
  const gpu=entry.gpuMs==null?'':' · GPU '+entry.gpuMs+' ms'
  return [
    'Last '+(entry.dragging?'drag':'interaction')+': '+entry.frames+' frames · '+entry.fps+' FPS average · '+entry.p95Ms+' ms p95 · '+entry.peakMs+' ms peak · '+entry.longFrames+' slow frames (>33 ms)',
    'Render '+entry.renders+' frames · '+entry.renderedFps+' FPS drawn · CPU submit '+entry.cpuMs+' ms'+gpu+' · pressure '+entry.pressure+' · scale '+Math.round(entry.scale*100)+'% · '+entry.width+'×'+entry.height,
    'Tier '+r.effective+(r.mode==='auto'?' (detected '+r.detected+')':'')+(r.reason?' · '+r.reason:'')
  ].join('\n')
}

export function lastPerformance(){
  return history.at(-1)??null
}

export function attachPerfMonitor(stage,orbit){
  if(typeof performance==='undefined'||typeof window==='undefined')return {dispose(){}}
  const {quality,onRender}=stage
  let disposed=false,timer=0,raf=0,lastTick=0,lastRender=0,renders=0,intervals=[],rendersInBurst=0
  let peakPressure=0,minScale=1,cpuSum=0,cpuMax=0,gpuSum=0,gpuCount=0,width=0,height=0,dragging=false,wasDragging=false
  function reset(){
    rendersInBurst=0;intervals=[];peakPressure=0;minScale=1;cpuSum=0;cpuMax=0;gpuSum=0;gpuCount=0;wasDragging=false
  }
  function stats(){
    const s=quality.stats
    return {pressure:s.pressure??0,scale:s.scale??1,width:s.width||0,height:s.height||0,cpu:s.cpuMs??0,gpu:s.gpuMs??null}
  }
  function publish(){
    clearTimeout(timer);timer=0
    if(!intervals.length&&!rendersInBurst)return
    const s=stats()
    const entry=summarizeIntervals(intervals,{
      renders:rendersInBurst,renderedFps:undefined,
      cpu:rendersInBurst?cpuSum/rendersInBurst:cpuMax,gpu:gpuCount?gpuSum/gpuCount:null,
      pressure:peakPressure,scale:minScale,width:s.width,height:s.height,dragging:wasDragging
    })
    if(!entry||entry.frames<2)return
    Object.assign(entry,{
      cpuMs:round(cpuSum/Math.max(1,rendersInBurst)),cpuMaxMs:round(cpuMax),
      gpuMs:gpuCount?round(gpuSum/gpuCount):null,report:qualityReport()
    })
    history.push(entry)
    if(history.length>12)history.shift()
    window.__humanoitPerf={last:entry,history:[...history],report:qualityReport()}
    console.info('[Humanoit perf] '+(wasDragging?'drag':'interaction')+' '+entry.frames+' frames, '+entry.fps+' FPS avg, '+entry.p95Ms+' ms p95, '+entry.peakMs+' ms peak, '+entry.longFrames+' slow, render '+entry.renders+' frames / '+entry.renderedFps+' FPS, cpu '+entry.cpuMs+' ms, pressure '+entry.pressure+', scale '+entry.scale+', '+entry.width+'x'+entry.height+', tier '+entry.report.effective+' ('+entry.report.reason+')')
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
    renders++;rendersInBurst++
    const s=stats()
    peakPressure=Math.max(peakPressure,s.pressure)
    if(s.scale>0)minScale=Math.min(minScale,s.scale)
    cpuSum+=s.cpu;cpuMax=Math.max(cpuMax,s.cpu)
    if(s.gpu!=null){gpuSum+=s.gpu;gpuCount++}
    width=s.width||width;height=s.height||height
    if(dragging)wasDragging=true
    clearTimeout(timer)
    timer=setTimeout(publish,400)
    if(!raf)raf=requestAnimationFrame(tick)
  }
  onRender.add(frame)
  const onStart=()=>{dragging=true}
  const onEnd=()=>{dragging=false}
  orbit?.addEventListener?.('start',onStart)
  orbit?.addEventListener?.('end',onEnd)
  window.__humanoitPerf={last:null,history:[],report:qualityReport()}
  return {
    dispose(){
      disposed=true
      clearTimeout(timer);cancelAnimationFrame(raf)
      onRender.delete(frame)
      orbit?.removeEventListener?.('start',onStart)
      orbit?.removeEventListener?.('end',onEnd)
    }
  }
}
