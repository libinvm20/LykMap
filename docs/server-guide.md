# LykMap server guide

[Back to installation](../README.md#install-lykmap) · [Remote access](#open-the-map-from-another-device) · [Commands](#commands) · [Settings](#all-settings) · [Textures](#fix-missing-textures)

## Change a setting

LykMap creates `config/lykmap.properties` inside your Minecraft server folder the first time it starts.

1. Open the file in a text editor or your hosting panel’s file manager.
2. Edit the existing line for a setting. If it’s missing, add it on a new line. Keep only one copy of each setting. Lines starting with `#` are comments.
3. Save the file as UTF-8. Run `/lykmap reload` in game or `lykmap reload` in the server console. If the map is stopped, use `lykmap start` instead.

For example, change `title=Campfire SMP` to `title=Our Survival World` to rename your map.

## Choose what players can see

Everyone who can open the map can see explored terrain, buildings, spawn and custom markers. LykMap has no built-in sign-in page. Protect the map itself if those locations are private.

**To keep player locations private**, leave `showPlayers=false`. This hides the player list and coordinates for everyone. Turning off the **Players** layer in a browser only hides pins in that browser.

**To show names and live coordinates only**, set these five lines and reload. Review the whole group when upgrading because older files may already enable the other details.

```properties
showPlayers=true
showSkins=false
showHealth=false
showArmor=false
showHeldItem=false
```

Change an optional field to `true` to show skins, health, armor or the item in a player’s main hand. With skins enabled, each browser contacts `textures.minecraft.net`. Missing skins use a generated face. Spectators and invisible players are skipped. Check any third-party vanish mod separately before relying on it.

## Open the map from another device

The default address, `127.0.0.1`, means “this computer.” On your phone it points back to your phone. Use one of the options below to reach the Minecraft server.

### I use a Minecraft hosting panel

Ask your host whether it supports a private web address for a mod that serves HTTP on port `8100`. Ask which address and port the mod should listen on and how to restrict access to your group. The Minecraft game port and the map port are separate.

### I have SSH access and only need the map on my computer

Run this command **on your own computer**. Replace `USER`, `YOUR_VPS_HOST` and the SSH port `22` with the details you use to log in. If you changed LykMap’s port, change the second `8100` too.

```sh
ssh -N -L 8100:127.0.0.1:8100 -p 22 USER@YOUR_VPS_HOST
```

Keep the terminal open and visit [http://127.0.0.1:8100/](http://127.0.0.1:8100/). Press **Ctrl+C** in the terminal to close the connection.

### I want a link for friends or mobile devices

If you use Cloudflare Tunnel, give the map its own hostname, such as `map.example.com`.

1. Set up [Cloudflare Access](https://developers.cloudflare.com/cloudflare-one/access-controls/applications/http-apps/self-hosted-public-app/) for the **whole hostname** and allow only your intended viewers. This also protects the live player feed and map images.
2. Add a [published application route](https://developers.cloudflare.com/tunnel/get-started/) for that hostname. If the tunnel and Minecraft can reach each other on the same local address, point it to `http://127.0.0.1:8100`. Separate containers may need a private network address instead.
3. Set `publicUrl=https://map.example.com/` to your actual map address and reload LykMap. Keep passwords, tokens and private parameters out of this URL. All players can use `/lykmap url`.
4. Test the link in a signed-out browser. Confirm it asks for sign-in before you share it. Check that an allowed account can open the map.

`publicUrl` only changes the links LykMap gives to players. It does not open a port or control access. If you use another proxy, serve the map over HTTPS, restrict access to the origin, allow live updates on `/events` without buffering and avoid caching live responses.

## Commands

These examples use Minecraft chat. Drop the leading `/` in the server console. Any player can use `/lykmap url`. The rest require administrator permission.

| Command | What it does |
| --- | --- |
| `/lykmap url` | Shows the map address while the map is running. |
| `/lykmap status` | Shows whether the map is running, how much work remains and whether textures loaded. |
| `/lykmap render` | Refreshes chunks the server currently has in memory, usually near online players. A chunk is a 16 × 16 block area. |
| `/lykmap radiusrender 100` | Scans a 100-block radius around you in your current world. |
| `/lykmap radiusrender 53 765 24` | Scans around X 53, Z 765 in your current world, with a radius of 24 blocks. |
| `/lykmap radiusrender nether -64 80 100` | Scans around X −64, Z 80 in the Nether. Use `overworld`, `nether` or `end`. |
| `/lykmap cancelrender` | Ends the active radius scan. Work already queued can finish. |
| `/lykmap pause` | Pauses new terrain work. Saved images and enabled player updates remain available. |
| `/lykmap resume` | Resumes terrain work when server load allows. |
| `/lykmap reload` | Applies changes to settings, markers, textures and branding. |
| `/lykmap stop` | Turns off the map website and finishes queued work. Saved maps stay on disk. |
| `/lykmap start` | Starts the map website again. |

### Why did my scan skip some land?

A radius scan uses **X, Z, radius**, in that order. Leave out Y, which is height. The radius can be 1 to 2,048 blocks. Only one scan runs at a time. The scan includes whole chunks touching the circle, so the edges may extend slightly beyond it.

LykMap never generates new terrain or forces chunks to load. It skips missing, unfinished or older-format chunks. Visit older terrain in game so Minecraft can update it, then scan again. On Minecraft 26.4.1, scans can continue while the empty server pauses the world. If you paused the map with `/lykmap pause`, run `/lykmap resume`.

In `/lykmap status`, `checked` counts chunks examined. `live queued` and `saved` count work accepted from loaded and saved chunks. Images may finish writing later. Unchanged areas don’t need new files. Stopping the map or restarting the server ends a scan.

## Customize your map

### Add a marker

Add a line to `config/lykmap.properties` for each place. Use a different name after `marker.` for each marker. The values are the world, X, Z and the label people will see.

```properties
marker.market=overworld,120,-45,Market
marker.hub=nether,0,0,Portal hub
marker.gateway=end,20,-8,End gateway
```

Reload and open **Markers**. Select a place to center the map on it. World spawn is included automatically.

### Add a server logo and browser icon

Use square PNG files up to 2,048 pixels per side and 1 MiB each. Place them in the `config/lykmap/` folder and reload.

| File | Where it appears | If the file is missing |
| --- | --- | --- |
| `config/lykmap/logo.png` | Map header | Uses `server-icon.png` from the server folder, then the LykMap logo. |
| `config/lykmap/favicon.png` | Browser tab | Uses the map header logo. |

## Fix missing textures

First, open **Map layers**, turn on **Terrain detail** and zoom in. Then run `/lykmap status`.

**Round sugar cane, plank-colored chests or bright green jungle squares?** Stop the server, replace the old LykMap JAR with [0.6.5 or later](https://github.com/libinvm20/LykMap/releases/latest) and restart. Keep your saved map and `upgradeTiles=true`. Enable **Terrain detail** and zoom in on the affected area. Sugar cane should show separate stalks with the ground visible between them. You may briefly see a vine texture while LykMap reads the ground beneath it. The map can refresh with nobody online. If the ground still looks wrong, visit the area and run `/lykmap radiusrender 100`.

| Status | What to do |
| --- | --- |
| `textures loading` | Wait for the server to finish loading the pack. The simpler overview is available meanwhile. |
| `textures off` | For default textures, check `renderMode=server`, `pixelsPerBlock=16`, `texturePack=default` and `autoResourcePack=true`. Reload after editing. |
| `textures unavailable` | Check the server log. If the automatic download failed, follow the manual steps below. |
| `textures ready` | If an area still looks old, stand there and run `/lykmap radiusrender 100`. Check the scan progress and refresh the browser when it finishes. |

**Install the default pack manually.** Download the [Minecraft 26.4.1 template ZIP](https://mediafilez.forgecdn.net/files/10393/570/minecraft-default-resource-pack-template-original-26.4.1.zip). Put the original ZIP in `config/lykmap/` with its original filename, `minecraft-default-resource-pack-template-original-26.4.1.zip`. Leave `autoResourcePack=true` and `texturePack=default`, then reload. The server checks the file size and checksum.

**Use your own pack.** Put your Java resource pack in `config/lykmap/`, for example `config/lykmap/campfire.zip`. Set `texturePack=campfire.zip` and reload. Leave `autoResourcePack=true` to fill in missing files from the verified default pack. With `autoResourcePack=false`, LykMap uses only the named ZIP, so provide a complete pack. If the template cannot load, LykMap logs a warning and tries the named ZIP alone. You can switch packs without scanning the world again. See the [supported pack format](development.md#resource-packs).

The server sends finished map images to each browser. It uses one pack for everyone. Some blocks, particularly animated textures and special models, look different from the game.

## All settings

The table shows the defaults for a new installation. Existing files keep their values when you update.

| Setting | Default | When to change it |
| --- | --- | --- |
| `title` | `Campfire SMP` | Set the name shown on the map. |
| `bind` | `127.0.0.1` | Keep local access unless your host requires a different private address. |
| `port` | `8100` | Choose a free port if another service is using this one. Update your browser link and any tunnel too. |
| `publicUrl` | Empty | Set the shared map link after remote access works. |
| `autoStart` | `true` | Use `false` to start the map manually after the next server restart. |
| `showPlayers` | `false` | Share player names, dimensions and coordinates. |
| `showSkins` | `false` | Load player faces when locations are enabled. |
| `showHealth` | `false` | Show current and maximum health. |
| `showArmor` | `false` | Show armor points. |
| `showHeldItem` | `false` | Show the item in the player’s main hand. |
| `renderMode` | `server` | Use `overview` for a simpler map with one pixel per block. |
| `texturePack` | `default` | Choose a local ZIP by filename. |
| `autoResourcePack` | `true` | Allow automatic downloads and let a named pack inherit default textures. Set to `false` for a standalone named ZIP or an already cached default ZIP. |
| `pixelsPerBlock` | `16` | Choose 1, 2, 4, 8 or 16. A value of 1 turns off close-up detail. |
| `generateZoomLevels` | `true` | Use `false` to skip intermediate detail levels. |
| `biomeTint` | `true` | Adjust colors to the local biome. |
| `terrainShading` | `true` | Show slopes and shadows. |
| `ambientOcclusion` | `true` | Darken edges near raised ground. |
| `transparentWater` | `true` | Show the bottom through shallow water. |
| `upgradeTiles` | `true` | Refresh older mapped areas as viewers zoom in. |
| `maxTileCacheMB` | `2048` | Limit disk space for close-up images. A value of 0 clears these images and disables their disk cache. |
| `chunksPerTick` | `2` | Choose 1 to 8. Try 1 on a busy server. |
| `pauseAboveMspt` | `45` | Choose 10 to 50 milliseconds. At this average tick time, the map pauses terrain work until the server catches up. |

The world folder contains both `lykmap/tiles/` (explored terrain) and `lykmap/rendered/` (close-up images). The disk limit applies only to the second folder. Keep both when updating. If you need to go back to an older LykMap version, restore the matching map backup because older versions may not read newer map data.

[Back to the README](../README.md) · [Technical notes](development.md)
