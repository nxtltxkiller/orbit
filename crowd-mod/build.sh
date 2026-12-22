#!/bin/bash
# Builds orbit-crowd.jar with plain javac against the installed game (names are already the game's own).
cd "$(dirname "$0")"; J="/c/Program Files/Eclipse Adoptium/jdk-21.0.12.101-hotspot/bin"; L="$(cygpath -u "$APPDATA")/.minecraft/libraries"
T=build; rm -rf $T; mkdir -p $T/lib $T/cls
f() { find "$L" -name "$1" 2>/dev/null | sort | tail -1; }
for n in 'lwjgl-3.3.3.jar' 'joml-*.jar' 'fastutil-8*.jar' 'sponge-mixin-*.jar' 'brigadier-*.jar'; do cp "$(f "$n")" $T/lib/ || exit 1; done
cp "$HOME/.orbit/instance/.fabric/remappedJars/minecraft-1.21.11-0.20.1/client-intermediary.jar" $T/lib/ || exit 1
"$J/javac.exe" --release 21 -proc:none -cp "$T/lib/*" -d $T/cls $(find src -name "*.java") || exit 1
"$J/java.exe" -cp "$T/cls;$T/lib/*" orbit.crowd.Boxes || exit 1
cp res/* $T/cls/; cp LICENSE $T/cls/LICENSE_orbit_crowd; "$J/jar.exe" --create --file orbit-crowd.jar -C $T/cls . && cp orbit-crowd.jar ../agent/ && echo "built orbit-crowd.jar"   # the launcher loads it from beside its agent
