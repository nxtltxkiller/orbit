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
New-Item -ItemType Directory "$out\orbit\capes" | Out-Null
Copy-Item "$root\assets\capes\pack.txt" "$out\orbit\capes\"   # the cape pack's ids, in order; the pictures stay in assets\capes, next to the jar's folder (Capes.java)
New-Item -ItemType Directory "$out\orbit\pets" | Out-Null   # shoulder bunny textures, read by Pets.java
Copy-Item "$root\assets\pets\*.png" "$out\orbit\pets\"
New-Item -ItemType Directory "$out\orbit\ui" | Out-Null   # Orbit lockups (scripts/make-wordmark.py), read by Splash / TitleMenu
Copy-Item "$root\assets\ui\*.png" "$out\orbit\ui\"
New-Item -ItemType Directory "$out\orbit\thumbs" | Out-Null   # the Wardrobe's pictures (Booth.java + scripts/booth.py), read by Wardrobe
Copy-Item "$root\agent\thumbs\*.png" "$out\orbit\thumbs\"

$manifest = Join-Path $out 'MANIFEST.MF'
[IO.File]::WriteAllText($manifest, "Premain-Class: orbit.agent.StutterAgent`r`n", (New-Object Text.UTF8Encoding($false)))
& "$jdk\jar.exe" --create --file (Join-Path $root 'agent\stutter-agent.jar') --manifest $manifest -C $out orbit
if ($LASTEXITCODE) { throw "jar failed" }
"built agent\stutter-agent.jar"
