import {REVISION} from 'three'
import {preference,setPref} from './preferences.js'

// Auto-detected quality is a launch-time choice. It never edits saved projects
// or the Creator rendering profiles. Manual High restores the full path.
export const qualityModes=[['auto','Auto (use device capability)'],['high','High'],['balanced','Balanced'],['performance','Performance']]
const configurations={
  high:{
    label:'High',pixelRatio:2,renderScale:1,shadowMapSize:2048,shadowScale:1,shadows:true,
    diffusion:true,transmissionScale:1,environmentReflections:true,lodLimit:1,hairBudget:1,fiberQuality:null,
    temporalSamples:5,animationFps:0,textureSize:Infinity,maxLoads:3,loadLimit:4,lookDev:true
  },
  balanced:{
    label:'Balanced',pixelRatio:1.5,renderScale:.85,shadowMapSize:1024,shadowScale:.75,shadows:true,
    diffusion:true,transmissionScale:.6,environmentReflections:true,lodLimit:1.35,hairBudget:.8,fiberQuality:'auto',
    temporalSamples:3,animationFps:45,textureSize:1024,maxLoads:2,loadLimit:2,lookDev:false
  },
  performance:{
    label:'Performance',pixelRatio:1,renderScale:.7,shadowMapSize:512,shadowScale:.5,shadows:false,
    diffusion:false,transmissionScale:.35,environmentReflections:false,lodLimit:1.9,hairBudget:.55,fiberQuality:'low',
    temporalSamples:1,animationFps:30,textureSize:512,maxLoads:1,loadLimit:1,lookDev:false
  }
}
const order=['performance','balanced','high']
const lower=(a,b)=>order.indexOf(a)<order.indexOf(b)?a:b
const softwareGPU=/(swiftshader|llvmpipe|software|basic render)/i
// Entry and mid-range mobile GPUs. Mali-G3x/G5x/G6x (for example the
// Galaxy Tab A11+ Mali-G57) and Adreno 5xx/6xx cannot hold the full High
// render at Retina density. Flagship Mali-G7x/G7xx and Adreno 7xx stay High.
const lowGPU=/(swiftshader|llvmpipe|software|basic render|mali-[4t]|mali-g(?:3\d|5\d|6\d)|adreno [1-5]\d\d|powervr|videocore)/i
// Browsers hide the GPU name when WEBGL_debug_renderer_info is missing or
// empty. WebGL 2 then returns the generic "WebKit WebGL" string. Phones
// with a Mali or Adreno GPU cannot be named from that string, so keep them
// at Balanced rather than treating the unknown GPU as flagship hardware.
const genericGPU=/^(?:webgl|webkit webgl|mozilla|unknown|generic)?$/i
const usableGPU=gpu=>!!String(gpu||'').trim()&&!genericGPU.test(String(gpu).trim())
let state={
  initialized:false,mode:'auto',detected:'high',tier:'high',
  report:{memory:null,cores:null,gpu:'',api:'',backend:'',glVersion:'',reason:'',error:''}
}

function detectionReason({memory,cores,gpu,tier,webgl2=false}){
  const notes=[]
  if(Number.isFinite(memory)&&memory>0&&memory<=6)notes.push('memory '+memory+' GB')
  if(Number.isFinite(cores)&&cores>0&&cores<=6)notes.push('cores '+cores)
  const known=usableGPU(gpu)
  if(known&&softwareGPU.test(gpu))notes.push('software GPU')
  else if(known&&lowGPU.test(gpu))notes.push('mid-range GPU')
  else if(!known&&webgl2)notes.push('WebGL 2 without GPU name')
  if(!notes.length)notes.push(gpu?'high-range GPU and memory':'no GPU info')
  return tier+': '+notes.join(', ')
}

export function classifyDevice({memory=null,cores=null,gpu='',webgl2=false}={}){
  let tier='high'
  if(Number.isFinite(memory)&&memory>0){
    if(memory<=3)tier='performance'
    else if(memory<=6)tier=lower(tier,'balanced')
  }
  if(Number.isFinite(cores)&&cores>0){
    if(cores<=2)tier='performance'
    else if(cores<=6)tier=lower(tier,'balanced')
  }
  if(usableGPU(gpu)){
    if(softwareGPU.test(gpu))tier='performance'
    else if(lowGPU.test(gpu))tier=lower(tier,'balanced')
  }else if(webgl2){
    tier=lower(tier,'balanced')
  }
  return tier
}

function browser(){return typeof window!=='undefined'&&typeof navigator!=='undefined'}
function contextInfo(){
  if(typeof document==='undefined')return {gpu:'',api:'',backend:'',glVersion:''}
  try{
    const canvas=document.createElement('canvas')
    const gl2=canvas.getContext('webgl2')
    const gl=gl2||canvas.getContext('webgl')
    if(!gl)return {gpu:'',api:'',backend:'',glVersion:''}
    const ext=gl.getExtension('WEBGL_debug_renderer_info')
    const unmasked=ext?String(gl.getParameter(ext.UNMASKED_RENDERER_WEBGL)||'').trim():''
    const fallback=String(gl.getParameter(gl.RENDERER)||'').trim()
    const renderer=(unmasked||fallback).slice(0,160)
    const api=gl2?'WebGL 2':'WebGL 1'
    const glVersion=String(gl.getParameter(gl.VERSION)||'').trim().slice(0,80)
    const backend=/vulkan/i.test(renderer)?'ANGLE Vulkan':
      /opengl es/i.test(renderer)?'ANGLE OpenGL ES':
      /direct3d/i.test(renderer)?'ANGLE Direct3D':
      /metal/i.test(renderer)?'ANGLE Metal':''
    gl.getExtension('WEBGL_lose_context')?.loseContext()
    return {gpu:renderer,api,backend,glVersion}
  }catch{return {gpu:'',api:'',backend:'',glVersion:''}}
}
function detect(){
  let memory=null,cores=null
  try{
    const value=Number(navigator.deviceMemory)
    if(Number.isFinite(value)&&value>0)memory=value
  }catch{}
  try{
    const value=Number(navigator.hardwareConcurrency)
    if(Number.isFinite(value)&&value>0)cores=value
  }catch{}
  const {gpu,api,backend,glVersion}=contextInfo()
  const webgl2=api==='WebGL 2'
  const tier=classifyDevice({memory,cores,gpu,webgl2})
  return {memory,cores,gpu,api,backend,glVersion,tier,reason:detectionReason({memory,cores,gpu,tier,webgl2})}
}

export function initAdaptiveQuality(){
  if(!browser())return adaptiveSettings()
  try{
    if(!state.initialized){
      state.initialized=true
      const detected=detect()
      state.detected=detected.tier
      state.report={memory:detected.memory,cores:detected.cores,gpu:detected.gpu,api:detected.api,backend:detected.backend,glVersion:detected.glVersion,reason:detected.reason,error:''}
    }
    state.mode=preference('qualityMode')
    state.tier=state.mode==='auto'?state.detected:state.mode
    if(typeof document!=='undefined')document.documentElement.dataset.qualityTier=state.tier
  }catch(error){
    // Keep the detected tier. Never silently reset an automatic choice to High.
    if(!state.tier)state.tier='high'
    state.report.error=String(error?.message||error)
  }
  return adaptiveSettings()
}

export function adaptiveSettings(){
  return configurations[state.tier]??configurations.high
}
export function qualityReport(){
  if(browser()&&!state.initialized)initAdaptiveQuality()
  return {
    mode:state.mode,detected:state.detected,effective:state.tier,
    memory:state.report.memory,cores:state.report.cores,gpu:state.report.gpu,
    api:state.report.api,backend:state.report.backend,glVersion:state.report.glVersion,
    renderer:'WebGLRenderer',three:'r'+REVISION,
    reason:state.report.reason,error:state.report.error,lookDev:adaptiveSettings().lookDev===true
  }
}
export function setQualityMode(mode,{persist=true}={}){
  if(!qualityModes.some(([id])=>id===mode))mode='auto'
  if(persist)setPref('qualityMode',mode)
  state.mode=mode
  state.tier=mode==='auto'?state.detected:mode
  if(typeof document!=='undefined')document.documentElement.dataset.qualityTier=state.tier
  if(browser()){
    try{window.dispatchEvent(new Event('humanoit-quality-change'))}catch{}
  }
  pumpLoads()
  return adaptiveSettings()
}

export function adaptiveTextureSize(size){
  if(!Number.isFinite(size)||size<=0)return size
  return Math.min(size,adaptiveSettings().textureSize)
}
export function adaptiveLodLimit(limit){
  return limit*adaptiveSettings().lodLimit
}
export function adaptiveHairBudget(limit){
  return Math.round(limit*adaptiveSettings().hairBudget)
}
export function adaptiveFiberQuality(quality){
  const cfg=adaptiveSettings()
  if(!cfg.fiberQuality)return quality
  if(cfg.fiberQuality==='low')return 'low'
  return quality==='high'?'auto':quality||'auto'
}
export function adaptiveAnimationInterval(){
  const fps=adaptiveSettings().animationFps
  return fps>0?1000/fps:0
}

// Bound concurrent asset downloads so low-RAM devices do not hold many
// partial response buffers at once. Cache hits and small requests still finish
// in order without changing the reader API.
let activeLoads=0
const waits=[]
function pumpLoads(){
  while(waits.length&&activeLoads<adaptiveSettings().loadLimit)waits.shift()()
}
export function scheduleAdaptiveLoad(task){
  return new Promise((resolve,reject)=>{
    const run=async()=>{
      activeLoads++
      try{resolve(await task())}catch(error){reject(error)}
      finally{activeLoads--;pumpLoads()}
    }
    if(activeLoads<adaptiveSettings().loadLimit)run()
    else waits.push(run)
  })
}
