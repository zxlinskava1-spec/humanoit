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
    const fileResult=await plugin.downloadFile({
      url:sourceBase+entry.sha256,
      name:entry.sha256,
      sha256:entry.sha256,
      bytes:entry.bytes
    })
    if(fileResult?.bytes!==undefined&&fileResult.bytes!==entry.bytes){
      throw Error(`Size mismatch for ${entry.name} (${fileResult.bytes} vs ${entry.bytes} bytes).`)
    }
    doneBytes+=entry.bytes
    onProgress({
      stage:'file',
      message:`Downloading ${i+1}/${list.length} · ${formatMB(doneBytes)} / ${formatMB(totalBytes)}`,
      detail:entry.name,
      doneBytes,
      totalBytes
    })
  }
  onProgress({stage:'verify',message:'Verifying all files & saving backup to Downloads…',detail:'Download/Humanoit/humanoit-character-pack.zip',doneBytes:totalBytes,totalBytes})
  const saved=await plugin.saveManifest({content,exportBackup:true})
  if(!saved?.verified||saved.fileCount!==list.length){
    throw Error(`Pack verification failed (${saved?.fileCount??0}/${list.length} files verified).`)
  }
  if(typeof plugin.getStatus==='function'){
    const status=await plugin.getStatus()
    if(!status?.installed||status.missingCount>0){
      throw Error(`Pack incomplete after save (${status?.missingCount??'unknown'} missing file(s)).`)
    }
  }
  return {
    fileCount:saved.fileCount,
    totalBytes:saved.totalBytes??totalBytes,
    revision:manifest.revision,
    cachePath:saved.cachePath||'',
    backupSaved:!!saved.backupSaved,
    backupPath:saved.backupPath||'',
    backupBytes:saved.backupBytes||0,
    backupError:saved.backupError||''
  }
}

export function showCharacterSetup(view,startupError){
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
    'The character model (~82 MB) includes MetaHuman data covered by the Unreal Engine EULA. Download it once while online to verify and cache it offline, plus save an importable backup ZIP to Downloads/Humanoit/.')
  const termsLink=attr(h('a','android-setup-link','Review Unreal Engine EULA'),{
    href:'./licenses/Unreal-Engine.txt',target:'_blank',rel:'noopener'
  })
  const actions=div('android-setup-actions')
  const pathsEl=div('android-setup-paths')
  const statusEl=span('android-setup-detail','')

  let busy=false
  const setBusy=on=>{
    busy=on
    downloadBtn.disabled=on
    importBtn.disabled=on
    progress.hidden=!on
  }

  const showVerifiedSummary=(result,headingText)=>{
    progress.hidden=true
    message.textContent=headingText
    const lines=[`Verified ${result.fileCount} files (${formatMB(result.totalBytes)}).`]
    if(result.backupSaved){
      lines.push(`Backup ZIP saved: ${result.backupPath} (${formatMB(result.backupBytes)})`)
    }else if(result.backupError){
      lines.push(`Warning: could not export Downloads backup (${result.backupError}). App cache is still ready.`)
    }
    if(result.cachePath){
      lines.push(`App cache: ${result.cachePath}`)
    }
    pathsEl.replaceChildren(...lines.map(text=>h('div','android-setup-path',text)))
    statusEl.textContent=''

    const openBtn=button('Open Editor',()=>{
      view.ready()
      location.reload()
    },'ArrowRight','primary')
    actions.replaceChildren(openBtn,importBtn)
    importBtn.disabled=false
    openBtn.focus()
  }

  const downloadBtn=button('Accept & Download (~82 MB)',async()=>{
    if(busy)return
    setBusy(true)
    progress.removeAttribute('value')
    statusEl.textContent=''
    pathsEl.replaceChildren()
    try{
      const result=await downloadCharacterPack(plugin,defaultManifestUrl,defaultSourceBase,({message:msg,detail,doneBytes,totalBytes})=>{
        message.textContent=msg
        statusEl.textContent=detail
        if(totalBytes>0){
          progress.max=totalBytes
          progress.value=doneBytes
        }else{
          progress.removeAttribute('value')
        }
      })
      busy=false
      showVerifiedSummary(result,'Character pack verified and saved!')
    }catch(error){
      setBusy(false)
      progress.hidden=true
      message.textContent='Download did not complete verification. Check your connection and try again.'
      statusEl.textContent=error?.message||String(error)
    }
  },'Download','primary')

  const importBtn=button('Import local .zip',async()=>{
    if(busy)return
    setBusy(true)
    progress.removeAttribute('value')
    message.textContent='Select Downloads/Humanoit/humanoit-character-pack.zip…'
    statusEl.textContent=''
    pathsEl.replaceChildren()
    try{
      const result=await plugin.pickAndImportZip()
      if(result?.cancelled){
        setBusy(false)
        progress.hidden=true
        message.textContent='Character files required to start'
        return
      }
      if(!result?.verified){
        throw Error('Imported ZIP did not pass verification.')
      }
      busy=false
      showVerifiedSummary({
        fileCount:result.fileCount,
        totalBytes:result.totalBytes,
        cachePath:result.cachePath||'',
        backupSaved:!!result.backupExists,
        backupPath:result.backupPath||'',
        backupBytes:result.backupBytes||0
      },'Imported & verified character pack!')
    }catch(error){
      setBusy(false)
      progress.hidden=true
      message.textContent='Could not import the character pack.'
      statusEl.textContent=error?.message||String(error)
    }
  },'FolderOpen','pg-app-btn')

  actions.append(downloadBtn,importBtn)
  panel.append(title,desc,termsLink,actions,pathsEl,statusEl)
  loading.append(panel)
  progress.hidden=true
  message.textContent='Character files required to start'

  if(startupError){
    statusEl.textContent='Last load error: '+(startupError?.message||String(startupError))
  }

  plugin.getStatus?.().then(status=>{
    if(busy||!status)return
    const lines=[]
    if(status.hasManifest&&status.missingCount>0){
      lines.push(`${status.missingCount} file(s) missing · cached ${formatMB(status.cachedBytes||0)}. Tap Download to finish.`)
    }
    if(status.backupExists&&status.backupPath){
      lines.push(`Backup ZIP found: ${status.backupPath} (${formatMB(status.backupBytes||0)})`)
    }
    if(status.cachePath){
      lines.push(`App cache: ${status.cachePath}`)
    }
    if(lines.length){
      pathsEl.replaceChildren(...lines.map(text=>h('div','android-setup-path',text)))
    }
    if(status.installed&&plugin.verifyAndExport&&!status.backupExists){
      const exportBtn=button('Save backup .zip',async()=>{
        if(busy)return
        setBusy(true)
        message.textContent='Verifying & saving backup ZIP to Downloads/Humanoit/…'
        try{
          const res=await plugin.verifyAndExport()
          busy=false
          showVerifiedSummary(res,'Verified & saved backup ZIP!')
        }catch(err){
          setBusy(false)
          progress.hidden=true
          statusEl.textContent=err?.message||String(err)
        }
      },'Download','pg-app-btn')
      actions.append(exportBtn)
    }
  }).catch(()=>{})

  downloadBtn.focus()
  return new Promise(()=>{})
}
