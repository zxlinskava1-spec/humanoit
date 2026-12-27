import {execFileSync} from 'node:child_process'
import {existsSync} from 'node:fs'
import {resolve} from 'node:path'
import {fileURLToPath} from 'node:url'

const root=fileURLToPath(new URL('../',import.meta.url))
const run=(cmd,args,cwd=root)=>execFileSync(cmd,args,{cwd,stdio:'inherit',env:process.env})

run('npm',['run','build:web'])
run('npx',['cap','sync','android'])
const androidDir=resolve(root,'android')
const gradlew=resolve(androidDir,'gradlew')
if(existsSync(gradlew)&&existsSync(resolve(androidDir,'gradle/wrapper/gradle-wrapper.jar'))){
  run(gradlew,['assembleRelease'],androidDir)
}else{
  run('gradle',['assembleRelease'],androidDir)
}
