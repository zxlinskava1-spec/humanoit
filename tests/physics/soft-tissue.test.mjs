import test from 'node:test'
import assert from 'node:assert/strict'
import {Quaternion,Vector3,Vector4} from 'three'
import {mannequin} from '../fixtures/mannequin.mjs'
import {createSoftTissue,softTissueSettings,setSoftTissueEnabled,setSoftTissueSoftness,setSoftTissueGravity,SOFT_TISSUE_DEFAULTS} from '../../src/physics/softTissueSystem.js'
import {skinGLSL,skinMaterial} from '../../src/skin/material.js'

function resetSettings(){
  setSoftTissueEnabled(true)
  setSoftTissueSoftness(SOFT_TISSUE_DEFAULTS.muscleWeight)
  setSoftTissueGravity(SOFT_TISSUE_DEFAULTS.gravity)
}
function fixture(bendElbow=0){
  const {body,rest}=mannequin()
  const frame={...rest,joints:rest.joints.slice(),rotations:rest.rotations.slice(),
    restJoints:rest.joints,restRotations:rest.rotations,positions:rest.positions}
  if(bendElbow){
    const i=body.jointNames.indexOf('lowerarm_l')
    new Quaternion().setFromAxisAngle(new Vector3(1,0,0),bendElbow).toArray(frame.rotations,4*i)
  }
  return {body,rest,frame}
}

test('soft tissue defaults are conservative and ON',()=>{
  resetSettings()
  const s=softTissueSettings()
  assert.equal(s.enabled,true)
  assert.equal(s.muscleWeight,.65)
  assert.equal(s.gravity,.35)
  assert.deepEqual(SOFT_TISSUE_DEFAULTS.maxStep,.033)
  assert.ok(SOFT_TISSUE_DEFAULTS.dampingRatio>=.85&&SOFT_TISSUE_DEFAULTS.dampingRatio<=.95)
})

test('proxies attach only to verified body-tree nodes and never invent names',()=>{
  const {body}=fixture()
  const system=createSoftTissue(body)
  assert.equal(system.attached,true)
  assert.deepEqual(system.proxyIds.slice().sort(),['abdomen','bicep_l','bicep_r','thigh_l','thigh_r'])
  assert.deepEqual(system.correctorIds.slice().sort(),['elbow_l','elbow_r','knee_l','knee_r','shoulder_l','shoulder_r'])
  const empty=createSoftTissue({engine:'epic',jointNames:['root'],anchor:new Float32Array(9)})
  assert.equal(empty.attached,false)
  assert.equal(empty.update({joints:new Float32Array(3),rotations:new Float32Array(4)},1/60),false)
})

test('spring update is bounded, dt-clamped and sleeps',()=>{
  resetSettings()
  const {body,frame}=fixture()
  const base=frame.positions.slice()
  const a=createSoftTissue(body),b=createSoftTissue(body)
  assert.equal(a.update(frame,10),true)
  assert.equal(b.update(frame,.033),true)
  const outA=a.apply(base,frame),outB=b.apply(base,frame)
  assert.notStrictEqual(outA,base)
  for(let i=0;i<outA.length;i++)assert.ok(Math.abs(outA[i]-outB[i])<1e-7,'dt must clamp to 33 ms')
  assert.strictEqual(a.apply(base,frame),outA,'display buffer is reused')
  let busy=true,steps=0
  while(busy&&steps++<600)busy=b.update(frame,1/60)
  assert.equal(busy,false,'springs must enter sleep')
  const maxDisp=Math.max(...a.proxyMax)
  let moved=0
  const out=b.apply(base,frame)
  for(let i=0;i<out.length;i+=3){
    const dx=out[i]-base[i],dy=out[i+1]-base[i+1],dz=out[i+2]-base[i+2]
    moved=Math.max(moved,Math.hypot(dx,dy,dz))
  }
  assert.ok(moved>0,'resting tissue sags')
  assert.ok(moved<=maxDisp+1e-5,'hard radial displacement clamp holds')
  assert.ok(maxDisp<=.025*.5+1e-5,'clamp stays within 2-3% of a bone segment')
})

test('Muscle Softness 0 gives an exact rigid revert',()=>{
  resetSettings()
  const {body,frame}=fixture()
  const base=frame.positions.slice()
  const system=createSoftTissue(body)
  system.update(frame,1/60)
  assert.notStrictEqual(system.apply(base,frame),base)
  setSoftTissueSoftness(0)
  assert.equal(system.update(frame,1/60),false)
  assert.equal(system.active,false)
  assert.strictEqual(system.apply(base,frame),base)
  setSoftTissueEnabled(false)
  setSoftTissueSoftness(.65)
  assert.equal(system.update(frame,1/60),false)
  assert.strictEqual(system.apply(base,frame),base)
  resetSettings()
})

test('drag pressure freezes springs until release',()=>{
  resetSettings()
  const {body,frame}=fixture()
  const base=frame.positions.slice()
  const system=createSoftTissue(body)
  system.update(frame,1/60)
  system.update(frame,1/60)
  const frozen=system.apply(base,frame).slice()
  assert.equal(system.update(frame,1/60,{dragging:true,pressure:2}),false)
  assert.deepEqual(system.apply(base,frame),frozen)
  assert.equal(system.update(frame,1/60,{dragging:false,pressure:0}),true)
})

test('flexion drives clamped orthogonal volume compensation without morph targets',()=>{
  resetSettings()
  const straight=fixture(0),bent=fixture(1.2)
  const s0=createSoftTissue(straight.body),s1=createSoftTissue(bent.body)
  s0.update(straight.frame,1/60);s1.update(bent.frame,1/60)
  const i=s1.correctorIds.indexOf('elbow_l')
  assert.ok(i>=0)
  assert.ok(s1.flexion[i]>.4)
  assert.ok(s1.groupFlexion[0]>.4)
  const base=bent.rest.positions
  const out0=s0.apply(base,straight.frame),out1=s1.apply(base,bent.frame)
  const child=bent.body.jointNames.indexOf('lowerarm_l')*3
  const from=bent.body.jointNames.indexOf('upperarm_l')*3
  const to=bent.body.jointNames.indexOf('lowerarm_l')*3
  const c=new Vector3().fromArray(bent.frame.joints,child)
  const axis=new Vector3().fromArray(bent.frame.joints,to).sub(new Vector3().fromArray(bent.frame.joints,from)).normalize()
  let maxRelative=0,maxGrow=0
  for(let v=0;v<base.length/3;v++){
    const p0=new Vector3().fromArray(out0,3*v),p1=new Vector3().fromArray(out1,3*v)
    const r0=p0.sub(c),r1=p1.sub(c)
    const perp0=r0.addScaledVector(axis,-r0.dot(axis)).length()
    const perp1=r1.addScaledVector(axis,-r1.dot(axis)).length()
    const grow=perp1-perp0
    if(grow>maxGrow)maxGrow=grow
    if(perp0>.01&&grow>0)maxRelative=Math.max(maxRelative,grow/perp0)
  }
  assert.ok(maxGrow>1e-4,'bent elbow expands laterally')
  assert.ok(maxRelative<=.08+1e-4,'volume gain is clamped to 8%')
})

test('skin crease hook is exposed but gated at 0.0',()=>{
  assert.match(skinGLSL,/uniform float uCreaseStrength\[4\]/)
  assert.match(skinGLSL,/TODO: Add a registered fold\/crease normal map/)
  const map={image:{data:new Uint8Array(8),needsUpdate:false}}
  const skin=skinMaterial({uniforms:{dermis:{value:map},skinFinish:{value:new Vector4()}}})
  assert.deepEqual(skin.uniforms.uCreaseStrength.value,[0,0,0,0])
})
