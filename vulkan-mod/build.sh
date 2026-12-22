#!/bin/bash
# Builds orbit-vulkan.jar with plain javac against the installed VulkanMod (names are already the game's own).
cd "$(dirname "$0")"; J="/c/Program Files/Eclipse Adoptium/jdk-21.0.12.101-hotspot/bin"; L="$(cygpath -u "$APPDATA")/.minecraft/libraries"; V=$(ls "$HOME/.orbit/instance/mods/"VulkanMod-*.jar* | head -1)
T=build; rm -rf $T; mkdir -p $T/lib $T/cls; unzip -qoj "$V" "META-INF/jars/lwjgl-vulkan-3.3.3.jar" -d $T/lib
f() { find "$L" -name "$1" 2>/dev/null | sort | tail -1; }
cp "$V" $T/lib/vulkanmod.jar
for n in 'lwjgl-3.3.3.jar' 'lwjgl-glfw-3.3.3.jar' 'joml-*.jar' 'fastutil-8*.jar' 'sponge-mixin-*.jar'; do cp "$(f "$n")" $T/lib/ || exit 1; done
cp "$HOME/.orbit/instance/.fabric/remappedJars/minecraft-1.21.11-0.20.1/client-intermediary.jar" $T/lib/ && cp "$HOME/.orbit/instance/mods/"Gnetum*.jar* $T/lib/gnetum.jar && cp "$HOME/.orbit/instance/mods/"Ixeris*.jar* $T/lib/ixeris.jar || exit 1
CP="$T/lib/*"
"$J/javac.exe" --release 21 -proc:none -cp "$CP" -d $T/cls $(find src -name "*.java") || exit 1
cp res/* $T/cls/; cp LICENSE $T/cls/LICENSE_orbit_vulkan; "$J/jar.exe" --create --file orbit-vulkan.jar -C $T/cls . && cp orbit-vulkan.jar ../agent/ && echo "built orbit-vulkan.jar"   # the launcher loads it from beside its agent
