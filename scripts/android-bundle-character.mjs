// Optional helper for PRIVATE local APK builds: downloads the character pack
// into gitignored android/app/src/main/assets/public/character/ so a locally
// built APK starts offline with zero first-launch download.
// Never commit or publicly redistribute the generated assets or APK without
// verifying your rights under the Unreal Engine EULA.
import {createHash} from 'node:crypto'
import {mkdir,readFile,rename,writeFile} from 'node:fs/promises'
import {join,resolve} from 'node:path'
import {fileURLToPath} from 'node:url'
import {confirmTerms} from './local-setup.mjs'

const root=fileURLToPath(new URL('../',import.meta.url))
const defaultSource='https://humanoit.dev/character'
const sha256=bytes=>createHash('sha256').update(bytes).digest('hex')

async function validFile(path,entry){
  try{
    const bytes=await readFile(path)
    return bytes.length===entry.bytes&&sha256(bytes)===entry.sha256
  }catch{return false}
}

async function main(){
  const args=process.argv.slice(2)
  const accepted=args.includes('--accept-terms')
  const sourceArg=args.find(a=>a.startsWith('--source='))?.slice(9)
    ??(args.includes('--source')?args[args.indexOf('--source')+1]:undefined)
  const source=(sourceArg||defaultSource).replace(/\/$/,'')
  const target=resolve(root,'android/app/src/main/assets/public/character')

  await confirmTerms({accepted,ask:null})
  await mkdir(target,{recursive:true})

  const manifestRes=await fetch(source+'/manifest.json')
  if(!manifestRes.ok)throw Error('Manifest download failed: HTTP '+manifestRes.status)
  const rawManifest=await manifestRes.text()
  const manifest=JSON.parse(rawManifest)
  if(manifest?.version!==1||!manifest.files||!/^[0-9a-f]{64}$/.test(manifest.revision))
    throw Error('Invalid character manifest.')

  const unique=new Map()
  for(const [name,entry] of Object.entries(manifest.files)){
    if(!entry||!/^[0-9a-f]{64}$/.test(entry.sha256)||!Number.isSafeInteger(entry.bytes)||entry.bytes<=0)
      throw Error('Invalid entry for '+name)
    if(!unique.has(entry.sha256))unique.set(entry.sha256,{name,bytes:entry.bytes,sha256:entry.sha256})
  }

  let i=0
  for(const entry of unique.values()){
    i++
    const dest=join(target,entry.sha256)
    if(await validFile(dest,entry)){
      console.log(`[${i}/${unique.size}] Kept ${entry.name}`)
      continue
    }
    const res=await fetch(source+'/'+entry.sha256)
    if(!res.ok)throw Error('Failed to fetch '+entry.name+': HTTP '+res.status)
    const bytes=Buffer.from(await res.arrayBuffer())
    if(bytes.length!==entry.bytes||sha256(bytes)!==entry.sha256)
      throw Error('SHA-256 verification failed for '+entry.name)
    await writeFile(dest+'.part',bytes)
    await rename(dest+'.part',dest)
    console.log(`[${i}/${unique.size}] Bundled ${entry.name} (${entry.bytes} bytes)`)
  }
  await writeFile(join(target,'manifest.json'),rawManifest)
  console.log('\nBundled '+unique.size+' verified character files into '+target)
}

if(process.argv[1]===fileURLToPath(import.meta.url))main().catch(error=>{
  console.error('Bundle failed: '+error.message)
  process.exitCode=1
})
