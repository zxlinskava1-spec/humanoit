import {adaptiveSettings} from '../app/adaptive-quality.js'
import {fillPipelines,pipelineValues,setPipelineValues} from '../studio/preview-pipelines.js'

// Project-level convenience control. It writes only existing look fields and
// leaves hand-edited values alone when the slider moves.
export const lifelikeSkinDefault=0,lifelikeSkinMax=100
const realistic=fillPipelines.find(p=>p.id==='realistic')
const round=v=>Math.round(v*100)/100
const clamp=(value,min,max)=>Math.max(min,Math.min(max,Number.isFinite(+value)?+value:min))

export function readLifelikeSkin(look){
  const value=Number(look?.lifelikeSkin)
  return Number.isFinite(value)?clamp(value,0,lifelikeSkinMax):lifelikeSkinDefault
}

export function lifelikeTargets(value,{diffusion=true}={}){
  const t=clamp(value,0,lifelikeSkinMax)/100
  return {
    skinDiffusion:round(diffusion?30*t:0),
    skinMelanin:round(8*t),
    skinPheo:round(18+6*t),
    skinFreckles:round(8+17*t),
    skinMottle:round(36+12*t),
    skinCrevice:round(56+12*t),
    skinNormal:round(65+10*t)
  }
}

export function applyLifelikeSkin(look,value,{diffusion=adaptiveSettings().diffusion!==false}={}){
  const previousValue=readLifelikeSkin(look)
  const nextValue=clamp(value,0,lifelikeSkinMax)
  const previous=lifelikeTargets(previousValue,{diffusion})
  const targets=lifelikeTargets(nextValue,{diffusion})
  for(const key of ['skinMelanin','skinPheo','skinFreckles','skinMottle','skinCrevice','skinNormal']){
    const current=look[key]
    if(current==null||Number(current)===previous[key])look[key]=targets[key]
  }
  const currentDiffusion=pipelineValues(realistic,look).diffusion
  const previousEnabled=round(30*previousValue/100)
  if(currentDiffusion===previous.diffusion||currentDiffusion===previousEnabled){
    setPipelineValues(look,realistic,{...pipelineValues(realistic,look),diffusion:targets.skinDiffusion})
  }
  look.lifelikeSkin=nextValue
  return look
}
