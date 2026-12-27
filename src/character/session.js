import {packVersion} from '../platform/host.js'
import {isolatedModel} from './isolated.js'
import {fittedMaterials} from './fitted-mesh.js'
import {componentRoute} from './components.js'
import {adaptiveSettings} from '../app/adaptive-quality.js'

const networks=['body','face','skinning','pose','detail']
const startupFiles=['model.json','calibration.bin','layout.bin','lining.bin',...networks.map(n=>n+'.student')]

// Keep only a few files in flight at once and report progress after each one.
// Low-memory devices use one connection so response buffers are not stacked.
async function staged(get,onProgress){
  const limit=Math.max(1,Math.min(startupFiles.length,adaptiveSettings().maxLoads))
  const results=new Array(startupFiles.length)
  let next=0,done=0
  async function worker(){
    while(next<startupFiles.length){
      const index=next++
      results[index]=await get(startupFiles[index])
      done++
      try{onProgress?.(done,startupFiles.length,startupFiles[index])}catch{}
    }
  }
  await Promise.all(Array.from({length:limit},worker))
  return results
}

let pending
export function session(get,onProgress){
  if(!pending)pending=staged(get,onProgress)
    .then(([json,calibration,layout,lining,...layers])=>{
      const spec=JSON.parse(new TextDecoder().decode(json))
      const materials=fittedMaterials(layout,lining)
      const model=isolatedModel(spec,calibration,Object.fromEntries(networks.map((n,i)=>[n,layers[i]])),materials,packVersion)
      const {mean,mask,patches}=model.head
      const copyPatch=p=>{
        const out=Object.defineProperties({},Object.getOwnPropertyDescriptors(p))
        out.origin=p.origin.slice()
        return out
      }
      model.fitting={mean,mask,teethMask:model.head.teethMask,patches:patches.map(copyPatch)}
      model.face=model.head
      return model
    }).catch(error=>{pending=undefined;throw error})
  return pending
}
export function workerNetwork(){
  function read(name){
    const r=new XMLHttpRequest()
    r.open('GET',(import.meta.env?.MODE==='web'?'/character/':componentRoute)+name,false)
    r.responseType='arraybuffer'
    r.send()
    if(r.status!==200)throw Error('Missing local motion layer')
    return new Uint8Array(r.response)
  }
  const spec=JSON.parse(new TextDecoder().decode(read('model.json')))
  return {spec,calibration:read('calibration.bin'),bytes:read('pose.student')}
}
