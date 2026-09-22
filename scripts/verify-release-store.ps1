# SPDX-License-Identifier: Apache-2.0
# Copyright (c) 2026 Muse Project
#
# verify-release-store.ps1 - Sprint 40 release keystore owner verification
#
# Usage (from repo root):
#   powershell -ExecutionPolicy Bypass -File scripts/verify-release-store.ps1
#
# Verifies the production release keystore:
#   1. exists + gitignored
#   2. alias muse-release present
#   3. RSA key size 4096
#   4. certificate expires in 2056 (30 years)
#   5. SHA256 fingerprint matches the recorded owner value
#
# Exit 0 = all checks pass; exit 1 = any check failed (do NOT distribute).

$ErrorActionPreference = 'Stop'

$repoRoot = Split-Path -Parent $PSScriptRoot
$androidDir = Join-Path $repoRoot 'android'
$store = Join-Path $androidDir 'muse-release-production.jks'
$props = Join-Path $androidDir 'keystore.properties'

$expectedSha256 = 'C8:E3:36:6E:24:8B:EA:D9:64:19:9E:7F:96:64:88:16:CF:CB:73:D6:17:CC:B5:18:B9:F7:C3:17:75:6F:0F:9F'
$alias = 'muse-release'

$script:fail = 0
function Check($name, $ok, $detail) {
    if ($ok) { Write-Host "[PASS] $name $detail" }
    else { Write-Host "[FAIL] $name $detail" -ForegroundColor Red; $script:fail++ }
}

# 1. files exist + gitignored
Check 'keystore exists' (Test-Path $store) $store
Check 'keystore.properties exists' (Test-Path $props) $props
$ignored = git -C $repoRoot check-ignore android/muse-release-production.jks 2>$null
Check 'keystore is gitignored' ($null -ne $ignored) ''

# load password from keystore.properties
$map = @{}
Get-Content $props | ForEach-Object {
    if ($_ -match '^\s*([A-Z_]+)\s*=\s*(.+)\s*$') { $map[$Matches[1]] = $Matches[2] }
}
$pw = $map['MUSE_RELEASE_STORE_PASSWORD']
Check 'store password present' (-not [string]::IsNullOrEmpty($pw)) ''

# keytool
$keytool = Join-Path $env:JAVA_HOME 'bin\keytool.exe'
if (-not (Test-Path $keytool)) { $keytool = 'keytool' }

$raw = & $keytool -list -v -keystore $store -storepass $pw 2>&1 | Out-String

# 2. alias
Check 'alias muse-release' ($raw.Contains($alias)) ''

# 3+4. key size + validity (keytool localized output contains "4096" and expiry year 2056)
Check 'key size 4096' ($raw.Contains('4096')) ''
Check 'expiry year 2056' ($raw.Contains('2056')) ''

# 5. fingerprint (normalize separators/case)
$fp = ([regex]::Matches($raw, '([0-9A-Fa-f]{2}:){31}[0-9A-Fa-f]{2}') | ForEach-Object { $_.Value } | Select-Object -Last 1)
$fpNorm = if ($fp) { ($fp -replace '[^0-9A-Fa-f]', '').ToUpperInvariant() } else { '' }
$expNorm = ($expectedSha256 -replace '[^0-9A-Fa-f]', '').ToUpperInvariant()
Check 'SHA256 fingerprint matches owner record' ($fpNorm -eq $expNorm) $fpNorm

Write-Host ''
if ($script:fail -gt 0) {
    Write-Host "RESULT: FAILED ($($script:fail) check(s) failed) - do NOT distribute" -ForegroundColor Red
    exit 1
} else {
    Write-Host 'RESULT: OK - production keystore verified' -ForegroundColor Green
    exit 0
}
