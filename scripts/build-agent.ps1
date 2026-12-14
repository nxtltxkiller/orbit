# Builds agent\stutter-agent.jar with the JDK's javac + jar (no Gradle: Norton blocks its sockets here).
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$jdk  = 'C:\Program Files\Eclipse Adoptium\jdk-21.0.12.101-hotspot\bin'
$asm  = "$env:APPDATA\.minecraft\libraries\org\ow2\asm"
$cp   = "$asm\asm\9.10.1\asm-9.10.1.jar;$asm\asm-commons\9.10.1\asm-commons-9.10.1.jar;$asm\asm-tree\9.10.1\asm-tree-9.10.1.jar"
$out  = Join-Path $root 'agent\build'

if (Test-Path $out) { Remove-Item $out -Recurse -Force }
New-Item -ItemType Directory $out | Out-Null
& "$jdk\javac.exe" --release 21 -cp $cp -d $out (Get-ChildItem "$root\agent\src" -Recurse -Filter *.java).FullName
if ($LASTEXITCODE) { throw "javac failed" }
New-Item -ItemType Directory "$out\orbit\capes" | Out-Null   # Orbit cape textures, read by Capes.java
Copy-Item "$root\assets\capes\*.png" "$out\orbit\capes\"
Copy-Item "$root\assets\capes\pack.txt" "$out\orbit\capes\"   # the cape pack's ids, in order
& node "$root\scripts\cape-sheets.js" "$out\orbit\capes"   # animated capes: frames packed into one sprite sheet each
if ($LASTEXITCODE) { throw "cape sheets failed" }
New-Item -ItemType Directory "$out\orbit\pets" | Out-Null   # shoulder bunny textures, read by Pets.java
Copy-Item "$root\assets\pets\*.png" "$out\orbit\pets\"
New-Item -ItemType Directory "$out\orbit\ui" | Out-Null   # Orbit lockups (scripts/make-wordmark.py), read by Splash / TitleMenu
Copy-Item "$root\assets\ui\*.png" "$out\orbit\ui\"

$manifest = Join-Path $out 'MANIFEST.MF'
[IO.File]::WriteAllText($manifest, "Premain-Class: orbit.agent.StutterAgent`r`n", (New-Object Text.UTF8Encoding($false)))
& "$jdk\jar.exe" --create --file (Join-Path $root 'agent\stutter-agent.jar') --manifest $manifest -C $out orbit
if ($LASTEXITCODE) { throw "jar failed" }
"built agent\stutter-agent.jar"
