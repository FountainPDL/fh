// One version for both apps: the Android versionName in app/build.gradle is the single source of truth.
// Run before building the Windows app (CI and `npm run dist` do it for you).
'use strict';
const fs = require('fs');
const path = require('path');

const gradle = fs.readFileSync(path.join(__dirname, '..', '..', 'app', 'build.gradle'), 'utf8');
const m = gradle.match(/versionName\s+"([^"]+)"/);
if (!m) { console.error('versionName not found in app/build.gradle'); process.exit(1); }
let v = m[1];
while (v.split('.').length < 3) v += '.0';          // 1.42 -> 1.42.0 (semver)

const pj = path.join(__dirname, '..', 'package.json');
const pkg = JSON.parse(fs.readFileSync(pj, 'utf8'));
if (pkg.version !== v) {
  pkg.version = v;
  fs.writeFileSync(pj, JSON.stringify(pkg, null, 2) + '\n');
}
console.log('Windows version set to ' + v + ' (Android versionName ' + m[1] + ')');
