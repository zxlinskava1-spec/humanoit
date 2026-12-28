// Capability checks and Tier 2 project I/O for browsers without a granted
// File System Access directory handle (Android Chrome, WebView, insecure
// contexts). Tier 1 remains the connected directory handle in project-store.js.

export const downloadsLabel='Browser Downloads + Local Storage'

export function directoryAccessAvailable(win=globalThis.window){
  return !!win&&typeof win.showDirectoryPicker==='function'&&win.isSecureContext!==false
}

// Map picker failures to clear messages. AbortError means the user closed the
// picker and must stay silent.
export function pickerError(error){
  if(!error||error.name==='AbortError')return null
  if(error.name==='SecurityError')
    return Error('Folder access is not available in this browser. Use Download Project instead.')
  if(error.name==='NotAllowedError')
    return Error('Folder access was denied. Use Download Project instead.')
  if(error.name==='TypeError')
    return Error('Folder access is not available in this browser. Use Download Project instead.')
  return error instanceof Error?error:Error(String(error))
}

export async function chooseDirectory(id='humanoit-projects',win=globalThis.window){
  if(!directoryAccessAvailable(win))
    throw Error('Folder access is not available in this browser. Use Download Project instead.')
  try{
    return await win.showDirectoryPicker({id,mode:'readwrite'})
  }catch(error){
    const mapped=pickerError(error)
    if(!mapped)throw error
    throw mapped
  }
}

// No granted directory handle means the portable download and IndexedDB
// quick-resume path must be used instead of disabling the save action.
export function usesDownloadFallback(store){
  return store?.connected===false
}

export function permissionFailure(error){
  if(!error)return false
  if(['NotAllowedError','SecurityError'].includes(error.name))return true
  return /Allow read and write access|Folder access was denied|Folder access is not available/i.test(error.message||'')
}

export function saveAction({filename,folder,fallback}){
  const name=String(filename??'').trim().replace(/\.humanoit$/i,'').trim()
  return {
    name,
    disabled:!name,
    label:fallback?'Download Project':'Save',
    status:fallback
      ?(name||'Untitled')+'.humanoit · '+downloadsLabel
      :folder?folder+(name||'Untitled')+'.humanoit':'Choose where to save this project.'
  }
}

export function triggerDownload(bytes, filename, {doc=globalThis.document,url=globalThis.URL,type='application/octet-stream',revoke=60000}={}){
  const blob=bytes instanceof Blob?bytes:new Blob([bytes],{type})
  const anchor=doc.createElement('a')
  anchor.download=filename
  anchor.href=url.createObjectURL(blob)
  anchor.rel='noopener'
  doc.body.append(anchor)
  anchor.click()
  anchor.remove()
  if(revoke>=0)setTimeout(()=>url.revokeObjectURL(anchor.href),revoke)
  return true
}
