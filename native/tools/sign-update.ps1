# Signs a native Orbit update for latest.json. Prints the "native" object to paste in:
#   { "version": ..., "url": <you fill in>, "sha256": ..., "sig": ... }
# Usage: .\sign-update.ps1 -Version 2.1.0 -Exe ..\target\release\orbit.exe
# The private key stays in %USERPROFILE%\.orbit-owner\update-signing-key.pem (never commit it).
param([Parameter(Mandatory)][string]$Version, [Parameter(Mandatory)][string]$Exe)
$ErrorActionPreference = 'Stop'
$key = Join-Path $env:USERPROFILE '.orbit-owner\update-signing-key.pem'
if (-not (Test-Path $key)) { throw "No signing key at $key" }
$sha = (Get-FileHash -Algorithm SHA256 -LiteralPath $Exe).Hash.ToLower()
$js = "const c=require('crypto'),fs=require('fs');process.stdout.write(c.sign(null,Buffer.from(process.argv[1]+'\n'+process.argv[2]),fs.readFileSync(process.argv[3])).toString('base64'))"
$sig = & node -e $js $Version $sha $key
if ($LASTEXITCODE -ne 0 -or -not $sig) { throw 'node signing failed' }
[ordered]@{ version = $Version; sha256 = $sha; sig = $sig } | ConvertTo-Json -Compress
