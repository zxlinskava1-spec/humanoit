import {Object3D,Raycaster} from 'three'

// Drag diagnostics. Time matrix updates and ray casts without blocking the
// render loop. The wrappers add two calls per top-level operation and do the
// timing only while a profiler is attached.
let users=0,matrixDepth=0,rayDepth=0
let matrixMs=0,matrixCalls=0,rayMs=0,rayCalls=0
let baseUpdate,baseIntersectObject,baseIntersectObjects

function install(){
  baseUpdate=Object3D.prototype.updateMatrixWorld
  Object3D.prototype.updateMatrixWorld=function(...args){
    if(matrixDepth++===0){
      const start=performance.now()
      try{return baseUpdate.apply(this,args)}
      finally{matrixDepth--;matrixMs+=performance.now()-start;matrixCalls++}
    }
    try{return baseUpdate.apply(this,args)}
    finally{matrixDepth--}
  }
  const wrapRay=original=>function(...args){
    if(rayDepth++===0){
      const start=performance.now()
      try{return original.apply(this,args)}
      finally{rayDepth--;rayMs+=performance.now()-start;rayCalls++}
    }
    try{return original.apply(this,args)}
    finally{rayDepth--}
  }
  baseIntersectObject=Raycaster.prototype.intersectObject
  baseIntersectObjects=Raycaster.prototype.intersectObjects
  Raycaster.prototype.intersectObject=wrapRay(baseIntersectObject)
  Raycaster.prototype.intersectObjects=wrapRay(baseIntersectObjects)
}

function uninstall(){
  if(baseUpdate)Object3D.prototype.updateMatrixWorld=baseUpdate
  if(baseIntersectObject)Raycaster.prototype.intersectObject=baseIntersectObject
  if(baseIntersectObjects)Raycaster.prototype.intersectObjects=baseIntersectObjects
  baseUpdate=baseIntersectObject=baseIntersectObjects=null
}

export function createRenderProfiler(){
  if(users++===0)install()
  let disposed=false
  return {
    sample(){
      if(disposed)return {matrixMs:0,matrixCalls:0,raycastMs:0,raycastCalls:0}
      const result={matrixMs,matrixCalls,raycastMs:rayMs,raycastCalls:rayCalls}
      matrixMs=matrixCalls=rayMs=rayCalls=0
      return result
    },
    dispose(){
      if(disposed)return
      disposed=true
      if(--users===0){
        uninstall()
        matrixDepth=rayDepth=0
        matrixMs=matrixCalls=rayMs=rayCalls=0
      }
    }
  }
}
