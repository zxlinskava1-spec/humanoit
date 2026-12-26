import {attr,button,div,h,span} from '../../app/ui.js'

const defaultManifestUrl='https://humanoit.dev/character/manifest.json'
const defaultSourceBase='https://humanoit.dev/character/'

export function isAndroidNative(){
  return typeof globalThis!=='undefined'&&!!globalThis.Capacitor?.isNativePlatform?.()
}

export function nativeCharacterPack(){
  return typeof globalThis!=='undefined'?globalThis.Capacitor?.Plugins?.CharacterPack??null:null
}

function formatMB(bytes){
  return (bytes/(1024*1024)).toFixed(1)+' MB'
}

export function validateCharacterManifest(manifest){
  if(manifest?.version!==1||!manifest.files||!/^[0-9a-f]{64}$/.test(manifest.revision))
    throw Error('Invalid character manifest.')
  const unique=new Map()
  for(const [name,entry] of Object.entries(manifest.files)){
    if(!entry||!/^[0-9a-f]{64}$/.test(entry.sha256)||!Number.isSafeInteger(entry.bytes)||entry.bytes<=0)
      throw Error('Invalid entry for '+name)
    if(!unique.has(entry.sha256))unique.set(entry.sha256,{name,sha256:entry.sha256,bytes:entry.bytes})
  }
  const list=[...unique.values()]
  const totalBytes=list.reduce((sum,e)=>sum+e.bytes,0)
  return {list,totalBytes}
}

export async function downloadCharacterPack(plugin,manifestUrl=defaultManifestUrl,sourceBase=defaultSourceBase,onProgress=()=>{}){
  onProgress({stage:'manifest',message:'Fetching character manifest…',detail:'',doneBytes:0,totalBytes:0})
  const {content}=await plugin.fetchManifest({url:manifestUrl,acceptTerms:true})
  const manifest=JSON.parse(content)
  const {list,totalBytes}=validateCharacterManifest(manifest)
  let doneBytes=0
  for(let i=0;i<list.length;i++){
    const entry=list[i]
    onProgress({
      stage:'file',
      message:`Downloading ${i+1}/${list.length} · ${formatMB(doneBytes)} / ${formatMB(totalBytes)}`,
      detail:entry.name,
      doneBytes,
      totalBytes
    })
    await plugin.downloadFile({
      url:sourceBase+entry.sha256,
      name:entry.sha256,
      sha256:entry.sha256,
      bytes:entry.bytes
    })
    doneBytes+=entry.bytes
    onProgress({
      stage:'file',
      message:`Downloading ${i+1}/${list.length} · ${formatMB(doneBytes)} / ${formatMB(totalBytes)}`,
      detail:entry.name,
      doneBytes,
      totalBytes
    })
  }
  onProgress({stage:'save',message:'Saving offline index…',detail:'',doneBytes:totalBytes,totalBytes})
  await plugin.saveManifest({content})
  return {fileCount:list.length,totalBytes,revision:manifest.revision}
}

export function showCharacterSetup(view){
  const plugin=nativeCharacterPack()
  const loading=document.getElementById('loading')
  if(!plugin||!loading)return Promise.resolve(false)

  const progress=loading.querySelector('progress')
  const message=loading.querySelector('[role=status]')
  const existingRetry=loading.querySelector('button')
  if(existingRetry)existingRetry.hidden=true

  const panel=div('android-setup')
  const title=h('h3','','Character Setup')
  const desc=h('p','android-setup-desc',
    'The character model (~82 MB) includes MetaHuman data covered by the Unreal Engine EULA. Download it once while online and Humanoit will cache it locally to run completely offline.')
  const termsLink=attr(h('a','android-setup-link','Review Unreal Engine EULA'),{
    href:'./licenses/Unreal-Engine.txt',target:'_blank',rel:'noopener'
  })
  const actions=div('android-setup-actions')
  const statusEl=span('android-setup-detail','')

  let busy=false
  const setBusy=on=>{
    busy=on
    downloadBtn.disabled=on
    importBtn.disabled=on
    progress.hidden=!on
  }

  const downloadBtn=button('Accept & Download (~82 MB)',async()=>{
    if(busy)return
    setBusy(true)
    progress.removeAttribute('value')
    statusEl.textContent=''
    try{
      await downloadCharacterPack(plugin,defaultManifestUrl,defaultSourceBase,({message:msg,detail,doneBytes,totalBytes})=>{
        message.textContent=msg
        statusEl.textContent=detail
        if(totalBytes>0){
          progress.max=totalBytes
          progress.value=doneBytes
        }else{
          progress.removeAttribute('value')
        }
      })
      view.ready()
      location.reload()
    }catch(error){
      setBusy(false)
      progress.hidden=true
      message.textContent='Download interrupted. Check your connection and tap to resume.'
      statusEl.textContent=error?.message||String(error)
    }
  },'Download','primary')

  const importBtn=button('Import local .zip',async()=>{
    if(busy)return
    setBusy(true)
    progress.removeAttribute('value')
    message.textContent='Select a character pack (.zip)…'
    statusEl.textContent=''
    try{
      const result=await plugin.pickAndImportZip()
      if(result?.cancelled){
        setBusy(false)
        progress.hidden=true
        message.textContent='Character files required to start'
        return
      }
      view.ready()
      location.reload()
    }catch(error){
      setBusy(false)
      progress.hidden=true
      message.textContent='Could not import the character pack.'
      statusEl.textContent=error?.message||String(error)
    }
  },'FolderOpen','pg-app-btn')

  actions.append(downloadBtn,importBtn)
  panel.append(title,desc,termsLink,actions,statusEl)
  loading.append(panel)
  progress.hidden=true
  message.textContent='Character files required to start'

  plugin.getStatus?.().then(status=>{
    if(status?.hasManifest&&status.missingCount>0&&!busy){
      statusEl.textContent=`${status.missingCount} file(s) missing · cached ${formatMB(status.cachedBytes||0)}. Tap Download to finish.`
    }
  }).catch(()=>{})

  downloadBtn.focus()
  return new Promise(()=>{})
}
