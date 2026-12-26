import {test} from 'node:test'
import assert from 'node:assert/strict'
import {createHash} from 'node:crypto'
import {createLibraryReader} from '../../src/platform/library-cache.js'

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
