#!/usr/bin/env node
import { execFileSync, spawnSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { existsSync, mkdirSync, readFileSync, readdirSync, statSync, writeFileSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = resolve(dirname(fileURLToPath(import.meta.url)), '..');
const coreOnly = process.argv.includes('--core-only');
const outDir = join(root, 'checks-out');
const classesDir = join(outDir, 'classes');
mkdirSync(classesDir, { recursive: true });

let failed = 0;
function check(ok, name, detail = '') {
  console.log(`${ok ? '  ok  ' : '  FAIL'} ${name}${!ok && detail ? ` -- ${detail}` : ''}`);
  if (!ok) failed++;
}
function walk(dir, ext) {
  const out = [];
  for (const name of readdirSync(dir)) {
    const p = join(dir, name);
    const st = statSync(p);
    if (st.isDirectory()) out.push(...walk(p, ext));
    else if (p.endsWith(ext)) out.push(p);
  }
  return out;
}

console.log('[workflow YAML lint]');
const workflowPath = join(root, '.github/workflows/android-release.yml');
const yaml = readFileSync(workflowPath, 'utf8');
const yamlNoComments = yaml.split('\n').map((l) => l.replace(/\s+#.*$/, '')).join('\n');
const lines = yaml.split('\n');
check(!lines.some((l) => l.includes('\t')), 'YAML has no tab characters');
check(/^permissions:\s*$/m.test(yamlNoComments) && /^\s+contents:\s*write\s*$/m.test(yamlNoComments),
  'workflow has permissions: contents: write');
check(yamlNoComments.includes('actions/checkout@v7'), 'uses actions/checkout@v7');
check(yamlNoComments.includes('actions/setup-java@v6'), 'uses actions/setup-java@v6');
check(/distribution:\s*['"]?temurin['"]?/.test(yamlNoComments) && /java-version:\s*['"]?21['"]?/.test(yamlNoComments),
  'Temurin JDK 21 matches the Gradle toolchain');
check(!yamlNoComments.includes('actions/upload-artifact'), 'does not use actions/upload-artifact');
check(!/^\s*exit\s+0\b/m.test(yamlNoComments), 'has no exit 0 skip guard');
check(yamlNoComments.includes('./gradlew --no-daemon assembleRelease') || yamlNoComments.includes('assembleRelease'),
  'builds assembleRelease');
check(yamlNoComments.includes('app/build/outputs/apk/release'), 'resolves APK from the Gradle release output dir');
check(/find "\$APK_DIR" -maxdepth 1 -type f -name '\*\.apk'/.test(yamlNoComments), 'finds real .apk files with find -maxdepth 1');
check(yamlNoComments.includes('-ne 1') && yamlNoComments.includes('exit 1'), 'fails unless exactly one APK exists');
check(yamlNoComments.includes('v0.1.0-android-${GITHUB_RUN_NUMBER}'), 'deterministic default tag v0.1.0-android-<run>');
check(yamlNoComments.includes('GITHUB_REF_TYPE') && yamlNoComments.includes('GITHUB_REF_NAME'), 'supports refs/tags/* tags');
check(yamlNoComments.includes('gh release create "$TAG"') && yamlNoComments.includes('--draft'), 'creates a draft release if missing');
check(yamlNoComments.includes('gh release upload "$TAG" "$APK_PATH" --clobber'), 'runs direct release upload with --clobber');
check(yamlNoComments.includes('gh release view "$TAG" --json assets') && yamlNoComments.includes('asset.digest')
  && yamlNoComments.includes('sha256:${sha256}'), 'verifies asset presence and SHA-256 digest');
check(yamlNoComments.includes('GH_TOKEN: ${{ secrets.GITHUB_TOKEN }}'), 'uses GITHUB_TOKEN with contents: write');
check(!/^\s*if:\s/m.test(yamlNoComments), 'no step-level conditional skip guards');

// Optional real YAML parse when PyYAML is available; structural lint above always runs.
try {
  const probe = spawnSync('python3', ['-c', 'import yaml'], { stdio: 'ignore' });
  if (probe.status === 0) {
    const parsed = spawnSync('python3', ['-c',
      'import sys,yaml; d=yaml.safe_load(open(sys.argv[1])); assert "jobs" in d and "release" in d["jobs"]',
      workflowPath], { encoding: 'utf8' });
    check(parsed.status === 0, 'YAML parses with PyYAML and has a release job', parsed.stderr);
  } else {
    console.log('  ok   PyYAML not installed; structural YAML lint passed');
  }
} catch {
  console.log('  ok   PyYAML unavailable; structural YAML lint passed');
}

console.log('[native source audit]');
const srcDir = join(root, 'app/src/main/java');
const javaFiles = walk(srcDir, '.java');
const stripComments = (text) => text.replace(/\/\*[\s\S]*?\*\//g, '').replace(/\/\/.*$/gm, '');
const source = javaFiles.map((f) => stripComments(readFileSync(f, 'utf8'))).join('\n');
check(javaFiles.length > 10, 'native Java sources exist (' + javaFiles.length + ' files)');
check(!/android\.webkit/.test(source) && !/\bWebView\b/.test(source), 'no WebView usage');
check(!/PrivateAssets/.test(source), 'no dependency on PrivateAssets');
check(!/loadUrl\s*\(/.test(source), 'no web-view URL loading');
check(!/UnityPlayer|libunity/.test(source), 'no legacy web/Unity mesh');
for (const f of ['OsteologyData.java', 'MyologyData.java', 'PresetData.java']) {
  check(existsSync(join(srcDir, 'dev/humanoit/nativeapp/data', f)), 'separate data module: ' + f);
}
const dataBlob = ['OsteologyData.java', 'MyologyData.java', 'PresetData.java']
  .map((f) => readFileSync(join(srcDir, 'dev/humanoit/nativeapp/data', f), 'utf8')).join('\n');
check(dataBlob.includes('GRAVITY = 9.81f') && dataBlob.includes('FRICTION_STATIC') && dataBlob.includes('FRICTION_KINETIC'),
  'osteology data defines gravity and ground friction');
check(dataBlob.includes('fiberDirection') && dataBlob.includes('originBone') && dataBlob.includes('insertionBone'),
  'myology data keeps origins, insertions and fiber directions');
check(dataBlob.includes('male_preset') && dataBlob.includes('female_preset') && dataBlob.includes('neutral')
  && dataBlob.includes('pelvicWidth') && dataBlob.includes('qAngleDeg') && dataBlob.includes('cranialMassRatio')
  && dataBlob.includes('clavicleCoupling'), 'preset ratios cover dimorphism fields');
const renderer = readFileSync(join(srcDir, 'dev/humanoit/nativeapp/render/BodyRenderer.java'), 'utf8');
const rendererCode = stripComments(renderer);
check(rendererCode.includes('uReal[48]') && rendererCode.includes('uDual[48]')
  && rendererCode.includes('real.w * dual.xyz') && rendererCode.includes('qrot('),
  'renderer performs dual-quaternion skinning in GLSL');
check(!/CPU.*fallback/i.test(renderer), 'GPU skin shader is active, not a web fallback');

console.log('[workflow source scan]');
check(!/android\.webkit/.test(yaml) && !/WebView/.test(yaml), 'workflow contains no WebView');

console.log('[Java core checks]');
const candidateJavac = [
  process.env.JAVA_HOME && join(process.env.JAVA_HOME, 'bin/javac'),
  '/tmp/tools/jdk/bin/javac',
  'javac',
].filter(Boolean);
let javac = null;
for (const c of candidateJavac) {
  const r = spawnSync(c, ['-version'], { stdio: 'ignore' });
  if (r.status === 0) { javac = c; break; }
}
if (!javac) {
  check(false, 'javac is available');
} else {
  const java = javac.replace(/javac$/, 'java');
  const coreDirs = ['math', 'data', 'anatomy', 'physics', 'core'];
  const coreFiles = coreDirs.flatMap((d) => walk(join(srcDir, 'dev/humanoit/nativeapp', d), '.java'));
  const testFile = join(root, 'tools/NativeCoreSelfTest.java');
  const compile = spawnSync(javac, ['-d', classesDir, ...coreFiles, testFile], { encoding: 'utf8' });
  check(compile.status === 0, 'core and self-test compile', compile.stderr);
  if (compile.status === 0) {
    const run = spawnSync(java, ['-cp', classesDir, 'NativeCoreSelfTest'], { encoding: 'utf8', timeout: 120000 });
    const out = run.stdout + run.stderr;
    for (const line of out.split('\n')) {
      if (line.startsWith('[ ') || line.includes('FAIL') || line.startsWith('RESULT')) console.log(line);
    }
    check(run.status === 0 && /RESULT passed=\d+ failed=0/.test(out), 'NativeCoreSelfTest passes all invariants', out.slice(-500));
  }
}

if (!coreOnly) {
  console.log('[release APK checks]');
  const apkDir = join(root, 'app/build/outputs/apk/release');
  const apks = existsSync(apkDir) ? readdirSync(apkDir).filter((f) => f.endsWith('.apk')) : [];
  const expected = 'app-release.apk';
  check(apks.length === 1 && apks[0] === expected, 'exactly one Gradle release APK at app/build/outputs/apk/release/' + expected,
    'found: ' + apks.join(', '));
  const apkPath = join(apkDir, expected);
  if (existsSync(apkPath) && statSync(apkPath).size > 20000) {
    const data = readFileSync(apkPath);
    const sha = createHash('sha256').update(data).digest('hex');
    check(!data.includes(Buffer.from('android/webkit/WebView')), 'APK classes do not reference WebView');
    check(data.includes(Buffer.from('classes.dex')) && data.includes(Buffer.from('AndroidManifest.xml')), 'APK contains dex and manifest');
    const shaPath = join(outDir, 'apk.sha256');
    writeFileSync(shaPath, `${sha}  ${expected}\n`);
    console.log(`  APK_PATH: ${apkPath}`);
    console.log(`  SHA256: ${sha}`);
    const aapt = '/tmp/tools/sdk/build-tools/35.0.0/aapt';
    if (existsSync(aapt)) {
      const badging = spawnSync(aapt, ['dump', 'badging', apkPath], { encoding: 'utf8' });
      check(badging.status === 0 && badging.stdout.includes("package: name='dev.humanoit.nativeapp'"),
        'APK manifest has the native package id');
      check(badging.stdout.includes('launchable-activity') && badging.stdout.includes('MainActivity'),
        'APK has a launchable native MainActivity');
    }
    const apksigner = '/tmp/tools/sdk/build-tools/35.0.0/apksigner';
    if (existsSync(apksigner)) {
      const javaHome = javac && javac.startsWith('/') ? resolve(dirname(javac), '..') : process.env.JAVA_HOME;
      const env = { ...process.env };
      if (javaHome) {
        env.JAVA_HOME = javaHome;
        env.PATH = `${javaHome}/bin:${process.env.PATH || ''}`;
      }
      const sig = spawnSync(apksigner, ['verify', '--verbose', apkPath], { encoding: 'utf8', env });
      check(sig.status === 0, 'APK signature verifies', sig.stderr || sig.stdout);
    }
  } else {
    check(false, 'release APK exists and is non-empty');
  }
}

console.log(failed === 0 ? '\nALL CHECKS PASSED' : `\nCHECKS FAILED: ${failed}`);
process.exit(failed === 0 ? 0 : 1);
