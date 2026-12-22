# Publishes an auto-update: zips Orbit's app files (what lands in resources\app) as app.zip, writes
# latest.json {version, url, sha256}, and uploads both as GitHub release v<version>. Every installed
# Orbit picks it up on its next start (src/update.js). Bump "version" in package.json first.
# The native launcher goes with it (version in native\Cargo.toml, built before): OrbitNative.exe, Orbit-Pack.zip (agent jars +
# assets, fetched by launchers from 2.1.0 on) and Orbit-Native.zip (both together: the download on the site).
#   -DryRun: build everything in dist\ without uploading.
#   -Notes <file>: the release text. -Pre: as a pre-release; nobody gets it until
#    gh release edit v<version> --repo nxtltxkiller/orbit-releases --prerelease=false --latest
param([switch]$DryRun, [switch]$Pre, [string]$Notes)
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$repo = 'nxtltxkiller/orbit-releases'
$ver = (Get-Content "$root\package.json" -Raw | ConvertFrom-Json).version
$exe = "$root\native\target\release\orbit.exe"
$nver = [regex]::Match((Get-Content "$root\native\Cargo.toml" -Raw), '(?m)^version = "([\d.]+)"').Groups[1].Value
if ((& $exe --version | Out-String).Trim() -ne $nver) { throw "native\target\release\orbit.exe is not ${nver}: cargo build --release first" }
if ((Get-FileHash $exe).Hash -ne (Get-FileHash "$root\bin\orbit-clips.exe").Hash) { throw 'bin\orbit-clips.exe is not the new native exe' }
# Launchers before 2.1.0 only know native.agent and would run a new agent without its pictures: they keep the last one that had them inside
$before = Invoke-RestMethod "https://github.com/$repo/releases/latest/download/latest.json"
if (-not $before.native.agent.sig) { throw 'the published latest.json has no native.agent' }

function Sign($what, $file) {
  $h = (Get-FileHash $file -Algorithm SHA256).Hash.ToLower()
  # Ed25519 over "what`nsha256" with the owner's update key: installed Orbits refuse unsigned updates (src/update.js, native/src/update.rs)
  $s = & node -e "const c=require('crypto'),f=require('fs'),p=require('path'),o=require('os');process.stdout.write(c.sign(null,Buffer.from(process.argv[1]+'\n'+process.argv[2]),c.createPrivateKey(f.readFileSync(p.join(o.homedir(),'.orbit-owner','update-signing-key.pem')))).toString('base64'))" $what $h
  if ($LASTEXITCODE -ne 0 -or -not $s) { throw "signing failed (needs ~/.orbit-owner/update-signing-key.pem)" }
  @{ sha = $h; sig = $s }
}
function Zip($file, $from, [string[]]$what) {
  & "$env:SystemRoot\System32\tar.exe" -a -cf $file -C $from @what   # Windows' bsdtar, not Git's GNU tar
  if ($LASTEXITCODE -ne 0) { throw "zip failed: $file" }
}
$dist = Join-Path $root 'dist'; $st = Join-Path $dist 'app'
if (Test-Path $dist) { Remove-Item $dist -Recurse -Force }
New-Item -ItemType Directory "$st\agent" -Force | Out-Null

Copy-Item "$root\package.json" $st
foreach ($d in 'src', 'ui', 'assets', 'ai', 'bin') {
  robocopy "$root\$d" "$st\$d" /MIR /XF dev-mock.js *.pyc /XD dev-tex __pycache__ /NFL /NDL /NJH /NJS /NP | Out-Null
  if ($LASTEXITCODE -ge 8) { throw "robocopy $d failed ($LASTEXITCODE)" }
}
Copy-Item "$root\agent\stutter-agent.jar", "$root\agent\pocket-phone.jar", "$root\agent\orbit-vulkan.jar", "$root\agent\orbit-crowd.jar" "$st\agent\"

$url = "https://github.com/$repo/releases/download/v$ver"
$zip = Join-Path $dist 'app.zip'
Zip $zip $st (Get-ChildItem $st -Name)
$app = Sign $ver $zip

# native
Copy-Item $exe "$dist\OrbitNative.exe"
$nat = Sign $nver "$dist\OrbitNative.exe"
Zip "$dist\Orbit-Pack.zip" $st 'agent', 'assets'
$pack = Sign 'pack' "$dist\Orbit-Pack.zip"
$z = "$dist\zip\Orbit"; New-Item -ItemType Directory $z -Force | Out-Null
Copy-Item $exe "$z\Orbit.exe"; Copy-Item "$st\agent", "$st\assets" $z -Recurse
[IO.File]::WriteAllText("$z\assets\pack.sha256", $pack.sha)
Zip "$dist\Orbit-Native.zip" "$dist\zip" 'Orbit'
[IO.File]::WriteAllText("$dist\SHA256SUMS-native.txt", "$((Get-FileHash "$dist\Orbit-Native.zip").Hash.ToLower())  Orbit-Native.zip`n")

$json = [ordered]@{ version = $ver; url = "$url/app.zip"; sha256 = $app.sha; sig = $app.sig; native = [ordered]@{
  version = $nver; url = "$url/OrbitNative.exe"; sha256 = $nat.sha; sig = $nat.sig
  agent = [ordered]@{ url = $before.native.agent.url; sha256 = $before.native.agent.sha256; sig = $before.native.agent.sig }
  pack = [ordered]@{ url = "$url/Orbit-Pack.zip"; sha256 = $pack.sha; sig = $pack.sig } } } | ConvertTo-Json -Depth 5
[IO.File]::WriteAllText("$dist\latest.json", $json, (New-Object Text.UTF8Encoding $false))
$files = 'app.zip', 'latest.json', 'OrbitNative.exe', 'Orbit-Pack.zip', 'Orbit-Native.zip', 'SHA256SUMS-native.txt' | ForEach-Object { "$dist\$_" }
"Orbit $ver / native $nver"; Get-Item $files | ForEach-Object { '{0,-24} {1,8:N1} MB' -f $_.Name, ($_.Length / 1MB) }

if (-not $DryRun) {
  $text = if ($Notes) { Get-Content $Notes -Raw -Encoding UTF8 } else { "Orbit $ver" }
  $n = "$dist\notes.md"; [IO.File]::WriteAllText($n, $text, (New-Object Text.UTF8Encoding $false))
  [string[]]$more = if ($Pre) { '--prerelease' } else { '--latest' }
  gh release create "v$ver" @files --repo $repo --title "Orbit $ver" --notes-file $n @more
  if ($LASTEXITCODE -ne 0) { throw 'gh release create failed' }
}
