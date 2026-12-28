import test from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import {adaptiveSettings,qualityReport,setQualityMode} from '../../src/app/adaptive-quality.js'
import {lookDevUniform,lookDevEnabled,syncLookDev} from '../../src/studio/look-dev.js'
import {shaderOptions,fabricLookDev} from '../../src/clothing/shader-settings.js'

test('look-dev detail is enabled only on the high adaptive tier',()=>{
  setQualityMode('balanced',{persist:false})
  assert.equal(adaptiveSettings().lookDev,false)
  assert.equal(lookDevEnabled(),false)
  assert.equal(syncLookDev(),false)
  assert.equal(lookDevUniform.value,0)
  setQualityMode('high',{persist:false})
  assert.equal(adaptiveSettings().lookDev,true)
  assert.equal(syncLookDev(),true)
  assert.equal(lookDevUniform.value,1)
  assert.equal(qualityReport().lookDev,true)
  setQualityMode('performance',{persist:false})
  assert.equal(adaptiveSettings().lookDev,false)
  syncLookDev()
  assert.equal(lookDevUniform.value,0)
  assert.equal(qualityReport().lookDev,false)
  setQualityMode('auto',{persist:false})
})

test('every fabric preset has a bounded look-dev response',()=>{
  for(const [id] of shaderOptions){
    const value=fabricLookDev[id]
    assert.ok(value,id+' is missing a look-dev response')
    assert.ok(value.sheen>=0&&value.sheen<=1.5,id+' sheen')
    assert.ok(value.anisotropy>=0&&value.anisotropy<=1,id+' anisotropy')
  }
  assert.ok(fabricLookDev.velvet.sheen>fabricLookDev.denim.sheen)
  assert.ok(fabricLookDev.satin.anisotropy>fabricLookDev.wool.anisotropy)
  assert.ok(fabricLookDev.wool.sheen>fabricLookDev.leather.sheen)
})

const source=path=>fs.readFileSync(new URL('../../src/'+path,import.meta.url),'utf8')

test('look-dev shading is gated by shared uniforms and adds no program variants',()=>{
  const skin=source('skin/diffusion.js')
  assert.match(skin,/uniform float lookDev;/)
  assert.match(skin,/if\(lookDev>\.5\)/)
  assert.match(skin,/normalize\(mix\(N,skinMacroNormal,\.55\)\)/)
  assert.match(skin,/BRDF_GGX_Multiscatter/)
  assert.match(skin,/float velvet=/)
  const eye=source('portrait/cornea.js')
  assert.match(eye,/lookDev:lookDevUniform/)
  assert.match(eye,/if\(lookDev>\.5\)/)
  assert.match(eye,/stripDir/)
  const cloth=source('clothing/shader-glsl.js')
  assert.match(cloth,/uniform float g_regionFoot, g_legOpacity, g_lookDev;/)
  assert.match(cloth,/clothLookDevResponse/)
  assert.match(cloth,/if\(g_lookDev>\.5\)/)
  const garment=source('clothing/shader.js')
  assert.match(garment,/g_lookDev:lookDevUniform/)
  assert.doesNotMatch(garment,/defines\.CLOTH_LOOK_DEV/)
  const nail=source('extremities/finger-nail-film.js')
  assert.match(nail,/uniform float lookDev;/)
  assert.match(nail,/if\(lookDev>\.5\)/)
  const surface=source('studio/fabric.js')
  assert.match(surface,/lookDev:lookDevUniform/)
  const stage=source('studio/stage.js')
  assert.match(stage,/syncLookDev\(\)/)
})

test('high-tier skin additions stay behind the shared look-dev gate',()=>{
  const material=source('skin/material.js')
  assert.match(material,/skinLookDev:lookDevUniform/)
  assert.match(material,/uniform float skinLookDev;/)
  assert.match(material,/if\(skinLookDev>\.5\)\{\n\s+\/\/ High-tier middle wrinkle layer/)
  assert.match(material,/relief\.slope\.xy\+=vec2\(wSlope\.x\*sign\(p\.x\),wSlope\.y\)/)
  assert.match(material,/varied\*=exp\(vessel\*vec3\(\.16,-\.44,-\.34\)\)/)
  const micro=source('skin/micro.js')
  assert.match(micro,/skinLookDev>\.5/)
  const diffusion=source('skin/diffusion.js')
  assert.match(diffusion,/diffuseProfile\(t,scatter\*\.62\)/)
  assert.match(diffusion,/diffuseProfile\(t,scatter\*1\.42\)/)
  assert.match(diffusion,/tissueMat\.specularF90=/)
  const fabric=source('studio/fabric.js')
  assert.match(fabric,/if\(lookDev>\.5\)\{\n\s+\/\/ Soft-knee highlight shoulder/)
  const hand=source('extremities/hand-skin.js')
  assert.match(hand,/if\(skinLookDev>\.5\)\{\n\s+\/\/ High-tier knuckle vascularity/)
  const bake=source('studio/bake.js')
  assert.match(bake,/skinLookDev:\{value:0\}/)
})
