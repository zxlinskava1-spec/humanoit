// Lightweight always-on soft-tissue response for the CPU-skinned body.
// The editor body is a plain Mesh driven by pose frames, not a Three.js
// SkinnedMesh, so proxies follow verified pose joints from body-tree.js.
import {Quaternion, Vector3} from 'three'

const clamp=(v,a,b)=>Math.max(a,Math.min(b,v))
const STORE='forma.ui.'

function stored(key,fallback){
  if(typeof localStorage==='undefined')return fallback
  try{return JSON.parse(localStorage.getItem(STORE+key))??fallback}catch{return fallback}
}

export const GRAVITY_ACCEL=9.81
export const GROUND_Y=0
export const FRICTION_STATIC=.7,FRICTION_KINETIC=.45
export const SOFT_TISSUE_DEFAULTS=Object.freeze({
  enabled:true,muscleWeight:.65,gravity:.35,preset:'neutral',
  dampingRatio:.9,maxStep:.033,maxDisplacementRatio:.025,sleepEpsilon:1e-4,
  volumeGain:.08,gravityBase:.35,
  // 9.81 m/s^2 maps to the tuned sag scale only through this compliance.
  gravityCompliance:.35/GRAVITY_ACCEL,
  contactBias:-.002,contactRadiusRatio:.11
})
export const CREASE_GROUPS=Object.freeze(['elbow','knee','shoulder','torso'])
// Profiles change proportions, joint poles, contact radius and tissue stiffness
// without touching mesh topology, normals or the shared body rig.
export const TISSUE_PRESETS=Object.freeze({
  neutral:{pelvicWidth:1,subpubicClearance:1,qAngleDeg:10,kneePoleOffsetDeg:0,
    shoulderClavicleCoupling:1,cranialCervicalMassRatio:1,stanceKneeFlexion:.06,stanceElbowFlexion:.10,
    tissueMask:{muscle:1,fat:1,fascia:1},stiffness:1,volumeGain:1},
  male_preset:{pelvicWidth:.92,subpubicClearance:1.08,qAngleDeg:8,kneePoleOffsetDeg:-2,
    shoulderClavicleCoupling:1.08,cranialCervicalMassRatio:1.04,stanceKneeFlexion:.05,stanceElbowFlexion:.09,
    tissueMask:{muscle:1.15,fat:.8,fascia:1.05},stiffness:1.08,volumeGain:.94},
  female_preset:{pelvicWidth:1.12,subpubicClearance:1.18,qAngleDeg:13.5,kneePoleOffsetDeg:3.5,
    shoulderClavicleCoupling:.92,cranialCervicalMassRatio:.94,stanceKneeFlexion:.08,stanceElbowFlexion:.12,
    tissueMask:{muscle:.92,fat:1.2,fascia:.96},stiffness:.94,volumeGain:1.08}
})
const presetNames=Object.keys(TISSUE_PRESETS)
const settings={
  enabled:stored('softTissue',SOFT_TISSUE_DEFAULTS.enabled)!==false,
  muscleWeight:clamp(Number(stored('muscleSoftness',SOFT_TISSUE_DEFAULTS.muscleWeight*100))/100,0,1),
  gravity:clamp(Number(stored('softTissueGravity',SOFT_TISSUE_DEFAULTS.gravity*100))/100,0,1),
  preset:stored('softTissuePreset',SOFT_TISSUE_DEFAULTS.preset)
}
if(!Number.isFinite(settings.muscleWeight))settings.muscleWeight=SOFT_TISSUE_DEFAULTS.muscleWeight
if(!Number.isFinite(settings.gravity))settings.gravity=SOFT_TISSUE_DEFAULTS.gravity
if(!presetNames.includes(settings.preset))settings.preset=SOFT_TISSUE_DEFAULTS.preset

export function softTissueSettings(){return settings}
export function softTissuePreset(){return TISSUE_PRESETS[settings.preset]??TISSUE_PRESETS.neutral}
export function setSoftTissuePreset(value){
  if(presetNames.includes(value))settings.preset=value
  return settings
}
export function setSoftTissueEnabled(value){settings.enabled=!!value;return settings}
export function setSoftTissueSoftness(value){
  const n=Number(value)
  settings.muscleWeight=clamp(Number.isFinite(n)?n:SOFT_TISSUE_DEFAULTS.muscleWeight,0,1)
  return settings
}
export function setSoftTissueGravity(value){
  const n=Number(value)
  settings.gravity=clamp(Number.isFinite(n)?n:SOFT_TISSUE_DEFAULTS.gravity,0,1)
  return settings
}

const chestLeft=new Set(['clavicle_pec_l','spine_04_latissimus_l','clavicle_l','clavicle_out_l','clavicle_scap_l'])
const chestRight=new Set(['clavicle_pec_r','spine_04_latissimus_r','clavicle_r','clavicle_out_r','clavicle_scap_r'])
const spineNames=new Set(['spine_01','spine_02','spine_03','spine_04','spine_05'])
const proxySpecs=[
  {id:'bicep_l',anchor:'upperarm_bicep_l',anchorFallback:'upperarm_l',from:'upperarm_l',to:'lowerarm_l',fromFallback:'upperarm_l',toFallback:'lowerarm_l',side:1,
    owns:name=>name.startsWith('upperarm_')&&name.endsWith('_l')},
  {id:'bicep_r',anchor:'upperarm_bicep_r',anchorFallback:'upperarm_r',from:'upperarm_r',to:'lowerarm_r',fromFallback:'upperarm_r',toFallback:'lowerarm_r',side:-1,
    owns:name=>name.startsWith('upperarm_')&&name.endsWith('_r')},
  {id:'chest_l',anchor:'clavicle_pec_l',from:'clavicle_l',to:'upperarm_l',fromFallback:'spine_04',toFallback:'neck_01',side:1,
    owns:name=>chestLeft.has(name)},
  {id:'chest_r',anchor:'clavicle_pec_r',from:'clavicle_r',to:'upperarm_r',fromFallback:'spine_04',toFallback:'neck_01',side:-1,
    owns:name=>chestRight.has(name)},
  {id:'abdomen',anchor:'spine_03',anchorFallback:'spine_02',from:'spine_02',to:'spine_04',fromFallback:'spine_01',toFallback:'spine_05',side:0,
    owns:name=>spineNames.has(name)},
  {id:'thigh_l',anchor:'thigh_l',from:'thigh_l',to:'calf_l',fromFallback:'thigh_l',toFallback:'calf_l',side:1,
    owns:name=>name.startsWith('thigh_')&&name.endsWith('_l')},
  {id:'thigh_r',anchor:'thigh_r',from:'thigh_r',to:'calf_r',fromFallback:'thigh_r',toFallback:'calf_r',side:-1,
    owns:name=>name.startsWith('thigh_')&&name.endsWith('_r')}
]

const correctorSpecs=[
  {id:'elbow_l',group:0,child:'lowerarm_l',parent:'upperarm_l',axisFrom:'upperarm_l',axisTo:'lowerarm_l',limit:2.3,factor:.42,
    owns:name=>name.endsWith('_l')&&(name.startsWith('upperarm_')||name.startsWith('lowerarm_'))},
  {id:'elbow_r',group:0,child:'lowerarm_r',parent:'upperarm_r',axisFrom:'upperarm_r',axisTo:'lowerarm_r',limit:2.3,factor:.42,
    owns:name=>name.endsWith('_r')&&(name.startsWith('upperarm_')||name.startsWith('lowerarm_'))},
  {id:'knee_l',group:1,child:'calf_l',parent:'thigh_l',axisFrom:'thigh_l',axisTo:'calf_l',limit:2.5,factor:.4,
    owns:name=>name.endsWith('_l')&&(name.startsWith('thigh_')||name.startsWith('calf_'))},
  {id:'knee_r',group:1,child:'calf_r',parent:'thigh_r',axisFrom:'thigh_r',axisTo:'calf_r',limit:2.5,factor:.4,
    owns:name=>name.endsWith('_r')&&(name.startsWith('thigh_')||name.startsWith('calf_'))},
  {id:'shoulder_l',group:2,child:'upperarm_l',parent:'clavicle_l',axisFrom:'upperarm_l',axisTo:'lowerarm_l',limit:1.9,factor:.48,
    owns:name=>name.endsWith('_l')&&(name.startsWith('clavicle_')||name.startsWith('upperarm_'))},
  {id:'shoulder_r',group:2,child:'upperarm_r',parent:'clavicle_r',axisFrom:'upperarm_r',axisTo:'lowerarm_r',limit:1.9,factor:.48,
    owns:name=>name.endsWith('_r')&&(name.startsWith('clavicle_')||name.startsWith('upperarm_'))}
]

// Reused by update() and apply(). No Vector3, Quaternion, array or object is
// created while stepping the springs or displacing the display buffer.
const qAnchor=new Quaternion(),qInv=new Quaternion(),qParent=new Quaternion(),qChild=new Quaternion()
const qRestParent=new Quaternion(),qRestChild=new Quaternion(),qRestLocalInv=new Quaternion(),qMotion=new Quaternion()
const gLocal=new Vector3(),accelV=new Vector3()
const vAxis=new Vector3(),vCenter=new Vector3(),vRel=new Vector3(),vPerp=new Vector3()
const vN=new Vector3(),vA=new Vector3(),vB=new Vector3(),vC=new Vector3(),vD=new Vector3()
const NO_OPTIONS=Object.freeze({dragging:false,pressure:0,force:false})

export function createSoftTissue(body){
  const names=body?.jointNames
  const attached=!!(Array.isArray(names)&&names.length&&body.anchor&&body.anchor.length)
  const find=name=>names?names.indexOf(name):-1
  const proxies=[]
  const correctors=[]
  let proxyIndices=[],proxyWeights=[],corrIndices=[],corrWeights=[]
  let jointProxy=null,jointCorr=null

  if(attached){
    const jointToProxy=new Int16Array(names.length).fill(-1)
    for(const spec of proxySpecs){
      let anchor=find(spec.anchor)
      if(anchor<0&&spec.anchorFallback)anchor=find(spec.anchorFallback)
      if(anchor<0)continue
      let from=find(spec.from),to=find(spec.to)
      if(from<0||to<0)from=find(spec.fromFallback),to=find(spec.toFallback)
      if(from<0||to<0)continue
      proxies.push({...spec,anchorIndex:anchor,fromIndex:from,toIndex:to})
    }
    for(let p=0;p<proxies.length;p++)for(let j=0;j<names.length;j++){
      if(jointToProxy[j]<0&&proxies[p].owns(names[j]))jointToProxy[j]=p
    }
    const jointToCorr=Array.from({length:names.length},()=>null)
    for(const spec of correctorSpecs){
      const child=find(spec.child),parent=find(spec.parent),axisFrom=find(spec.axisFrom),axisTo=find(spec.axisTo)
      if(child<0||parent<0||axisFrom<0||axisTo<0)continue
      const index=correctors.length
      correctors.push({...spec,childIndex:child,parentIndex:parent,axisFromIndex:axisFrom,axisToIndex:axisTo})
      for(let j=0;j<names.length;j++)if(spec.owns(names[j])){
        if(!jointToCorr[j])jointToCorr[j]=[index]
        else jointToCorr[j].push(index)
      }
    }
    jointProxy=jointToProxy
    jointCorr=jointToCorr

    const n=body.anchor.length/3|0
    const offsets=body.offsets,ids=body.jointIds,weights=body.weights
    const validSkin=!!(offsets&&ids&&weights&&offsets.length>=n+1&&ids.length===weights.length)
    const idxP=proxies.map(()=>[]),wP=proxies.map(()=>[])
    const idxC=correctors.map(()=>[]),wC=correctors.map(()=>[])
    const anchorPos=body.anchor
    const pTemp=new Float64Array(proxies.length),cTemp=new Float64Array(correctors.length)
    if(validSkin){
      for(let i=0;i<n;i++){
        pTemp.fill(0);cTemp.fill(0)
        let usedP=false,usedC=false
        const px=anchorPos[3*i]
        const start=offsets[i],end=offsets[i+1]
        for(let h=start;h<end;h++){
          const wt=weights[h]
          if(!(wt>0))continue
          const j=ids[h]
          const p=jointProxy[j]
          if(p>=0){
            const side=proxies[p].side
            if(!side){pTemp[p]+=wt;usedP=true}
            else{
              const sx=side*px
              if(sx>0){pTemp[p]+=wt*Math.min(1,sx/.025);usedP=true}
            }
          }
          const list=jointCorr[j]
          if(list)for(let c=0;c<list.length;c++){cTemp[list[c]]+=wt;usedC=true}
        }
        if(usedP)for(let p=0;p<proxies.length;p++){
          const wt=pTemp[p]
          if(wt>.015){idxP[p].push(i);wP[p].push(Math.min(1,wt))}
        }
        if(usedC)for(let c=0;c<correctors.length;c++){
          const wt=cTemp[c]
          if(wt>.015){idxC[c].push(i);wC[c].push(Math.min(1,wt))}
        }
      }
    }
    proxyIndices=idxP.map(a=>Int32Array.from(a))
    proxyWeights=wP.map(a=>Float32Array.from(a))
    corrIndices=idxC.map(a=>Int32Array.from(a))
    corrWeights=wC.map(a=>Float32Array.from(a))
  }

  // Drop proxies/correctors that have no bound vertices. Their helper nodes
  // may exist without carrying skin weights in a reduced profile.
  const activeProxies=[]
  for(let p=0;p<proxies.length;p++){
    if(proxyIndices[p]?.length)activeProxies.push({spec:proxies[p],indices:proxyIndices[p],weights:proxyWeights[p]})
  }
  const activeCorrectors=[]
  for(let c=0;c<correctors.length;c++){
    if(corrIndices[c]?.length)activeCorrectors.push({spec:correctors[c],indices:corrIndices[c],weights:corrWeights[c]})
  }
  proxyIndices=activeProxies.map(p=>p.indices)
  proxyWeights=activeProxies.map(p=>p.weights)
  corrIndices=activeCorrectors.map(c=>c.indices)
  corrWeights=activeCorrectors.map(c=>c.weights)
  const pn=activeProxies.length,cn=activeCorrectors.length

  const pAnchor=new Int16Array(pn),pFrom=new Int16Array(pn),pTo=new Int16Array(pn),pSide=new Int8Array(pn)
  for(let p=0;p<pn;p++){
    const s=activeProxies[p].spec
    pAnchor[p]=s.anchorIndex;pFrom[p]=s.fromIndex;pTo[p]=s.toIndex;pSide[p]=s.side
  }
  const cChild=new Int16Array(cn),cParent=new Int16Array(cn),cAxisFrom=new Int16Array(cn),cAxisTo=new Int16Array(cn)
  const cGroup=new Uint8Array(cn),cLimit=new Float32Array(cn),cFactor=new Float32Array(cn)
  for(let c=0;c<cn;c++){
    const s=activeCorrectors[c].spec
    cChild[c]=s.childIndex;cParent[c]=s.parentIndex;cAxisFrom[c]=s.axisFromIndex;cAxisTo[c]=s.axisToIndex
    cGroup[c]=s.group;cLimit[c]=s.limit;cFactor[c]=s.factor
  }

  const pLength=new Float32Array(pn),pMax=new Float32Array(pn),pRadius=new Float32Array(pn)
  const pOffset=new Float32Array(pn*3),pVelocity=new Float32Array(pn*3),pTarget=new Float32Array(pn*3)
  const pPrevPos=new Float32Array(pn*3),pPrevVel=new Float32Array(pn*3),pAwake=new Uint8Array(pn),pHasPrev=new Uint8Array(pn)
  const cFlex=new Float32Array(cn),groupFlex=new Float32Array(4)
  let display=null,frame=null,active=false,busy=false,resetDone=true
  let lastWeight=settings.muscleWeight,lastEnabled=settings.enabled,lastPreset=settings.preset

  function reset(){
    pOffset.fill(0);pVelocity.fill(0);pTarget.fill(0)
    pPrevVel.fill(0);pHasPrev.fill(0);pAwake.fill(0)
    cFlex.fill(0);groupFlex.fill(0)
    active=false;busy=false;resetDone=true
  }

  function proxySegmentLength(p,source){
    if(!source)return 0
    const a=pFrom[p]*3,b=pTo[p]*3
    if(b+2>=source.length||a+2>=source.length)return 0
    const dx=source[b]-source[a],dy=source[b+1]-source[a+1],dz=source[b+2]-source[a+2]
    return Math.hypot(dx,dy,dz)
  }

  function flexion(c){
    const rotations=frame.rotations,rest=frame.restRotations
    if(!rotations||!rest)return 0
    const pi=cParent[c]*4,ci=cChild[c]*4
    if(ci+3>=rotations.length||pi+3>=rotations.length||ci+3>=rest.length||pi+3>=rest.length)return 0
    qRestParent.fromArray(rest,pi).invert()
    qRestChild.fromArray(rest,ci)
    qRestLocalInv.copy(qRestParent).multiply(qRestChild).invert()
    qParent.fromArray(rotations,pi).invert()
    qChild.fromArray(rotations,ci)
    qMotion.copy(qParent).multiply(qChild).multiply(qRestLocalInv)
    const w=clamp(Math.abs(qMotion.w),0,1)
    return clamp(2*Math.acos(w)/cLimit[c],0,1)
  }

  // Step all springs and volume correctors. dt is clamped to 33 ms so a tab
  // switch or stalled frame cannot inject energy. Returns true while any
  // proxy still needs settle frames.
  function update(nextFrame,dt,options){
    frame=nextFrame
    if(!attached||!frame)return false
    if(!settings.enabled||settings.muscleWeight<=0){
      if(!resetDone)reset()
      return false
    }
    const opt=options||NO_OPTIONS
    const force=opt.force===true
    if(force||resetDone||settings.muscleWeight!==lastWeight||settings.enabled!==lastEnabled||settings.preset!==lastPreset){
      lastWeight=settings.muscleWeight;lastEnabled=settings.enabled;lastPreset=settings.preset
      pAwake.fill(1)
    }
    resetDone=false
    const dragging=opt.dragging===true
    const pressure=Number.isFinite(opt.pressure)?opt.pressure:0
    // Secondary springs freeze under a dropped drag budget until release.
    if(dragging&&pressure>=2){busy=false;return false}
    const step=clamp(Number.isFinite(dt)?dt:0,0,SOFT_TISSUE_DEFAULTS.maxStep)
    const joints=frame.joints
    const rotations=frame.rotations
    const restJoints=frame.restJoints
    const weight=settings.muscleWeight
    const preset=softTissuePreset()
    const omega=(18+10*(1-weight))*preset.stiffness*(.75+.25*preset.tissueMask.muscle)
    const zeta=SOFT_TISSUE_DEFAULTS.dampingRatio
    const a=zeta*omega
    const wd=omega*Math.sqrt(1-zeta*zeta)
    const decay=Math.exp(-a*step)
    const cs=Math.cos(wd*step),sn=Math.sin(wd*step)
    // Downward world gravity is 9.81 m/s^2. Tissue compliance converts it to
    // the bounded local-space sag target used by the light springs.
    const g=GRAVITY_ACCEL*settings.gravity*SOFT_TISSUE_DEFAULTS.gravityCompliance
    const eps=SOFT_TISSUE_DEFAULTS.sleepEpsilon,eps2=eps*eps
    let awake=false
    for(let p=0;p<pn;p++){
      const k=p*3
      if(!joints||pAnchor[p]*3+2>=joints.length){
        pOffset[k]=pOffset[k+1]=pOffset[k+2]=0;pAwake[p]=0
        continue
      }
      if(pLength[p]<=0){
        let length=proxySegmentLength(p,restJoints)
        if(!(length>1e-4))length=proxySegmentLength(p,joints)
        pLength[p]=length>1e-4?length:.18
        pMax[p]=pLength[p]*SOFT_TISSUE_DEFAULTS.maxDisplacementRatio
        pRadius[p]=Math.max(.012,pLength[p]*SOFT_TISSUE_DEFAULTS.contactRadiusRatio*(.85+.15*preset.tissueMask.fat))
      }
      const maxDisp=pMax[p]
      if(rotations&&pAnchor[p]*4+3<rotations.length)qAnchor.fromArray(rotations,pAnchor[p]*4)
      else qAnchor.identity()
      // The gravity vector is rotated into the anchor bone's local frame.
      qInv.copy(qAnchor).invert()
      gLocal.set(0,-g,0).applyQuaternion(qInv)
      const j=k+0
      const ai=pAnchor[p]*3
      const px=joints[ai],py=joints[ai+1],pz=joints[ai+2]
      for(let axis=0;axis<3;axis++){
        let ax=0
        if(pHasPrev[p]&&step>0){
          const x=axis===0?px:axis===1?py:pz
          const prevOk=axis===0?pPrevPos[j]:axis===1?pPrevPos[j+1]:pPrevPos[j+2]
          const velOk=axis===0?pPrevVel[j]:axis===1?pPrevVel[j+1]:pPrevVel[j+2]
          const vel=(x-prevOk)/step
          ax=(vel-velOk)/step
          if(axis===0)pPrevVel[j]=vel
          else if(axis===1)pPrevVel[j+1]=vel
          else pPrevVel[j+2]=vel
        }
        if(axis===0)pPrevPos[j]=px
        else if(axis===1)pPrevPos[j+1]=py
        else pPrevPos[j+2]=pz
        if(axis===0)accelV.x=ax
        else if(axis===1)accelV.y=ax
        else accelV.z=ax
      }
      pHasPrev[p]=1
      const accel2=accelV.lengthSq()
      if(accel2>144)accelV.multiplyScalar(12/Math.sqrt(accel2))
      // Inertial lag is opposite to anchor acceleration, then rotated local.
      accelV.multiplyScalar(-.35).applyQuaternion(qInv).add(gLocal)
      // Static and kinetic ground friction act on the tangential spring
      // velocity when the anchor is at the floor. The floor normal is world
      // up rotated into the anchor frame.
      if(py<=GROUND_Y+.12){
        vN.set(0,1,0).applyQuaternion(qInv)
        let vn=pVelocity[k]*vN.x+pVelocity[k+1]*vN.y+pVelocity[k+2]*vN.z
        const tx=pVelocity[k]-vn*vN.x,ty=pVelocity[k+1]-vn*vN.y,tz=pVelocity[k+2]-vn*vN.z
        const vt=Math.hypot(tx,ty,tz)
        if(vt>1e-7){
          const mu=vt<1e-3?FRICTION_STATIC:FRICTION_KINETIC
          const drop=Math.min(vt,mu*GRAVITY_ACCEL*step)
          const s=(vt-drop)/vt
          pVelocity[k]=tx*s+vn*vN.x;pVelocity[k+1]=ty*s+vn*vN.y;pVelocity[k+2]=tz*s+vn*vN.z
        }
      }
      const coef=weight/(omega*omega)
      pTarget[k]=accelV.x*coef;pTarget[k+1]=accelV.y*coef;pTarget[k+2]=accelV.z*coef
      let tl=Math.hypot(pTarget[k],pTarget[k+1],pTarget[k+2])
      if(tl>maxDisp){const s=maxDisp/tl;pTarget[k]*=s;pTarget[k+1]*=s;pTarget[k+2]*=s}

      if(pAwake[p]){
        if(step>0){
          for(let axis=0;axis<3;axis++){
            const idx=k+axis
            const d0=pOffset[idx]-pTarget[idx],v0=pVelocity[idx]
            const B=(v0+a*d0)/wd
            const d1=decay*(d0*cs+B*sn)
            const v1=decay*((B*wd-a*d0)*cs-(d0*wd+a*B)*sn)
            pOffset[idx]=pTarget[idx]+d1
            pVelocity[idx]=v1
          }
        }
        let ol=Math.hypot(pOffset[k],pOffset[k+1],pOffset[k+2])
        if(ol>maxDisp){const s=maxDisp/ol;pOffset[k]*=s;pOffset[k+1]*=s;pOffset[k+2]*=s}
        const vLimit=maxDisp*omega*4,vl=Math.hypot(pVelocity[k],pVelocity[k+1],pVelocity[k+2])
        if(vl>vLimit){const s=vLimit/vl;pVelocity[k]*=s;pVelocity[k+1]*=s;pVelocity[k+2]*=s}
        const ddx=pOffset[k]-pTarget[k],ddy=pOffset[k+1]-pTarget[k+1],ddz=pOffset[k+2]-pTarget[k+2]
        const vv=pVelocity[k]*pVelocity[k]+pVelocity[k+1]*pVelocity[k+1]+pVelocity[k+2]*pVelocity[k+2]
        if(ddx*ddx+ddy*ddy+ddz*ddz<eps2&&vv<eps2){
          pOffset[k]=pTarget[k];pOffset[k+1]=pTarget[k+1];pOffset[k+2]=pTarget[k+2]
          pVelocity[k]=pVelocity[k+1]=pVelocity[k+2]=0
          pAwake[p]=0
        }else awake=true
      }else{
        const ddx=pOffset[k]-pTarget[k],ddy=pOffset[k+1]-pTarget[k+1],ddz=pOffset[k+2]-pTarget[k+2]
        if(ddx*ddx+ddy*ddy+ddz*ddz>eps2){pAwake[p]=1;awake=true}
      }
    }
    // Flush capsule separation between adjacent tissue proxies. A tiny bias
    // keeps contact flush instead of hovering. This is a soft target clamp;
    // the hard bound remains pMax.
    for(let a=0;a<pn;a++)for(let b=a+1;b<pn;b++){
      const fa=pFrom[a]*3,ta=pTo[a]*3,fb=pFrom[b]*3,tb=pTo[b]*3
      if(fa+2>=joints.length||ta+2>=joints.length||fb+2>=joints.length||tb+2>=joints.length)continue
      vA.set(joints[ta]-joints[fa],joints[ta+1]-joints[fa+1],joints[ta+2]-joints[fa+2])
      vB.set(joints[tb]-joints[fb],joints[tb+1]-joints[fb+1],joints[tb+2]-joints[fb+2])
      vC.set(joints[fa],joints[fa+1],joints[fa+2]);vD.set(joints[fb],joints[fb+1],joints[fb+2])
      const minDist=pRadius[a]+pRadius[b]+SOFT_TISSUE_DEFAULTS.contactBias
      // Closest-point parameters on two segments.
      const r=vC.x-vD.x,ry=vC.y-vD.y,rz=vC.z-vD.z
      const aa=vA.lengthSq(),ee=vB.lengthSq(),ff=vB.x*r+vB.y*ry+vB.z*rz
      let s=0,t=0
      if(aa>1e-8&&ee>1e-8){
        const cc=vA.x*r+vA.y*ry+vA.z*rz,bb=vA.dot(vB),den=aa*ee-bb*bb
        s=den>1e-9?clamp((bb*ff-cc*ee)/den,0,1):0
        t=(bb*s+ff)/ee
        if(t<0){t=0;s=clamp(-cc/aa,0,1)}else if(t>1){t=1;s=clamp((bb-cc)/aa,0,1)}
      }else if(aa>1e-8){s=clamp(-(vA.x*r+vA.y*ry+vA.z*rz)/aa,0,1)}
      else if(ee>1e-8){t=clamp(ff/ee,0,1)}
      vN.set(vD.x+vB.x*t-(vC.x+vA.x*s),vD.y+vB.y*t-(vC.y+vA.y*s),vD.z+vB.z*t-(vC.z+vA.z*s))
      const dist=vN.length()
      if(!(dist>1e-6)||dist>=minDist)continue
      const push=(minDist-dist)/dist
      const ka=.5,kb=.5
      vN.multiplyScalar(push)
      pTarget[a*3]-=vN.x*ka;pTarget[a*3+1]-=vN.y*ka;pTarget[a*3+2]-=vN.z*ka
      pTarget[b*3]+=vN.x*kb;pTarget[b*3+1]+=vN.y*kb;pTarget[b*3+2]+=vN.z*kb
    }
    groupFlex.fill(0)
    let flexActive=false
    for(let c=0;c<cn;c++){
      const f=flexion(c)
      cFlex[c]=f
      const group=cGroup[c]
      if(f>groupFlex[group])groupFlex[group]=f
      if(f>1e-4)flexActive=true
    }
    busy=awake
    let offsetActive=false
    for(let p=0;p<pn;p++){
      const k=p*3
      if(pOffset[k]*pOffset[k]+pOffset[k+1]*pOffset[k+1]+pOffset[k+2]*pOffset[k+2]>1e-14){offsetActive=true;break}
    }
    active=offsetActive||flexActive
    return awake
  }

  // Copy the frame's authored positions to the display buffer, then add
  // proxy weights and orthogonal volume compensation. Returns the original
  // array when disabled or at softness 0 for an exact rigid revert.
  function apply(basePositions,useFrame){
    if(!active||!basePositions)return basePositions
    if(!display||display.length!==basePositions.length)display=new Float32Array(basePositions.length)
    display.set(basePositions)
    for(let p=0;p<pn;p++){
      const k=p*3,ox=pOffset[k],oy=pOffset[k+1],oz=pOffset[k+2]
      if(ox*ox+oy*oy+oz*oz<1e-16)continue
      const indices=proxyIndices[p],weights=proxyWeights[p]
      for(let i=0;i<indices.length;i++){
        const w=weights[i]
        if(w<=0)continue
        const j=indices[i]*3
        display[j]+=ox*w;display[j+1]+=oy*w;display[j+2]+=oz*w
      }
    }
    const current=useFrame||frame
    const joints=current?.joints
    if(joints)for(let c=0;c<cn;c++){
      const f=cFlex[c]
      if(f<=1e-4)continue
      const ci=cChild[c]*3,af=cAxisFrom[c]*3,at=cAxisTo[c]*3
      if(ci+2>=joints.length||af+2>=joints.length||at+2>=joints.length)continue
      const ax=joints[at]-joints[af],ay=joints[at+1]-joints[af+1],az=joints[at+2]-joints[af+2]
      const length=Math.hypot(ax,ay,az)
      if(!(length>1e-6))continue
      vAxis.set(ax/length,ay/length,az/length)
      vCenter.set(joints[ci],joints[ci+1],joints[ci+2])
      const radius=length*cFactor[c]
      const gain=SOFT_TISSUE_DEFAULTS.volumeGain*f*softTissuePreset().volumeGain
      const indices=corrIndices[c],weights=corrWeights[c]
      for(let i=0;i<indices.length;i++){
        const w=weights[i]
        if(w<=0)continue
        const j=indices[i]*3
        vRel.set(display[j]-vCenter.x,display[j+1]-vCenter.y,display[j+2]-vCenter.z)
        const along=vRel.dot(vAxis)
        const t=Math.abs(along)/radius
        if(t>=1)continue
        const falloff=1-t*t*(3-2*t)
        const g=gain*w*falloff
        if(g<=1e-7)continue
        vPerp.copy(vRel).addScaledVector(vAxis,-along)
        display[j]+=vPerp.x*g;display[j+1]+=vPerp.y*g;display[j+2]+=vPerp.z*g
      }
    }
    return display
  }

  return {
    get attached(){return attached&&pn>0},
    get active(){return active},
    get busy(){return busy},
    get proxyIds(){return activeProxies.map(p=>p.spec.id)},
    get correctorIds(){return activeCorrectors.map(c=>c.spec.id)},
    get proxyMax(){return pMax},
    get proxyLength(){return pLength},
    get flexion(){return cFlex},
    get groupFlexion(){return groupFlex},
    update,apply,reset,
    dispose(){reset();display=null}
  }
}
