import test from 'node:test'
import assert from 'node:assert/strict'
import {summarizeIntervals,describePerformance,formatLive} from '../../src/studio/perf-monitor.js'

test('perf summary reports average FPS, peak frame and slow frames',()=>{
  const result=summarizeIntervals([16,17,16,50,17,16,80,17],{renders:8,cpu:4.5,pressure:2,scale:.85,width:1632,height:1020,dragging:true})
  assert.equal(result.frames,8)
  assert.equal(result.peakMs,80)
  assert.equal(result.p95Ms,80)
  assert.equal(result.longFrames,2)
  assert.equal(result.dragging,true)
  assert.equal(result.pressure,2)
  assert.ok(result.fps>34&&result.fps<36)
  assert.ok(result.renderedFps>0)
})

test('perf summary handles an empty burst',()=>{
  assert.equal(summarizeIntervals([]),null)
})

test('perf overlay text shows live frame timing, scale and draw calls',()=>{
  const text=formatLive({fps:24.36,ms:41.2,cpu:5.4,gpu:38.2,scale:.72,width:1620,height:860,calls:184,triangles:1240000,pressure:2,dragging:true})
  assert.match(text,/PERF 24\.4 fps · 41\.2 ms\/frame · drag/)
  assert.match(text,/CPU 5\.4 ms · GPU 38\.2 ms · scale 72% · 1620×860/)
  assert.match(text,/draw 184 calls · 1\.24M tris · pressure 2/)
  assert.match(formatLive({gpu:null}),/GPU —/)
  assert.match(formatLive({dragging:false}),/idle/)
})

test('perf summary carries draw calls and triangles per rendered frame',()=>{
  const entry=summarizeIntervals([30,31,32],{renders:3,cpu:5,gpu:40,pressure:2,scale:.72,width:1000,height:600,dragging:true,calls:180,triangles:900000})
  assert.equal(entry.calls,180)
  assert.equal(entry.triangles,900000)
  const line=describePerformance({...entry,dragging:true,report:{effective:'balanced',mode:'auto',detected:'balanced',reason:'memory 6 GB'}})
  assert.match(line,/Last drag: 3 frames/)
  assert.match(line,/180 draw calls · 900k tris/)
  assert.match(line,/GPU 40 ms/)
})
