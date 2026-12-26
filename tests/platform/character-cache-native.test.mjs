import {test} from 'node:test'
import assert from 'node:assert/strict'
import {createHash} from 'node:crypto'
import {createLibraryReader} from '../../src/platform/library-cache.js'
import {downloadCharacterPack,validateCharacterManifest} from '../../src/platform/web/character-setup.js'

const pin=data=>({bytes:data.length,sha256:createHash('sha256').update(data).digest('hex')})

test('createLibraryReader skips CacheStorage when persist is false',async()=>{
  let opened=0,fetched=0
  const data='offline-character-bytes'
  const read=createLibraryReader({
    prefix:'/character/',
    persist:false,
    open:async()=>{opened++;throw Error('should not open CacheStorage')},
    request:async path=>{
      fetched++
      assert.equal(path,'/character/'+pin(data).sha256)
      return new Response(data)
    },
    notify:()=>()=>{}
  })
  const result=await read(pin(data),'Petite')
  assert.equal(new TextDecoder().decode(result),data)
  assert.equal(opened,0)
  assert.equal(fetched,1)
})

test('downloadCharacterPack deduplicates, requests backup export, and verifies completion',async()=>{
  const a=Buffer.from('mesh-a')
  const b=Buffer.from('mesh-b')
  const pinA=pin(a),pinB=pin(b)
  const manifest={
    version:1,
    revision:'a'.repeat(64),
    files:{
      'model.json':pinA,
      'duplicate.json':pinA,
      'studio/epic.ao':pinB
    }
  }
  const calls=[]
  const plugin={
    async fetchManifest(args){
      calls.push(['fetchManifest',args])
      return {content:JSON.stringify(manifest)}
    },
    async downloadFile(args){
      calls.push(['downloadFile',args])
      assert.match(args.url,/^https:\/\/example\.test\/character\/[0-9a-f]{64}$/)
      assert.equal(args.name,args.sha256)
      assert.ok(Number.isSafeInteger(args.bytes)&&args.bytes>0)
      return {kept:false,bytes:args.bytes,sha256:args.sha256}
    },
    async saveManifest(args){
      calls.push(['saveManifest',args])
      assert.equal(args.content,JSON.stringify(manifest))
      assert.equal(args.exportBackup,true)
      return {
        verified:true,
        fileCount:2,
        totalBytes:a.length+b.length,
        cachePath:'/data/user/0/dev.humanoit.editor/files/character',
        backupSaved:true,
        backupPath:'/storage/emulated/0/Download/Humanoit/humanoit-character-pack.zip',
        backupBytes:1234
      }
    },
    async getStatus(){
      calls.push(['getStatus'])
      return {installed:true,missingCount:0}
    }
  }
  const result=await downloadCharacterPack(plugin,'https://example.test/character/manifest.json','https://example.test/character/')
  assert.equal(result.fileCount,2)
  assert.equal(result.totalBytes,a.length+b.length)
  assert.equal(result.backupSaved,true)
  assert.equal(result.backupPath,'/storage/emulated/0/Download/Humanoit/humanoit-character-pack.zip')
  assert.equal(calls[0][0],'fetchManifest')
  assert.equal(calls[0][1].acceptTerms,true)
  assert.equal(calls.filter(c=>c[0]==='downloadFile').length,2)
  assert.equal(calls.at(-2)[0],'saveManifest')
  assert.equal(calls.at(-1)[0],'getStatus')
})

test('downloadCharacterPack rejects when saveManifest or getStatus reports incomplete pack',async()=>{
  const a=Buffer.from('mesh-a')
  const manifest={version:1,revision:'a'.repeat(64),files:{'model.json':pin(a)}}
  const base={
    async fetchManifest(){return {content:JSON.stringify(manifest)}},
    async downloadFile(args){return {kept:false,bytes:args.bytes}},
    async saveManifest(){return {verified:false,fileCount:0}}
  }
  await assert.rejects(
    ()=>downloadCharacterPack(base,'https://example.test/character/manifest.json','https://example.test/character/'),
    /verification failed/i
  )
  const incomplete={
    ...base,
    async saveManifest(){return {verified:true,fileCount:1}},
    async getStatus(){return {installed:false,missingCount:1}}
  }
  await assert.rejects(
    ()=>downloadCharacterPack(incomplete,'https://example.test/character/manifest.json','https://example.test/character/'),
    /incomplete after save/i
  )
})

test('validateCharacterManifest rejects malformed entries',()=>{
  assert.throws(()=>validateCharacterManifest({version:2,revision:'a'.repeat(64),files:{}}),/Invalid character manifest/)
  assert.throws(()=>validateCharacterManifest({version:1,revision:'a'.repeat(64),files:{bad:{sha256:'short',bytes:10}}}),/Invalid entry/)
  assert.throws(()=>validateCharacterManifest({version:1,revision:'a'.repeat(64),files:{bad:{sha256:'a'.repeat(64),bytes:0}}}),/Invalid entry/)
})
