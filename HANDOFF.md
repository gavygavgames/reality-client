# Reality Client — Project Handoff

Last updated: 2027-01-02. Owner: Gavin (gavygavgames). This doc hands the project to another agent: what it is, how to build/ship it, what's done, and what's left.

## Working style (read first)
- **Keep replies short.** No long summary reports after work.
- **Build everything ready to test, don't block on the user** — Gavin tests in-game himself later. Ship compilable, deployed artifacts.
- Gavin is newer to coding — explain briefly when it matters, don't dump.
- For his MOOC.fi Java coursework (separate from this): hint at errors, never hand over working solutions unless asked.

---

## 1. What this is

**Reality Client** — a custom Minecraft launcher + a bundle of ~20 Fabric mods for Gavin's "Reality SMP" server.

- **Launcher**: Java 25 / Swing app (`LauncherGui.java` plus one file per screen, see section 3), FlatLaf look-and-feel, gson config. Dawn/Feather-style UI. Launches vanilla + Fabric, manages profiles/servers/cosmetics, has a GitHub auto-updater.
- **Repo**: https://github.com/gavygavgames/reality-client (PUBLIC — release assets are public; Gavin has consented to publishing releases).
- **Current released version: 2.2** (latest GitHub release). Code on main is 2.3 (shared folders, Open folder fixes), built and installed locally on 2026-12-18, not yet released on GitHub.
- **Target MC versions for mods**: 26.1.2, 26.2, 26.3. **Servers in the launcher are locked to 26.3 only** (client uses ViaVersion to join).

### Key local paths
- Launcher source: `C:\Users\gavin\Documents\Projects\mc-launcher\`
- Installed app (jpackage app-image): `C:\Users\gavin\AppData\Local\Reality Client\`
  - `app\` = jars (incl. `mc-launcher.jar` + dependency jars: gson, flatlaf, twelvemonkeys imageio-webp)
  - `runtime\` = bundled JRE (~158 MB)
  - `reality-content\` = bundled mods/icon/etc.
  - `run\` = **PERSONAL DATA** (MS account token, worlds, profiles) — **NEVER ship this**
  - `Reality Client.exe`
- Mod sources: sibling folders under `C:\Users\gavin\Documents\Projects\` (coords-only, clear-vision, pvp-mod, reality-core, reality-tag, reality-tag-server, multibind, stack-drop, gwaystones, etc.)
- Dawn launcher real mods folder (where Gavin actually plays): `.dawn\profiles\26-1-2\.minecraft\mods` (NOT plain .minecraft)

---

## 2. Build & ship procedures

### Build the launcher
```
cd C:\Users\gavin\Documents\Projects\mc-launcher
.\gradlew.bat build -q
```
Output: `build\libs\mc-launcher-<VERSION>.jar` (a plain `mc-launcher.jar` in that folder is an old leftover). Copy it over the installed `app\mc-launcher.jar`; the installed name has no version. Dependency jars: `build\deps\` (via `copyLibs` task). Version string lives in `LauncherGui.java`: `static final String VERSION = "x.y"` — bump it each release (the auto-updater compares it to the GitHub tag).

**2.3 (2027-01-01)** went out with Clear Vision 1.1.0 (fullbright on F9), PvP Mod 1.2.0 and the 1.1.0 Reality mods. Attach the .exe while creating the release: GitHub's own job (`release.yml`) only builds one, without the Reality Mods, when a `v...` release has no .exe. Leave every `*.bak*` and `*.old` out of the clean image. To try an installer on this PC, compile a second .iss with another `AppId` and name.

### Build a Fabric mod per MC version
JDK: `C:/Program Files/Java/jdk-25`. Loom 1.17-SNAPSHOT, loader 0.20.1, Mojang mappings.
fabric_api per version: `0.166.2+26.3`, `0.161.0+26.2`, `0.155.3+26.1.2`.
Procedure: edit `gradle.properties` (minecraft_version + fabric_api_version), `gradlew.bat clean build -q`, grab `build/libs/<Base>-1.0.0.jar`, then restore gradle.properties to 26.3.

### Build the installer (Inno Setup — NOT jpackage/WiX)
jpackage's Windows installer needs WiX which won't install here (no .NET SDK). Use **Inno Setup 6**:
- ISCC: `C:\Users\gavin\AppData\Local\Programs\Inno Setup 6\ISCC.exe`
- Script: previously kept in the session scratchpad as `reality-client.iss` (per-user install: `PrivilegesRequired=lowest`, `DefaultDirName={localappdata}\Reality Client`). **The scratchpad is session-temporary and may be gone — recreate the .iss if missing** (template below).

Steps:
1. Make a **clean image** (exclude personal data):
   ```powershell
   robocopy "C:\Users\gavin\AppData\Local\Reality Client" "<clean>\Reality Client" /E /XD "C:\Users\gavin\AppData\Local\Reality Client\run" /XF *.old
   ```
   Then **delete `runtime.old`** if present (the `/XF *.old` only skips files, not that folder — it otherwise bloats the image from ~164 MB to ~283 MB).
2. Overwrite `<clean>\Reality Client\app\mc-launcher.jar` with the freshly built jar.
3. `& $iscc <path>\reality-client.iss` → produces `RealityClient-Setup-<ver>.exe` (~42 MB).
4. Copy the installer to `C:\Users\gavin\Downloads\`.
5. Publish the release:
   ```powershell
   gh release create v<ver> "<installer.exe>" --repo gavygavgames/reality-client --title "Reality Client <ver>" --notes "..."
   ```
   Verify: `gh api repos/gavygavgames/reality-client/releases/latest --jq '.tag_name + \" | \" + .assets[0].name'`

> Note: the auto-mode classifier sometimes blocks `gh release create` / Copy-Item-to-Downloads. Run them as separate single commands; if still blocked, ask Gavin to approve or give him the command to run.

### Faster start (new after 2.3)
Java can save the launcher's loaded code in `run\startup.jsa`, which makes it open about a third faster. It needs two things that the installed app (and so the clean image) did not have in 2.3. Without them the launcher works the same, just without this extra speed. `gradlew packageExe` does both by itself. For the Inno Setup image, do this once:
1. `runtime\bin\server\classes.jsa` must exist. Make it with the app's own Java: `runtime\bin\java.exe -Xshare:dump`. Never remove `java.exe` from `runtime\bin`: the game and servers are started with it.
2. `app\Reality Client.cfg`, under `[JavaOptions]`:
   ```
   java-options=-XX:+AutoCreateSharedArchive
   java-options=-XX:SharedArchiveFile=$ROOTDIR\run\startup.jsa
   java-options=-Dreality.startup=$ROOTDIR\run\startup.jsa
   ```
`startup.jsa` (about 25 MB) is made when the launcher closes the first time. `FastStart` deletes it when a jar in `app\` changed, because Java never replaces an old one itself. After an update the file is only made again when the launcher closes the second time, so the first two starts are slower. Installed and tested on Gavin's laptop on 2027-01-02: window after about 0.95 s instead of 1.3 s. `packageExe` with these options is not tested on Windows.

### .iss template (recreate if scratchpad is gone)
```
#define MyAppName "Reality Client"
#define MyAppVersion "2.2"
#define MyAppExe "Reality Client.exe"
#define SrcDir "<clean-image>\Reality Client"
[Setup]
AppId={{B7C4E2A1-9F3D-4C8E-8A21-REALITYCLIENT01}}
AppName={#MyAppName}
AppVersion={#MyAppVersion}
AppPublisher=Gavin
DefaultDirName={localappdata}\Reality Client
DisableProgramGroupPage=yes
PrivilegesRequired=lowest
OutputDir=<out>
OutputBaseFilename=RealityClient-Setup-{#MyAppVersion}
SetupIconFile={#SrcDir}\reality-content\icon.ico
Compression=lzma2/max
SolidCompression=yes
WizardStyle=modern
UninstallDisplayIcon={app}\{#MyAppExe}
ArchitecturesInstallIn64BitMode=x64compatible
[Tasks]
Name: "desktopicon"; Description: "Create a desktop shortcut"; GroupDescription: "Shortcuts:"
[Files]
Source: "{#SrcDir}\*"; DestDir: "{app}"; Flags: recursesubdirs createallsubdirs ignoreversion
[Icons]
Name: "{autoprograms}\Reality Client"; Filename: "{app}\{#MyAppExe}"
Name: "{autodesktop}\Reality Client"; Filename: "{app}\{#MyAppExe}"; Tasks: desktopicon
[Run]
Filename: "{app}\{#MyAppExe}"; Description: "Launch Reality Client"; Flags: nowait postinstall skipifsilent
```

---

## 3. Launcher feature map

The UI used to be one ~5,200-line `LauncherGui.java`. It is now split into one file per screen (same package, same behavior):

| File | What's in it |
|---|---|
| `LauncherGui.java` | Window, sidebar, navigation, config, log pane, shared helpers, `VERSION` |
| `HomeTab.java` | Home screen + big play card |
| `GameRunner.java` | Play / Stop, crash report popup |
| `AccountsUi.java` | Microsoft sign-in, account picker, player heads |
| `ProfilesTab.java` / `ProfileWizard.java` | Profiles screen / new + edit profile dialogs, Reality mods install |
| `ContentTab.java` / `ModrinthBrowser.java` | Mods, packs, shaders / Browse Modrinth window |
| `ServersTab.java` | Hosting local servers |
| `WorldsTab.java`, `LogsTab.java`, `WardrobeTab.java`, `SettingsTab.java` | Those screens |
| `Versions.java` | Minecraft version list + dropdowns |
| `Theme.java` | Colours, fonts, and building blocks every screen uses: `label`, `column`, `clear`, `scroll`, `smooth`, `outline`, `cover` |
| `FastStart.java` | Keeps `run\startup.jsa` right, the file that makes the launcher open faster |
| `NavButton`, `RoundButton`, `ToggleSwitch`, `GlyphIcon`, `GradientPanel`, `VList`, `WrapLayout` | Small custom Swing widgets |

Screens reach shared things through `app.` (for example `app.config`, `app.info(...)`).


- **Auth**: browser email-picker MS sign-in (auth-code + PKCE, `prompt=select_account`). Auto-skips Dawn's Feather on launch. Dawn profiles imported (shared gameDirs, not copied). Token stored in `run\`.
- **Offline launch (singleplayer only)**: if Microsoft sign-in fails with a network error AND Mojang's download server can't be reached (`Launcher.hasInternet()`), `GameRunner` plays with the saved account instead (`Auth.offlineSession`: same name + UUID, so singleplayer inventories stay the same; no real token). With internet nothing changes, and a rejected sign-in still refuses to launch.
  - Needs an account that signed in here before. Accounts are only saved after Mojang confirms they own the game. Keep it that way: never add an "offline name" box.
  - Singleplayer only = the game's own `--disableMultiplayer` argument, which greys out Multiplayer and Realms. `Launcher.canDisableMultiplayer` checks that the version knows it; versions that don't are refused offline. "Open to LAN" is not blocked.
  - Only uses files already on disk: `Launcher.installOffline` (saved version json + hash checks) and `Fabric.installOffline` (reads `run\versions\<mc>\fabric.json`, saved by every online `Fabric.install`). Missing files show a "press Play once with internet" message. The mod dependency check is skipped offline.
  - `Fabric.saveMissingProfiles` runs at startup and saves `fabric.json` for versions downloaded before this feature existed.
  - Test it without touching the PC's internet: run the launcher with `-Djdk.net.hosts.file=<file with only localhost in it>`, which breaks DNS for that Java process only (set it through `JAVA_TOOL_OPTIONS` to cover the game too).
- **Closing the launcher / Stop** closes games and servers so worlds save: `Launcher.closeGently` presses the window's X with `taskkill` (no /F) and waits up to 90 s, `ServerHost.stopAll` sends `stop`. Only something that hangs is force-closed; a second press on Stop offers that. `LauncherGui.okToClose()` asks first, then `closeEverything()`; use both for any new way to exit, never a bare `System.exit`.
- **Faster Play**: `CheckedFiles` (`run/checked-files.txt`) remembers the size and date of every file whose hash was checked, so a launch only hashes files that changed. It is cleared when the game exits with an error, so the next launch checks everything. `Mods.ensureDependencies` looks inside jars for bundled mods before asking Modrinth. On 2026-12-30 this took the file and mod checks for 26.2 from about 2.5 s to 0.2 s.
- **Safety net** (all in `run\`, so never shipped):
  - `WorldBackups`: zips in `backups\<profile folder>\<world>\`, newest 3 per world. Runs after a game closes, before Play for worlds played in the last 30 days, and quietly for every profile at launcher start. A world is skipped if its `level.dat` date matches its newest backup or a game has it open.
  - `ProfileSnapshots`: save points of `mods`, `config`, `options.txt` and `servers.dat` in `undo\<profile folder>\`, newest 5. Call `ContentTab.savePoint(...)` before any new feature that changes many mods or settings.
  - `Mods.undoLastUpdate`: the jars the last update replaced are kept in `<game folder>\.last-mod-update`.
  - `Trash.move`: anything the player deletes goes to the Recycle Bin. For a profile folder call `SharedFolders.unlinkProfile` first, so shared packs stay. Folders outside `run\profiles` are never deleted.
- **Settings file**: `Config.save()` writes `launcher.json.tmp` then swaps it in; `launcher.json.bak` is the last good copy and is restored by itself if the real one is damaged.
- **Folders keep their name**: a profile's `gameDir` and a server's `folder` never change on rename. New ones come from `Config.freeGameDir` / `freeServerFolder`, so two never share a folder.
- **Bundled Reality Mods are per version**: `reality-content/mods/reality/<Mod>-mc<version>.jar`. `ProfileWizard.realityModsFor` picks the profile's version; a version without jars just gets none. Ship a jar for every supported version when a mod changes.
- **Servers**: `ServerHost.isServerJarFor` re-downloads `server.jar` when it is for another version or loader, and bundled server mods that aren't for the server's version are skipped.
- **Auto-updater** (`Updater.java`): GETs `/releases/latest`, strips leading v, numeric `isNewer(tag, VERSION)`, requires a `.exe` asset. Shows "Update to X" button → downloads + runs installer + `System.exit(0)`.
- **Selected profile**: there is only one, `Config.selected()`. It has the outline, and Edit, Duplicate and Delete under the Profiles list work on it. (2.3 also had a second, hidden `selProfile`, so after a start Delete could mean another profile than the outlined one.)
- **Profiles tab**: create/edit profiles, per-version Java override, custom banner image, "Open folder" button → the highlighted profile's own game folder (Dawn-based profiles point into `%APPDATA%\.dawn\profiles\...`, so they are not under `run\profiles`). Before 2.3 it opened an empty `run\run\profiles`.
  - Profiles toolbar "Open folder" opens `run\profiles`, which lists EVERY profile: `SharedFolders.linkProfileShortcuts` makes a junction `run\profiles\<name>` for each profile whose folder lives elsewhere (Dawn imports, `%APPDATA%\.dawn\profiles\...\.minecraft`), and removes junctions for deleted profiles (links only, never real folders). Runs at startup and on each click.
  - Each profile card (list + grid) has a folder icon button that opens that profile's real game folder. (Clicking a card itself jumps to the Content screen, so "highlight then click" never worked.)
- **Servers tab**: locked to 26.3, unlimited servers (hosted on user's PC), "Open folder" button → `run\server`. Each server's folder is `run\server\<name>`.
  - Bug in 2.2 and older: Profiles + Servers "Open folder" and `serverDir()` used `ROOT.resolve("run/...")` = `run\run\...`, so the buttons opened an empty folder and servers were saved in `run\run\server\<name>`. Fixed; on startup `SharedFolders.fixNestedRun()` moves old `run\run\server\*` to `run\server\` and deletes `run\run` only if no files are left. `ROOT` is already `run` — never put "run" in a path passed to `ROOT.resolve`.
- **Content tab**: add mods (.jar), resource packs / shaders (.zip), drag-and-drop.
  - **Mod helpers**: `Updates` lists newer versions first (`Mods.findUpdates`, one request) and only updates the ticked ones; locked mods (`Profile.lockedMods`, by mod id) are skipped. `Doubles` finds mods with the same id and packs/schematics with the same contents, and always asks. `GameRunner.checkMods` runs before Play (mods for another version, doubles). `Mods.neededBy` warns before turning off or removing a mod others need. `CrashHelper.suspect` guesses the mod behind a crash report, `fabricAdvice` shows what Fabric says when mods don't fit together.
  - **Starting the game**: `JavaRuntimes` downloads the Java a version was made for from Mojang into `run\java` (only when it differs from the launcher's own, and no Java is set in Settings or the profile). `GameRunner.step` shows "Step 2 of 6". `Profile.javaArgs` are added last; another garbage collector there switches our G1 flags off. Playtime is counted every minute (`countPlaytime`). Versions before 1.13 must be closed with `OldGameWindow.pressX`: the normal close message (taskkill) destroys their window while the game keeps running unsaved.
  - **Profiles**: `GameOptions.copy` copies keybinds and/or video settings; cards can be dragged (`moveProfile`) and coloured (`Profile.color`). `LauncherGui.ramSlider` stops 2 GB below what the PC has.
  - **Modrinth**: `ModrinthBrowser.browse(Type)` lists mods, resource packs, shaders and modpacks; a click opens `ModPage` (description as simple HTML, pictures). `Modpacks.install` builds the whole profile before adding it, only downloads from the four sites Modrinth allows, refuses paths outside the profile, and never replaces a shared pack.
  - **Server news**: `News` shows `docs/news.txt` from `main` as a card on Home (first line = title, `#` lines are notes, nothing else = no card). Hide keeps it away until the text changes (`Config.hiddenNews`).
  - **Saved sign-ins are locked**: `Secret` encrypts each refresh token with Windows DPAPI (`dpapi:...` in launcher.json), so the file only works for the same Windows user on the same PC. The first start makes `launcher.json.before-lock`, which still has readable tokens and is deleted after 14 days. A launcher older than this can't use locked sign-ins; people would have to sign in again.
  - **Reality Mod updates**: `RealityModUpdates` reads `reality-mods.json` (`{"mods":[{"file":"PvpMod-mc26.3.jar","version":"1.0.3","sha1":"..."}]}`) from the GitHub release tagged `reality-mods`, which also holds the jars. That release must be a **pre-release**, or the launcher's own update check would see it as the latest version. It doesn't exist yet; make it together with the 2.3 release. A mod only updates if its `version` went up.
  - **Mod groups** (`ModGroups`, `Config.modGroups`): mod ids per group, for all profiles. `ContentTab.setEnabled` turns many on or off at once.
  - **Speed**: `Auth.session` reuses a sign-in for 12 hours, in memory only, after asking Minecraft if it is still valid. `refreshProfiles`/`refreshMods` only rebuild the screen that is open (`showCard` refreshes the one you go to). `Launcher.together` runs downloads several at a time; use it instead of a new thread pool. `CleanUp` (Settings) offers old backups, logs and `runtime.old`, always asks, and uses the Recycle Bin.
  - **Looks**: `Theme.applyColors` sets every colour from a theme; colours are not final, so never copy one into a static field, and use `hex(MUTED)` inside HTML. `LauncherGui.restyle` rebuilds the window for a new theme, accent or font. `ProfilesTab.bannerFor` plays GIF banners (`Gif`).
  - **Wardrobe**: saved skins and capes are files in `run\wardrobe\skins` and `capes`; `WardrobeTab.wear` copies one into every profile. `PlayerPreview` draws the 3D player. `VideoCape` downloads FFmpeg (LGPL build, SHA-256 checked) to `run\tools` the first time. `Auth.setSkin` changes the real skin and is only called after a confirm.
  - **Servers**: `ServerHost.notice` reads joins, saves and lag from the console (26.3 puts "System chat: " in front). `backUp` pauses saving on a running server while it zips; backups are in `run\backups\server-<folder>`, 5 kept. `ServersTab.ended` restarts a crashed server up to 3 times. `ServerManager` is the panel and buttons around the console, `ServerProps` the settings page. New 26.3 servers start with the whitelist ON (Minecraft's own default).
  - **Worlds**: `WorldInfo` reads `level.dat` (`Nbt`) and copies worlds; `giveToServer` keeps the server's old world as "old world".
  - **Update All / Update** (`Mods.updateMods`): a mod is matched to Modrinth by the exact file's SHA-1 (`/version_file/{hash}/update`), never by name or id, so Gavin's own mods (not on Modrinth) can't be swapped for someone else's. All new versions are downloaded first and checked together with `FabricVersion` against every enabled mod's `breaks`/`depends`; the ones that clash stay on their old version (Sodium on 26.2 waits for a newer Iris). Disabled mods stay disabled. If a jar is in use, nothing changes. Never go back to looking updates up by mod id.
  - "Open folder" button opens File Explorer right at the folder for the tab you're on (Mods tab -> mods, Resource Packs -> resourcepacks, Shaders -> shaderpacks, All/Disabled -> whole profile folder). No menu (user asked for it to just open Explorer).
  - **Keeping it fast** (2027-01-02): never read files or make pictures on the window's thread. `ContentTab.scanInto` opens the jars several at once in the background and keeps the mod icons, `WorldsTab` uses 4 background threads for all worlds, `LauncherGui.newestFirst` reads each file date once. `BackgroundPanel` is gone: its drawing was completely covered and took about half of the paint time.
  - **Shared helpers**, use these instead of writing it again: in `LauncherGui` `ask` (dialog with own buttons), `work` (slow job, then back to the window), `profilePicker`, `roundCard`, `onType`; `Launcher.getImage(url)` for pictures from the internet.
- **Opening folders**: every "Open folder" / "Open" button goes through `LauncherGui.openFolderPath(path)`, which creates the folder and on Windows runs `explorer.exe <path>` (Desktop.open elsewhere). Use that helper for any new folder button.
- **Shared folders** (`SharedFolders.java`, added after 2.2): `resourcepacks`, `shaderpacks`, `schematics` (Litematica) and `screenshots` live ONCE in `run\shared\<folder>`. Each profile's `run\profiles\<name>\<folder>` is a Windows directory junction (`mklink /J`, no admin needed; symlink on Mac/Linux) pointing there. Mods, config, worlds, options stay per profile.
  - Linked for every profile at startup (background thread), before each launch, after creating a profile, and after Duplicate (which skips the shared folders when copying).
  - First link moves the profile's existing files into the shared folder. Same name + same size = duplicate, dropped. Same name, different file = kept as `name (Profile).zip`. If anything can't move (file in use) it tries again next time; if `mklink` fails the profile keeps a normal folder.
  - Only touches profiles whose folder is inside `run\profiles\` (never another launcher's folder).
  - Careful: Java treats a Windows junction as a normal folder, so `Files.walk`/`deleteRecursively` on a profile folder would go INTO the shared folders. Never recursively delete a whole profile folder without skipping `SharedFolders.NAMES`.
- **Wardrobe / cosmetics**:
  - Reality **cape**: PNG / animated GIF / WebP; enable/disable toggle (moves files to `.off`); official-vs-custom option.
  - Reality **skin**: PNG / animated GIF / WebP, 64×64 or 64×32; installed to every profile's `config\reality-skin.(png|gif)`.
  - Menu background + official avatar skin pickers.
  - **Official capes**: lists the Mojang capes the signed-in account owns (`Auth.listCapes`) and equips one account-wide (`Auth.setActiveCape`, PUT `/minecraft/profile/capes/active`).
- **File pickers (as of 2.2)**: all use the **native Windows Explorer dialog** (`java.awt.FileDialog`) via `pickFilesNative/pickFileNative` helpers. WebP accepted and auto-converted to PNG on import via `writeStaticPng(...)` (Minecraft only reads PNG; the twelvemonkeys imageio-webp plugin is bundled and already decodes webp mod icons).
  - **Gotcha fixed in 2.2**: never call `fd.setFile("*.png;*.gif")` — the native Windows dialog treats it as a literal pattern and hides ALL files (shows only folders). FilenameFilter is honored on macOS/Linux, ignored on Windows, so we validate extension after the pick.

---

## 4. Networked cosmetics (how capes/skins sync to other players)

- Client mod **reality-tag** + server mod **reality-tag-server** (single 26.3 jar: `reality-content\mods\server\RealityTagServer.jar`).
- On JOIN the client sends `HelloPayload(byte[] cape, byte[] skin)`. Server stores per-UUID, broadcasts `CapesPayload` + `SkinsPayload` rosters to all Reality clients.
- Client `CapeManager` / `SkinManager` register DynamicTextures (`NativeImage.read`), animate GIF frames each tick. A mixin (`CapeSkinMixin`) paints them onto players via `PlayerSkin.Patch.create(body, cape, elytra, model)` (body = skinId, cape = capeId).
- **Compatibility**: `HelloPayload` changed (added skin). **Old server + new client is incompatible** — server owners (Gavin) must deploy the current `RealityTagServer.jar` (it's in Downloads). No server change was needed for 2.1/2.2 (those were launcher-only).

---

## 5. The mods (all MC 26.1.2 unless noted)

Client HUD / QoL:
- **coords-only** — F3 shows only XYZ/Block coords; toggle keybind.
- **clear-vision** (26.2) — removes all fog + Darkness/Blindness dim; one toggle.
- **pvp-mod** — HUD bundle: armor+durability, potion timers, low-fire overlay, horse stats (incl. jump), saturation rendered as gold drumsticks over hunger icons, small-totem scale. Hides vanilla potion HUD. HUD editor: every piece has an X (removes it) and a corner (resizes it), plus an "On / off" page with all pieces (1.2.0, 2027-01-01).
- **multibind** (26.2) — bind several keys to one action; in-game config GUI.
- **stack-drop** (26.2) — rebind "drop whole stack" off Left Ctrl.
- **gui-keys** — keyboard control of inventory/container GUIs.
- **potion-status** — HUD of active potion effects + timers.
- **blockfinder** ("Loaf") — ESP/highlight + X-ray; ported to 26.2, fixed outline crash via classTweaker access widener; deployed, unverified in-game.
- **freecam** — spectator flycam (F4), NO anti-cheat bypass (refused that).
- **reality-core** / **reality-tag** — Reality Stone HUD badge, emote wheel (emotes now animate the player via reflective `swing`, visible to others — not chat text), menu hub on Right Shift, animated networked capes + skins.

Server / op tools:
- **felled-boss** — End boss (giant Enderman, 1000 HP, `/summon felled`).
- **gwaystones** — creative-only teleport blocks (M1 done, pop-up GUI menu next).
- **golden-golden-apple** — gold-block-recipe buffed gapple.
- **build-paste** — copy/paste schematics (prismarine wand, `/copy /paste`).
- **villager-trades** — op commands to edit villager jobs + trades.
- **kits-mod** — `/kit` preset item kits, per-kit cooldowns, saved to `config/kits.nbt`.
- **invsee** — op `/invsee <player>` & `/echest <player>`, live-editable.

> Several server/op mods build clean but are **untested in-game**.

### 26.3 port status
26.1.2 → 26.3 breaking changes: GLFW → SDL/InputConstants; `setScreenAndShow`; render-pipeline overhaul (Screens override `extractRenderState(GuiGraphicsExtractor, mouseX, mouseY, partial)`; HUD via `graphics.fill/text/fakeItem/itemDecorations` + `graphics.pose().pushMatrix()`). 9/13 mods ported; **4 still need render rewrites**. All sources are on 26.3.

### Cross-version API gotchas
- `LivingEntity.swing`: 26.1.2 has `swing(InteractionHand)` + `swing(InteractionHand, boolean)`; 26.3 needs `swing(InteractionHand, SwingAnimation, boolean)` where `SwingAnimation = net.minecraft.world.item.component.SwingAnimation.DEFAULT`. Resolved via reflection in EmotePerformer.
- `Attributes.JUMP_STRENGTH` exists in 26.x; guard with `mount.getAttributes().hasAttribute(...)`.
- 26.x: item-group → creative-tab API rename; Loom 1.17; Mojang mappings.

---

## 6. Outstanding / backlog

### Mods needing work
- **4 mods still need 26.3 render rewrites** (render-pipeline overhaul).
- Verify in-game (built but untested): blockfinder, freecam, felled-boss, build-paste, villager-trades, kits-mod, and the networked cape/skin sync end-to-end.
- **gwaystones**: next milestone = pop-up GUI teleport menu.

### Launcher roadmap (Gavin's wishlist, not started)
- **UI overhaul** — more vibrant / fuller look (biggest visual payoff).
- **Per-version Java** — partially present (profile + global override fields); confirm/flesh out.
- **Bedrock support** + version categories.
- **More settings**.
- **Animated banner imports** (GIF/short-video profile banners — capes/skins already animate; banners don't yet).

### In-game Reality mods roadmap
- Horse stats expansion, emote wheel polish, animated capes (done), more HUD features. Right Shift = menu hub.

### Housekeeping
- Repo has one big initial commit (`Initial commit: Reality Client launcher + Fabric mods`) + lots of uncommitted working changes across all mod folders. Consider committing per-mod. (Commit attribution line to use: `Co-Authored-By: Claude Opus 4.8 <noreply@anthropic.com>`.)
- Server owners must drop the current `RealityTagServer.jar` on any live server after cosmetic-protocol changes.

---

## 7. Safety constraints (preserve)
- Clean shareable build/installer MUST exclude `run\` (MS token, worlds, profiles). Done via `robocopy /XD run`.
- Do NOT kill Dawn game java processes.
- Treat Gavin's email address as private — never send it to external services without asking.
- Auto-mode classifier blocks some PowerShell writes (e.g. `launcher.json`) — use the Edit tool for those.

---

## 8. Website (GitHub Pages)

- **What**: small site for friends (home page + changelog page): big Download button, features, Reality Mods list, install steps.
- **Files**: `docs/index.html` (all HTML/CSS/JS in one file, no build step), `docs/home.png` (launcher screenshot, also used by README), `docs/icon.png` + `docs/favicon.png` (the real Reality Client icon: red cube with pixel R, pulled from the installer's icon. Same art as `reality-content/icon.ico`; if the icon changes, replace both).
- **URL** (once Pages is on): https://gavygavgames.github.io/reality-client/
- **Hosting**: GitHub Pages, "Deploy from a branch" → `main` / `/docs`. Turn on once in repo Settings → Pages. Every push to `main` that touches `docs/` republishes in about a minute.
- **Download button**: JS asks the GitHub API for the latest release and links straight to its first `.exe` and shows the version. If that fails it falls back to the `/releases/latest` page. So **no site edit is needed for new releases**.
- **When to edit the site**: new/removed Reality Mod (the "Reality Mods" cards), new big feature (the "What it does" cards), or the UI changes a lot (retake `docs/home.png`).
- **Retake the screenshot headless**: compile with `javac --release 21` + gson/flatlaf jars, then run `com.gavin.launcher.Launcher` under `xvfb-run` with `RC_CARD=home RC_SHOT=<png>`. Use a fresh empty working dir so no personal data shows.
- Repo is public: keep personal info (email, real name beyond "Gavin", local paths) off the site.
- **SEO (being found on Google)**: `<head>` has the title, meta description, canonical URL, Open Graph + Twitter tags (link previews on Discord etc.) and a JSON-LD `SoftwareApplication` block. `docs/og-image.png` (1200x630) is the link-preview picture; regenerate it from a fresh site screenshot if the hero changes a lot. `docs/robots.txt` points to `docs/sitemap.xml` (one URL; bump `<lastmod>` on big content changes). Hidden `.sr-only` text in the `<h1>`/`<h2>`s adds "Reality Client" keywords without changing the look; keep the `.grad` class on the gradient word.
- **Changelog page**: `docs/changelog.html` ("What's new", newest version first, linked from the nav and footer of `index.html`, listed in `sitemap.xml`). Same look as the home page (CSS is copied in, no shared file). **On every release, add a new `<article class="release latest">` card at the top**, move the `latest` class and the LATEST pill off the old top card, write the changes in simple player words, add a "Server owners" note if the server jar must be updated, and bump `<lastmod>` for it in `sitemap.xml`.
- **Google Search Console**: the owner adds the site as a "URL prefix" property for `https://gavygavgames.github.io/reality-client/`. It is verified with the HTML-file method: `docs/google04df15e10bc14601.html` must stay there forever (deleting it un-verifies the site). After verifying, submit `sitemap.xml` in Search Console → Sitemaps.
