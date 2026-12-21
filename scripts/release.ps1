# Publishes an auto-update: zips Orbit's app files (what lands in resources\app) as app.zip, writes
# latest.json {version, url, sha256}, and uploads both as GitHub release v<version>. Every installed
# Orbit picks it up on its next start (src/update.js). Bump "version" in package.json first.
#   -DryRun: build app.zip + latest.json in dist\ without uploading.
param([switch]$DryRun)
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$repo = 'nxtltxkiller/orbit-releases'
$ver = (Get-Content "$root\package.json" -Raw | ConvertFrom-Json).version
$dist = Join-Path $root 'dist'; $st = Join-Path $dist 'app'
if (Test-Path $dist) { Remove-Item $dist -Recurse -Force }
New-Item -ItemType Directory "$st\agent" -Force | Out-Null

Copy-Item "$root\package.json" $st
foreach ($d in 'src', 'ui', 'assets', 'ai', 'bin') {
  robocopy "$root\$d" "$st\$d" /MIR /XF dev-mock.js *.pyc /XD dev-tex __pycache__ /NFL /NDL /NJH /NJS /NP | Out-Null
  if ($LASTEXITCODE -ge 8) { throw "robocopy $d failed ($LASTEXITCODE)" }
}
Copy-Item "$root\agent\stutter-agent.jar", "$root\agent\pocket-phone.jar" "$st\agent\"

$zip = Join-Path $dist 'app.zip'
& "$env:SystemRoot\System32\tar.exe" -a -cf $zip -C $st *   # Windows' bsdtar, not Git's GNU tar
if ($LASTEXITCODE -ne 0) { throw "zip failed ($LASTEXITCODE)" }
$sha = (Get-FileHash $zip -Algorithm SHA256).Hash.ToLower()
# Ed25519 signature over "version`nsha256" with the owner's update key: installed Orbits refuse unsigned updates (src/update.js)
$sig = & node -e "const c=require('crypto'),f=require('fs'),p=require('path'),o=require('os');process.stdout.write(c.sign(null,Buffer.from(process.argv[1]+'\n'+process.argv[2]),c.createPrivateKey(f.readFileSync(p.join(o.homedir(),'.orbit-owner','update-signing-key.pem')))).toString('base64'))" $ver $sha
if ($LASTEXITCODE -ne 0 -or -not $sig) { throw "signing failed (needs ~/.orbit-owner/update-signing-key.pem)" }
$json = [ordered]@{ version = $ver; url = "https://github.com/$repo/releases/download/v$ver/app.zip"; sha256 = $sha; sig = $sig } | ConvertTo-Json
[IO.File]::WriteAllText("$dist\latest.json", $json, (New-Object Text.UTF8Encoding $false))
'{0} app.zip {1:N1} MB sha256 {2}' -f $ver, ((Get-Item $zip).Length / 1MB), $sha

if (-not $DryRun) { gh release create "v$ver" $zip "$dist\latest.json" --repo $repo --title "Orbit $ver" --notes "Orbit $ver" }
