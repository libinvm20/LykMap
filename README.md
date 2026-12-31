<h1 align="center">
  <img src="docs/images/lykmap.webp" width="100%" alt="LykMap">
</h1>

<p align="center">
  <strong>A live 2D map of your Minecraft server, right in your browser.</strong><br>
  Explore builds, follow friends and share a spot on the map. Players don’t need to install anything.
</p>

<p align="center">
  <code>Minecraft 26.4.1</code> &nbsp; <code>Fabric</code> &nbsp; <code>Java 25</code> &nbsp; <code>Server-side</code>
</p>

<p align="center">
  <a href="https://github.com/libinvm20/LykMap/releases/latest"><strong>Download&nbsp;LykMap</strong></a> ·
  <a href="#gallery">Gallery</a> ·
  <a href="#using-the-map">Player&nbsp;guide</a> ·
  <a href="#install-lykmap">Install</a> ·
  <a href="#update-lykmap">Update</a> ·
  <a href="docs/server-guide.md">Settings</a> ·
  <a href="#troubleshooting">Help</a>
</p>

## Gallery

Explore the Overworld, Nether and End. **Select any screenshot to enlarge it.**

<p align="center">
  <a href="docs/images/overview.webp?raw=true"><img src="docs/images/overview.webp" width="100%" alt="Overworld village with a bridge, spawn and portal markers, and a player list showing health and armor"></a>
</p>

<p align="center">
  <a href="docs/images/nether.webp?raw=true"><img src="docs/images/nether.webp" width="49%" alt="The Nether with a saved lava crossing and the world selection menu open"></a>
  <a href="docs/images/end.webp?raw=true"><img src="docs/images/end.webp" width="49%" alt="The End with its gateway, world border, chunk grid and map layer controls"></a>
</p>

These desktop views use the demo world and sample players. [Player locations are private by default](docs/server-guide.md#choose-what-players-can-see).

### On your phone

<p align="center">
  <a href="docs/images/forest.webp?raw=true"><img src="docs/images/forest.webp" width="32%" alt="Close-up of leaf litter, flowers and tree shadows in a Fabric test world"></a>
  <a href="docs/images/follow.webp?raw=true"><img src="docs/images/follow.webp" width="32%" alt="The mobile map following EmberFox along the shore in the demo world"></a>
  <a href="docs/images/crops.webp?raw=true"><img src="docs/images/crops.webp" width="32%" alt="Top-down view of a wheat field at different growth stages in a Fabric test world"></a>
</p>

The forest and wheat field come from a Fabric test server. The center view shows **Follow** mode with a demo player.

## Using the map

Type `/lykmap url` in Minecraft chat or ask the server owner for the map link. If the address starts with `127.0.0.1`, ask for the shared link. That address only opens on the machine running the server.

| I want to… | How |
| --- | --- |
| Look around | Drag or use the arrow keys to move. Pinch, scroll or press **+** and **−** to zoom. |
| Find spawn or a build | Press the **house** for spawn, or search **Markers** for a named place. |
| Switch worlds | Select the world name at the top. The clock and weather always show the Overworld. |
| Follow a friend | Tap **Players** to open the list, then the target beside their name. Drag the map to stop following. Player locations must be enabled. |
| Copy coordinates | Press **X / Z** to copy the center of the map. On a computer, right-click any block to copy its position. |
| Share a location | Center the spot and press the **link** icon. The link remembers the world, position and zoom level. |
| See the world border | Open **Map layers** and select **World border**. You can also turn on the 16-block **Chunk grid**. |

## Install LykMap

You need a **dedicated Minecraft Java 26.4.1 server** running **Java 25**. LykMap was tested with [Fabric Loader 0.20.1](https://fabricmc.net/use/server/) and [Fabric API 0.170.1+26.4.1](https://modrinth.com/mod/fabric-api).

1. Stop the Minecraft server and back up your world.
2. Open the [latest release](https://github.com/libinvm20/LykMap/releases/latest). Under **Assets**, download the file ending in **`.jar`**, for example `lykmap-0.6.5.jar`. Skip the checksum and source code files.
3. Put the LykMap JAR and the matching Fabric API JAR in the server’s `mods/` folder. Keep one copy of each.
4. Start the server. In the **server console**, type `lykmap status`. Look for `live`. The first texture download may take a little longer.
5. Join the game and walk around. LykMap draws the areas you visit.

### Open the map

- **Playing on the server computer?** Open [http://127.0.0.1:8100/](http://127.0.0.1:8100/) in your browser.
- **Using a hosting panel, VPS or another device?** Follow the [remote access guide](docs/server-guide.md#open-the-map-from-another-device). LykMap starts in local-only mode.

> [!IMPORTANT]
> LykMap has no built-in login. Anyone who can open the map can see builds, markers and any player details you enable. New installs hide player locations. [Check privacy before sharing](docs/server-guide.md#choose-what-players-can-see).

### Show a base you built before installing LykMap

Any player can use `/lykmap url`. All other LykMap commands require admin permission.

Stand near your base and type this in **Minecraft chat** to draw explored land within 100 blocks.

```text
/lykmap radiusrender 100
```

Or use the **server console**. Leave off the slash and give a location. This example scans around X 53, Z 765 in the Overworld.

```text
lykmap radiusrender overworld 53 765 100
```

Use `/lykmap status` in chat to check progress. Unexplored land stays blank until someone visits it. [All commands and examples](docs/server-guide.md#commands)

### Change the map name

Open `config/lykmap.properties` in your server folder. Change `title=Campfire SMP` to your server name, for example `title=Our Survival World`. Save the file and run `lykmap reload` in the console. [More settings](docs/server-guide.md#all-settings)

## Update LykMap

1. Stop the server and back up the world. Replace the old LykMap JAR in `mods/` with the [latest JAR](https://github.com/libinvm20/LykMap/releases/latest).
2. Keep `config/lykmap.properties` and your saved map. Older settings still apply, so check `showPlayers` before restarting.
3. Start the server and refresh the browser. With `upgradeTiles=true`, zooming in refreshes older areas automatically.

## Troubleshooting

| Problem | Try this |
| --- | --- |
| The page won’t open | Run `lykmap status` in the console. If it says `stopped`, run `lykmap start`. For a hosted server, [check remote access](docs/server-guide.md#open-the-map-from-another-device). |
| The map is blank | Join the correct world, stand near a build and run `/lykmap radiusrender 100`. Select the same dimension on the map. |
| Sugar cane looks round, chests look like planks or blocks look flat | Open **Map layers → Terrain detail** and zoom in. Check for `textures ready` with `/lykmap status`. [Fix missing textures](docs/server-guide.md#fix-missing-textures) |
| The player list is empty | Locations are hidden by default. [Choose what to share](docs/server-guide.md#choose-what-players-can-see). |
| Rendering stopped | If the status is `paused`, run `/lykmap resume`. If it’s `throttled`, rendering resumes as the server catches up. |

[Add markers or a logo](docs/server-guide.md#customize-your-map) · [All settings](docs/server-guide.md#all-settings) · [Build and technical notes](docs/development.md)

---

<p align="center">
  <img src="src/main/resources/web/logo.svg" width="36" alt=""><br>
  Made by <strong>LykCloud</strong> for <strong>Campfire SMP</strong><br>
  <a href="https://github.com/libinvm20/LykMap/releases">All releases</a> ·
  <a href="https://github.com/libinvm20/LykMap/issues">Report a problem</a> ·
  <a href="#gallery">Back to gallery</a>
</p>
