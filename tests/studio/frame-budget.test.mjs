import test from 'node:test'
import assert from 'node:assert/strict'
import {frameBudget} from '../../src/studio/frame-budget.js'

test('frame budget reports GPU timer availability from the WebGL extension',()=>{
  const stats={}
  const budget=frameBudget({getContext:()=>({getExtension:()=>null})},stats)
  assert.equal(stats.gpuTimer,'unavailable')
  assert.equal(stats.gpuMs,null)
  budget.dispose()
})

test('frame budget reports a failing GPU timer when every query is discarded',()=>{
  const ext={GPU_DISJOINT_EXT:1,TIME_ELAPSED_EXT:2}
  const gl={
    getExtension:()=>ext,getParameter:()=>true,getQueryParameter:()=>true,
    getQuery:()=>null,createQuery:()=>({}),beginQuery:()=>{},endQuery:()=>{},
    deleteQuery:()=>{},fenceSync:()=>null,deleteSync:()=>{}
  }
  const stats={}
  const budget=frameBudget({getContext:()=>gl},stats)
  assert.equal(stats.gpuTimer,'available')
  for(let i=0;i<12&&stats.gpuTimer!=='failing';i++){
    budget.begin(true)
    budget.end(performance.now())
  }
  assert.equal(stats.gpuTimer,'failing')
  assert.equal(stats.gpuMs,null)
  budget.dispose()
})
