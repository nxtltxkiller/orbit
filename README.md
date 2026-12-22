# Orbit

A Minecraft 1.21.11 launcher and client for Fabric, built for low stutter and high FPS, with no Overwolf.

- **Launcher** (Electron, `src/` + `ui/`):
  - Microsoft or offline sign-in.
  - OpenGL (Sodium) or Vulkan (VulkanMod).
  - Auto-optimize, a Modrinth browser, skins and capes, Ranked, and a playtime card.
- **Native launcher** (Rust, `native/`): the same launcher without Electron; what the download contains.
- **Orbit Vulkan** (Java, `vulkan-mod/`, LGPL-3.0): makes VulkanMod faster. Loaded when the renderer is Vulkan.
- **In-game agent** (Java, `agent/`): a Java agent that changes the game at load time (ASM), no Fabric mod needed. It adds:
  - the Orbit main menu, with a player you can grab and throw
  - a join animation and loading card
  - the HUD editor, waypoints, modules, cosmetics and emotes
  - a stutter meter

Downloads: [orbit-releases](https://github.com/nxtltxkiller/orbit-releases/releases).

## Build

| Task | Command |
| --- | --- |
| Build the agent (JDK 21+) | `powershell -File scripts/build-agent.ps1` |
| Install locally | `powershell -File scripts/package.ps1` |
| Test a launch without the UI | `node scripts/test-launch.js opengl 60 "<world>"` |
| Self-checks | `node src/relay.js`, `node src/ranked.js`, `node src/admin.js` |

Mojang's art is not in this repo: the title panorama, the block textures in `ui/blocks/` and `ui/steve.png`. Copy them from your own 1.21.11 client jar:
- `assets/minecraft/textures/gui/title/background/panorama_*.png` goes to `ui/pano/`
- block textures go to `ui/blocks/`

## Relay

Live emotes, cosmetics, ranked SR and playtime travel over a public ntfy.sh topic.

Every message is signed with a per-install Ed25519 key (`~/.orbit/relay-key`). Readers pin the first key they see for each player, in `~/.orbit/relay-pins`. Relay messages carry nothing beyond your player UUID, name, SR and minutes played.

Owner-only features (rare capes, staff roles) are signed with a key that is not in this repo.

## License

MIT. Minecraft is a trademark of Mojang; Orbit is not affiliated with Mojang or Microsoft.
