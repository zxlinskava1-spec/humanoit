import test from 'node:test'
import assert from 'node:assert/strict'
import {build} from 'esbuild'
import {setImmediate as settled} from 'node:timers/promises'

// Exercise the real workspace save path without a directory handle. Storage,
// dialogs and download side effects are replaced with synthetic fixtures.
const result=await build({
  stdin:{resolveDir:process.cwd(),contents:`
    export {projectWorkspace} from './src/app/projects.js'
    export {projectStore} from './src/app/project-catalog.js'
  `},
  bundle:true,format:'esm',write:false,plugins:[{name:'fixtures',setup(build){
    const mocks={
      'project-catalog':'export const projectStore={id:"root",connected:true},recordVisit=()=>{}',
      'project-dialogs':'export const launcher=()=>{},saveAs=(...args)=>globalThis.askSave(...args),unsavedChanges=()=>{}',
      storage:'export const bundle=(...args)=>globalThis.pack(...args),forkProjectHistory=()=>{},readProject=()=>{},needsPrivateCopy=()=>false,listProjects=()=>globalThis.listBrowser(),rememberSavedProject=()=>{},normalizeProject=x=>x,saveOutfit=()=>{},saveProject=(...args)=>globalThis.saveBrowser(...args)',
      runtime:'export let engineFor,openPreset',
      reset:'export const resetPoint=()=>({})',
      photo:'export const thumbnail=()=>"thumb"',
      export:'export let exportAsset'
    }
    build.onResolve({filter:/\.js$/},({path})=>{
      const key=path.split('/').at(-1).slice(0,-3)
      if(Object.hasOwn(mocks,key))return {namespace:'fixture',path:key}
    })
    build.onLoad({filter:/.*/,namespace:'fixture'},({path})=>({contents:mocks[path]}))
  }}]
})
const fixtureModule=()=>import('data:text/javascript;base64,'+Buffer.from(result.outputFiles[0].text).toString('base64')+"#"+crypto.randomUUID())

test('a project without a granted folder downloads and keeps a quick-resume snapshot',async t=>{
  const {projectWorkspace,projectStore}=await fixtureModule()
  t.mock.timers.enable({apis:['setTimeout','Date']})
  const created=[],appended=[],notices=[],writes=[]
  let stored,asked
  const ctx={
    origin:{file:'Working.humanoit',version:'v0',folderId:'root'},saved:[],
    get saveId(){return ctx.origin?.id},
    s:{name:'Work',targets:{},look:{},hairHistoryId:'original',edit:1},
    task:async(_,fn)=>{ctx.loading=true;try{return await fn()}finally{ctx.loading=false}},
    motion:{still:fn=>fn()},dom:{library(){}},repaint(){},notify:text=>notices.push(text),
    assistant:{paired:true,linked:true,control:true,files:true},snapshot:()=>structuredClone(ctx.s)
  }
  Object.assign(globalThis,{
    document:{
      querySelector:()=>null,
      createElement:tag=>{
        const el={tag,clicked:0,removed:false,click(){this.clicked++},remove(){this.removed=true}}
        created.push(el)
        return el
      },
      body:{append:el=>appended.push(el)}
    },
    window:{addEventListener(){}},location:{pathname:'/'},
    history:{state:{},replaceState(state){this.state=state}},
    IDBKeyRange:{upperBound(){}},
    indexedDB:{open(){
      const request={result:{transaction(){
        const tx={objectStore:()=>({
          index:()=>({openKeyCursor:()=>({})}),
          get:()=>({result:undefined}),
          delete:()=>({}),
          put:()=>({})
        })}
        queueMicrotask(()=>tx.oncomplete?.())
        return tx
      }}}
      queueMicrotask(()=>request.onsuccess())
      return request
    }},
    pack:async snapshot=>({snapshot:structuredClone(snapshot)}),
    write:async(...args)=>{writes.push(args);throw Error('Directory write must not run')},
    saveBrowser:async(state,thumb,id,copy)=>{stored={id,state,thumb,copy};return id},
    listBrowser:async()=>stored?[{id:stored.id,updated:1700000000000,state:stored.state,thumb:stored.thumb}]:[],
    askSave:async(name,submit,message)=>{asked={name,message};return await submit('Copy')}
  })
  const files=projectWorkspace(ctx)
  files.mark()
  projectStore.connected=false
  await files.save(true)
  await settled()
  assert.equal(writes.length,0)
  assert.equal(created.length,1)
  assert.equal(created[0].download,'Copy.humanoit')
  assert.equal(created[0].clicked,1)
  assert.equal(created[0].removed,true)
  assert.deepEqual(appended,[created[0]])
  assert.equal(stored.state.name,'Copy')
  assert.equal(stored.thumb,'thumb')
  assert.equal(stored.copy,true)
  assert.equal(ctx.origin.id,stored.id)
  assert.equal(ctx.origin.file,undefined)
  assert.equal(ctx.origin.version,undefined)
  assert.equal(ctx.s.name,'Copy')
  assert.equal(history.state.workspace.id,stored.id)
  assert(notices.some(text=>text.includes('Downloaded Copy.humanoit')))
  assert.equal(asked.name,'Work copy')
})
