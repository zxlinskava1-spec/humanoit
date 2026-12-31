import test from 'node:test'
import assert from 'node:assert/strict'
import {adaptiveSettings,classifyDevice,initAdaptiveQuality,qualityReport,setQualityMode} from '../../src/app/adaptive-quality.js'

test('device memory and GPU tier select the expected adaptive tier',()=>{
  assert.equal(classifyDevice({memory:8,cores:8,gpu:'Adreno (TM) 740'}),'high')
  assert.equal(classifyDevice({memory:8,cores:8,gpu:'Mali-G78 MP14'}),'high')
  assert.equal(classifyDevice({memory:4,cores:8,gpu:'Adreno (TM) 740'}),'balanced')
  assert.equal(classifyDevice({memory:6,cores:4,gpu:'Mali-G57'}),'balanced')
  assert.equal(classifyDevice({memory:8,cores:8,gpu:'Mali-G57 MC2'}),'balanced')
  assert.equal(classifyDevice({memory:6,cores:8,gpu:''}),'balanced')
  assert.equal(classifyDevice({memory:8,cores:6,gpu:''}),'balanced')
  assert.equal(classifyDevice({memory:2,cores:8,gpu:'Mali-G52'}),'performance')
  assert.equal(classifyDevice({memory:8,cores:8,gpu:'SwiftShader Device'}),'performance')
  assert.equal(classifyDevice({cores:8,gpu:'Mali-T720'}),'balanced')
})

test('a simulated 4 GB phone keeps Balanced visual settings',t=>{
  const saved={window:Object.getOwnPropertyDescriptor(globalThis,'window'),navigator:Object.getOwnPropertyDescriptor(globalThis,'navigator'),localStorage:Object.getOwnPropertyDescriptor(globalThis,'localStorage')}
  const store=new Map()
  Object.defineProperty(globalThis,'window',{value:globalThis,configurable:true})
  Object.defineProperty(globalThis,'navigator',{value:{deviceMemory:4,hardwareConcurrency:8},configurable:true})
  Object.defineProperty(globalThis,'localStorage',{value:{getItem:key=>store.get(key)??null,setItem:(key,value)=>store.set(key,value),removeItem:key=>store.delete(key)},configurable:true})
  t.after(()=>{
    for(const [key,descriptor] of Object.entries(saved)){
      if(descriptor)Object.defineProperty(globalThis,key,descriptor)
      else delete globalThis[key]
    }
  })
  initAdaptiveQuality()
  const report=qualityReport()
  assert.equal(report.memory,4)
  assert.equal(report.effective,'balanced')
  const cfg=adaptiveSettings()
  assert.equal(cfg.pixelRatio,1.5)
  assert.equal(cfg.renderScale,.85)
  assert.equal(cfg.shadows,true)
  assert.equal(cfg.diffusion,true)
  assert.equal(cfg.textureSize,1024)
  assert.equal(cfg.maxLoads,2)
  setQualityMode('high',{persist:false})
  assert.equal(adaptiveSettings().renderScale,1)
  assert.equal(adaptiveSettings().textureSize,Infinity)
  setQualityMode('auto',{persist:false})
  assert.equal(qualityReport().effective,'balanced')
})

test('the Galaxy Tab A11+ class reports Balanced at launch',t=>{
  const saved={window:Object.getOwnPropertyDescriptor(globalThis,'window'),navigator:Object.getOwnPropertyDescriptor(globalThis,'navigator'),localStorage:Object.getOwnPropertyDescriptor(globalThis,'localStorage'),document:Object.getOwnPropertyDescriptor(globalThis,'document')}
  const store=new Map()
  Object.defineProperty(globalThis,'window',{value:globalThis,configurable:true})
  Object.defineProperty(globalThis,'navigator',{value:{deviceMemory:8,hardwareConcurrency:8},configurable:true})
  Object.defineProperty(globalThis,'document',{value:{createElement:()=>({getContext:()=>({getExtension:()=>null,getParameter:()=>'Mali-G57 MC2',RENDERER:0})})},configurable:true})
  Object.defineProperty(globalThis,'localStorage',{value:{getItem:key=>store.get(key)??null,setItem:(key,value)=>store.set(key,value),removeItem:key=>store.delete(key)},configurable:true})
  t.after(()=>{
    for(const [key,descriptor] of Object.entries(saved)){
      if(descriptor)Object.defineProperty(globalThis,key,descriptor)
      else delete globalThis[key]
    }
  })
  initAdaptiveQuality()
  const report=qualityReport()
  assert.equal(report.effective,'balanced')
  assert.equal(report.reason.startsWith('balanced:'),true)
})

test('a hidden or generic WebGL 2 GPU name falls back to Balanced',()=>{
  for(const gpu of ['','WebKit WebGL','WebGL','Mozilla','Unknown']){
    assert.equal(classifyDevice({memory:8,cores:8,gpu,webgl2:true}),'balanced')
  }
  assert.equal(classifyDevice({memory:8,cores:8,gpu:'WebKit WebGL',webgl2:false}),'high')
  assert.equal(classifyDevice({memory:8,cores:8,gpu:'Mali-G615 MC2',webgl2:true}),'balanced')
  assert.equal(classifyDevice({memory:8,cores:8,gpu:'Adreno (TM) 740',webgl2:true}),'high')
})
