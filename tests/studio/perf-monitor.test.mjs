import test from 'node:test'
import assert from 'node:assert/strict'
import {summarizeIntervals} from '../../src/studio/perf-monitor.js'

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
