import test from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import {skinControls,skinDefaults,applyFinish} from '../src/skin/parameters.js'
import {skinValues,readSkinFile} from '../src/skin/file.js'
import {skinMaterial} from '../src/skin/material.js'
import {complexionUniforms} from '../src/portrait/complexion.js'
import {moods} from '../src/studio/rig-light.js'

test('PBR finish controls drive skinPBR and survive finishes and old skin files',()=>{
  for(const id of ['skinSSS','skinTZone','skinCreviceAO','skinLipCoat']){
    assert.ok(skinControls.some(c=>c.id===id),id)
  }
  const look={skinSSS:150,skinTZone:120,skinCreviceAO:80,skinLipCoat:90}
  applyFinish(look,'Oily')
  assert.deepEqual([look.skinSSS,look.skinTZone,look.skinCreviceAO,look.skinLipCoat],[150,120,80,90])
  const a=complexionUniforms(),m=skinMaterial(a)
  try{
    const near=(actual,expected)=>actual.forEach((v,i)=>assert.ok(Math.abs(v-expected[i])<1e-9))
    m.update(look)
    near(m.uniforms.skinPBR.value.toArray(),[1.5,1.2,.8,.9])
    m.update({})
    near(m.uniforms.skinPBR.value.toArray(),[.08,1,.12,.75])
  }finally{m.dispose();a.dispose()}
  const values=skinValues({skin:'#e4b7a6'}),old={...values}
  for(const id of ['skinSSS','skinTZone','skinCreviceAO','skinLipCoat'])delete old[id]
  const loaded=readSkinFile({format:'humanoit-skin-1',skin:old})
  for(const id of ['skinSSS','skinTZone','skinCreviceAO','skinLipCoat'])assert.equal(loaded[id],skinDefaults[id])
  const src=path=>fs.readFileSync(new URL('../src/'+path,import.meta.url),'utf8')
  assert.match(src('skin/material.js'),/skinPoreMicro\(p,skinRelief\.x/)
  assert.match(src('skin/micro.js'),/MicroSample skinPoreMicro/)
  assert.match(src('skin/diffusion.js'),/Thin-skin subsurface scattering/)
  assert.match(src('skin/diffusion.js'),/response=mix\(response,response\*sssTint/)
  assert.doesNotMatch(src('skin/diffusion.js'),/sum\.directDiffuse\+=sss/)
  assert.match(src('skin/diffusion.js'),/skinPBR\.y/)
  assert.match(src('skin/diffusion.js'),/skinPBR\.w/)
  assert.match(src('skin/material.js'),/varied\*=clamp\(vec3\(1\.\)-crevice/)
  assert.match(src('portrait/cornea.js'),/coatFresnel/)
  assert.match(src('skin/material.js'),/Procedural facial color zones/)
})

test('portrait studio rig and ACES tone mapping are the startup defaults',()=>{
  const src=path=>fs.readFileSync(new URL('../src/'+path,import.meta.url),'utf8')
  assert.match(src('studio/fabric.js'),/light:'portrait'/)
  assert.match(src('studio/stage.js'),/ACESFilmicToneMapping/)
  assert.ok(moods.portrait)
  const red=n=>n>>16&255,blue=n=>n&255
  assert.ok(red(moods.portrait.key[0])>blue(moods.portrait.key[0]))
  assert.ok(blue(moods.portrait.fill[0])>red(moods.portrait.fill[0]))
})
