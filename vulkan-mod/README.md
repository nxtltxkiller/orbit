# Orbit Vulkan

A Fabric mod that makes [VulkanMod](https://github.com/xCollateral/VulkanMod) 0.6.8 (Minecraft 1.21.11) faster and steadier.
It works on top of the unchanged VulkanMod; VulkanMod itself is by xCollateral. Licence: LGPL-3.0-only, like VulkanMod (`LICENSE`).

- The game draws into pictures of its own and never waits for the window (`Screen.java`, `Hand.java`).
- Compiled shaders and pipelines are kept between starts (`ShaderCache.java`, `PipeCache.java`).
- Chunk visibility is worked out when the camera leaves an 8-block cube, not on every step (`GraphMixin.java`).
- Under 400 FPS the last frame is turned to where the mouse points now until the next one is ready (`Warp.java`).
- Fixes a crash when a server moves you while the window is minimised, and the freeze of every screenshot.

Build: `bash build.sh` (JDK 21; takes VulkanMod, Gnetum, Ixeris and the game from an Orbit installation).
Switches: `-Dorbit.vk=off`, `-Dorbit.vk.warp=off`, `-Dorbit.vk.display=off`.
