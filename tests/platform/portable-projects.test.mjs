import assert from 'node:assert/strict'
import test from 'node:test'
import {chooseDirectory,directoryAccessAvailable,downloadsLabel,permissionFailure,pickerError,saveAction,triggerDownload,usesDownloadFallback} from '../../src/platform/web/portable-projects.js'

test('directory access requires a secure context and showDirectoryPicker',()=>{
  assert.equal(directoryAccessAvailable({}),false)
  assert.equal(directoryAccessAvailable({showDirectoryPicker(){},isSecureContext:false}),false)
  assert.equal(directoryAccessAvailable({showDirectoryPicker(){},isSecureContext:true}),true)
  assert.equal(directoryAccessAvailable({showDirectoryPicker(){}}),true)
})

test('picker failures become clear inline messages and cancel stays silent',async()=>{
  assert.equal(pickerError(new DOMException('','AbortError')),null)
  assert.match(pickerError(new DOMException('','NotAllowedError')).message,/denied/)
  assert.match(pickerError(new DOMException('','SecurityError')).message,/not available/)
  assert.match(pickerError(new DOMException('','TypeError')).message,/not available/)
  await assert.rejects(chooseDirectory('humanoit-projects',{}),/not available/)
  const denied={showDirectoryPicker:async()=>{throw new DOMException('no','NotAllowedError')}}
  await assert.rejects(chooseDirectory('humanoit-projects',denied),/denied/)
  const cancel={showDirectoryPicker:async()=>{throw new DOMException('','AbortError')}}
  await assert.rejects(chooseDirectory('humanoit-projects',cancel),{name:'AbortError'})
  const ok={isSecureContext:true,showDirectoryPicker:async options=>{
    assert.deepEqual(options,{id:'humanoit-projects',mode:'readwrite'})
    return 'dir'
  }}
  assert.equal(await chooseDirectory('humanoit-projects',ok),'dir')
})

test('a valid filename always enables saving with the right label and status',()=>{
  assert.deepEqual(saveAction({filename:'  ',folder:'Projects/',fallback:false}),
    {name:'',disabled:true,label:'Save',status:'Projects/Untitled.humanoit'})
  assert.deepEqual(saveAction({filename:'  ',folder:'',fallback:false}),
    {name:'',disabled:true,label:'Save',status:'Choose where to save this project.'})
  assert.deepEqual(saveAction({filename:'Hero',folder:'Projects/',fallback:false}),
    {name:'Hero',disabled:false,label:'Save',status:'Projects/Hero.humanoit'})
  assert.deepEqual(saveAction({filename:'Hero.humanoit',folder:'',fallback:true}),
    {name:'Hero',disabled:false,label:'Download Project',status:'Hero.humanoit · '+downloadsLabel})
  assert.equal(usesDownloadFallback({connected:false}),true)
  assert.equal(usesDownloadFallback({connected:true}),false)
  assert.equal(usesDownloadFallback({}),false)
})

test('permission denial errors are routed to the download fallback',()=>{
  assert.equal(permissionFailure(Error('Allow read and write access to the Projects folder to save.')),true)
  assert.equal(permissionFailure(Error('Folder access was denied. Allow access or choose another Projects folder.')),true)
  assert.equal(permissionFailure(new DOMException('','NotAllowedError')),true)
  assert.equal(permissionFailure(new DOMException('','SecurityError')),true)
  assert.equal(permissionFailure(new DOMException('','NotFoundError')),false)
  assert.equal(permissionFailure(null),false)
})

test('download fallback creates a hidden anchor for the project Blob and removes it',()=>{
  const created=[],appended=[]
  const doc={
    body:{append:el=>appended.push(el)},
    createElement:tag=>{
      const el={tag,clicked:0,removed:false,click(){this.clicked++},remove(){this.removed=true}}
      created.push(el)
      return el
    }
  }
  const url={
    createObjectURL:blob=>{
      assert.ok(blob instanceof Blob)
      return 'blob:project'
    },
    revokeObjectURL:()=>{assert.fail('revoke must wait for the timer')}
  }
  assert.equal(triggerDownload(new Uint8Array([1,2,3]),'Hero.humanoit',{doc,url,revoke:-1}),true)
  assert.equal(created.length,1)
  assert.equal(created[0].download,'Hero.humanoit')
  assert.equal(created[0].href,'blob:project')
  assert.equal(created[0].rel,'noopener')
  assert.equal(created[0].clicked,1)
  assert.equal(created[0].removed,true)
  assert.deepEqual(appended,[created[0]])
})
