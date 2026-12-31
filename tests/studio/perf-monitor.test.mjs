import test from 'node:test'
import assert from 'node:assert/strict'
import {Object3D,Raycaster} from 'three'
import {summarizeIntervals,describePerformance,formatLive} from '../../src/studio/perf-monitor.js'
import {createRenderProfiler} from '../../src/studio/perf-profile.js'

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
  assert.match(formatLive({gpu:null,gpuTimer:'unavailable'}),/GPU unavailable/)
  assert.match(formatLive({gpu:null,gpuTimer:'failing'}),/GPU timer failing/)
  assert.match(formatLive({gpu:12.4,gpuTimer:'unavailable'}),/GPU 12\.4 ms/)
  assert.match(formatLive({dragging:false}),/idle/)
})

test('perf overlay reports the JS and GPU breakdown with renderer backend',()=>{
  const text=formatLive({fps:24.36,ms:41.2,cpu:5.4,gpu:null,input:1.8,inputMax:3.4,matrix:.7,raycast:.2,raycasts:2,passes:7,scale:.5,width:960,height:540,calls:96,triangles:420000,pressure:2,dragging:true,api:'WebGL 2',backend:'ANGLE OpenGL ES',gpuName:'ANGLE (ARM, Mali-G57 MC2, OpenGL ES 3.2)',three:'r181',tier:'balanced'})
  assert.match(text,/rolling 30f · input 1\.8 ms \(max 3\.4\) · matrix 0\.7 ms · raycast 0\.2 ms \(2 calls\) · 7 passes/)
  assert.match(text,/WebGLRenderer r181 · WebGL 2 · ANGLE OpenGL ES · ANGLE \(ARM, Mali-G57 MC2, OpenGL ES 3\.2\) · tier balanced/)
  assert.match(formatLive({tier:'high',detected:'balanced',preset:'high'}),/tier high · detected balanced · saved preset high/)
})

test('perf summary carries input, matrix, raycast and pass totals',()=>{
  const entry=summarizeIntervals([30,31,32],{renders:3,cpu:5,inputMs:1.5,inputMaxMs:2.8,matrixMs:.4,raycastMs:.1,raycasts:1,passes:6,dragging:true})
  assert.equal(entry.inputMs,1.5)
  assert.equal(entry.inputMaxMs,2.8)
  assert.equal(entry.matrixMs,.4)
  assert.equal(entry.raycastMs,.1)
  assert.equal(entry.raycasts,1)
  assert.equal(entry.passes,6)
  const line=describePerformance({...entry,dragging:true,report:{effective:'balanced',mode:'auto',detected:'balanced',reason:'memory 6 GB',renderer:'WebGLRenderer',three:'r181',api:'WebGL 2',backend:'ANGLE OpenGL ES'}})
  assert.match(line,/JS input 1\.5 ms \(max 2\.8 ms\) · matrix 0\.4 ms · raycast 0\.1 ms \(1 calls\)/)
  assert.match(line,/WebGLRenderer r181 WebGL 2 via ANGLE OpenGL ES/)
})

test('render profiler counts matrix updates and top-level raycasts',()=>{
  const profiler=createRenderProfiler()
  try{
    new Object3D().updateMatrixWorld(true)
    new Raycaster().intersectObject(new Object3D(),false)
    const sample=profiler.sample()
    assert.ok(sample.matrixCalls>=1)
    assert.ok(sample.raycastCalls>=1)
    assert.ok(sample.matrixMs>=0&&sample.raycastMs>=0)
    const empty=profiler.sample()
    assert.equal(empty.matrixCalls,0)
    assert.equal(empty.raycastCalls,0)
  }finally{profiler.dispose()}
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
