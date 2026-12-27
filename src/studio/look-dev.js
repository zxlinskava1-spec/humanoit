import {adaptiveSettings} from '../app/adaptive-quality.js'

// One uniform object is shared by every look-dev material. Switching the
// adaptive tier or swapping skin, face or clothes updates this value only.
// No define changes and no shader recompilation are involved.
export const lookDevUniform={value:0}

export function lookDevEnabled(){
  return adaptiveSettings().lookDev===true
}

export function syncLookDev(){
  lookDevUniform.value=lookDevEnabled()?1:0
  return lookDevUniform.value===1
}
