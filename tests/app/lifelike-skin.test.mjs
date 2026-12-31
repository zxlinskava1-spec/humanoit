import test from 'node:test'
import assert from 'node:assert/strict'
import {applyLifelikeSkin,lifelikeTargets,readLifelikeSkin} from '../../src/skin/lifelike.js'
import {pipelineValues,fillPipelines} from '../../src/studio/preview-pipelines.js'

const realistic=fillPipelines.find(p=>p.id==='realistic')
const base=()=>({lifelikeSkin:0,skinMelanin:0,skinPheo:18,skinFreckles:8,skinMottle:36,skinCrevice:56,skinNormal:65})

test('Lifelike skin defaults to zero and maps its full linear range',()=>{
  assert.equal(readLifelikeSkin({}),0)
  assert.equal(readLifelikeSkin({lifelikeSkin:101}),100)
  assert.deepEqual(lifelikeTargets(0),{skinDiffusion:0,skinMelanin:0,skinPheo:18,skinFreckles:8,skinMottle:36,skinCrevice:56,skinNormal:65})
  assert.deepEqual(lifelikeTargets(50),{skinDiffusion:15,skinMelanin:4,skinPheo:21,skinFreckles:16.5,skinMottle:42,skinCrevice:62,skinNormal:70})
  assert.deepEqual(lifelikeTargets(100),{skinDiffusion:30,skinMelanin:8,skinPheo:24,skinFreckles:25,skinMottle:48,skinCrevice:68,skinNormal:75})
  assert.equal(lifelikeTargets(100,{diffusion:false}).skinDiffusion,0)
})

test('Lifelike skin writes existing fields and keeps hand-edited values',()=>{
  const look=base()
  applyLifelikeSkin(look,100)
  assert.equal(look.lifelikeSkin,100)
  assert.deepEqual([look.skinMelanin,look.skinPheo,look.skinFreckles,look.skinMottle,look.skinCrevice,look.skinNormal],[8,24,25,48,68,75])
  assert.equal(pipelineValues(realistic,look).diffusion,30)
  look.skinNormal=80
  applyLifelikeSkin(look,50)
  assert.equal(look.skinNormal,80)
  assert.deepEqual([look.skinMelanin,look.skinPheo,look.skinFreckles,look.skinMottle,look.skinCrevice],[4,21,16.5,42,62])
  assert.equal(pipelineValues(realistic,look).diffusion,15)
  look.pipelineSettings.realistic.diffusion=22
  applyLifelikeSkin(look,0)
  assert.equal(pipelineValues(realistic,look).diffusion,22)
  assert.equal(look.lifelikeSkin,0)
})

test('Lifelike skin caps diffusion when the active tier disables it',()=>{
  const look=base()
  applyLifelikeSkin(look,100,{diffusion:false})
  assert.equal(pipelineValues(realistic,look).diffusion,0)
  assert.equal(look.lifelikeSkin,100)
})

test('saved projects without lifelikeSkin load as zero',()=>{
  assert.equal(readLifelikeSkin({skinNormal:65}),0)
  assert.equal(readLifelikeSkin({lifelikeSkin:null}),0)
})
